package com.grarak.kerneladiutor.services.monitor;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.provider.Settings;
import android.view.Gravity;
import android.view.WindowManager;
import android.widget.TextView;

import com.grarak.kerneladiutor.R;
import com.grarak.kerneladiutor.utils.NotificationId;
import com.grarak.kerneladiutor.utils.kernel.gpu.PerformanceSample;
import com.grarak.kerneladiutor.utils.kernel.gpu.SurfaceFlingerUpscaler;

import java.util.Locale;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

public final class PerformanceOverlay extends Service {
    private static final String CHANNEL = "performance_overlay";
    private static final String STOP = "stop_performance_overlay";
    private static volatile boolean running;

    private final Handler main = new Handler(Looper.getMainLooper());
    private final PerformanceSample.FrameReader frameReader = new PerformanceSample.FrameReader();
    private ScheduledExecutorService worker;
    private WindowManager windows;
    private TextView overlay;
    private PerformanceSample previous;
    private long nextScalerRead;
    private SurfaceFlingerUpscaler.Mode scaler;

    public static boolean isRunning() {
        return running;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && STOP.equals(intent.getAction())) {
            stopSelf();
            return START_NOT_STICKY;
        }
        if (worker != null) return START_NOT_STICKY;
        if (!Settings.canDrawOverlays(this)) {
            stopSelf();
            return START_NOT_STICKY;
        }

        NotificationManager notifications = getSystemService(NotificationManager.class);
        notifications.createNotificationChannel(new NotificationChannel(CHANNEL,
                getString(R.string.performance_overlay), NotificationManager.IMPORTANCE_LOW));
        PendingIntent stop = PendingIntent.getService(this, 0,
                new Intent(this, PerformanceOverlay.class).setAction(STOP),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Notification notification = new Notification.Builder(this, CHANNEL)
                .setSmallIcon(android.R.drawable.ic_menu_info_details)
                .setContentTitle(getString(R.string.performance_overlay))
                .setOngoing(true)
                .addAction(new Notification.Action.Builder(null, getString(R.string.performance_overlay_stop), stop).build())
                .build();
        startForeground(NotificationId.PERFORMANCE_OVERLAY, notification);

        windows = getSystemService(WindowManager.class);
        try {
            addOverlay();
        } catch (SecurityException | WindowManager.BadTokenException e) {
            overlay = null;
            stopSelf();
            return START_NOT_STICKY;
        }

        running = true;
        worker = Executors.newSingleThreadScheduledExecutor();
        worker.scheduleWithFixedDelay(this::sample, 0, 1, TimeUnit.SECONDS);
        return START_NOT_STICKY;
    }

    private void addOverlay() {
        overlay = new TextView(this);
        overlay.setText(R.string.performance_overlay_waiting);
        overlay.setTextColor(Color.WHITE);
        overlay.setTextSize(11);
        overlay.setTypeface(Typeface.MONOSPACE);
        overlay.setIncludeFontPadding(false);
        overlay.setPadding(dp(6), dp(4), dp(6), dp(4));
        GradientDrawable background = new GradientDrawable();
        background.setColor(Color.BLACK);
        background.setCornerRadius(dp(5));
        overlay.setBackground(background);
        WindowManager.LayoutParams params = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE | WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
                PixelFormat.TRANSLUCENT);
        params.gravity = Gravity.TOP | Gravity.LEFT;
        params.x = dp(6);
        params.y = dp(6);
        // Keep touches passing through the single overlay on Android 12 and later.
        params.alpha = 0.75f;
        params.setTitle(getString(R.string.performance_overlay));
        windows.addView(overlay, params);
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private void sample() {
        if (!getSystemService(PowerManager.class).isInteractive()) {
            previous = null;
            nextScalerRead = 0;
            frameReader.read(null);
            return;
        }
        PerformanceSample current = PerformanceSample.read();
        PerformanceSample.Frames frames = frameReader.read(current.packageName);
        String top = frames == null ? getString(R.string.performance_overlay_no_frames)
                : frames.fps == 0 ? getString(R.string.performance_overlay_static)
                : getString(R.string.performance_overlay_frames, frames.fps, frames.averageMs);
        long now = SystemClock.elapsedRealtime();
        if (now >= nextScalerRead) {
            scaler = SurfaceFlingerUpscaler.readMode();
            nextScalerRead = now + 3000;
        }
        String scalerLine = scaler == null ? "" : "\n" + getString(R.string.performance_overlay_scaler,
                getString(scaler == SurfaceFlingerUpscaler.Mode.GSR1
                        ? R.string.sf_upscaler_gsr1 : R.string.sf_upscaler_off));
        String result = top + scalerLine + "\n" + getString(R.string.performance_overlay_big,
                formatted(current.bigMHz), formatted(current.cpuLoad(previous, true)))
                + "\n" + getString(R.string.performance_overlay_little,
                formatted(current.littleMHz), formatted(current.cpuLoad(previous, false)))
                + "\n" + getString(R.string.performance_overlay_gpu,
                formatted(current.gpuMHz), formatted(current.gpuLoad))
                + "\n" + getString(R.string.performance_overlay_memory,
                memory(current.ramTotal, current.ramAvailable), memory(current.swapTotal, current.swapFree));
        previous = current;
        main.post(() -> {
            if (overlay != null) overlay.setText(result);
        });
    }

    private String formatted(long value) {
        return value < 0 ? getString(R.string.performance_overlay_missing) : Long.toString(value);
    }

    private String memory(long total, long free) {
        if (total < 0 || free < 0 || free > total) return getString(R.string.performance_overlay_missing);
        return String.format(Locale.US, "%d/%d MiB", (total - free) / 1024, total / 1024);
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public void onDestroy() {
        running = false;
        if (worker != null) worker.shutdownNow();
        main.removeCallbacksAndMessages(null);
        if (overlay != null) {
            windows.removeViewImmediate(overlay);
            overlay = null;
        }
        stopForeground(true);
        super.onDestroy();
    }
}
