import { getActivePairingWebSocketUrl } from "./pairingService.js";
import { getToken } from "../utils/auth.js";
import NativeWebSocketClient from "./nativeWebSocket.js";

export async function connectClipbox({ room, deviceId, onMessage, onError, onConnect }) {
  const serverUrl = await getActivePairingWebSocketUrl();
  const client = new NativeWebSocketClient({
    url: serverUrl,
    token: getToken() || "",
    onError,
    onConnect: () => {
      client.publish("/app/clipbox", { type: "join", room, deviceId });
      onConnect();
    }
  });
  client.subscribe(`/topic/clipbox/${room}`, onMessage);
  client.subscribe(`/topic/clipbox/${room}/errors`, message => {
    onError(new Error(message.reason || "Clipbox request failed."));
  });
  await client.connect();
  return client;
}
