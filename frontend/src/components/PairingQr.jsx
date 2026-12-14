import { useEffect, useState } from "react";
import QRCode from "qrcode";
import { createPairingPayload, savePairingWebSocketUrl } from "../utils/pairing.js";
import { getPairingServerUrl } from "../services/pairingService.js";

export default function PairingQr({ pairId, secret }) {
  const [dataUrl, setDataUrl] = useState("");
  const [error, setError] = useState("");
  const [serverUrl, setServerUrl] = useState("");

  useEffect(() => {
    let active = true;
    getPairingServerUrl()
      .then(({ wsUrl }) => {
        if (!wsUrl) throw new Error("The desktop did not provide a WebSocket address.");
        savePairingWebSocketUrl(wsUrl, "auto");
        if (active) setServerUrl(wsUrl);
      })
      .catch(error => {
        if (active) setError(`Could not get the desktop server address: ${error.message}`);
      });
    return () => { active = false; };
  }, [pairId, secret]);

  useEffect(() => {
    let active = true;
    if (!serverUrl) return () => { active = false; };
    setError("");
    let payload;
    try {
      payload = createPairingPayload(pairId, secret, serverUrl);
    } catch (generateError) {
      setError(`Could not create pairing QR: ${generateError.message}`);
      return () => { active = false; };
    }
    QRCode.toDataURL(payload, {
      errorCorrectionLevel: "M",
      margin: 2,
      width: 260,
      color: { dark: "#0f1e3d", light: "#ffffff" }
    }).then(value => {
      if (active) setDataUrl(value);
    }).catch(generateError => {
      if (active) setError(`Could not create pairing QR: ${generateError.message}`);
    });
    return () => { active = false; };
  }, [pairId, secret, serverUrl]);

  return (
    <div className="pairing-qr-panel">
      <p className="muted">On Android, open <b>Pair device</b> and scan this QR.</p>
      {isPrivateHost(serverUrl) && (
        <p className="pairing-qr-hint">This pairing code uses a private network connection. For different networks, configure a public secure endpoint.</p>
      )}
      {error ? <p className="msg error">{error}</p> : dataUrl ? <img src={dataUrl} alt="One-time SyncSphere device-pairing QR code" /> : <p className="muted">Generating pairing QR code…</p>}
      {serverUrl && <p className="pairing-qr-hint">Desktop server address for manual pairing: <code>{serverUrl}</code></p>}
      <p className="pairing-qr-hint">This QR expires after five minutes and can be used once. Keep it private.</p>
    </div>
  );
}

function isPrivateHost(rawUrl) {
  try {
    const host = new URL(rawUrl).hostname;
    if (["localhost", "127.0.0.1", "::1"].includes(host)) return true;
    if (/^10\./.test(host) || /^192\.168\./.test(host)) return true;
    const parts = host.split(".");
    if (parts.length === 4 && parts[0] === "172") {
      const second = Number(parts[1]);
      return second >= 16 && second <= 31;
    }
  } catch {
    return false;
  }
  return false;
}
