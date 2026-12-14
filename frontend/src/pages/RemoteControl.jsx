import { useEffect, useRef, useState } from "react";
import { useNavigate } from "react-router-dom";
import {
  startRemote, stopRemote, sendClipboard, requestClipboard, sendInput
} from "../services/remoteAccess.js";
import {
  getActivePairedDevice,
  getDesktopRemoteWebSocketUrl
} from "../services/pairingService.js";

const REMOTE_GESTURE_SENSITIVITY = 0.8;

export default function RemoteControl() {
  const navigate = useNavigate();
  const videoRef = useRef(null);
  const gestureRef = useRef(null);
  const connectedRef = useRef(false);
  const [restartKey, setRestartKey] = useState(0);
  const [status, setStatus] = useState("connecting");
  const [connected, setConnected] = useState(false);
  const [hasVideo, setHasVideo] = useState(false);
  const [clipboardText, setClipboardText] = useState("");
  const [error, setError] = useState("");

  useEffect(() => {
    let active = true;
    const connect = async () => {
      setStatus("connecting");
      try {
        const pairedDevice = await getActivePairedDevice();
        if (!active) return;
        const serverUrl = await getDesktopRemoteWebSocketUrl();
        if (!active) return;
        await startRemote({
          session: pairedDevice.pairingCode,
          serverUrl,
          video: videoRef.current,
          onStatus: nextStatus => {
            if (!active) return;
            if (nextStatus === "unpaired") {
              navigate("/dashboard", { replace: true });
              return;
            }
            setStatus(nextStatus);
            const connectedStatus = ["connected", "ICE connected", "ICE completed", "WebRTC connected"].includes(nextStatus);
            const disconnectedStatus = [
              "datachannel-closed", "ICE failed", "ICE disconnected",
              "WebRTC failed", "WebRTC disconnected", "WebRTC closed", "waiting", "stopped"
            ].includes(nextStatus);
            if (connectedStatus) connectedRef.current = true;
            else if (disconnectedStatus) connectedRef.current = false;
            setConnected(connectedRef.current);
          },
          onVideo: setHasVideo,
          onClipboard: text => {
            setClipboardText(text);
            navigator.clipboard?.writeText(text).catch(() => {});
            window.electronAPI?.setClipboard(text);
          },
          onError: nextError => {
            if (!active) return;
            setError(String(nextError?.message || nextError));
            setStatus("error");
          }
        });
      } catch (nextError) {
        if (!active) return;
        setError(nextError.message || "Could not start Android remote access.");
        setStatus("error");
      }
    };

    const onKey = async event => {
      if (event.ctrlKey && event.shiftKey && event.key.toLowerCase() === "c") {
        event.preventDefault();
        try { sendClipboard(await navigator.clipboard.readText()); } catch { setError("Clipboard read was blocked by the browser."); }
      }
      if (event.ctrlKey && event.shiftKey && event.key.toLowerCase() === "v") {
        event.preventDefault();
        requestClipboard();
        return;
      }
      if (event.defaultPrevented || !connectedRef.current) return;
      if (event.target instanceof Element && event.target.closest("button, input, textarea, select")) return;
      sendKeyboardInput(event);
    };

    function sendKeyboardInput(event) {
      if (event.ctrlKey || event.metaKey || event.altKey) return;
      let input = null;
      if (event.key === "Escape") input = { t: "key", k: "back" };
      else if (event.key === "Backspace") input = { t: "key", k: "backspace" };
      else if (event.key === "Enter") input = { t: "text", v: "\n" };
      else if (event.key.length === 1) input = { t: "text", v: event.key };
      if (input) {
        event.preventDefault();
        sendInput(input);
      }
    }

    window.addEventListener("keydown", onKey);
    window.electronAPI?.onClipboardFromWindows(text => sendClipboard(text));
    window.electronAPI?.onRequestAndroidClipboard(() => requestClipboard());
    void connect();
    return () => {
      active = false;
      window.removeEventListener("keydown", onKey);
      stopRemote();
    };
  }, [navigate, restartKey]);

  const disconnect = () => {
    stopRemote();
    connectedRef.current = false;
    setConnected(false);
    setHasVideo(false);
    setStatus("stopped");
  };

  const reconnect = () => {
    stopRemote();
    setError("");
    setRestartKey(value => value + 1);
  };

  const closeRemoteWindow = () => {
    stopRemote();
    if (window.opener && !window.opener.closed) {
      window.close();
      window.setTimeout(() => {
        if (!window.closed) navigate("/remote");
      }, 80);
      return;
    }
    navigate("/remote");
  };

  const getVideoPoint = event => {
    const video = videoRef.current;
    if (!video) return null;
    const rect = video.getBoundingClientRect();
    const sourceWidth = video.videoWidth || rect.width;
    const sourceHeight = video.videoHeight || rect.height;
    if (rect.width <= 0 || rect.height <= 0 || sourceWidth <= 0 || sourceHeight <= 0) return null;
    const scale = Math.min(rect.width / sourceWidth, rect.height / sourceHeight);
    const width = sourceWidth * scale;
    const height = sourceHeight * scale;
    const x = (event.clientX - rect.left - (rect.width - width) / 2) / width;
    const y = (event.clientY - rect.top - (rect.height - height) / 2) / height;
    return x >= 0 && x <= 1 && y >= 0 && y <= 1 ? { x, y } : null;
  };

  const handlePointerDown = event => {
    if (!connected || event.button !== 0) return;
    const point = getVideoPoint(event);
    if (!point) return;
    event.currentTarget.setPointerCapture(event.pointerId);
    videoRef.current?.focus({ preventScroll: true });
    gestureRef.current = { ...point, startedAt: performance.now() };
  };

  const handlePointerUp = event => {
    const start = gestureRef.current;
    gestureRef.current = null;
    if (!connected || !start) return;
    const end = getVideoPoint(event);
    if (!end) return;
    const elapsed = performance.now() - start.startedAt;
    const distance = Math.hypot(end.x - start.x, end.y - start.y);
    const scaledEnd = {
      x: start.x + (end.x - start.x) * REMOTE_GESTURE_SENSITIVITY,
      y: start.y + (end.y - start.y) * REMOTE_GESTURE_SENSITIVITY
    };
    sendInput(distance >= 0.02
      ? { t: "swipe", x1: start.x, y1: start.y, x2: scaledEnd.x, y2: scaledEnd.y, ms: Math.max(50, Math.min(2000, Math.round(elapsed))) }
      : elapsed >= 500
        ? { t: "longpress", x: start.x, y: start.y }
        : { t: "tap", x: start.x, y: start.y });
  };

  const handleWheel = event => {
    if (!connected) return;
    event.preventDefault();
    event.stopPropagation();
    const point = getVideoPoint(event);
    if (!point) return;
    if (Math.abs(event.deltaX) > Math.abs(event.deltaY)) {
      const dx = Math.max(-0.8, Math.min(0.8,
        -event.deltaX / 100 * REMOTE_GESTURE_SENSITIVITY));
      sendInput({ t: "swipe", x1: point.x, y1: point.y,
        x2: Math.max(0, Math.min(1, point.x + dx)), y2: point.y, ms: 80 });
      return;
    }
    // Normalize mouse wheels, touchpads, and line-based wheel devices. Start
    // in the middle of the phone so a pointer near an edge cannot clamp the
    // gesture into a tiny scroll.
    const wheelDelta = event.deltaMode === 1
      ? event.deltaY * 16
      : event.deltaMode === 2
        ? event.deltaY * window.innerHeight
        : event.deltaY;
    const dy = Math.max(-0.82, Math.min(0.82,
      -wheelDelta / 145 * REMOTE_GESTURE_SENSITIVITY));
    const startY = 0.5;
    sendInput({ t: "swipe", x1: point.x, y1: startY, x2: point.x,
      y2: Math.max(0.05, Math.min(0.95, startY + dy)), ms: 55 });
  };

  const handleScreenKeyDown = event => {
    if (!connectedRef.current || event.ctrlKey || event.metaKey || event.altKey) return;
    let input = null;
    if (event.key === "Escape") input = { t: "key", k: "back" };
    else if (event.key === "Backspace") input = { t: "key", k: "backspace" };
    else if (event.key === "Enter") input = { t: "text", v: "\n" };
    else if (event.key.length === 1) input = { t: "text", v: event.key };
    if (input) {
      event.preventDefault();
      sendInput(input);
    }
  };

  const sendTextToAndroid = () => {
    if (!connected) {
      setError("Remote control is not connected.");
      return;
    }
    if (!clipboardText) return;
    if (sendInput({ t: "text", v: clipboardText, replace: true })) {
      setClipboardText("");
    } else {
      setError("The remote input channel is not ready.");
    }
  };

  const sendDesktopClipboard = async () => {
    try {
      sendClipboard(await navigator.clipboard.readText());
    } catch {
      setError("Clipboard read was blocked by the browser.");
    }
  };

  return <main className="remote-control-window"><section className="card remote-control-page remote-control-card">
      <div className="remote-control-header">
        <div>
          <h1>Remote Access</h1>
          <p className="remote-control-status">Status: <b>{status}</b></p>
        </div>
        <div className="remote-screen-actions">
          <button className="btn" type="button" onClick={closeRemoteWindow}>Close</button>
          {(status === "stopped" || status === "error") && <button className="btn btn-primary" type="button" onClick={reconnect}>Reconnect</button>}
          {status !== "stopped" && <button className="btn btn-danger" type="button" onClick={disconnect}>Stop session</button>}
        </div>
      </div>
      {error && <p className="msg error">{error}</p>}
      <p className="muted">Remote controls and the live phone screen are available in this window.</p>
      <div className="remote-control-phone remote-screen-device">
        <div className="remote-screen-video-wrap" tabIndex={0} onWheel={handleWheel}
          onPointerDown={handlePointerDown} onPointerUp={handlePointerUp}
          onPointerMove={event => { if (connected) event.preventDefault(); }}
          onPointerCancel={() => { gestureRef.current = null; }}>
          <video ref={videoRef} autoPlay muted playsInline tabIndex={0}
            className="remote-screen-control-enabled" onKeyDown={handleScreenKeyDown} />
          {!hasVideo && <div className="remote-screen-placeholder">
            {connected ? "Connected; waiting for Android screen…" : "Waiting for Android connection…"}
          </div>}
        </div>
        <div className="remote-system-keys" aria-label="Android navigation buttons">
          <button className="remote-nav-button" type="button" aria-label="Recent apps" title="Recent apps"
            onClick={() => sendInput({ t: "key", k: "recents" })} disabled={!connected}>
            <svg viewBox="0 0 24 24" aria-hidden="true"><rect x="5" y="5" width="14" height="14" rx="1.5" /></svg>
          </button>
          <button className="remote-nav-button" type="button" aria-label="Home" title="Home"
            onClick={() => sendInput({ t: "key", k: "home" })} disabled={!connected}>
            <svg viewBox="0 0 24 24" aria-hidden="true"><circle cx="12" cy="12" r="8" /></svg>
          </button>
          <button className="remote-nav-button" type="button" aria-label="Back" title="Back"
            onClick={() => sendInput({ t: "key", k: "back" })} disabled={!connected}>
            <svg viewBox="0 0 24 24" aria-hidden="true"><path d="M19 4v16L5 12z" /></svg>
          </button>
        </div>
      </div>
      <div className="remote-control-clipboard">
        <button className="btn" type="button" onClick={sendDesktopClipboard} disabled={!connected}>Send desktop clipboard</button>
        <button className="btn" type="button" onClick={requestClipboard} disabled={!connected}>Request Android clipboard</button>
      </div>
      <div className="remote-control-text-entry">
        <textarea
          className="remote-control-clipboard-text"
          value={clipboardText}
          onChange={event => setClipboardText(event.target.value)}
          placeholder="Type text to send to Android or view its clipboard"
          aria-label="Remote text and Android clipboard"
        />
        <button
          className="btn btn-primary remote-text-send"
          type="button"
          onClick={sendTextToAndroid}
          disabled={!connected || !clipboardText}
          aria-label="Send text to Android"
          title="Send text to Android"
        >
          <svg width="18" height="18" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2" strokeLinecap="round" strokeLinejoin="round" aria-hidden="true">
            <path d="m22 2-7 20-4-9-9-4Z" />
            <path d="M22 2 11 13" />
          </svg>
        </button>
      </div>
      <p className="muted">Remote control starts enabled. Android still requires screen capture, remote-control consent, and accessibility permission.</p>
  </section></main>;
}
