import { Link } from "react-router-dom";
import { useCallback, useEffect, useState } from "react";
import PairingQr from "../components/PairingQr.jsx";
import {
  approveConnectionRequest,
  cancelConnectionRequest,
  createPairingChallenge,
  getPendingConnectionRequests,
  getConnectionRequestStatus,
  getPairedDevices,
  getPairingChallenge,
  requestDeviceConnection,
  unpairDevice
} from "../services/pairingService.js";
import {
  getDesktopInstallationId,
  getDesktopInstallations,
  reportDesktopSession
} from "../services/desktopPresence.js";
import {
  APP_PAIRING_CODE_KEY,
  clearPairingSession,
  getActivePairingDeviceId,
  isPairingSessionActive,
  markPairingSessionActive
} from "../utils/pairing.js";
import { formatDate } from "../utils/format.js";

export default function Pairing({ home = false, onPairedChange }) {
  const [challenge, setChallenge] = useState(null);
  const [devices, setDevices] = useState([]);
  const [busy, setBusy] = useState(false);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState("");
  const [connectionRequest, setConnectionRequest] = useState(null);
  const [connectionNotice, setConnectionNotice] = useState("");
  const [desktopConnectedDeviceId, setDesktopConnectedDeviceId] = useState("");
  const [desktopSessionConnected, setDesktopSessionConnected] = useState(false);

  const loadDevices = useCallback(async () => {
    const pairedDevices = await getPairedDevices();
    setDevices(pairedDevices);
    try {
      const installations = await getDesktopInstallations();
      const currentDesktop = installations.find(item => item.desktopId === getDesktopInstallationId());
      const activeName = currentDesktop?.connected ? currentDesktop.activeDeviceName : "";
      setDesktopSessionConnected(Boolean(currentDesktop?.connected));
      setDesktopConnectedDeviceId(currentDesktop?.connected
        ? currentDesktop.activeDeviceId || pairedDevices.find(device => device.deviceName === activeName)?.deviceId || ""
        : "");
    } catch {
      setDesktopSessionConnected(false);
      setDesktopConnectedDeviceId("");
    }
    const sessionPaired = isPairingSessionActive();
    const activeDevice = pairedDevices.find(device => device.deviceId === getActivePairingDeviceId())
      || pairedDevices[0];
    if (activeDevice && sessionPaired) {
      localStorage.setItem(APP_PAIRING_CODE_KEY, activeDevice.pairingCode);
    } else {
      localStorage.removeItem(APP_PAIRING_CODE_KEY);
      if (pairedDevices.length === 0) clearPairingSession();
    }
    onPairedChange?.(pairedDevices.length > 0 && sessionPaired);
    return pairedDevices;
  }, [onPairedChange]);

  const startPairing = useCallback(async () => {
    setError("");
    setBusy(true);
    try {
      setChallenge(await createPairingChallenge());
    } catch (requestError) {
      setError(requestError.response?.data?.message || requestError.message || "Could not start device pairing.");
    } finally {
      setBusy(false);
    }
  }, []);

  useEffect(() => {
    let active = true;
    loadDevices()
      .then(async pairedDevices => {
        if (pairedDevices.length > 0) return null;
        return createPairingChallenge();
      })
      .then(nextChallenge => {
        if (active && nextChallenge) setChallenge(nextChallenge);
      })
      .catch(requestError => {
        if (active) setError(requestError.response?.data?.message || requestError.message || "Could not load device pairing.");
      })
      .finally(() => {
        if (active) setLoading(false);
      });
    return () => { active = false; };
  }, [loadDevices]);

  useEffect(() => {
    const refreshDevices = () => loadDevices().catch(() => {
      // Keep the current pairing view during a transient polling failure.
    });

    const timer = window.setInterval(() => {
      void refreshDevices();
    }, 2000);

    return () => {
      window.clearInterval(timer);
    };
  }, [loadDevices]);

  useEffect(() => {
    if (!challenge) return undefined;
    let active = true;
    const poll = async () => {
      try {
        const status = await getPairingChallenge(challenge.pairId);
        if (active && status.paired) {
          await reportDesktopSession(status.deviceId, true).catch(error => {
            console.error("Could not synchronize the initial desktop session.", error);
          });
          markPairingSessionActive(status.deviceId);
          setChallenge(null);
          await loadDevices();
        }
      } catch (requestError) {
        if (active && requestError.response?.status === 410) {
          setChallenge(null);
          setError("This pairing QR and code expired. Create a new one to try again.");
        }
      }
    };
    const timer = window.setInterval(poll, 1500);
    return () => {
      active = false;
      window.clearInterval(timer);
    };
  }, [challenge, loadDevices]);

  useEffect(() => {
    let active = true;
    const pollPendingRequests = async () => {
      try {
        const pending = await getPendingConnectionRequests(getDesktopInstallationId());
        if (!active || !pending.length) return;
        setConnectionRequest(current => {
          if (current) return current;
          const next = { ...pending[0], source: pending[0].requestedBy || "DESKTOP" };
          setConnectionNotice(`${next.deviceName || "Android phone"} is requesting a desktop connection. Approve it with Connect.`);
          if (typeof Notification !== "undefined" && Notification.permission === "granted") {
            new Notification("SyncSphere connection request", {
              body: `${next.deviceName || "Android phone"} wants to connect to this desktop.`
            });
          }
          return next;
        });
      } catch {
        // Device refresh handles the normal authentication/server error state.
      }
    };
    void pollPendingRequests();
    const timer = window.setInterval(pollPendingRequests, 2000);
    return () => {
      active = false;
      window.clearInterval(timer);
    };
  }, []);

  useEffect(() => {
    if (!connectionRequest) return undefined;
    let active = true;
    const poll = async () => {
      try {
        const response = await getConnectionRequestStatus(connectionRequest.requestId);
        if (!active) return;
        if (response.status === "APPROVED") {
          if (response.pairingCode) {
            localStorage.setItem(APP_PAIRING_CODE_KEY, response.pairingCode);
          }
          markPairingSessionActive(response.deviceId);
          setConnectionNotice(connectionRequest.source === "ANDROID"
            ? "Android requested this connection and the desktop approved it."
            : "Android approved the connection. This desktop session is ready.");
          setConnectionRequest(null);
          if (response.deviceId) {
            await reportDesktopSession(response.deviceId, true).catch(() => {
              // The backend already records approval; the next heartbeat will retry the session update.
            });
          }
          await loadDevices();
        } else if (["REJECTED", "EXPIRED", "CANCELLED"].includes(response.status)) {
          setConnectionRequest(null);
          setError(response.status === "CANCELLED"
            ? "The connection request was cancelled."
            : response.status === "REJECTED"
            ? "The Android phone denied the connection request."
            : "The connection request expired. Try again.");
        }
      } catch (requestError) {
        if (active && requestError.response?.status === 404) {
          setConnectionRequest(null);
          setError("The connection request is no longer available.");
        }
      }
    };
    void poll();
    const timer = window.setInterval(poll, 1200);
    return () => {
      active = false;
      window.clearInterval(timer);
    };
  }, [connectionRequest, loadDevices]);

  const connectDevice = async deviceId => {
    setBusy(true);
    setError("");
    setConnectionNotice("");
    try {
      const request = await requestDeviceConnection(deviceId, getDesktopInstallationId());
      setConnectionRequest({ deviceId, requestId: request.requestId });
    } catch (requestError) {
      setError(requestError.response?.data?.message || requestError.message || "Could not request a connection.");
    } finally {
      setBusy(false);
    }
  };

  const approveDeviceConnection = async requestId => {
    setBusy(true);
    setError("");
    setConnectionNotice("");
    try {
      await approveConnectionRequest(requestId, getDesktopInstallationId(), true);
    } catch (requestError) {
      setError(requestError.response?.data?.message || requestError.message || "Could not approve the connection.");
    } finally {
      setBusy(false);
    }
  };

  const cancelDeviceConnection = async requestId => {
    setBusy(true);
    setError("");
    try {
      await cancelConnectionRequest(requestId, getDesktopInstallationId());
      setConnectionRequest(null);
      setConnectionNotice("The connection request was cancelled.");
    } catch (requestError) {
      setError(requestError.response?.data?.message || requestError.message || "Could not cancel the connection request.");
    } finally {
      setBusy(false);
    }
  };

  const removeDevice = async deviceId => {
    setBusy(true);
    setError("");
    try {
      await unpairDevice(deviceId);
      if (deviceId === getActivePairingDeviceId()) clearPairingSession();
      await loadDevices();
    } catch (requestError) {
      setError(requestError.response?.data?.message || requestError.message || "Could not unlink this device.");
    } finally {
      setBusy(false);
    }
  };

  const sessionPaired = isPairingSessionActive();
  const activeDeviceId = getActivePairingDeviceId();
  const activeDevice = devices.find(device => device.deviceId === activeDeviceId) || devices[0];

  if (loading) {
    return <section className="card pairing-onboarding-card"><p className="muted">Loading device pairing…</p></section>;
  }

  if (home) {
    return <section className="home-dashboard" id="connected-devices">
      <header className="home-dashboard-head">
        <div>
          <p className="home-eyebrow">DEVICE WORKSPACE</p>
          <h1>Connected devices</h1>
          <p className="muted">Manage your paired Android phones and open the tools you need.</p>
        </div>
        <div className={`home-session-status ${desktopSessionConnected ? "active" : ""}`}>
          <i aria-hidden="true" />
          {desktopSessionConnected ? "Desktop session active" : "Phone approval required"}
        </div>
      </header>

      {error && <p className="msg error" role="alert">{error}</p>}
      {connectionNotice && <p className="msg success" role="status">{connectionNotice}</p>}
      {connectionRequest && <p className="msg home-connection-message" role="status">
        {connectionRequest.source === "ANDROID"
          ? `${devices.find(device => device.deviceId === connectionRequest.deviceId)?.deviceName || "Android"} requested a connection. Choose Connect here to approve it.`
          : `Connection request sent to ${devices.find(device => device.deviceId === connectionRequest.deviceId)?.deviceName || "the Android phone"}. Open the Android app notification or Pair device page and tap Connect.`}
      </p>}

      {devices.length > 0 ? <div className="home-device-grid">
        {devices.map(device => {
          const isActive = desktopSessionConnected && device.deviceId === desktopConnectedDeviceId;
          const isAndroidConnectionRequest = connectionRequest?.deviceId === device.deviceId
            && connectionRequest.source === "ANDROID";
          return <article className={`home-device-card ${isActive ? "active" : ""}`} key={device.deviceId}>
            <div className="home-device-card-head">
              <div className="home-device-icon" aria-hidden="true">
                <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="1.8" strokeLinecap="round" strokeLinejoin="round">
                  <rect x="6" y="2.5" width="12" height="19" rx="2.5" /><path d="M10 18.5h4" />
                </svg>
              </div>
              <div className="home-device-title">
                <h2>{device.deviceName || "Android phone"}</h2>
                <p>Android phone</p>
              </div>
              <span className={`home-device-status ${isActive ? "active" : ""}`}>
                <i aria-hidden="true" />{isActive ? "Connected" : "Paired"}
              </span>
            </div>
            <div className="home-device-meta">
              <span>Paired {formatDate(device.pairedAt)}</span>
              <span>{isActive ? "Ready on this desktop" : "Approval needed to use"}</span>
            </div>
            <div className="home-device-actions">
              {isActive && !isAndroidConnectionRequest ? <>
                <Link className="btn btn-primary btn-small" to="/remote">Remote Access</Link>
                <Link className="btn btn-small" to="/screen-mirroring">Screen Mirror</Link>
                <Link className="btn btn-small" to="/dashboard#upload">Transfer files</Link>
              </> : <button className="btn btn-primary btn-small" type="button"
                disabled={busy || (Boolean(connectionRequest) && connectionRequest.deviceId !== device.deviceId)}
                onClick={() => isAndroidConnectionRequest
                  ? void approveDeviceConnection(connectionRequest.requestId)
                  : connectionRequest?.deviceId === device.deviceId
                    ? void cancelDeviceConnection(connectionRequest.requestId)
                    : void connectDevice(device.deviceId)}>
                {connectionRequest?.deviceId === device.deviceId
                  ? connectionRequest.source === "ANDROID" ? "Connect" : "Cancel"
                  : "Connect"}
              </button>}
              <button className="home-unlink" type="button" disabled={busy}
                onClick={() => void removeDevice(device.deviceId)}>Unlink</button>
            </div>
          </article>;
        })}
        <button className="home-add-device" type="button" onClick={() => void startPairing()} disabled={busy}>
          <span aria-hidden="true">+</span>
          <strong>{busy ? "Creating pairing code…" : "Add another Android device"}</strong>
          <small>Pair with a new QR code</small>
        </button>
      </div> : <div className="home-empty card">
        <div className="home-empty-icon" aria-hidden="true">+</div>
        <h2>No devices paired yet</h2>
        <p className="muted">Pair an Android phone to start sharing files, mirroring the screen, and using remote access.</p>
        <button className="btn btn-primary" type="button" onClick={() => void startPairing()} disabled={busy}>
          {busy ? "Creating pairing code…" : "Pair an Android device"}
        </button>
      </div>}

      <div className="home-lower-grid">
        <section className="card home-activity-card">
          <div className="home-section-heading"><h2>Recent activity</h2><span>Latest</span></div>
          {devices.length === 0 ? <p className="empty">Your pairing activity will appear here.</p> : devices.slice(0, 3).map(device =>
            <div className="home-activity-item" key={`activity-${device.deviceId}`}>
              <span className="home-activity-dot" aria-hidden="true" />
              <div><strong>{device.deviceName || "Android phone"} paired</strong><small>{formatDate(device.pairedAt)}</small></div>
            </div>
          )}
        </section>
        <section className="card home-security-card">
          <div className="home-security-icon" aria-hidden="true">✓</div>
          <div><h2>Session safety</h2><p>New desktop sessions require approval on the Android phone. Pairing codes stay hidden after setup.</p></div>
        </section>
      </div>

      {challenge && <section className="card pairing-challenge home-pairing-challenge">
        <h2>Scan to add a device</h2>
        <p className="muted">Open <b>Pair device</b> on Android and scan this QR, or enter the one-time code.</p>
        <PairingQr pairId={challenge.pairId} secret={challenge.secret} />
        <div className="pairing-otp"><span>One-time pairing code</span><strong>{challenge.otp}</strong></div>
        <p className="pairing-qr-hint">This QR and code expire in five minutes and can be used once.</p>
      </section>}
    </section>;
  }

  return (
    <section className="card pairing-onboarding-card" id="connected-devices">
      <header className="page-head">
        <h2>{devices.length > 0
          ? desktopSessionConnected ? "Connected devices" : "Connect a paired device"
          : "Pair your Android device"}</h2>
        <p className="muted">{devices.length > 0 && !desktopSessionConnected
          ? "Choose Connect here or on Android. The other device will be notified and must approve the session."
          : "Pair Android phones with this desktop like Bluetooth. Each paired phone can use Remote Access, Clipbox, and Files."}</p>
      </header>

      {error && <p className="msg error" role="alert">{error}</p>}
      {connectionNotice && <p className="msg success" role="status">{connectionNotice}</p>}
      {connectionRequest && <p className="msg home-connection-message" role="status">
        {connectionRequest.source === "ANDROID"
          ? "Android requested a connection. Choose Connect here to approve it."
          : "Connection request sent. Open the Android app notification or Pair device page and tap Connect."}
      </p>}

      {devices.length > 0 && (
        <section className="pairing-onboarding-devices">
          {devices.map(device => (
            <div className="pairing-device-row" key={device.deviceId}>
              <div className="pairing-device-info">
                <span className="pairing-device-dot" aria-hidden="true" />
                <div>
                  <strong>{device.deviceName}</strong>
                  <small>Android - Paired with this desktop</small>
                </div>
              </div>
              <div className="pairing-device-actions">
                {(!desktopSessionConnected || (connectionRequest?.deviceId === device.deviceId
                  && connectionRequest.source === "ANDROID")) && <button className="btn btn-primary btn-small" type="button"
                  disabled={busy || (Boolean(connectionRequest) && connectionRequest.deviceId !== device.deviceId)}
                  onClick={() => connectionRequest?.deviceId === device.deviceId && connectionRequest.source === "ANDROID"
                    ? void approveDeviceConnection(connectionRequest.requestId)
                    : connectionRequest?.deviceId === device.deviceId
                      ? void cancelDeviceConnection(connectionRequest.requestId)
                      : void connectDevice(device.deviceId)}>
                  {connectionRequest?.deviceId === device.deviceId
                    ? connectionRequest.source === "ANDROID" ? "Connect" : "Cancel"
                    : "Connect"}
                </button>}
                <button className="btn btn-danger" type="button" disabled={busy}
                  onClick={() => void removeDevice(device.deviceId)}>Unlink</button>
              </div>
            </div>
          ))}
        </section>
      )}

      {challenge ? (
        <section className="pairing-challenge">
          <h2>Scan once or enter the one-time code</h2>
          <p className="muted">Open <b>Pair device</b> in SyncSphere on Android and scan this QR. If the camera is unavailable, enter the one-time code below.</p>
          <PairingQr pairId={challenge.pairId} secret={challenge.secret} />
          <div className="pairing-otp">
            <span>One-time pairing code</span>
            <strong>{challenge.otp}</strong>
          </div>
          <p className="pairing-qr-hint">The QR and code expire in five minutes and can be used once. Keep them private.</p>
          <p className="muted" role="status">Waiting for Android to pair…</p>
        </section>
      ) : (
        <button className="btn btn-primary" type="button" onClick={() => void startPairing()} disabled={busy}>
          {busy ? "Creating pairing code…" : devices.length > 0 ? "Pair another Android device" : "Create a new pairing QR and code"}
        </button>
      )}
    </section>
  );
}
