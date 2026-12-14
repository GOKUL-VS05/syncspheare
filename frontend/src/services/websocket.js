import { getActivePairingWebSocketUrl } from "./pairingService.js";
import { getToken, getEmailFromToken } from "../utils/auth.js";
import NativeWebSocketClient from "./nativeWebSocket.js";

let webSocketClient = null;
let connectionRequest = 0;

export const connectWebSocket = async (onMessageReceived) => {
  const request = ++connectionRequest;
  const serverUrl = await getActivePairingWebSocketUrl();
  if (request !== connectionRequest) return null;
  webSocketClient?.close();
  webSocketClient = new NativeWebSocketClient({
    url: serverUrl,
    token: getToken() || "",
    onError: error => console.error("WebSocket error:", error)
  });
  webSocketClient.subscribe(`/topic/messages/${getEmailFromToken()}`, onMessageReceived);
  await webSocketClient.connect();
  return webSocketClient;
};

export const sendMessage = (message) => {
  webSocketClient?.publish("/app/send", message);
};

export const disconnect = () => {
  connectionRequest += 1;
  webSocketClient?.close();
  webSocketClient = null;
};
