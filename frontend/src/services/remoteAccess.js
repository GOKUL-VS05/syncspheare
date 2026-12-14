import { getActivePairingDeviceId, getPairingWebSocketUrl } from "../utils/pairing.js";
import { getToken } from "../utils/auth.js";
import { reportDesktopSession } from "./desktopPresence.js";
import NativeWebSocketClient from "./nativeWebSocket.js";

let webSocket = null;
let pc = null;
let dataChannel = null;
let sessionId = null;
let clientId = null;
let remoteVideo = null;
let callbacks = {};
let videoSizeMonitor = null;
let pendingIceCandidates = [];
let localIceCandidateCount = 0;
let remoteIceCandidateCount = 0;
let iceFailureReported = false;
let activeAndroidDeviceId = "";
let reportedSessionConnected = false;

function updateReportedSession(connectionState) {
  if (!activeAndroidDeviceId) return;
  if (connectionState === "connected" && !reportedSessionConnected) {
    reportedSessionConnected = true;
    void reportDesktopSession(activeAndroidDeviceId, true).catch(error => {
      console.error("Could not report the active desktop session.", error);
    });
  } else if (["disconnected", "failed", "closed"].includes(connectionState)
      && reportedSessionConnected) {
    reportedSessionConnected = false;
  }
}

const NETWORK_CONNECTION_ERROR = new Error(
  "WebRTC could not reach the Android device. For different networks, use a public APP_PUBLIC_WS_URL and configure TURN on both desktop (VITE_TURN_*) and Android (SYNCSPHERE_TURN_*)."
);

const ICE_SERVERS = [
  { urls: import.meta.env.VITE_STUN_URL || "stun:stun.l.google.com:19302" },
  ...(import.meta.env.VITE_TURN_URL ? [{
    urls: import.meta.env.VITE_TURN_URL,
    username: import.meta.env.VITE_TURN_USERNAME || "",
    credential: import.meta.env.VITE_TURN_CREDENTIAL || ""
  }] : [])
];

function stopVideoSizeMonitor() {
  if (videoSizeMonitor !== null) {
    clearInterval(videoSizeMonitor);
    videoSizeMonitor = null;
  }
}

function startVideoSizeMonitor(video, onSize) {
  stopVideoSizeMonitor();
  if (!video || !onSize) return;
  let lastWidth = 0;
  let lastHeight = 0;
  const update = () => {
    const width = video.videoWidth;
    const height = video.videoHeight;
    if (width > 0 && height > 0 && (width !== lastWidth || height !== lastHeight)) {
      lastWidth = width;
      lastHeight = height;
      onSize({ width, height });
    }
  };
  update();
  videoSizeMonitor = setInterval(update, 250);
}

function sendSignal(type, payload) {
  if (!webSocket?.connected) return;
  webSocket.publish("/app/signal", {
    sessionId, senderId: clientId, type, payload: JSON.stringify(payload)
  });
}

export function createClientId() {
  return localStorage.getItem("syncsphere.remote.id") || (() => {
    const id = crypto.randomUUID();
    localStorage.setItem("syncsphere.remote.id", id);
    return id;
  })();
}

export async function startRemote({ session, serverUrl, video, onStatus, onVideo, onVideoSize, onClipboard, onAudio, onError }) {
  sessionId = session.trim().toUpperCase();
  clientId = createClientId();
  activeAndroidDeviceId = getActivePairingDeviceId();
  reportedSessionConnected = false;
  remoteVideo = video;
  pendingIceCandidates = [];
  localIceCandidateCount = 0;
  remoteIceCandidateCount = 0;
  iceFailureReported = false;
  callbacks = { onStatus, onVideo, onVideoSize, onClipboard, onAudio, onError };
  startVideoSizeMonitor(video, onVideoSize);
  console.info("[SyncSphere WebRTC] Starting session", sessionId);

  webSocket = new NativeWebSocketClient({
    url: serverUrl || getPairingWebSocketUrl(),
    token: getToken() || "",
    onError: error => {
      console.error("[SyncSphere WebRTC] WebSocket error", error);
      callbacks.onError?.(error);
    }
  });
  webSocket.subscribe(`/topic/signal/${sessionId}`, async message => {
    try {
      if (message.senderId === clientId) return;
      console.info("[SyncSphere WebRTC] Signal received", message.type);
      await handleSignal(message.type, JSON.parse(message.payload || "{}"));
    } catch (error) {
      console.error("[SyncSphere WebRTC] Signal handling failed", error);
      callbacks.onError?.(error);
      callbacks.onStatus?.("WebRTC signaling error");
    }
  });
  try {
    await webSocket.connect();
    callbacks.onStatus?.("signaling-connected");
    await createPeer();
  } catch (error) {
    callbacks.onError?.(error);
    throw error;
  }
}

async function createPeer() {
  pc = new RTCPeerConnection({ iceServers: ICE_SERVERS });
  pc.onicecandidate = e => {
    if (!e.candidate) {
      console.info("[SyncSphere WebRTC] Local ICE gathering complete", localIceCandidateCount);
      return;
    }
    localIceCandidateCount += 1;
    console.info("[SyncSphere WebRTC] Local ICE candidate", localIceCandidateCount, e.candidate.type || "unknown");
    sendSignal("ICE", e.candidate);
  };
  pc.onconnectionstatechange = () => {
    console.info("[SyncSphere WebRTC] Peer connection state", pc.connectionState);
    updateReportedSession(pc.connectionState);
    callbacks.onStatus?.(`WebRTC ${pc.connectionState}`);
  };
  pc.oniceconnectionstatechange = () => {
    console.info("[SyncSphere WebRTC] ICE connection state", pc.iceConnectionState);
    callbacks.onStatus?.(`ICE ${pc.iceConnectionState}`);
    if (pc.iceConnectionState === "failed" && !iceFailureReported) {
      iceFailureReported = true;
      callbacks.onError?.(NETWORK_CONNECTION_ERROR);
    }
  };
  pc.onicegatheringstatechange = () => console.info("[SyncSphere WebRTC] ICE gathering state", pc.iceGatheringState);
  pc.onsignalingstatechange = () => console.info("[SyncSphere WebRTC] Signaling state", pc.signalingState);
  pc.ontrack = e => {
    if (remoteVideo) {
      console.info("[SyncSphere WebRTC] Remote track received", e.track.kind, e.track.readyState);
      remoteVideo.srcObject = e.streams[0] || new MediaStream([e.track]);
      callbacks.onVideo?.(true);
      callbacks.onStream?.(remoteVideo.srcObject);
      remoteVideo.play().catch(error => callbacks.onError?.(error));
      callbacks.onStatus?.("Receiving Android screen");
      e.track.onended = () => {
        callbacks.onVideo?.(false);
        callbacks.onStream?.(null);
      };
    }
  };
  pc.ondatachannel = e => setupDataChannel(e.channel);
  dataChannel = pc.createDataChannel("syncsphere", { ordered: true });
  setupDataChannel(dataChannel);
}

function setupDataChannel(channel) {
  dataChannel = channel;
  channel.binaryType = "arraybuffer";
  channel.onopen = () => callbacks.onStatus?.("connected");
  channel.onclose = () => {
    updateReportedSession("closed");
    callbacks.onStatus?.("datachannel-closed");
  };
  channel.onmessage = e => {
    if (typeof e.data !== "string") {
      if (e.data instanceof ArrayBuffer) callbacks.onAudio?.(e.data);
      else if (e.data instanceof Blob) e.data.arrayBuffer().then(data => callbacks.onAudio?.(data)).catch(() => {});
      return;
    }
    try {
      const m = JSON.parse(e.data);
      if (m.type === "SESSION_END") {
        const statusCallback = callbacks.onStatus;
        stopRemote({ notifyPeer: false });
        statusCallback?.("stopped");
      } else if (m.type === "CLIPBOARD") {
        callbacks.onClipboard?.(m.text || "");
      }
    } catch {}
  };
}

async function handleSignal(type, payload) {
  if (type === "SESSION_END") {
    const statusCallback = callbacks.onStatus;
    stopRemote({ notifyPeer: false });
    statusCallback?.(payload.reason === "UNPAIRED" ? "unpaired" : "stopped");
    return;
  }
  if (!pc) await createPeer();
  if (type === "ANDROID_READY") {
    const offer = await pc.createOffer({ offerToReceiveVideo: true, offerToReceiveAudio: true });
    await pc.setLocalDescription(offer);
    console.info("[SyncSphere WebRTC] Local offer set; sending offer");
    sendSignal("OFFER", offer);
  } else if (type === "OFFER") {
    await pc.setRemoteDescription(payload);
    console.info("[SyncSphere WebRTC] Remote offer set");
    await applyPendingIceCandidates();
    const answer = await pc.createAnswer();
    await pc.setLocalDescription(answer);
    console.info("[SyncSphere WebRTC] Local answer set; sending answer");
    sendSignal("ANSWER", answer);
  } else if (type === "ANSWER") {
    await pc.setRemoteDescription(payload);
    console.info("[SyncSphere WebRTC] Remote answer set");
    await applyPendingIceCandidates();
  } else if (type === "ICE") {
    remoteIceCandidateCount += 1;
    console.info("[SyncSphere WebRTC] Remote ICE candidate", remoteIceCandidateCount, payload.type || "unknown");
    if (!pc.remoteDescription) {
      pendingIceCandidates.push(payload);
      return;
    }
    try {
      await pc.addIceCandidate(payload);
    } catch (error) {
      console.error("[SyncSphere WebRTC] Could not add remote ICE candidate", error);
      throw error;
    }
  }
}

async function applyPendingIceCandidates() {
  const candidates = pendingIceCandidates;
  pendingIceCandidates = [];
  console.info("[SyncSphere WebRTC] Applying queued ICE candidates", candidates.length);
  for (const candidate of candidates) {
    await pc.addIceCandidate(candidate);
  }
}

export function sendClipboard(text) {
  if (dataChannel?.readyState === "open") dataChannel.send(JSON.stringify({ type: "CLIPBOARD", text }));
}

export function requestClipboard() {
  if (dataChannel?.readyState === "open") dataChannel.send(JSON.stringify({ type: "CLIPBOARD_REQUEST" }));
}

export function sendInput(event) {
  if (dataChannel?.readyState !== "open") return false;
  dataChannel.send(JSON.stringify({ type: "INPUT", event }));
  return true;
}

export function stopRemote({ notifyPeer = true } = {}) {
  if (notifyPeer && dataChannel?.readyState === "open") {
    dataChannel.send(JSON.stringify({ type: "SESSION_END", reason: "DESKTOP_DISCONNECTED" }));
  }
  if (notifyPeer && webSocket?.connected && sessionId && clientId) {
    webSocket.publish("/app/signal", {
      sessionId, senderId: clientId, type: "SESSION_END",
      payload: JSON.stringify({ reason: "DESKTOP_DISCONNECTED" })
    });
  }
  dataChannel?.close(); pc?.close(); webSocket?.close();
  stopVideoSizeMonitor();
  if (remoteVideo) remoteVideo.srcObject = null;
  callbacks.onVideo?.(false);
  callbacks.onStream?.(null);
  dataChannel = null; pc = null; webSocket = null;
  remoteVideo = null;
  sessionId = null;
  activeAndroidDeviceId = "";
  reportedSessionConnected = false;
  pendingIceCandidates = [];
  callbacks.onStatus?.("waiting");
  callbacks = {};
}
