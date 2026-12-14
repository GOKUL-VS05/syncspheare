package com.syncsphere.android;

import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.WebSocket;
import okhttp3.WebSocketListener;
import okio.ByteString;
import org.json.JSONObject;

import java.nio.charset.StandardCharsets;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

public final class NativeWebSocketClient {
    public interface Listener {
        void onConnected();
        void onMessage(String destination, JSONObject body);
        void onError(String error);
    }

    private final OkHttpClient httpClient = new OkHttpClient.Builder()
            .readTimeout(0, TimeUnit.MILLISECONDS)
            .build();
    private final String url;
    private final String token;
    private final Listener listener;
    private final Set<String> subscriptions = ConcurrentHashMap.newKeySet();
    private WebSocket webSocket;
    private volatile boolean connected;
    private volatile boolean closing;

    public NativeWebSocketClient(String url, String token, Listener listener) {
        this.url = url;
        this.token = token;
        this.listener = listener;
    }

    public void connect() {
        Request request = new Request.Builder().url(url).build();
        webSocket = httpClient.newWebSocket(request, new WebSocketListener() {
            @Override
            public void onOpen(WebSocket socket, Response response) {
                try {
                    sendFrame(new JSONObject().put("command", "AUTH").put("token", token));
                } catch (Exception error) {
                    listener.onError("Could not authenticate the WebSocket session.");
                    close();
                }
            }

            @Override
            public void onMessage(WebSocket socket, String text) {
                handleFrame(text);
            }

            @Override
            public void onMessage(WebSocket socket, ByteString bytes) {
                handleFrame(bytes.string(StandardCharsets.UTF_8));
            }

            @Override
            public void onFailure(WebSocket socket, Throwable error, Response response) {
                connected = false;
                if (!closing) {
                    String detail;
                    if (response != null && response.code() == 403) {
                        detail = "WebSocket connection forbidden (HTTP 403). Check the server's allowed origins and public WSS URL.";
                    } else {
                        detail = error.getMessage() == null ? "WebSocket connection failed." : error.getMessage();
                    }
                    listener.onError(detail);
                }
            }

            @Override
            public void onClosed(WebSocket socket, int code, String reason) {
                connected = false;
                if (!closing) listener.onError("WebSocket connection closed (" + code + "): " + reason);
            }
        });
    }

    private void handleFrame(String text) {
        try {
            JSONObject frame = new JSONObject(text);
            String command = frame.optString("command");
            if ("CONNECTED".equals(command)) {
                connected = true;
                for (String destination : subscriptions) {
                    sendFrame(new JSONObject().put("command", "SUBSCRIBE").put("destination", destination));
                }
                listener.onConnected();
            } else if ("MESSAGE".equals(command)) {
                JSONObject body = frame.optJSONObject("body");
                if (body == null) {
                    listener.onError("The server sent an invalid WebSocket message.");
                    return;
                }
                listener.onMessage(frame.optString("destination"), body);
            } else if ("ERROR".equals(command)) {
                connected = false;
                listener.onError(frame.optString("message", "The WebSocket server rejected the request."));
            }
        } catch (Exception error) {
            listener.onError("The server sent an invalid WebSocket frame.");
        }
    }

    public void subscribe(String destination) {
        subscriptions.add(destination);
        if (connected) {
            try {
                sendFrame(new JSONObject().put("command", "SUBSCRIBE").put("destination", destination));
            } catch (Exception error) {
                listener.onError("Could not subscribe to the WebSocket destination.");
            }
        }
    }

    public boolean send(String destination, JSONObject body) {
        if (!connected) return false;
        try {
            return sendFrame(new JSONObject()
                    .put("command", "SEND")
                    .put("destination", destination)
                    .put("body", body));
        } catch (Exception error) {
            listener.onError("Could not send the WebSocket message.");
            return false;
        }
    }

    private boolean sendFrame(JSONObject frame) {
        WebSocket current = webSocket;
        if (current == null) return false;
        boolean accepted = current.send(frame.toString());
        if (!accepted && !closing) listener.onError("The WebSocket connection is not ready.");
        return accepted;
    }

    public boolean isConnected() {
        return connected;
    }

    public void close() {
        closing = true;
        connected = false;
        WebSocket current = webSocket;
        webSocket = null;
        if (current != null) current.close(1000, "Client closed");
        httpClient.dispatcher().executorService().shutdown();
    }
}
