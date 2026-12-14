package com.syncsphere.android;

import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioPlaybackCaptureConfiguration;
import android.media.AudioRecord;
import android.media.projection.MediaProjection;
import android.os.Build;

import java.util.Arrays;

final class ScreenAudioCapture {
    private static final int SAMPLE_RATE = 48000;
    private static final int CHANNEL_COUNT = 2;
    private static final int FRAME_MILLIS = 20;
    private static final int FRAME_BYTES = SAMPLE_RATE * FRAME_MILLIS / 1000 * CHANNEL_COUNT * 2;

    interface Listener {
        void onPcmFrame(byte[] frame);
    }

    private final Listener listener;
    private AudioRecord audioRecord;
    private Thread captureThread;
    private volatile boolean running;

    ScreenAudioCapture(Listener listener) {
        this.listener = listener;
    }

    boolean start(MediaProjection projection) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q || projection == null) return false;
        try {
            AudioFormat format = new AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(SAMPLE_RATE)
                    .setChannelMask(AudioFormat.CHANNEL_IN_STEREO)
                    .build();
            AudioPlaybackCaptureConfiguration playback =
                    new AudioPlaybackCaptureConfiguration.Builder(projection)
                            .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
                            .addMatchingUsage(AudioAttributes.USAGE_GAME)
                            .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
                            .build();
            int minimumBuffer = AudioRecord.getMinBufferSize(
                    SAMPLE_RATE, AudioFormat.CHANNEL_IN_STEREO, AudioFormat.ENCODING_PCM_16BIT);
            if (minimumBuffer <= 0) return false;
            audioRecord = new AudioRecord.Builder()
                    .setAudioFormat(format)
                    .setAudioPlaybackCaptureConfig(playback)
                    .setBufferSizeInBytes(Math.max(minimumBuffer * 2, FRAME_BYTES * 4))
                    .build();
            if (audioRecord.getState() != AudioRecord.STATE_INITIALIZED) {
                stop();
                return false;
            }
            audioRecord.startRecording();
            if (audioRecord.getRecordingState() != AudioRecord.RECORDSTATE_RECORDING) {
                stop();
                return false;
            }
            running = true;
            captureThread = new Thread(this::captureLoop, "SyncSphereScreenAudio");
            captureThread.start();
            return true;
        } catch (RuntimeException error) {
            stop();
            return false;
        }
    }

    private void captureLoop() {
        byte[] frame = new byte[FRAME_BYTES];
        while (running && audioRecord != null) {
            int offset = 0;
            while (running && offset < frame.length) {
                int read = audioRecord.read(frame, offset, frame.length - offset, AudioRecord.READ_BLOCKING);
                if (read <= 0) {
                    running = false;
                    break;
                }
                offset += read;
            }
            if (running && offset == frame.length) listener.onPcmFrame(Arrays.copyOf(frame, frame.length));
        }
    }

    void stop() {
        running = false;
        AudioRecord currentRecord = audioRecord;
        if (currentRecord != null) {
            try {
                currentRecord.stop();
            } catch (RuntimeException ignored) {
                // The recorder may already be stopped by the platform.
            }
            currentRecord.release();
            audioRecord = null;
        }
        Thread currentThread = captureThread;
        captureThread = null;
        if (currentThread != null && currentThread != Thread.currentThread()) {
            try {
                currentThread.join(500);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            }
        }
    }
}
