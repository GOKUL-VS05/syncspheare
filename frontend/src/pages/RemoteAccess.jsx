import { useState } from "react";
import AppLayout from "../components/AppLayout.jsx";

export default function RemoteAccess() {
  const [error, setError] = useState("");

  const openRemoteControl = () => {
    const remoteUrl = new URL(window.location.href);
    if (window.electronAPI) {
      remoteUrl.hash = "/remote/control";
    } else {
      remoteUrl.pathname = "/remote/control";
      remoteUrl.search = "";
      remoteUrl.hash = "";
    }
    const remoteWindow = window.open(
      remoteUrl.toString(),
      "syncsphere-remote-control",
      "width=820,height=960,resizable=yes"
    );
    if (!remoteWindow) {
      setError("Your browser blocked the remote-control window. Allow pop-ups for SyncSphere and try again.");
      return;
    }
    remoteWindow.focus();
    setError("");
  };

  return <AppLayout><main className="content remote-page">
    <section className="card remote-card">
      <h1>Android Remote Access</h1>
      <p className="muted">Open a separate window with remote controls and the live screen of your paired Android phone.</p>
      <button className="btn btn-primary" type="button" onClick={openRemoteControl}>
        Connect Android
      </button>
      {error && <p className="msg error">{error}</p>}
      <p className="muted">You can also open <b>Screen mirroring</b> from the dashboard as a dedicated full-screen viewer.</p>
    </section>
  </main></AppLayout>;
}
