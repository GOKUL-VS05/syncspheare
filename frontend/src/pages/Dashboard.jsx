import { useCallback, useState } from "react";
import { useEffect } from "react";
import { useLocation, useNavigate } from "react-router-dom";
import AppLayout from "../components/AppLayout.jsx";
import UploadForm from "../components/UploadForm.jsx";
import Pairing from "./Pairing.jsx";
import { getPairedDevices } from "../services/pairingService.js";

export default function Dashboard() {
  const navigate = useNavigate();
  const location = useLocation();
  const onPairedChange = useCallback(value => {
    if (!value) navigate("/pairing", { replace: true });
  }, [navigate]);

  useEffect(() => {
    if (!location.hash) return undefined;
    const frame = window.requestAnimationFrame(() => {
      document.getElementById(location.hash.slice(1))?.scrollIntoView({
        behavior: "smooth",
        block: "start"
      });
    });
    return () => window.cancelAnimationFrame(frame);
  }, [location.hash]);

  return <PairedDashboard onPairedChange={onPairedChange} />;
}

function PairedDashboard({ onPairedChange }) {
  const location = useLocation();
  const [pairedDevices, setPairedDevices] = useState([]);
  const activeView = !location.hash || location.hash === "#connected-devices"
    ? "home"
    : "files";

  useEffect(() => {
    let active = true;
    const loadDevices = async () => {
      try {
        const devices = await getPairedDevices();
        if (active) setPairedDevices(devices);
      } catch {
        // The pairing page owns the connection error; keep the file page usable.
      }
    };
    void loadDevices();
    const timer = window.setInterval(loadDevices, 10000);
    return () => {
      active = false;
      window.clearInterval(timer);
    };
  }, []);

  return (
    <AppLayout>
      <main className="content">
        {activeView === "home" && <>
          <div className="page-head">
            <h1>Connected devices</h1>
            <p className="muted">Pair and manage the Android phones connected to this desktop.</p>
          </div>
          <Pairing home onPairedChange={onPairedChange} />
        </>}

        {activeView === "files" && <>
          <div className="page-head">
            <h1>Direct file transfer</h1>
            <p className="muted">Transfer files between paired devices without uploading them to SyncSphere.</p>
          </div>
          <div className="top-grid" id="upload">
            <UploadForm devices={pairedDevices} />
            <section className="card summary-card">
              <h2>AirDrop-style automatic receiving</h2>
              <p className="muted">Send in either direction after pairing. The receiving device automatically accepts the transfer and saves the completed file—there is no Accept/Reject step. Files are saved to Downloads/SyncSphere on Windows (Electron) and Android. Both devices must be online, and SyncSphere must be running on the desktop.</p>
              <p className="muted">WebRTC encrypts the direct connection. The backend only exchanges connection details; file contents are not uploaded to SyncSphere.</p>
            </section>
          </div>
        </>}
      </main>
    </AppLayout>
  );
}
