import { useEffect } from "react";
import { receiveFilesFromDevice } from "../services/p2pFileTransfer.js";
import { getActivePairingWebSocketUrl, getPairedDevices } from "../services/pairingService.js";
import { isTokenValid } from "../utils/auth.js";

function showBrowserNotification(title, body) {
  if (!("Notification" in window)) return;
  if (Notification.permission === "granted") {
    new Notification(title, { body });
  } else if (Notification.permission === "default") {
    void Notification.requestPermission().then(permission => {
      if (permission === "granted") new Notification(title, { body });
    });
  }
}

export default function DesktopFileReceiver() {
  const hasToken = isTokenValid();

  useEffect(() => {
    if (!hasToken) return undefined;

    let active = true;
    let syncing = false;
    let pollId;
    const listeners = new Map();

    const syncDevices = async () => {
      if (syncing) return;
      syncing = true;
      try {
        const [devices, serverUrl] = await Promise.all([
          getPairedDevices(),
          getActivePairingWebSocketUrl()
        ]);
        if (!active) return;

        const desired = new Map(devices
          .filter(device => device.pairingCode)
          .map(device => [device.pairingCode, device]));
        for (const [roomCode, close] of listeners) {
          if (!desired.has(roomCode)) {
            close();
            listeners.delete(roomCode);
          }
        }
        for (const device of desired.values()) {
          if (!listeners.has(device.pairingCode)) {
            const close = receiveFilesFromDevice(
              device,
              serverUrl,
              fileName => {
                if (!window.electronAPI?.showNotification) {
                  showBrowserNotification("File received", `${fileName} was downloaded.`);
                }
              },
              error => {
                console.error("Could not receive a direct file transfer:", error);
                window.electronAPI?.showNotification?.("File transfer failed", error.message);
              }
            );
            listeners.set(device.pairingCode, close);
          }
        }
      } catch (error) {
        if (active) console.error("Could not sync paired devices for direct file reception:", error);
      } finally {
        syncing = false;
      }
    };

    void syncDevices();
    pollId = window.setInterval(() => void syncDevices(), 10000);
    return () => {
      active = false;
      window.clearInterval(pollId);
      for (const close of listeners.values()) close();
      listeners.clear();
    };
  }, [hasToken]);

  return null;
}
