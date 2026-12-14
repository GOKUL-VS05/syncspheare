import { useEffect, useRef, useState } from "react";
import { useNavigate } from "react-router-dom";
import AppLayout from "../components/AppLayout.jsx";
import { startRemote, stopRemote } from "../services/remoteAccess.js";
import {
  getActivePairedDevice,
  getDesktopRemoteWebSocketUrl
} from "../services/pairingService.js";

const SCREEN_AUDIO_SAMPLE_RATE = 48000;

function createPcmAudioPlayer() {
  let context = null;
  let nextStart = 0;
  let enabled = false;

  const getContext = () => {
    if (context) return context;
    const AudioContext = window.AudioContext || window.webkitAudioContext;
    if (!AudioContext) throw new Error("This browser does not support screen audio playback.");
    context = new AudioContext();
    return context;
  };

  return {
    async enable() {
      const current = getContext();
      await current.resume();
      enabled = current.state === "running";
      nextStart = Math.max(nextStart, current.currentTime);
      return enabled;
    },
    enqueue(arrayBuffer) {
      if (!enabled || !context || context.state !== "running") return;
      const pcm = new Int16Array(arrayBuffer);
      const frameCount = Math.floor(pcm.length / 2);
      if (!frameCount) return;
      const now = context.currentTime;
      if (nextStart < now + .04) nextStart = now + .04;
      if (nextStart - now > .75) return;
      const buffer = context.createBuffer(2, frameCount, SCREEN_AUDIO_SAMPLE_RATE);
      const left = buffer.getChannelData(0);
      const right = buffer.getChannelData(1);
      for (let index = 0; index < frameCount; index += 1) {
        left[index] = pcm[index * 2] / 32768;
        right[index] = pcm[index * 2 + 1] / 32768;
      }
      const source = context.createBufferSource();
      source.buffer = buffer;
      source.connect(context.destination);
      source.start(nextStart);
      nextStart += frameCount / SCREEN_AUDIO_SAMPLE_RATE;
    },
    reset() {
      enabled = false;
      nextStart = 0;
      context?.suspend().catch(() => {});
    },
    close() {
      enabled = false;
      nextStart = 0;
      context?.close().catch(() => {});
      context = null;
    }
  };
}

export default function RemoteScreen() {
  const navigate = useNavigate();
  const videoRef = useRef(null);
  const audioPlayerRef = useRef(null);
  if (!audioPlayerRef.current) audioPlayerRef.current = createPcmAudioPlayer();
  const [restartKey, setRestartKey] = useState(0);
  const [status, setStatus] = useState("connecting");
  const [connected, setConnected] = useState(false);
  const [hasVideo, setHasVideo] = useState(false);
  const [videoSize, setVideoSize] = useState({ width: 9, height: 16 });
  const [audioEnabled, setAudioEnabled] = useState(false);
  const [audioError, setAudioError] = useState("");
  const [error, setError] = useState("");

  const updateVideoSize = event => {
    const width = event.currentTarget.videoWidth;
    const height = event.currentTarget.videoHeight;
    if (width > 0 && height > 0) setVideoSize({ width, height });
  };

  useEffect(() => {
    let active = true;
    const connect = async () => {
      setStatus("connecting");
      try {
        const pairedDevice = await getActivePairedDevice();
        if (!active) return;
        const serverUrl = await getDesktopRemoteWebSocketUrl();
        if (!active) return;
        await startRemote({
          session: pairedDevice.pairingCode,
          serverUrl,
          video: videoRef.current,
          onStatus: nextStatus => {
            if (!active) return;
            if (nextStatus === "unpaired") {
              navigate("/dashboard", { replace: true });
              return;
            }
            setStatus(nextStatus);
            setConnected(["connected", "ICE connected", "ICE completed", "WebRTC connected", "Receiving Android screen"].includes(nextStatus));
          },
          onVideo: setHasVideo,
          onVideoSize: ({ width, height }) => setVideoSize({ width, height }),
          onAudio: chunk => {
            audioPlayerRef.current?.enqueue(chunk);
          },
          onError: nextError => {
            if (!active) return;
            setError(String(nextError?.message || nextError));
            setStatus("error");
          }
        });
      } catch (nextError) {
        if (!active) return;
        setError(nextError.message || "Could not start screen mirroring.");
        setStatus("error");
      }
    };

    void connect();
    return () => {
      active = false;
      stopRemote();
      audioPlayerRef.current?.reset();
    };
  }, [navigate, restartKey]);

  const disconnect = () => {
    stopRemote();
    audioPlayerRef.current?.reset();
    setConnected(false);
    setHasVideo(false);
    setAudioEnabled(false);
    setStatus("stopped");
  };

  const reconnect = () => {
    stopRemote();
    audioPlayerRef.current?.reset();
    setError("");
    setAudioError("");
    setAudioEnabled(false);
    setRestartKey(value => value + 1);
  };

  const enableSound = async () => {
    setAudioError("");
    try {
      if (await audioPlayerRef.current.enable()) setAudioEnabled(true);
      else setAudioError("The browser could not enable screen sound.");
    } catch (nextError) {
      setAudioError(nextError.message || "The browser could not enable screen sound.");
    }
  };

  useEffect(() => () => audioPlayerRef.current?.close(), []);

  const orientation = videoSize.width >= videoSize.height
    ? "remote-screen-landscape"
    : "remote-screen-portrait";

  return <AppLayout><main className={`content remote-screen-page ${orientation}`}>
    <div className="remote-screen-toolbar">
      <div>
        <h1>Screen Mirroring</h1>
        <p className="remote-screen-status">Status: <b>{status}</b></p>
      </div>
      <div className="remote-screen-actions">
        {connected && <button className="btn" type="button" onClick={() => void enableSound()} disabled={audioEnabled}>
          {audioEnabled ? "Sound enabled" : "Enable sound"}
        </button>}
        {(status === "stopped" || status === "error") && <button className="btn btn-primary" type="button" onClick={reconnect}>Reconnect</button>}
        {status !== "stopped" && <button className="btn btn-danger" type="button" onClick={disconnect}>Stop session</button>}
      </div>
    </div>
    {error && <p className="msg error remote-screen-error">{error}</p>}
    {audioError && <p className="msg error remote-screen-error">{audioError}</p>}
    <div className="remote-screen-device" style={{ aspectRatio: `${videoSize.width} / ${videoSize.height}` }}>
      <div className="remote-screen-video-wrap">
        <video
          id="syncsphere-remote-screen-video"
          ref={videoRef}
          autoPlay
          muted
          playsInline
          onLoadedMetadata={updateVideoSize}
          onResize={updateVideoSize}
        />
        {!hasVideo && <div className="remote-screen-placeholder">
          {connected ? "Connected; waiting for Android screen…" : "Waiting for Android connection…"}
        </div>}
      </div>
    </div>
  </main></AppLayout>;
}
