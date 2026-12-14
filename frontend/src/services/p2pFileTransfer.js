import { getActivePairingWebSocketUrl } from "./pairingService.js";
import { createClientId } from "./remoteAccess.js";
import { getToken } from "../utils/auth.js";
import NativeWebSocketClient from "./nativeWebSocket.js";

// 32 KB stays below common Android/browser SCTP message limits while reducing
// the overhead of the old 16 KB chunks.
const CHUNK_SIZE = 32 * 1024;
const MAX_FILE_SIZE = 5_000_000_000;
const ICE_SERVERS = [
  { urls: import.meta.env.VITE_STUN_URL || "stun:stun.l.google.com:19302" },
  ...(import.meta.env.VITE_TURN_URL ? [{
    urls: import.meta.env.VITE_TURN_URL,
    username: import.meta.env.VITE_TURN_USERNAME || "",
    credential: import.meta.env.VITE_TURN_CREDENTIAL || ""
  }] : [])
];

function createSignalClient(serverUrl, roomCode, onMessage, onError = console.error) {
  let resolveConnected;
  let rejectConnected;
  let connectionEstablished = false;
  const connected = new Promise((resolve, reject) => {
    resolveConnected = resolve;
    rejectConnected = reject;
  });
  const reportError = error => {
    if (connectionEstablished) onError(error);
    else rejectConnected(error);
  };
  const connectionTimeout = window.setTimeout(
    () => rejectConnected(new Error("Could not connect to the signaling server.")),
    15000
  );
  const client = new NativeWebSocketClient({
    url: serverUrl,
    token: getToken() || "",
    onError: reportError
  });
  client.subscribe(`/topic/signal/${roomCode}`, message => onMessage(message));
  void client.connect().then(() => {
    window.clearTimeout(connectionTimeout);
    connectionEstablished = true;
    resolveConnected();
  }, reportError);
  return { client, connected };
}

function publish(client, roomCode, peerId, type, payload) {
  if (!client.connected) throw new Error("The signaling connection is not ready.");
  client.publish("/app/signal", {
    sessionId: roomCode,
    senderId: peerId,
    type,
    payload: JSON.stringify(payload)
  });
}

function waitForClientReady(client, timeoutMs = 5000) {
  if (client.connected) return Promise.resolve();
  return new Promise((resolve, reject) => {
    const started = Date.now();
    const check = () => {
      if (client.connected) return resolve();
      if (Date.now() - started >= timeoutMs) {
        return reject(new Error("The signaling connection is not ready. Reopen Files and try again."));
      }
      window.setTimeout(check, 100);
    };
    check();
  });
}

function waitForIceGathering(peer) {
  if (peer.iceGatheringState === "complete") return Promise.resolve();
  return new Promise((resolve, reject) => {
    const timeout = window.setTimeout(() => {
      peer.removeEventListener("icegatheringstatechange", check);
      reject(new Error("Could not gather network candidates for the direct connection."));
    }, 20000);
    const check = () => {
      if (peer.iceGatheringState !== "complete") return;
      window.clearTimeout(timeout);
      peer.removeEventListener("icegatheringstatechange", check);
      resolve();
    };
    peer.addEventListener("icegatheringstatechange", check);
    check();
  });
}

function waitForDataChannelDrain(channel) {
  if (channel.bufferedAmount === 0) return Promise.resolve();
  return new Promise((resolve, reject) => {
    channel.bufferedAmountLowThreshold = 0;
    const timeout = window.setTimeout(() => {
      channel.removeEventListener("bufferedamountlow", check);
      reject(new Error("Timed out while sending the file."));
    }, 15000);
    const check = () => {
      if (channel.bufferedAmount !== 0) return;
      window.clearTimeout(timeout);
      channel.removeEventListener("bufferedamountlow", check);
      resolve();
    };
    channel.addEventListener("bufferedamountlow", check);
    check();
  });
}

function sendFileOnChannel(channel, file, onProgress, signal) {
  return new Promise((resolve, reject) => {
    channel.bufferedAmountLowThreshold = 256 * 1024;
    let offset = 0;
    let started = false;
    let finished = false;
    let ending = false;
    const startedAt = Date.now();
    const reader = new FileReader();
    const abortError = () => {
      const error = new Error("File transfer cancelled.");
      error.name = "AbortError";
      return error;
    };

    const fail = error => {
      if (finished) return;
      finished = true;
      if (channel.onbufferedamountlow === pump) channel.onbufferedamountlow = null;
      reader.onload = null;
      reader.onerror = null;
      reject(error);
    };

    const abort = () => {
      if (finished) return;
      try { reader.abort(); } catch { /* no read is active */ }
      fail(abortError());
    };

    const pump = () => {
      if (finished || ending || channel.readyState !== "open") return;
      if (!started) {
        channel.send(JSON.stringify({
          type: "FILE_START",
          name: file.name,
          size: file.size,
          mimeType: file.type || "application/octet-stream"
        }));
        started = true;
      }
      if (offset >= file.size) {
        ending = true;
        channel.send(JSON.stringify({ type: "FILE_END" }));
        void waitForDataChannelDrain(channel).then(() => {
          finished = true;
          resolve();
        }, fail);
        return;
      }
      if (channel.bufferedAmount > 1024 * 1024) return;
      reader.onload = () => {
        try {
          channel.send(reader.result);
          offset += reader.result.byteLength;
          const elapsed = Math.max(1, Date.now() - startedAt);
          const bytesPerSecond = offset * 1000 / elapsed;
          onProgress?.({
            percent: Math.round((offset / Math.max(1, file.size)) * 100),
            bytesPerSecond,
            remainingSeconds: bytesPerSecond > 0
              ? Math.ceil((file.size - offset) / bytesPerSecond)
              : 0
          });
          pump();
        } catch (error) {
          fail(error);
        }
      };
      reader.onerror = () => fail(reader.error || new Error("Could not read the selected file."));
      reader.readAsArrayBuffer(file.slice(offset, Math.min(offset + CHUNK_SIZE, file.size)));
    };

    channel.onbufferedamountlow = pump;
    channel.addEventListener("close", () => fail(new Error("The peer-to-peer connection closed.")), { once: true });
    signal?.addEventListener("abort", abort, { once: true });
    if (signal?.aborted) {
      abort();
      return;
    }
    pump();
  });
}

export async function sendFileToDevice(file, device, onProgress, signal) {
  if (!file || file.size > MAX_FILE_SIZE) {
    throw new Error("Choose a file that is 5 GB or smaller.");
  }
  if (signal?.aborted) {
    const error = new Error("File transfer cancelled.");
    error.name = "AbortError";
    throw error;
  }
  if (!device?.deviceId || !device?.pairingCode) {
    throw new Error("The paired device is missing its transfer connection details.");
  }

  const roomCode = device.pairingCode;
  const peerId = createClientId();
  const transferId = crypto.randomUUID();
  const serverUrl = await getActivePairingWebSocketUrl();
  let answerApplying = false;
  let pc = null;
  let channel = null;
  let signalFailure = null;
  let rejectTransfer = error => { signalFailure = error; };
  let rejectCancellation;
  const cancelled = new Promise((_, reject) => {
    rejectCancellation = reject;
  });
  const cancel = () => {
    const error = new Error("File transfer cancelled.");
    error.name = "AbortError";
    rejectCancellation(error);
    rejectTransfer(error);
    if (channel?.readyState === "open") {
      try { channel.send(JSON.stringify({ type: "FILE_CANCEL" })); } catch { /* closing */ }
    }
    channel?.close();
    pc?.close();
  };
  signal?.addEventListener("abort", cancel, { once: true });
  const { client, connected } = createSignalClient(serverUrl, roomCode, message => {
    if (message.senderId === peerId || message.type !== "FILE_ANSWER") return;
    try {
      const payload = JSON.parse(message.payload || "{}");
      if (payload.transferId !== transferId) return;
      if (payload.targetDeviceId !== peerId
          || payload.description?.type !== "answer"
          || pc?.signalingState !== "have-local-offer"
          || answerApplying) return;
      answerApplying = true;
      void pc.setRemoteDescription(payload.description).catch(error => {
        answerApplying = false;
        rejectTransfer(error);
      });
    } catch (error) {
      rejectTransfer(error);
    }
  }, error => rejectTransfer(error));
  try {
    await Promise.race([connected, cancelled]);
    pc = new RTCPeerConnection({ iceServers: ICE_SERVERS });
    let resolveTransfer;
    const completed = new Promise((resolve, reject) => {
      resolveTransfer = resolve;
      rejectTransfer = reject;
    });
    if (signalFailure) rejectTransfer(signalFailure);
    let timeoutId;
    const resetTransferTimeout = () => {
      window.clearTimeout(timeoutId);
      timeoutId = window.setTimeout(
        () => rejectTransfer(new Error("File transfer timed out due to inactivity.")),
        120000
      );
    };
    pc.onconnectionstatechange = () => {
      if (pc.connectionState === "failed") {
        rejectTransfer(new Error("Could not establish a direct connection. Check the network and TURN configuration."));
      }
    };
    channel = pc.createDataChannel("syncsphere-file-v1", { ordered: true });
    channel.onopen = () => {
      resetTransferTimeout();
      void sendFileOnChannel(channel, file, progress => {
        resetTransferTimeout();
        onProgress?.(progress);
      }, signal).then(resolveTransfer, rejectTransfer);
    };
    channel.onerror = () => rejectTransfer(new Error("The file-transfer data channel failed to open or send data."));
    const offer = await pc.createOffer();
    await pc.setLocalDescription(offer);
    await waitForIceGathering(pc);
    await waitForClientReady(client);
    publish(client, roomCode, peerId, "FILE_OFFER", {
      transferId,
      targetDeviceId: device.deviceId,
      name: file.name,
      size: file.size,
      mimeType: file.type || "application/octet-stream",
      description: pc.localDescription
    });

    try {
      resetTransferTimeout();
      await Promise.race([completed, cancelled]);
    } finally {
      window.clearTimeout(timeoutId);
    }
  } finally {
    signal?.removeEventListener("abort", cancel);
    channel?.close();
    pc?.close();
    client.close();
  }
}

export function receiveFilesFromDevice(device, serverUrl, onReceived, onError = console.error) {
  if (!device?.deviceId || !device?.pairingCode) return () => {};
  // Android addresses desktop file offers to this stable peer identity.
  const peerId = "desktop";
  const roomCode = device.pairingCode;
  const peers = new Map();
  const { client, connected } = createSignalClient(serverUrl, roomCode, message => {
    if (message.senderId === peerId) return;
    if (message.type === "FILE_OFFER") {
      void acceptFileOffer(message);
      return;
    }
    return;
  }, onError);
  const acceptFileOffer = async message => {
    let payload;
    try {
      payload = JSON.parse(message.payload || "{}");
      if (payload.targetDeviceId !== "desktop" || !payload.transferId) return;
      const pc = new RTCPeerConnection({ iceServers: ICE_SERVERS });
      const entry = { pc };
      peers.set(payload.transferId, entry);
      const chunks = [];
      let metadata = null;
      let received = 0;
      let completed = false;
      let failed = false;
      const send = (type, body) => publish(client, roomCode, peerId, type, {
        transferId: payload.transferId,
        targetDeviceId: message.senderId,
        ...body
      });
      pc.ondatachannel = event => {
        const channel = event.channel;
        channel.onmessage = event => {
          try {
            if (typeof event.data === "string") {
              const data = JSON.parse(event.data);
              if (data.type === "FILE_START") {
                if (metadata) throw new Error("A file transfer is already in progress.");
                if (!Number.isSafeInteger(data.size) || data.size < 0 || data.size > MAX_FILE_SIZE) {
                  throw new Error("Files must be 5 GB or smaller.");
                }
                metadata = data;
                received = 0;
              }
              if (data.type === "FILE_CANCEL") {
                failed = true;
                chunks.length = 0;
                peers.delete(payload.transferId);
                pc.close();
              }
              if (data.type === "FILE_END" && metadata) {
                if (received !== metadata.size) throw new Error("The received file was incomplete.");
                const blob = new Blob(chunks, { type: metadata.mimeType });
                chunks.length = 0;
                const url = URL.createObjectURL(blob);
                const anchor = document.createElement("a");
                anchor.href = url;
                anchor.download = metadata.name;
                document.body.appendChild(anchor);
                anchor.click();
                anchor.remove();
                window.setTimeout(() => URL.revokeObjectURL(url), 60000);
                completed = true;
                onReceived?.(metadata.name);
                peers.delete(payload.transferId);
                pc.close();
              }
            } else {
              if (!metadata) throw new Error("File metadata was not received.");
              received += event.data.size ?? event.data.byteLength;
              if (received > metadata.size) throw new Error("The received file exceeded its declared size.");
              chunks.push(event.data);
            }
          } catch (error) {
            failed = true;
            chunks.length = 0;
          onError(new Error(`File transfer failed while receiving: ${error.message || error}`));
            peers.delete(payload.transferId);
            pc.close();
          }
        };
      };
      pc.onconnectionstatechange = () => {
        if (pc.connectionState === "failed" || pc.connectionState === "closed") {
          chunks.length = 0;
          peers.delete(payload.transferId);
          if (pc.connectionState === "failed" && !completed && !failed) {
            failed = true;
            onError(new Error("Could not establish a direct connection. Check the network and TURN configuration."));
          }
        }
      };
      await pc.setRemoteDescription(payload.description);
      const answer = await pc.createAnswer();
      await pc.setLocalDescription(answer);
      await waitForIceGathering(pc);
      send("FILE_ANSWER", { description: pc.localDescription });
    } catch (error) {
      onError(error);
    }
  };
  void connected.catch(onError);
  return () => {
    for (const entry of peers.values()) entry.pc.close();
    peers.clear();
    client.close();
  };
}
