package com.syncsphere.android;

import org.json.JSONObject;

public final class ClipboxClient {
    public interface Listener {
        void onConnected();
        void onMessage(JSONObject message);
        void onError(String message);
    }

    private final String url;
    private final String room;
    private final String token;
    private final Listener listener;
    private NativeWebSocketClient webSocket;

    public ClipboxClient(String url, String room, String token, Listener listener) {
        this.url = url;
        this.room = room;
        this.listener = listener;
        this.token = token;
    }

    public void connect() {
        webSocket = new NativeWebSocketClient(url, token, new NativeWebSocketClient.Listener() {
            @Override
            public void onConnected() {
                webSocket.subscribe("/topic/clipbox/" + room);
                webSocket.subscribe("/topic/clipbox/" + room + "/errors");
                listener.onConnected();
            }

            @Override
            public void onMessage(String destination, JSONObject message) {
                if (destination.endsWith("/errors")) {
                    listener.onError(message.optString("reason", "Clipbox request failed."));
                } else {
                    listener.onMessage(message);
                }
            }

            @Override
            public void onError(String message) {
                listener.onError(message);
            }
        });
        webSocket.connect();
    }

    public void send(String deviceId, String type, JSONObject details) {
        if (webSocket == null || !webSocket.isConnected()) {
            listener.onError("Join a Clipbox room before sending.");
            return;
        }
        try {
            JSONObject body = new JSONObject(details.toString());
            body.put("type", type);
            body.put("room", room);
            body.put("deviceId", deviceId);
            if (!webSocket.send("/app/clipbox", body)) {
                listener.onError("Could not send clip: the WebSocket connection is not ready.");
            }
        } catch (Exception error) {
            listener.onError("Could not send clip: " + error.getMessage());
        }
    }

    public boolean isConnected() {
        return webSocket != null && webSocket.isConnected();
    }

    public void close() {
        if (webSocket != null) {
            webSocket.close();
            webSocket = null;
        }
    }
}
