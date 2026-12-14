import api from "./api.js";
import { isTokenValid } from "../utils/auth.js";
import {
  APP_PAIRING_CODE_KEY,
  clearPairingSession,
  getActivePairingDeviceId,
  getPairingWebSocketUrl,
  markPairingSessionActive,
  savePairingWebSocketUrl
} from "../utils/pairing.js";
import { getDesktopInstallationId, sendDesktopHeartbeat } from "./desktopPresence.js";

export async function createPairingChallenge() {
  await sendDesktopHeartbeat();
  const { data } = await api.post("/pairings/challenges", null, {
    params: { desktopId: getDesktopInstallationId() }
  });
  return data;
}

export async function getPairingChallenge(pairId) {
  const { data } = await api.get(`/pairings/challenges/${encodeURIComponent(pairId)}`);
  return data;
}

export async function getPairedDevices() {
  const { data } = await api.get("/pairings/devices");
  return data;
}

export async function getActivePairedDevice() {
  const devices = await getPairedDevices();
  const activeDeviceId = getActivePairingDeviceId();
  const device = devices.find(item => item.deviceId === activeDeviceId) || devices[0];
  if (!device?.pairingCode) {
    clearPairingSession();
    throw new Error("Pair an Android device to this desktop account before starting a session.");
  }
  localStorage.setItem(APP_PAIRING_CODE_KEY, device.pairingCode);
  markPairingSessionActive(device.deviceId);
  return device;
}

export async function getPairingServerUrl() {
  const { data } = await api.get("/pairings/server");
  return data;
}

function getDevelopmentWebSocketUrl() {
  const isLocalHost = ["localhost", "127.0.0.1", "::1"].includes(window.location.hostname);
  if (import.meta.env.DEV && api.defaults.baseURL === "/api" && isLocalHost) {
    const protocol = window.location.protocol === "https:" ? "wss:" : "ws:";
    const hostname = window.location.hostname.includes(":")
      ? `[${window.location.hostname}]`
      : window.location.hostname;
    return `${protocol}//${hostname}:8080/ws`;
  }
  return "";
}

export async function getActivePairingWebSocketUrl() {
  const developmentUrl = getDevelopmentWebSocketUrl();
  if (developmentUrl) return developmentUrl;

  if (isTokenValid()) {
    try {
      const { wsUrl } = await getPairingServerUrl();
      if (wsUrl) {
        savePairingWebSocketUrl(wsUrl, "auto");
        return wsUrl;
      }
    } catch {
      // Fall back to the last known or configured address if the API lookup fails.
    }
  }
  return getPairingWebSocketUrl();
}

export async function getDesktopRemoteWebSocketUrl() {
  return getDevelopmentWebSocketUrl() || getActivePairingWebSocketUrl();
}

export async function unpairDevice(deviceId) {
  await api.delete(`/pairings/devices/${encodeURIComponent(deviceId)}`);
}

export async function requestDeviceConnection(deviceId, desktopId) {
  const { data } = await api.post(
    `/pairings/devices/${encodeURIComponent(deviceId)}/connect`,
    null,
    { params: { desktopId } }
  );
  return data;
}

export async function getPendingConnectionRequests(desktopId) {
  const { data } = await api.get("/pairings/connect/pending", { params: { desktopId } });
  return data;
}

export async function approveConnectionRequest(requestId, desktopId, approved = true) {
  const { data } = await api.post(
    `/pairings/connect/${encodeURIComponent(requestId)}/desktop-approve`,
    null,
    { params: { approved, desktopId } }
  );
  return data;
}

export async function cancelConnectionRequest(requestId, desktopId) {
  await api.post(`/pairings/connect/${encodeURIComponent(requestId)}/cancel`, null, {
    params: { desktopId }
  });
}

export async function getConnectionRequestStatus(requestId) {
  const { data } = await api.get(`/pairings/connect/${encodeURIComponent(requestId)}`);
  return data;
}
