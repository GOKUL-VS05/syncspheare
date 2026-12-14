import { useEffect, useState } from "react";
import { Navigate } from "react-router-dom";
import { getPairedDevices } from "../services/pairingService.js";
import {
  APP_PAIRING_CODE_KEY,
  getActivePairingDeviceId,
  isPairingSessionActive
} from "../utils/pairing.js";
import LoadingSpinner from "./LoadingSpinner.jsx";

export default function PairedRoute({ children }) {
  const [state, setState] = useState({ loading: true, paired: false, error: "" });

  useEffect(() => {
    let active = true;
    const refresh = async initialLoad => {
      try {
        const devices = await getPairedDevices();
        if (!active) return;
        const sessionPaired = isPairingSessionActive();
        const activeDeviceId = getActivePairingDeviceId();
        const activeDevice = devices.find(device => device.deviceId === activeDeviceId) || devices[0];
        const code = activeDevice?.pairingCode;
        if (code && sessionPaired) {
          localStorage.setItem(APP_PAIRING_CODE_KEY, code);
        } else {
          localStorage.removeItem(APP_PAIRING_CODE_KEY);
        }
        setState({ loading: false, paired: devices.length > 0 && sessionPaired, error: "" });
      } catch (error) {
        if (!active || !initialLoad) return;
        setState({ loading: false, paired: false, error: error.message || "Could not verify paired devices." });
      }
    };

    void refresh(true);
    const timer = window.setInterval(() => {
      void refresh(false);
    }, 2000);

    return () => {
      active = false;
      window.clearInterval(timer);
    };
  }, []);

  if (state.loading) return <LoadingSpinner label="Checking paired devices" />;
  if (state.error) return <main className="content"><p className="msg error" role="alert">{state.error}</p></main>;
  if (!state.paired) return <Navigate to="/pairing" replace />;
  return children;
}
