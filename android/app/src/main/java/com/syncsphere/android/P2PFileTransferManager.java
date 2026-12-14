package com.syncsphere.android;

import android.content.ContentValues;
import android.content.Context;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;
import android.provider.OpenableColumns;
import android.database.Cursor;
import android.media.MediaScannerConnection;

import org.json.JSONObject;
import org.webrtc.DataChannel;
import org.webrtc.PeerConnection;
import org.webrtc.PeerConnectionFactory;
import org.webrtc.RtpReceiver;
import org.webrtc.SdpObserver;
import org.webrtc.SessionDescription;
import org.webrtc.IceCandidate;

import java.io.InputStream;
import java.io.OutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

final class P2PFileTransferManager {
    interface Listener {
        void onStatus(String message);
        void onReceived(String fileName, String location);
        void onError(String message);
    }

    private static final long MAX_FILE_SIZE = 5_000_000_000L;
    // Keep messages large enough for good throughput without exceeding common
    // Android/browser SCTP data-channel message limits.
    private static final int CHUNK_SIZE = 32 * 1024;
    private static boolean factoryInitialized;

    private final Context context;
    private final String roomCode;
    private final String deviceId;
    private final Listener listener;
    private final NativeWebSocketClient signaling;
    private final PeerConnectionFactory factory;
    private final java.util.Map<String, Transfer> transfers = new java.util.concurrent.ConcurrentHashMap<>();
    private Uri pendingUri;

    P2PFileTransferManager(Context context, String websocketUrl, String roomCode,
            String deviceId, String token, Listener listener) {
        this.context = context.getApplicationContext();
        this.roomCode = roomCode;
        this.deviceId = deviceId;
        this.listener = listener;
        initialize(this.context);
        factory = PeerConnectionFactory.builder().createPeerConnectionFactory();
        signaling = new NativeWebSocketClient(websocketUrl, token,
                new NativeWebSocketClient.Listener() {
                    @Override public void onConnected() {
                        signaling.subscribe("/topic/signal/" + roomCode);
                        listener.onStatus("Ready for direct transfers.");
                        Uri queued = pendingUri;
                        pendingUri = null;
                        if (queued != null) sendFile(queued);
                    }
                    @Override public void onMessage(String destination, JSONObject message) {
                        handleSignal(message);
                    }
            @Override public void onError(String error) { listener.onError("File signaling: " + error); }
                });
        signaling.connect();
    }

    void sendFile(Uri uri) {
        if (!signaling.isConnected()) {
            pendingUri = uri;
            listener.onStatus("Connecting to the paired desktop…");
            return;
        }
        try {
            String name = fileName(uri);
            long size = fileSize(uri);
            if (size < 0 || size > MAX_FILE_SIZE) {
                listener.onError("Files must be 5 GB or smaller.");
                return;
            }
            String mime = context.getContentResolver().getType(uri);
            Transfer transfer = new Transfer(UUID.randomUUID().toString());
            transfer.uri = uri;
            transfer.name = name;
            transfer.size = size;
            transfer.mime = mime == null ? "application/octet-stream" : mime;
            transfer.remoteId = "desktop";
            transfer.offerType = "FILE_OFFER";
            transfers.put(transfer.id, transfer);
            transfer.peer = createPeer(transfer);
            transfer.channel = transfer.peer.createDataChannel("syncsphere-file-v1",
                    new DataChannel.Init());
            observeOutgoingChannel(transfer);
            transfer.peer.createOffer(new SdpObserverAdapter() {
                @Override public void onCreateSuccess(SessionDescription offer) {
                    transfer.peer.setLocalDescription(new SdpObserverAdapter() {
                        @Override public void onSetSuccess() {
                            if (transfer.peer.iceGatheringState() == PeerConnection.IceGatheringState.COMPLETE) {
                                sendWhenIceReady(transfer, "FILE_OFFER", "desktop");
                            }
                        }
                    }, offer);
                }
            }, new org.webrtc.MediaConstraints());
        } catch (Exception error) {
                    listener.onError("Could not start file transfer: "
                            + (error.getMessage() == null ? "unknown error" : error.getMessage()));
        }
    }

    void cancel() {
        pendingUri = null;
        for (Transfer transfer : transfers.values()) {
            transfer.cancelled = true;
            sendCancel(transfer);
            closeTransfer(transfer);
        }
        listener.onStatus("Transfer cancelled.");
    }

    private void handleSignal(JSONObject message) {
        if (deviceId.equals(message.optString("senderId"))) return;
        String type = message.optString("type");
        try {
            JSONObject payload = new JSONObject(message.optString("payload", "{}"));
            String id = payload.optString("transferId");
            if (id.isEmpty()) return;
            if ("FILE_OFFER".equals(type) && deviceId.equals(payload.optString("targetDeviceId"))) {
                receiveOffer(message.optString("senderId"), payload);
            } else if ("FILE_ANSWER".equals(type)) {
                Transfer transfer = transfers.get(id);
                JSONObject answer = payload.optJSONObject("description");
                if (transfer != null && answer != null
                        && "answer".equals(answer.optString("type"))
                        && deviceId.equals(payload.optString("targetDeviceId"))
                        && transfer.peer.signalingState() == PeerConnection.SignalingState.HAVE_LOCAL_OFFER
                        && !transfer.answerApplying) {
                    transfer.answerApplying = true;
                    transfer.peer.setRemoteDescription(new SdpObserverAdapter() { }, description(payload));
                }
            }
        } catch (Exception error) {
            listener.onError(error.getMessage() == null ? "Invalid peer-to-peer signal." : error.getMessage());
        }
    }

    private void receiveOffer(String senderId, JSONObject payload) throws Exception {
        String id = payload.getString("transferId");
        Transfer transfer = new Transfer(id);
        transfer.offerType = "FILE_ANSWER";
        transfer.remoteId = senderId;
        transfers.put(id, transfer);
        transfer.peer = createPeer(transfer);
        transfer.peer.setRemoteDescription(new SdpObserverAdapter() {
            @Override public void onSetSuccess() {
                transfer.peer.createAnswer(new SdpObserverAdapter() {
                    @Override public void onCreateSuccess(SessionDescription answer) {
                        transfer.peer.setLocalDescription(new SdpObserverAdapter() {
                            @Override public void onSetSuccess() {
                                if (transfer.peer.iceGatheringState() == PeerConnection.IceGatheringState.COMPLETE) {
                                    sendWhenIceReady(transfer, "FILE_ANSWER", senderId);
                                }
                            }
                        }, answer);
                    }
                }, new org.webrtc.MediaConstraints());
            }
        }, description(payload));
    }

    private PeerConnection createPeer(Transfer transfer) {
        List<PeerConnection.IceServer> servers = new ArrayList<>();
        servers.add(PeerConnection.IceServer.builder("stun:stun.l.google.com:19302").createIceServer());
        if (!BuildConfig.TURN_URL.trim().isEmpty()) {
            PeerConnection.IceServer.Builder turn = PeerConnection.IceServer.builder(BuildConfig.TURN_URL.trim());
            if (!BuildConfig.TURN_USERNAME.isEmpty()) turn.setUsername(BuildConfig.TURN_USERNAME);
            if (!BuildConfig.TURN_CREDENTIAL.isEmpty()) turn.setPassword(BuildConfig.TURN_CREDENTIAL);
            servers.add(turn.createIceServer());
        }
        return factory.createPeerConnection(new PeerConnection.RTCConfiguration(servers), observer(transfer));
    }

    private PeerConnection.Observer observer(Transfer transfer) {
        return new PeerConnection.Observer() {
            @Override public void onIceCandidate(IceCandidate candidate) { }
            @Override public void onDataChannel(DataChannel channel) {
                transfer.channel = channel;
                observeIncomingChannel(transfer);
            }
            @Override public void onIceGatheringChange(PeerConnection.IceGatheringState state) {
                if (state == PeerConnection.IceGatheringState.COMPLETE && transfer.offerType != null) {
                    sendWhenIceReady(transfer, transfer.offerType, transfer.remoteId);
                }
            }
            @Override public void onSignalingChange(PeerConnection.SignalingState state) { }
            @Override public void onIceConnectionChange(PeerConnection.IceConnectionState state) { }
            @Override public void onIceConnectionReceivingChange(boolean receiving) { }
            @Override public void onIceCandidatesRemoved(IceCandidate[] candidates) { }
            @Override public void onAddStream(org.webrtc.MediaStream stream) { }
            @Override public void onRemoveStream(org.webrtc.MediaStream stream) { }
            @Override public void onRenegotiationNeeded() { }
            @Override public void onAddTrack(RtpReceiver receiver, org.webrtc.MediaStream[] streams) { }
            @Override public void onConnectionChange(PeerConnection.PeerConnectionState state) {
                if (state == PeerConnection.PeerConnectionState.FAILED) {
                    if (!transfer.closed && !transfer.complete && !transfer.cancelled) {
                        listener.onError("Could not establish a direct connection. Check the network and TURN configuration.");
                    }
                    closeTransfer(transfer);
                } else if (state == PeerConnection.PeerConnectionState.CLOSED) {
                    closeTransfer(transfer);
                }
            }
            @Override public void onSelectedCandidatePairChanged(org.webrtc.CandidatePairChangeEvent event) { }
        };
    }

    private void sendWhenIceReady(Transfer transfer, String type, String targetId) {
        try {
            synchronized (transfer) {
                if (transfer.signalSent) return;
                SessionDescription local = transfer.peer.getLocalDescription();
                if (local == null) return;
                JSONObject payload = new JSONObject()
                        .put("transferId", transfer.id)
                        .put("targetDeviceId", targetId)
                        .put("description", new JSONObject()
                                .put("type", local.type.canonicalForm())
                                .put("sdp", local.description));
                JSONObject message = new JSONObject()
                        .put("sessionId", roomCode)
                        .put("senderId", deviceId)
                        .put("type", type)
                        .put("payload", payload.toString());
                if (!signaling.send("/app/signal", message)) {
                    throw new IllegalStateException("The signaling connection is not ready.");
                }
                transfer.signalSent = true;
            }
        } catch (Exception error) {
            listener.onError("File signaling failed while sending the WebRTC description.");
        }
    }

    private void observeOutgoingChannel(Transfer transfer) {
        transfer.channel.registerObserver(new DataChannel.Observer() {
            @Override public void onBufferedAmountChange(long amount) { }
            @Override public void onStateChange() {
                if (transfer.channel.state() == DataChannel.State.OPEN && !transfer.sending) {
                    transfer.sending = true;
                    new Thread(() -> writeFile(transfer), "syncsphere-file-send").start();
                }
            }
            @Override public void onMessage(DataChannel.Buffer buffer) { }
        });
    }

    private void observeIncomingChannel(Transfer transfer) {
        transfer.channel.registerObserver(new DataChannel.Observer() {
            @Override public void onBufferedAmountChange(long amount) { }
            @Override public void onStateChange() {
                if (transfer.channel.state() == DataChannel.State.CLOSED && !transfer.complete) {
                    transfer.cancelled = true;
                    closeTransfer(transfer);
                }
            }
            @Override public void onMessage(DataChannel.Buffer buffer) {
                try {
                    if (buffer.binary) {
                        if (transfer.output == null) throw new IllegalStateException("File metadata was not received.");
                        byte[] bytes = new byte[buffer.data.remaining()];
                        buffer.data.get(bytes);
                        transfer.received += bytes.length;
                        if (transfer.received > transfer.size) {
                            throw new IllegalStateException("The received file exceeded its declared size.");
                        }
                        transfer.output.write(bytes);
                    } else {
                        JSONObject message = new JSONObject(StandardCharsets.UTF_8.decode(buffer.data).toString());
                        if ("FILE_START".equals(message.optString("type"))) startReceiving(transfer, message);
                        if ("FILE_CANCEL".equals(message.optString("type"))) {
                            transfer.cancelled = true;
                            closeTransfer(transfer);
                            return;
                        }
                        if ("FILE_END".equals(message.optString("type"))) finishReceiving(transfer);
                    }
                } catch (Exception error) {
                listener.onError("Could not receive/save the file: "
                        + (error.getMessage() == null ? "unknown error" : error.getMessage()));
                    closeTransfer(transfer);
                }
            }
        });
    }

    private void writeFile(Transfer transfer) {
        try (InputStream input = context.getContentResolver().openInputStream(transfer.uri)) {
            if (input == null) throw new IllegalStateException("Could not open the selected file.");
            sendText(transfer, new JSONObject().put("type", "FILE_START")
                    .put("name", transfer.name).put("size", transfer.size).put("mimeType", transfer.mime));
            byte[] bytes = new byte[CHUNK_SIZE];
            int count;
            long sent = 0;
            long startedAt = System.currentTimeMillis();
            while ((count = input.read(bytes)) != -1) {
                if (transfer.cancelled) throw new InterruptedException("Transfer cancelled.");
                waitForChannelBuffer(transfer.channel);
                if (transfer.cancelled) throw new InterruptedException("Transfer cancelled.");
                ByteBuffer chunk = ByteBuffer.allocateDirect(count);
                chunk.put(bytes, 0, count).flip();
                if (!transfer.channel.send(new DataChannel.Buffer(chunk, true))) {
                    throw new IllegalStateException("The peer-to-peer channel rejected a file chunk.");
                }
                sent += count;
                long elapsed = Math.max(1, System.currentTimeMillis() - startedAt);
                long bytesPerSecond = sent * 1000L / elapsed;
                long remainingSeconds = bytesPerSecond <= 0 ? 0 : (transfer.size - sent) / bytesPerSecond;
                listener.onStatus("Sending " + Math.round(sent * 100.0 / Math.max(1, transfer.size))
                        + "% · " + formatRate(bytesPerSecond) + " · " + remainingSeconds + "s left");
            }
            sendText(transfer, new JSONObject().put("type", "FILE_END"));
            waitForChannelDrain(transfer.channel);
            listener.onStatus("File sent.");
        } catch (Exception error) {
            if (!transfer.cancelled) {
                listener.onError("File transfer failed while sending: "
                        + (error.getMessage() == null ? "unknown error" : error.getMessage()));
            }
        } finally {
            closeTransfer(transfer);
        }
    }

    private void waitForChannelBuffer(DataChannel channel) throws InterruptedException {
        while (channel.state() == DataChannel.State.OPEN && channel.bufferedAmount() > 1024 * 1024) {
            Thread.sleep(10);
        }
        if (channel.state() != DataChannel.State.OPEN) throw new IllegalStateException("The peer-to-peer connection closed.");
    }

    private static String formatRate(long bytesPerSecond){
        if(bytesPerSecond<1024)return bytesPerSecond+" B/s";
        if(bytesPerSecond<1024*1024)return (bytesPerSecond/1024)+" KB/s";
        return (bytesPerSecond/(1024*1024))+" MB/s";
    }

    private void sendCancel(Transfer transfer) {
        if (transfer.channel == null || transfer.channel.state() != DataChannel.State.OPEN) return;
        try {
            sendText(transfer, new JSONObject().put("type", "FILE_CANCEL"));
        } catch (Exception ignored) {
            // Closing the data channel below is the fallback cancellation signal.
        }
    }

    private void waitForChannelDrain(DataChannel channel) throws InterruptedException {
        long deadline = System.currentTimeMillis() + 15000;
        while (channel.state() == DataChannel.State.OPEN
                && channel.bufferedAmount() > 0
                && System.currentTimeMillis() < deadline) {
            Thread.sleep(10);
        }
        if (channel.state() != DataChannel.State.OPEN || channel.bufferedAmount() > 0) {
            throw new IllegalStateException("The file transfer did not finish sending.");
        }
    }

    private void sendText(Transfer transfer, JSONObject message) {
        ByteBuffer bytes = StandardCharsets.UTF_8.encode(message.toString());
        if (!transfer.channel.send(new DataChannel.Buffer(bytes, false))) {
            throw new IllegalStateException("The peer-to-peer channel rejected a message.");
        }
    }

    private void startReceiving(Transfer transfer, JSONObject metadata) throws Exception {
        transfer.name = metadata.getString("name");
        transfer.mime = metadata.optString("mimeType", "application/octet-stream");
        transfer.size = metadata.optLong("size", -1);
        if (transfer.size < 0 || transfer.size > MAX_FILE_SIZE) {
            throw new IllegalStateException("Files must be 5 GB or smaller.");
        }
        String fileName = safeName(transfer.name);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ContentValues values = new ContentValues();
            values.put(MediaStore.MediaColumns.DISPLAY_NAME, fileName);
            values.put(MediaStore.MediaColumns.MIME_TYPE, transfer.mime);
            values.put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/SyncSphere");
            values.put(MediaStore.MediaColumns.IS_PENDING, 1);
            transfer.destination = context.getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values);
            if (transfer.destination == null) throw new IllegalStateException("Could not create a file in Downloads.");
            transfer.output = context.getContentResolver().openOutputStream(transfer.destination);
        } else {
            if (context.checkSelfPermission(android.Manifest.permission.WRITE_EXTERNAL_STORAGE)
                    != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                throw new IllegalStateException("Allow storage access so SyncSphere can save files to Downloads.");
            }
            File directory = new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                    "SyncSphere");
            if (!directory.exists() && !directory.mkdirs()) {
                throw new IllegalStateException("Could not create the Downloads/SyncSphere folder.");
            }
            transfer.legacyFile = uniqueFile(directory, fileName);
            transfer.output = new FileOutputStream(transfer.legacyFile);
        }
        if (transfer.output == null) throw new IllegalStateException("Could not write the received file.");
    }

    private void finishReceiving(Transfer transfer) throws Exception {
        if (transfer.received != transfer.size) throw new IllegalStateException("The received file was incomplete.");
        transfer.output.close();
        transfer.output = null;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ContentValues complete = new ContentValues();
            complete.put(MediaStore.MediaColumns.IS_PENDING, 0);
            context.getContentResolver().update(transfer.destination, complete, null, null);
        } else {
            MediaScannerConnection.scanFile(context, new String[]{transfer.legacyFile.getAbsolutePath()},
                    new String[]{transfer.mime}, null);
        }
        transfer.complete = true;
        listener.onReceived(transfer.name, "Downloads/SyncSphere/" + safeName(transfer.name));
        closeTransfer(transfer);
    }

    private void closeTransfer(Transfer transfer) {
        if (transfer.closed) return;
        transfer.closed = true;
        transfers.remove(transfer.id);
        if (transfer.output != null) {
            try { transfer.output.close(); } catch (Exception error) {
                listener.onError("Could not close the partially received file.");
            }
            transfer.output = null;
        }
        if (transfer.destination != null && !transfer.complete) {
            context.getContentResolver().delete(transfer.destination, null, null);
        }
        if (transfer.legacyFile != null && !transfer.complete) {
            transfer.legacyFile.delete();
        }
        if (transfer.channel != null) transfer.channel.close();
        if (transfer.peer != null) transfer.peer.close();
    }

    void close() {
        for (Transfer transfer : transfers.values()) closeTransfer(transfer);
        signaling.close();
        factory.dispose();
    }

    static synchronized void initialize(Context context) {
        if (factoryInitialized) return;
        PeerConnectionFactory.initialize(PeerConnectionFactory.InitializationOptions
                .builder(context.getApplicationContext()).createInitializationOptions());
        factoryInitialized = true;
    }

    private String fileName(Uri uri) throws Exception {
        try (Cursor cursor = context.getContentResolver().query(uri,
                new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (cursor != null && cursor.moveToFirst()) {
                int column = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if (column >= 0) return cursor.getString(column);
            }
        }
        throw new IllegalStateException("Could not read the selected file name.");
    }

    private long fileSize(Uri uri) {
        try (Cursor cursor = context.getContentResolver().query(uri,
                new String[]{OpenableColumns.SIZE}, null, null, null)) {
            if (cursor != null && cursor.moveToFirst()) {
                int column = cursor.getColumnIndex(OpenableColumns.SIZE);
                if (column >= 0 && !cursor.isNull(column)) return cursor.getLong(column);
            }
        }
        return -1;
    }

    private static String safeName(String name) {
        String safe = name.replace('\\', '/').replaceAll("^.*/", "").trim();
        if (safe.isEmpty() || ".".equals(safe) || "..".equals(safe)) {
            throw new IllegalArgumentException("The received file name is invalid.");
        }
        return safe;
    }

    private static File uniqueFile(File directory, String name) throws Exception {
        File candidate = new File(directory, name);
        int suffix = 1;
        int dot = name.lastIndexOf('.');
        String base = dot > 0 ? name.substring(0, dot) : name;
        String extension = dot > 0 ? name.substring(dot) : "";
        while (candidate.exists()) candidate = new File(directory, base + " (" + suffix++ + ")" + extension);
        if (!candidate.createNewFile()) throw new IllegalStateException("Could not create a file in Downloads.");
        return candidate;
    }

    private static SessionDescription description(JSONObject payload) throws Exception {
        JSONObject value = payload.getJSONObject("description");
        return new SessionDescription(SessionDescription.Type.fromCanonicalForm(value.getString("type")),
                value.getString("sdp"));
    }

    private static final class Transfer {
        final String id;
        Uri uri;
        String name;
        String mime;
        long size;
        PeerConnection peer;
        DataChannel channel;
        OutputStream output;
        Uri destination;
        boolean sending;
        boolean signalSent;
        boolean complete;
        boolean closed;
        volatile boolean cancelled;
        boolean answerApplying;
        String offerType;
        String remoteId;
        File legacyFile;
        long received;
        Transfer(String id) { this.id = id; }
    }

    private abstract static class SdpObserverAdapter implements SdpObserver {
        @Override public void onCreateSuccess(SessionDescription description) { }
        @Override public void onSetSuccess() { }
        @Override public void onCreateFailure(String error) { }
        @Override public void onSetFailure(String error) { }
    }
}
