export const APP_PAIRING_CODE_KEY = "syncsphere.app.pairing.code";
export const PAIRING_SESSION_KEY = "syncsphere.desktop.pairing.session";
export const ACTIVE_PAIRING_DEVICE_KEY = "syncsphere.desktop.pairing.device";

export function isPairingSessionActive() {
  return sessionStorage.getItem(PAIRING_SESSION_KEY) === "1";
}

export function markPairingSessionActive(deviceId = "") {
  sessionStorage.setItem(PAIRING_SESSION_KEY, "1");
  if (deviceId) sessionStorage.setItem(ACTIVE_PAIRING_DEVICE_KEY, deviceId);
}

export function getActivePairingDeviceId() {
  return sessionStorage.getItem(ACTIVE_PAIRING_DEVICE_KEY) || "";
}

export function clearPairingSession() {
  sessionStorage.removeItem(PAIRING_SESSION_KEY);
  sessionStorage.removeItem(ACTIVE_PAIRING_DEVICE_KEY);
  localStorage.removeItem(APP_PAIRING_CODE_KEY);
}

export function getAppPairingCode() {
  return isPairingSessionActive() ? localStorage.getItem(APP_PAIRING_CODE_KEY) || "" : "";
}

export const PAIRING_SERVER_URL_KEY = "syncsphere.pairing.serverUrl";
export const PAIRING_SERVER_URL_SOURCE_KEY = "syncsphere.pairing.serverUrl.source";

export function getStoredPairingWebSocketUrl() {
  const savedUrl = localStorage.getItem(PAIRING_SERVER_URL_KEY);
  if (!savedUrl) return "";
  return savedUrl;
}

export function savePairingWebSocketUrl(url, source) {
  localStorage.setItem(PAIRING_SERVER_URL_KEY, url);
  localStorage.setItem(PAIRING_SERVER_URL_SOURCE_KEY, source);
}

export function getPairingWebSocketUrl() {
  const configuredUrl = getStoredPairingWebSocketUrl() || import.meta.env.VITE_WS_URL;
  const apiBaseUrl = window.electronAPI?.apiBaseUrl || import.meta.env.VITE_API_BASE_URL;
  const baseUrl = window.location.protocol === "file:" ? apiBaseUrl : window.location.origin;
  if (!configuredUrl && !baseUrl) {
    throw new Error("Configure the SyncSphere API URL before connecting to WebSocket features.");
  }
  const url = configuredUrl ? new URL(configuredUrl) : new URL("/ws", baseUrl);

  if (!configuredUrl && window.location.port === "5173") {
    url.port = "8080";
  }

  if (configuredUrl && ["localhost", "127.0.0.1", "::1"].includes(url.hostname)
    && !["localhost", "127.0.0.1", "::1"].includes(window.location.hostname)) {
    url.hostname = window.location.hostname;
  }

  if (url.protocol === "http:") url.protocol = "ws:";
  if (url.protocol === "https:") url.protocol = "wss:";
  if (url.protocol !== "ws:" && url.protocol !== "wss:") {
    throw new Error("VITE_WS_URL must use ws:// or wss://.");
  }
  if (!url.pathname.endsWith("/ws")) {
    url.pathname = `${url.pathname.replace(/\/$/, "")}/ws`;
  }
  return url.toString();
}

export function createPairingPayload(pairId, secret, serverUrl = getPairingWebSocketUrl()) {
  const normalizedServer = new URL(serverUrl);
  if (normalizedServer.protocol !== "ws:" && normalizedServer.protocol !== "wss:") {
    throw new Error("Pairing server address must use ws:// or wss://.");
  }
  const url = new URL("syncsphere://pair");
  url.searchParams.set("type", "app");
  url.searchParams.set("server", normalizedServer.toString());
  url.searchParams.set("pairId", pairId);
  url.searchParams.set("secret", secret);
  return url.toString();
}
