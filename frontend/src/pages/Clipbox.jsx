import { useEffect, useRef, useState } from "react";
import { useNavigate } from "react-router-dom";
import AppLayout from "../components/AppLayout.jsx";
import { connectClipbox } from "../services/clipboxService.js";
import { getAppPairingCode } from "../utils/pairing.js";

const MAX_CLIP_LENGTH = 20000;

function getDeviceId() {
  let deviceId = localStorage.getItem("syncsphere.clipbox.device");
  if (!deviceId) {
    deviceId = crypto.randomUUID();
    localStorage.setItem("syncsphere.clipbox.device", deviceId);
  }
  return deviceId;
}

export default function Clipbox() {
  const navigate = useNavigate();
  const clientRef = useRef(null);
  const seenItemsRef = useRef(new Set());
  const initializedRoomRef = useRef(false);
  const connectAttemptRef = useRef(0);
  const [room, setRoom] = useState(() => getAppPairingCode().toUpperCase());
  const roomRef = useRef(room);
  const [connected, setConnected] = useState(false);
  const [connecting, setConnecting] = useState(false);
  const [status, setStatus] = useState("Connecting to your paired devices…");
  const [statusType, setStatusType] = useState("");
  const [items, setItems] = useState([]);
  const [deviceCount, setDeviceCount] = useState(0);
  const [text, setText] = useState("");
  const [autoCopy, setAutoCopy] = useState(() => localStorage.getItem("syncsphere.clipbox.autoCopy") === "1");
  const autoCopyRef = useRef(autoCopy);

  const setMessage = (message, type = "") => {
    setStatus(message);
    setStatusType(type);
  };

  const receiveMessage = message => {
    if (message.type === "unpaired") {
      clientRef.current?.close();
      clientRef.current = null;
      navigate("/dashboard", { replace: true });
      return;
    }
    if (message.room && message.room !== roomRef.current) return;
    if (message.type === "state") {
      setItems(message.items || []);
      setDeviceCount(message.devices || 0);
      setConnected(true);
      setConnecting(false);
      setMessage(`${message.devices} ${message.devices === 1 ? "device" : "devices"} connected`, "success");
      const latest = message.items?.[0];
      if (!initializedRoomRef.current) {
        (message.items || []).forEach(item => seenItemsRef.current.add(item.id));
        initializedRoomRef.current = true;
      } else if (autoCopyRef.current && latest && latest.deviceId !== getDeviceId() && !seenItemsRef.current.has(latest.id)) {
        seenItemsRef.current.add(latest.id);
        navigator.clipboard?.writeText(latest.text).catch(() => {
          setMessage("A new clip arrived, but browser permissions blocked automatic clipboard access.", "error");
        });
      }
    } else if (message.type === "devices") {
      setDeviceCount(message.devices || 0);
      setMessage(`${message.devices} ${message.devices === 1 ? "device" : "devices"} connected`, "success");
    }
  };

  const connect = async nextRoom => {
    const attempt = ++connectAttemptRef.current;
    const normalizedRoom = nextRoom.trim().toUpperCase();
    if (!/^[A-Z0-9]{4,12}$/.test(normalizedRoom)) {
      setMessage("Your paired room is unavailable. Reopen SyncSphere and verify device pairing.", "error");
      return;
    }

    clientRef.current?.close();
    setRoom(normalizedRoom);
    roomRef.current = normalizedRoom;
    localStorage.setItem("syncsphere.clipbox.room", normalizedRoom);
    setItems([]);
    setDeviceCount(0);
    setConnected(false);
    setConnecting(true);
    setMessage("Connecting to your paired devices…");
    seenItemsRef.current.clear();
    initializedRoomRef.current = false;

    try {
      const client = await connectClipbox({
        room: normalizedRoom,
        deviceId: getDeviceId(),
        onMessage: receiveMessage,
        onConnect: () => setMessage("Connected. Joining room…"),
        onError: error => {
          setConnecting(false);
          setMessage(error.message, "error");
        }
      });
      if (attempt !== connectAttemptRef.current) {
        client?.close();
        return;
      }
      clientRef.current = client;
    } catch (error) {
      if (attempt === connectAttemptRef.current) {
        setConnecting(false);
        setMessage(error.message, "error");
      }
    }
  };

  const disconnect = () => {
    connectAttemptRef.current += 1;
    clientRef.current?.close();
    clientRef.current = null;
    setConnected(false);
    setConnecting(false);
    setItems([]);
    setDeviceCount(0);
    setMessage("Disconnected. Rejoin your paired room when ready.");
  };

  useEffect(() => {
    if (room) void connect(room);
    else setMessage("Pair an Android device to connect Clipbox.");
    return () => {
      connectAttemptRef.current += 1;
      clientRef.current?.close();
    };
  }, []);

  const send = (type, payload = {}) => {
    const client = clientRef.current;
    if (!connected || !client?.connected) {
      setMessage("Connect to a room before sending clips.", "error");
      return;
    }
    client.publish("/app/clipbox", { type, room, deviceId: getDeviceId(), ...payload });
  };

  const copyText = async (value, label = "Clip") => {
    try {
      await navigator.clipboard.writeText(value);
      setMessage(`${label} copied to clipboard.`, "success");
    } catch (error) {
      setMessage(`Could not copy to clipboard: ${error.message}`, "error");
    }
  };

  const copyRoomLink = async () => {
    const link = `${window.location.origin}/clipbox`;
    await copyText(link, "Room link");
  };

  const pasteAndSend = async () => {
    try {
      const clipboardText = await navigator.clipboard.readText();
      setText(clipboardText);
      if (clipboardText.trim()) send("add", { text: clipboardText });
    } catch (error) {
      setMessage(`Clipboard access was blocked: ${error.message}. Paste into the text box instead.`, "error");
    }
  };

  const submitClip = () => {
    if (!text.trim()) {
      setMessage("Enter some text before sending.", "error");
      return;
    }
    if (text.length > MAX_CLIP_LENGTH) {
      setMessage(`Clips are limited to ${MAX_CLIP_LENGTH.toLocaleString()} characters.`, "error");
      return;
    }
    send("add", { text });
    setText("");
  };

  return (
    <AppLayout>
      <main className="content clipbox-page">
        <div className="page-head">
          <h1>Clipbox</h1>
          <p className="muted">Share text and clipboard snippets across your paired devices.</p>
        </div>

        <section className="card clipbox-card">
          <div className="clipbox-room-bar">
            <span className="muted">{connected ? "Connected to your paired devices" : "Your paired-device room"}</span>
            <button className="btn" onClick={copyRoomLink}>Copy Clipbox link</button>
            {!connected && !connecting && <button className="btn btn-primary" onClick={() => connect(room)}>Reconnect</button>}
            {(connected || connecting) && <button className="btn btn-danger" onClick={disconnect}>Leave room</button>}
          </div>
          <p className="muted">Clipbox uses your existing app pairing automatically. No room code or extra scan is needed.</p>
          <p className={`clipbox-status ${statusType}`} role="status">{status}</p>

          <label className="clipbox-compose-label" htmlFor="clipbox-text">Text to share</label>
          <textarea
            id="clipbox-text"
            className="clipbox-textarea"
            value={text}
            maxLength={MAX_CLIP_LENGTH}
            placeholder="Paste or type text to share with every device in this room…"
            onChange={event => setText(event.target.value)}
            onKeyDown={event => {
              if (event.key === "Enter" && (event.ctrlKey || event.metaKey)) submitClip();
            }}
            disabled={!connected}
          />
          <div className="clipbox-actions">
            <button className="btn btn-primary" onClick={submitClip} disabled={!connected}>Send clip</button>
            <button className="btn" onClick={pasteAndSend} disabled={!connected}>Paste from clipboard &amp; send</button>
            <button className="btn btn-danger" onClick={() => window.confirm("Delete every clip in this room?") && send("clear")} disabled={!connected || items.length === 0}>Clear room</button>
            <span className="clipbox-count">{text.length.toLocaleString()} / {MAX_CLIP_LENGTH.toLocaleString()}</span>
          </div>
          <label className="clipbox-auto-copy">
            <input
              type="checkbox"
              checked={autoCopy}
              onChange={event => {
                setAutoCopy(event.target.checked);
                autoCopyRef.current = event.target.checked;
                localStorage.setItem("syncsphere.clipbox.autoCopy", event.target.checked ? "1" : "0");
              }}
            />
            Automatically copy clips received from other devices
          </label>
          <p className="clipbox-security-note">Clip contents stay in server memory and expire 30 minutes after the last device leaves. Do not share passwords or other secrets in clips.</p>
        </section>

        <section className="card">
          <div className="table-head">
            <h2>Shared clips</h2>
            <span className="muted">{connected ? `${deviceCount} connected ${deviceCount === 1 ? "device" : "devices"}` : "Join a room to see its clips"}</span>
          </div>
          {!items.length ? (
            <p className="empty">{connected ? "Nothing in this room yet. Send your first clip." : "No room joined."}</p>
          ) : (
            <div className="clipbox-list">
              {items.map(item => (
                <article className="clipbox-item" key={item.id}>
                  <div className="clipbox-item-content">
                    <pre>{item.text}</pre>
                    <small>{new Date(item.ts).toLocaleString()}</small>
                  </div>
                  <div className="clipbox-item-actions">
                    <button className="btn btn-small" onClick={() => copyText(item.text)}>Copy</button>
                    <button className="btn btn-small btn-danger" onClick={() => send("delete", { id: item.id })}>Delete</button>
                  </div>
                </article>
              ))}
            </div>
          )}
        </section>
      </main>
    </AppLayout>
  );
}
