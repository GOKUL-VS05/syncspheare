import api from "./api.js";
import { getEmailFromToken, isTokenValid } from "../utils/auth.js";

let activeDeviceId = "";

export function getDesktopInstallationId() {
  const account = getEmailFromToken() || "unknown-account";
  const storageKey = `syncsphere.desktop.installation.${encodeURIComponent(account)}`;
  let desktopId = localStorage.getItem(storageKey);
  if (!desktopId) {
    desktopId = crypto.randomUUID();
    localStorage.setItem(storageKey, desktopId);
  }
  return desktopId;
}

function getDesktopName() {
  const platform = navigator.userAgentData?.platform || navigator.platform || "Desktop";
  return `${platform} desktop (${getDesktopInstallationId().slice(0, 4).toUpperCase()})`;
}

export async function sendDesktopHeartbeat() {
  if (!isTokenValid()) return;
  const desktopId = getDesktopInstallationId();
  await api.post("/pairings/desktops/heartbeat", {
    desktopId,
    deviceName: getDesktopName()
  });
  if (activeDeviceId) {
    await api.post(`/pairings/desktops/${encodeURIComponent(desktopId)}/session`, {
      deviceId: activeDeviceId,
      connected: true
    });
  }
}

export function reportDesktopSession(deviceId, connected) {
  if (!deviceId || !isTokenValid()) return Promise.resolve();
  const desktopId = getDesktopInstallationId();
  if (connected) {
    activeDeviceId = deviceId;
  } else if (activeDeviceId === deviceId) {
    activeDeviceId = "";
  }
  return api.post(`/pairings/desktops/${encodeURIComponent(desktopId)}/session`, {
    deviceId,
    connected
  });
}

export async function getDesktopInstallations() {
  const { data } = await api.get("/pairings/desktops");
  return data;
}
