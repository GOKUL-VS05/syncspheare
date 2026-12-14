package com.syncsphere.android;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;

import androidx.core.app.ServiceCompat;

import org.json.JSONObject;

import java.util.concurrent.atomic.AtomicInteger;

public class PairingNotificationService extends Service {
    static final String ACTION_CONNECT_REQUEST = "com.syncsphere.android.CONNECT_REQUEST";
    static final String ACTION_CONNECT_RESPONSE = "com.syncsphere.android.CONNECT_RESPONSE";
    static final String ACTION_PAIRING_REVOKED = "com.syncsphere.android.PAIRING_REVOKED";
    static final String EXTRA_REQUEST_ID = "connectRequestId";
    static final String EXTRA_DEVICE_NAME = "connectDeviceName";
    static final String EXTRA_DESKTOP_ID = "connectDesktopId";
    static final String EXTRA_APPROVED = "connectApproved";
    static final String EXTRA_DISCONNECTED = "connectDisconnected";
    private static final String CHANNEL_ID = "syncsphere_pairing_watch";
    private static final String REQUEST_CHANNEL_ID = "syncsphere_connection_requests";
    private static final String TRANSFER_CHANNEL_ID = "syncsphere_quick_share";
    private static final String MONITOR_PREFS = "syncsphere_notification_monitor";
    private static final String PREF_WEBSOCKET_URL = "websocketUrl";
    private static final String PREF_DEVICE_ID = "deviceId";
    private static final String PREF_PAIRING_CODE = "pairingCode";
    private static final String PREF_TOKEN = "token";
    private static final String PREF_ACTIVE_DESKTOP_ID = "activeDesktopId";
    private static final int SERVICE_NOTIFICATION_ID = 7303;
    private static final int REQUEST_NOTIFICATION_ID = 7302;
    private static final int TRANSFER_NOTIFICATION_ID = 7304;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final AtomicInteger nextTransferNotificationId = new AtomicInteger(TRANSFER_NOTIFICATION_ID + 1);
    private String websocketUrl = "";
    private String deviceId = "";
    private String pairingCode = "";
    private String token = "";
    private String activeDesktopId = "";
    private NativeWebSocketClient webSocket;
    private P2PFileTransferManager fileTransfers;
    private final Runnable reconnect = () -> connect();

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null) {
            String nextWebsocketUrl = intent.getStringExtra("websocketUrl");
            String nextDeviceId = intent.getStringExtra("deviceId");
            String nextPairingCode = intent.getStringExtra("pairingCode");
            String nextToken = intent.getStringExtra("token");
            String nextActiveDesktopId = intent.getStringExtra("activeDesktopId");
            if (!websocketUrl.equals(nextWebsocketUrl)
                    || !deviceId.equals(nextDeviceId)
                    || !pairingCode.equals(nextPairingCode)
                    || !token.equals(nextToken)) {
                handler.removeCallbacks(reconnect);
                if (webSocket != null) {
                    webSocket.close();
                    webSocket = null;
                }
                if (fileTransfers != null) {
                    fileTransfers.close();
                    fileTransfers = null;
                }
            }
            websocketUrl = nextWebsocketUrl == null ? "" : nextWebsocketUrl;
            deviceId = nextDeviceId == null ? "" : nextDeviceId;
            pairingCode = nextPairingCode == null ? "" : nextPairingCode;
            token = nextToken == null ? "" : nextToken;
            if (nextActiveDesktopId != null) {
                activeDesktopId = nextActiveDesktopId;
            }
            getSharedPreferences(MONITOR_PREFS, MODE_PRIVATE).edit()
                    .putString(PREF_WEBSOCKET_URL, websocketUrl)
                    .putString(PREF_DEVICE_ID, deviceId)
                    .putString(PREF_PAIRING_CODE, pairingCode)
                    .putString(PREF_TOKEN, token)
                    .putString(PREF_ACTIVE_DESKTOP_ID, activeDesktopId)
                    .apply();
        } else {
            restoreMonitorConfiguration();
        }
        if (websocketUrl == null) websocketUrl = "";
        if (deviceId == null) deviceId = "";
        if (pairingCode == null) pairingCode = "";
        if (token == null) token = "";
        createChannels();
        startAsForegroundService();
        connect();
        return START_REDELIVER_INTENT;
    }

    private void restoreMonitorConfiguration() {
        android.content.SharedPreferences preferences =
                getSharedPreferences(MONITOR_PREFS, MODE_PRIVATE);
        websocketUrl = preferences.getString(PREF_WEBSOCKET_URL, "");
        deviceId = preferences.getString(PREF_DEVICE_ID, "");
        pairingCode = preferences.getString(PREF_PAIRING_CODE, "");
        token = preferences.getString(PREF_TOKEN, "");
        activeDesktopId = preferences.getString(PREF_ACTIVE_DESKTOP_ID, "");
    }

    private void connect() {
        handler.removeCallbacks(reconnect);
        if (websocketUrl.isEmpty() || deviceId.isEmpty()) return;
        if (fileTransfers == null && !pairingCode.isEmpty()) {
            fileTransfers = new P2PFileTransferManager(this, websocketUrl, pairingCode, deviceId, token,
                    new P2PFileTransferManager.Listener() {
                        @Override public void onStatus(String message) { }
                        @Override public void onReceived(String fileName, String location) {
                            int notificationId = nextTransferNotificationId.getAndIncrement();
                            postTransferNotification(notificationId, "File received",
                                    fileName + " saved to " + location + ".", true);
                        }
                        @Override public void onError(String error) {
                            postTransferNotification(TRANSFER_NOTIFICATION_ID, "File transfer failed", error, true);
                        }
                    });
        }
        if (webSocket != null) {
            if (webSocket.isConnected()) return;
            webSocket.close();
        }
        webSocket = new NativeWebSocketClient(websocketUrl, token,
                new NativeWebSocketClient.Listener() {
                    @Override public void onConnected() {
                        handler.removeCallbacks(reconnect);
                        webSocket.subscribe("/topic/pairing/" + deviceId);
                    }

                    @Override public void onMessage(String destination, JSONObject message) {
                        String type = message.optString("type");
                        if ("connect_request".equals(type)) {
                            if ("ANDROID".equalsIgnoreCase(message.optString("requestedBy", "DESKTOP"))) {
                                return;
                            }
                            String requestId = message.optString("requestId", "");
                            String desktopId = message.optString("desktopId", "");
                            if (!requestId.isEmpty() && !desktopId.isEmpty()) {
                                String deviceName = message.optString("deviceName", "SyncSphere desktop");
                                postConnectionNotification(requestId, deviceName, desktopId);
                                sendBroadcast(new Intent(ACTION_CONNECT_REQUEST)
                                        .setPackage(getPackageName())
                                        .putExtra(EXTRA_REQUEST_ID, requestId)
                                        .putExtra(EXTRA_DEVICE_NAME, deviceName)
                                        .putExtra(EXTRA_DESKTOP_ID, desktopId));
                            }
                        } else if ("connect_response".equals(type)) {
                            String requestId = message.optString("requestId", "");
                            boolean disconnected = message.optBoolean("disconnected", false);
                            String responseDesktopId = message.optString("desktopId", "");
                            if (disconnected) {
                                clearActiveDesktop();
                            } else if (message.optBoolean("approved", false) && !responseDesktopId.isEmpty()) {
                                rememberActiveDesktop(responseDesktopId);
                            }
                            if (!requestId.isEmpty() || disconnected) {
                                boolean approved = message.optBoolean("approved", false);
                                if (!disconnected) postConnectionResultNotification(approved);
                                sendBroadcast(new Intent(ACTION_CONNECT_RESPONSE)
                                        .setPackage(getPackageName())
                                        .putExtra(EXTRA_REQUEST_ID, requestId)
                                        .putExtra(EXTRA_APPROVED, approved)
                                        .putExtra(EXTRA_DISCONNECTED, disconnected)
                                        .putExtra(EXTRA_DESKTOP_ID, responseDesktopId));
                            }
                        } else if ("unpaired".equals(type)) {
                            sendBroadcast(new Intent(ACTION_PAIRING_REVOKED)
                                    .setPackage(getPackageName()));
                            stopSelf();
                        }
                    }

                    @Override public void onError(String error) {
                        handler.removeCallbacks(reconnect);
                        handler.postDelayed(reconnect, 5000);
                    }
                });
        webSocket.connect();
    }

    private void createChannels() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return;
        NotificationManager manager = getSystemService(NotificationManager.class);
        if (manager == null) return;
        NotificationChannel serviceChannel = new NotificationChannel(
                CHANNEL_ID,
                "SyncSphere connection standby",
                NotificationManager.IMPORTANCE_LOW);
        serviceChannel.setDescription("Keeps paired-device connection requests and direct file transfers available.");
        manager.createNotificationChannel(serviceChannel);
        NotificationChannel requestChannel = new NotificationChannel(
                REQUEST_CHANNEL_ID,
                "Desktop connection requests",
                NotificationManager.IMPORTANCE_HIGH);
        requestChannel.setDescription("Approval requests from paired SyncSphere desktops.");
        manager.createNotificationChannel(requestChannel);
        NotificationChannel transferChannel = new NotificationChannel(
                TRANSFER_CHANNEL_ID,
                "Direct file transfers",
                NotificationManager.IMPORTANCE_HIGH);
        transferChannel.setDescription("Files received directly from paired SyncSphere devices.");
        manager.createNotificationChannel(transferChannel);
    }

    private void startAsForegroundService() {
        Notification notification = new Notification.Builder(this, CHANNEL_ID)
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle("SyncSphere is ready")
                .setContentText("Waiting for paired-device requests and direct file transfers.")
                .setOngoing(true)
                .setCategory(Notification.CATEGORY_SERVICE)
                .build();
        int type = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
                ? ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
                : 0;
        ServiceCompat.startForeground(this, SERVICE_NOTIFICATION_ID, notification, type);
    }

    private void postTransferNotification(int notificationId, String title, String text, boolean completed) {
        NotificationManager manager = getSystemService(NotificationManager.class);
        if (manager == null) return;
        if (completed) manager.cancel(notificationId);
        Intent intent = new Intent(this, MainActivity.class)
                .setFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent contentIntent = PendingIntent.getActivity(
                this, notificationId,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Notification notification = new Notification.Builder(this, TRANSFER_CHANNEL_ID)
                .setSmallIcon(android.R.drawable.stat_sys_download_done)
                .setContentTitle(title)
                .setContentText(text)
                .setStyle(new Notification.BigTextStyle().bigText(text))
                .setContentIntent(contentIntent)
                .setAutoCancel(completed)
                .setOnlyAlertOnce(false)
                .setProgress(0, 0, !completed)
                .setDefaults(completed ? Notification.DEFAULT_ALL : 0)
                .setCategory(completed ? Notification.CATEGORY_STATUS : Notification.CATEGORY_PROGRESS)
                .setPriority(Notification.PRIORITY_HIGH)
                .build();
        manager.notify(notificationId, notification);
    }

    private void postConnectionNotification(String requestId, String deviceName, String desktopId) {
        NotificationManager manager = getSystemService(NotificationManager.class);
        if (manager == null) return;
        Intent intent = new Intent(this, MainActivity.class)
                .setFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra(MainActivity.EXTRA_CONNECT_REQUEST_ID, requestId)
                .putExtra(MainActivity.EXTRA_CONNECT_DEVICE_NAME, deviceName)
                .putExtra(MainActivity.EXTRA_CONNECT_DESKTOP_ID, desktopId);
        PendingIntent contentIntent = PendingIntent.getActivity(
                this,
                REQUEST_NOTIFICATION_ID,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Notification notification = new Notification.Builder(this, REQUEST_CHANNEL_ID)
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle("SyncSphere connection request")
                .setContentText(deviceName + " wants to connect to this phone.")
                .setStyle(new Notification.BigTextStyle().bigText(
                        deviceName + " wants to open the paired desktop session. Open SyncSphere and tap Connect to approve."))
                .setContentIntent(contentIntent)
                .setAutoCancel(true)
                .setCategory(Notification.CATEGORY_MESSAGE)
                .setPriority(Notification.PRIORITY_HIGH)
                .build();
        manager.notify(REQUEST_NOTIFICATION_ID, notification);
    }

    private void postConnectionResultNotification(boolean approved) {
        NotificationManager manager = getSystemService(NotificationManager.class);
        if (manager == null) return;
        Intent intent = new Intent(this, MainActivity.class)
                .setFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent contentIntent = PendingIntent.getActivity(
                this,
                REQUEST_NOTIFICATION_ID + 1,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Notification notification = new Notification.Builder(this, REQUEST_CHANNEL_ID)
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle(approved ? "SyncSphere connected" : "SyncSphere connection declined")
                .setContentText(approved
                        ? "The desktop approved this Android connection."
                        : "The desktop declined this Android connection.")
                .setContentIntent(contentIntent)
                .setAutoCancel(true)
                .setCategory(Notification.CATEGORY_MESSAGE)
                .setPriority(Notification.PRIORITY_HIGH)
                .build();
        manager.notify(REQUEST_NOTIFICATION_ID + 1, notification);
    }

    @Override public void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        if (webSocket != null) {
            webSocket.close();
            webSocket = null;
        }
        if (fileTransfers != null) {
            fileTransfers.close();
            fileTransfers = null;
        }
        NotificationManager manager = getSystemService(NotificationManager.class);
        if (manager != null) manager.cancel(SERVICE_NOTIFICATION_ID);
        super.onDestroy();
    }

    @Override public void onTaskRemoved(Intent rootIntent) {
        disconnectActiveDesktop();
        if (!websocketUrl.isEmpty() && !deviceId.isEmpty()) {
            handler.removeCallbacks(reconnect);
            handler.post(reconnect);
        }
        super.onTaskRemoved(rootIntent);
    }

    private void rememberActiveDesktop(String desktopId) {
        activeDesktopId = desktopId;
        getSharedPreferences(MONITOR_PREFS, MODE_PRIVATE).edit()
                .putString(PREF_ACTIVE_DESKTOP_ID, desktopId).apply();
    }

    private void clearActiveDesktop() {
        activeDesktopId = "";
        getSharedPreferences(MONITOR_PREFS, MODE_PRIVATE).edit()
                .remove(PREF_ACTIVE_DESKTOP_ID).apply();
    }

    private void disconnectActiveDesktop() {
        if (activeDesktopId.isEmpty() || websocketUrl.isEmpty() || token.isEmpty() || deviceId.isEmpty()) return;
        String desktopId = activeDesktopId;
        clearActiveDesktop();
        new AndroidFileService().disconnectDesktopInstallation(websocketUrl, token, desktopId,
                new AndroidFileService.ResultCallback() {
                    @Override public void onSuccess(String response) { }
                    @Override public void onError(String error) { }
                    @Override public void onUnauthorized(String error) { }
                });
    }

    @Override public IBinder onBind(Intent intent) {
        return null;
    }
}
