import { useEffect, useRef, useState } from "react";
import { sendFileToDevice } from "../services/p2pFileTransfer.js";
import { errorMessage, formatSize } from "../utils/format.js";

const MAX_FILE_SIZE = 5_000_000_000;
const HISTORY_KEY = "syncsphere.file.history";

export default function UploadForm({ onUploaded, devices = [] }) {
  const inputRef = useRef(null);
  const transferController = useRef(null);
  const [files, setFiles] = useState([]);
  const [progress, setProgress] = useState(0);
  const [transferInfo, setTransferInfo] = useState("");
  const [busy, setBusy] = useState(false);
  const [message, setMessage] = useState(null);
  const [dragging, setDragging] = useState(false);
  const [targetDeviceId, setTargetDeviceId] = useState("");
  const [history, setHistory] = useState(() => { try { return JSON.parse(localStorage.getItem(HISTORY_KEY) || "[]"); } catch { return []; } });
  const [lastFailedFile, setLastFailedFile] = useState(null);

  useEffect(() => { if (!devices.some(device => device.deviceId === targetDeviceId)) setTargetDeviceId(devices[0]?.deviceId || ""); }, [devices, targetDeviceId]);
  const pick = selected => { const next = Array.from(selected || []).filter(file => file.size <= MAX_FILE_SIZE); setFiles(next); setMessage(next.length ? null : { type: "error", text: "Choose files that are 5 GB or smaller." }); setProgress(0); setTransferInfo(next.length ? `${next.length} file${next.length === 1 ? "" : "s"} selected.` : ""); };
  const addHistory = (name, direction) => { const next = [{ name, direction, at: Date.now() }, ...history].slice(0, 10); setHistory(next); localStorage.setItem(HISTORY_KEY, JSON.stringify(next)); };

  const submit = async event => {
    event.preventDefault();
    if (!files.length) return setMessage({ type: "error", text: "Choose at least one file first." });
    const target = devices.find(device => device.deviceId === targetDeviceId);
    if (!target) return setMessage({ type: "error", text: "Choose a paired Android device for direct transfer." });
    setBusy(true); setMessage(null); setProgress(0);
    const controller = new AbortController(); transferController.current = controller;
    try {
      for (let index = 0; index < files.length; index += 1) {
        const file = files[index];
        setTransferInfo(`Sending ${index + 1} of ${files.length}: ${file.name}`);
        await sendFileToDevice(file, target, info => { setProgress(info.percent); setTransferInfo(`Sending ${index + 1} of ${files.length}: ${info.percent}% · ${formatRate(info.bytesPerSecond)} · ${info.remainingSeconds}s left`); }, controller.signal);
        addHistory(file.name, "Sent");
      }
      setMessage({ type: "success", text: `${files.length} file${files.length === 1 ? "" : "s"} sent directly.` }); setFiles([]); setTransferInfo(""); if (inputRef.current) inputRef.current.value = ""; onUploaded?.();
    } catch (err) {
      setMessage({ type: "error", text: err.name === "AbortError" ? "Transfer cancelled." : err.message || errorMessage(err, "Direct file transfer failed.") });
      if (err.name !== "AbortError") setLastFailedFile(files[0] || null);
    } finally { if (transferController.current === controller) transferController.current = null; setBusy(false); }
  };

  return <form className="card upload-card" onSubmit={submit} id="upload">
    <h2>Send files directly</h2>
    <p className="muted" role="note">Automatic receiving is enabled for paired devices. Incoming files are saved without an Accept/Reject prompt.</p>
    <label className={`dropzone ${dragging ? "drag" : ""}`} onDragOver={event => { event.preventDefault(); setDragging(true); }} onDragLeave={() => setDragging(false)} onDrop={event => { event.preventDefault(); setDragging(false); pick(event.dataTransfer.files); }}>
      <input ref={inputRef} type="file" multiple onChange={event => pick(event.target.files)} disabled={busy} />
      <svg width="28" height="28" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="1.8" strokeLinecap="round" strokeLinejoin="round"><path d="M12 16V4M6 10l6-6 6 6M4 20h16" /></svg>
      {files.length ? <span><strong>{files.length} file{files.length === 1 ? "" : "s"}</strong> · {formatSize(files.reduce((sum, file) => sum + file.size, 0))}</span> : <span>Drop files here or <u>choose files</u></span>}
    </label>
    {busy && <div className="progress" aria-label="Upload progress"><div className="progress-bar" style={{ width: `${progress}%` }} /><span>{progress}%</span></div>}
    {transferInfo && <p className="muted" role="status">{transferInfo}</p>}
    {devices.length > 0 && <label className="quick-share-target"><span>Paired Android device</span><select value={targetDeviceId} onChange={event => setTargetDeviceId(event.target.value)} disabled={busy}><option value="">Choose a device</option>{devices.map(device => <option key={device.deviceId} value={device.deviceId}>{device.deviceName || "Android phone"}</option>)}</select></label>}
    {devices.length === 0 && <p className="muted">Pair an Android phone before sending files.</p>}
    {message && <p className={`msg ${message.type}`} role="status">{message.text}</p>}
    {lastFailedFile && !busy && <button className="btn" type="button" onClick={() => { const retry = lastFailedFile; setLastFailedFile(null); setFiles([retry]); setTimeout(() => inputRef.current?.form?.requestSubmit(), 0); }}>Retry {lastFailedFile.name}</button>}
    {history.length > 0 && <div className="muted" aria-label="Recent transfers"><strong>Recent transfers</strong>{history.slice(0, 5).map((item, index) => <div key={`${item.name}-${index}`}>{item.direction} · {item.name}</div>)}</div>}
    {busy ? <button className="btn btn-danger" type="button" onClick={() => transferController.current?.abort()}>Cancel transfer</button> : <button className="btn btn-primary" type="submit" disabled={!files.length || !targetDeviceId}>Send {files.length > 1 ? `${files.length} files` : "directly"}</button>}
  </form>;
}

function formatRate(bytesPerSecond = 0) { if (bytesPerSecond < 1024) return `${Math.round(bytesPerSecond)} B/s`; if (bytesPerSecond < 1024 * 1024) return `${Math.round(bytesPerSecond / 1024)} KB/s`; return `${(bytesPerSecond / (1024 * 1024)).toFixed(1)} MB/s`; }
