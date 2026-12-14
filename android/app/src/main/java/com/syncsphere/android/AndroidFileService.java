package com.syncsphere.android;

import android.net.Uri;

import org.json.JSONObject;

import java.io.IOException;
import java.util.concurrent.TimeUnit;

import okhttp3.Call;
import okhttp3.Callback;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;

final class AndroidFileService {
    interface ResultCallback {
        void onSuccess(String response);
        void onError(String message);
        default void onUnauthorized(String message) {
            onError(message);
        }
        default void onConflict(String message) {
            onError(message);
        }
    }

    private final OkHttpClient client = new OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(0, TimeUnit.MILLISECONDS)
            .writeTimeout(0, TimeUnit.MILLISECONDS)
            .build();

    static String httpBase(String webSocketUrl) {
        String base = webSocketUrl.trim()
                .replaceFirst("^wss://", "https://")
                .replaceFirst("^ws://", "http://");
        if (base.endsWith("/ws")) base = base.substring(0, base.length() - 3);
        while (base.endsWith("/")) base = base.substring(0, base.length() - 1);
        return base;
    }

    void claimPairing(String baseUrl, JSONObject credentials, ResultCallback callback) {
        Request request = new Request.Builder()
                .url(httpBase(baseUrl) + "/api/pairings/claim")
                .post(RequestBody.create(credentials.toString(), MediaType.get("application/json; charset=utf-8")))
                .build();
        execute(request, callback);
    }

    void validatePairing(String baseUrl, String token, ResultCallback callback) {
        Request request = new Request.Builder()
                .url(httpBase(baseUrl) + "/api/pairings/devices")
                .header("Authorization", "Bearer " + token)
                .get()
                .build();
        execute(request, callback);
    }

    void getDesktopInstallations(String baseUrl, String token, ResultCallback callback) {
        Request request = new Request.Builder()
                .url(httpBase(baseUrl) + "/api/pairings/desktops")
                .header("Authorization", "Bearer " + token)
                .get()
                .build();
        execute(request, callback);
    }

    void respondToConnection(String baseUrl, String token, String requestId, String desktopId,
            boolean approved, ResultCallback callback) {
        Request request = new Request.Builder()
                .url(httpBase(baseUrl) + "/api/pairings/connect/" + Uri.encode(requestId)
                        + "/approve?approved=" + approved + "&desktopId=" + Uri.encode(desktopId))
                .header("Authorization", "Bearer " + token)
                .post(RequestBody.create(new byte[0], null))
                .build();
        execute(request, callback);
    }

    void requestConnection(
            String baseUrl,
            String token,
            String deviceId,
            String desktopId,
            ResultCallback callback
    ) {
        Request request = new Request.Builder()
                .url(httpBase(baseUrl) + "/api/pairings/devices/" + Uri.encode(deviceId)
                        + "/connect-from-android?desktopId=" + Uri.encode(desktopId))
                .header("Authorization", "Bearer " + token)
                .post(RequestBody.create(new byte[0], null))
                .build();
        execute(request, callback);
    }

    void getConnectionStatus(String baseUrl, String token, String requestId, ResultCallback callback) {
        Request request = new Request.Builder()
                .url(httpBase(baseUrl) + "/api/pairings/connect/" + Uri.encode(requestId))
                .header("Authorization", "Bearer " + token)
                .get()
                .build();
        execute(request, callback);
    }

    void disconnectDesktop(String baseUrl, String token, String deviceId, String requestId) {
        if (requestId == null || requestId.isEmpty()) return;
        Request request = new Request.Builder()
                .url(httpBase(baseUrl) + "/api/pairings/connect/" + Uri.encode(requestId) + "/disconnect")
                .header("Authorization", "Bearer " + token)
                .post(RequestBody.create(new byte[0], null))
                .build();
        execute(request, new ResultCallback() {
            @Override public void onSuccess(String response) { }
            @Override public void onError(String error) { }
            @Override public void onUnauthorized(String error) { }
        });
    }

    void cancelConnection(String baseUrl, String token, String requestId, ResultCallback callback) {
        Request request = new Request.Builder()
                .url(httpBase(baseUrl) + "/api/pairings/connect/" + Uri.encode(requestId) + "/disconnect")
                .header("Authorization", "Bearer " + token)
                .post(RequestBody.create(new byte[0], null))
                .build();
        execute(request, callback);
    }

    void disconnectDesktopInstallation(String baseUrl, String token, String desktopId,
            ResultCallback callback) {
        Request request = new Request.Builder()
                .url(httpBase(baseUrl) + "/api/pairings/desktops/" + Uri.encode(desktopId) + "/disconnect")
                .header("Authorization", "Bearer " + token)
                .post(RequestBody.create(new byte[0], null))
                .build();
        execute(request, callback);
    }

    void unpair(String baseUrl, String token, String deviceId, ResultCallback callback) {
        Request request = new Request.Builder()
                .url(httpBase(baseUrl) + "/api/pairings/devices/" + Uri.encode(deviceId))
                .header("Authorization", "Bearer " + token)
                .delete()
                .build();
        execute(request, callback);
    }

    private void execute(Request request, ResultCallback callback) {
        client.newCall(request).enqueue(new Callback() {
            @Override
            public void onFailure(Call call, IOException error) {
                callback.onError("Could not reach "+request.url().host()+":"+request.url().port()+" for "+request.url().encodedPath()+": "+message(error));
            }

            @Override
            public void onResponse(Call call, Response response) {
                try (Response result = response) {
                    String body = result.body() == null ? "" : result.body().string();
                    if (result.isSuccessful()) {
                        callback.onSuccess(body);
                    } else if (result.code() == 409
                            && request.url().encodedPath().endsWith("/api/pairings/claim")) {
                        callback.onConflict(errorMessage(request, result.code(), body));
                    } else if ((result.code() == 401 || result.code() == 403)
                            && request.header("Authorization") != null
                            && !request.url().encodedPath().endsWith("/api/pairings/claim")) {
                        callback.onUnauthorized("This phone is no longer paired. Pair it again to continue.");
                    } else {
                        callback.onError(errorMessage(request, result.code(), body));
                    }
                } catch (Exception error) {
                    callback.onError(message(error));
                }
            }
        });
    }

    private String errorMessage(Request request, int statusCode, String body) {
        if (statusCode == 409 && request.url().encodedPath().endsWith("/api/pairings/claim")) {
            return "This phone is linked to another account. Unlink it from that account's desktop, then try pairing again.";
        }
        if (body == null || body.trim().isEmpty()) {
            return "Request failed (HTTP " + statusCode + ").";
        }
        try {
            JSONObject response = new JSONObject(body);
            String message = response.optString("message").trim();
            if (message.isEmpty()) message = response.optString("detail").trim();
            return message.isEmpty() ? "Request failed (HTTP " + statusCode + ")." : message;
        } catch (Exception ignored) {
            return body.trim();
        }
    }

    private static String message(Exception error) {
        return error.getMessage() == null ? "File transfer failed." : error.getMessage();
    }
}
