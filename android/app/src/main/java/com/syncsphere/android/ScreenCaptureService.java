package com.syncsphere.android;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.hardware.display.DisplayManager;
import android.media.projection.MediaProjection;
import android.os.Binder;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.util.DisplayMetrics;
import android.view.Display;
import android.view.Surface;
import android.view.WindowManager;

import androidx.core.app.ServiceCompat;

import org.webrtc.EglBase;
import org.webrtc.ScreenCapturerAndroid;
import org.webrtc.SurfaceTextureHelper;
import org.webrtc.VideoSource;

public class ScreenCaptureService extends Service {
    private static final String CHANNEL_ID = "syncsphere_screen_capture";
    private static final int NOTIFICATION_ID = 1001;
    private static final int MAX_CAPTURE_LONG_EDGE = 1280;
    private static final int CAPTURE_FPS = 30;
    private final IBinder binder = new LocalBinder();
    private SurfaceTextureHelper surfaceTextureHelper;
    private ScreenCapturerAndroid capturer;
    private DisplayManager displayManager;
    private boolean captureStarted;
    private int captureWidth;
    private int captureHeight;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final Runnable refreshCaptureFormat = () -> {
        if (!captureStarted || capturer == null) return;
        int[] captureSize = getCaptureSize();
        if (captureSize[0] == captureWidth && captureSize[1] == captureHeight) return;
        captureWidth = captureSize[0];
        captureHeight = captureSize[1];
        capturer.changeCaptureFormat(captureWidth, captureHeight, CAPTURE_FPS);
    };
    private final DisplayManager.DisplayListener displayListener = new DisplayManager.DisplayListener() {
        @Override
        public void onDisplayAdded(int displayId) {
        }

        @Override
        public void onDisplayRemoved(int displayId) {
        }

        @Override
        public void onDisplayChanged(int displayId) {
            if (captureStarted && displayId == Display.DEFAULT_DISPLAY && capturer != null) {
                // Wait for Android to finish applying the new rotation before reading metrics.
                mainHandler.removeCallbacks(refreshCaptureFormat);
                mainHandler.postDelayed(refreshCaptureFormat, 250);
            }
        }
    };

    public final class LocalBinder extends Binder {
        public ScreenCaptureService getService() {
            return ScreenCaptureService.this;
        }
    }

    @Override
    public void onCreate() {
        super.onCreate();
        createNotificationChannel();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        startAsForegroundService();
        return START_NOT_STICKY;
    }

    @Override
    public IBinder onBind(Intent intent) {
        return binder;
    }

    public void startCapture(Intent permissionData, VideoSource videoSource,
            EglBase.Context eglContext,
            Runnable onProjectionStopped) {
        startAsForegroundService();

        surfaceTextureHelper = SurfaceTextureHelper.create(
                "SyncSphereCapture", eglContext);
        capturer = new ScreenCapturerAndroid(permissionData, new MediaProjection.Callback() {
            @Override
            public void onStop() {
                captureStarted = false;
                new Handler(Looper.getMainLooper()).post(onProjectionStopped);
                stopCapture();
            }
        });
        capturer.initialize(surfaceTextureHelper, this, videoSource.getCapturerObserver());
        try {
            int[] captureSize = getCaptureSize();
            capturer.startCapture(captureSize[0], captureSize[1], CAPTURE_FPS);
            captureStarted = true;
            captureWidth = captureSize[0];
            captureHeight = captureSize[1];
            displayManager = (DisplayManager) getSystemService(DISPLAY_SERVICE);
            if (displayManager != null) {
                displayManager.registerDisplayListener(displayListener, new Handler(Looper.getMainLooper()));
            }
        } catch (RuntimeException e) {
            releaseCaptureResources();
            stopForeground(STOP_FOREGROUND_REMOVE);
            stopSelf();
            throw e;
        }
    }

    public MediaProjection getMediaProjection() {
        return capturer == null ? null : capturer.getMediaProjection();
    }

    @SuppressWarnings("deprecation")
    private int[] getCaptureSize() {
        DisplayMetrics metrics = new DisplayMetrics();
        WindowManager windowManager = (WindowManager) getSystemService(WINDOW_SERVICE);
        Display display = windowManager.getDefaultDisplay();
        display.getRealMetrics(metrics);
        boolean landscape = display.getRotation() == Surface.ROTATION_90
                || display.getRotation() == Surface.ROTATION_270;
        if (landscape != (metrics.widthPixels >= metrics.heightPixels)) {
            int width = metrics.widthPixels;
            metrics.widthPixels = metrics.heightPixels;
            metrics.heightPixels = width;
        }
        float scale = Math.min(1f, MAX_CAPTURE_LONG_EDGE
                / (float) Math.max(metrics.widthPixels, metrics.heightPixels));
        int width = Math.max(2, (int) (metrics.widthPixels * scale) & ~1);
        int height = Math.max(2, (int) (metrics.heightPixels * scale) & ~1);
        return new int[] { width, height };
    }

    public void stopCapture() {
        try {
            mainHandler.removeCallbacks(refreshCaptureFormat);
            releaseCaptureResources();
        } finally {
            stopForeground(STOP_FOREGROUND_REMOVE);
            stopSelf();
        }
    }

    private void startAsForegroundService() {
        int serviceType = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
                ? ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
                : 0;
        ServiceCompat.startForeground(
                this, NOTIFICATION_ID, createNotification(), serviceType);
    }

    private Notification createNotification() {
        return new Notification.Builder(this, CHANNEL_ID)
                .setSmallIcon(android.R.drawable.ic_menu_camera)
                .setContentTitle("SyncSphere screen sharing")
                .setContentText("Your screen is being shared with the paired device.")
                .setOngoing(true)
                .build();
    }

    private void createNotificationChannel() {
        NotificationChannel channel = new NotificationChannel(
                CHANNEL_ID,
                "Screen sharing",
                NotificationManager.IMPORTANCE_LOW);
        NotificationManager manager = getSystemService(NotificationManager.class);
        manager.createNotificationChannel(channel);
    }

    private void releaseCaptureResources() {
        mainHandler.removeCallbacks(refreshCaptureFormat);
        if (displayManager != null) {
            displayManager.unregisterDisplayListener(displayListener);
            displayManager = null;
        }
        if (capturer != null) {
            try {
                if (captureStarted) {
                    capturer.stopCapture();
                }
            } finally {
                captureStarted = false;
                capturer.dispose();
                capturer = null;
            }
        }
        if (surfaceTextureHelper != null) {
            surfaceTextureHelper.dispose();
            surfaceTextureHelper = null;
        }
    }

    @Override
    public void onDestroy() {
        releaseCaptureResources();
        super.onDestroy();
    }
}
