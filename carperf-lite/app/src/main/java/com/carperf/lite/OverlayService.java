package com.carperf.lite;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.os.Looper;

import androidx.annotation.Nullable;
import androidx.core.app.NotificationCompat;
import androidx.core.content.ContextCompat;

import com.carperf.model.MetricSnapshot;
import com.carperf.monitor.BatteryParser;
import com.carperf.monitor.Sampler;
import com.carperf.util.Prefs;

/** 精简版前台服务：只负责 1 秒采样的整机性能并喂给悬浮窗，不落库、不做应用统计。 */
public class OverlayService extends Service {

    public static final String ACTION_SYNC = "com.carperf.lite.action.SYNC";
    private static final String CHANNEL_ID = "carperf_lite_overlay";
    private static final int NOTIF_ID = 1001;

    private Prefs prefs;
    private Sampler sampler;
    private OverlayController controller;
    private HandlerThread sampleThread;
    private Handler sampleHandler;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private volatile boolean running = false;

    private final Runnable sampleTask = new Runnable() {
        @Override
        public void run() {
            if (!running) {
                return;
            }
            final MetricSnapshot snapshot = sampler.collect();
            mainHandler.post(() -> {
                if (running && controller != null) {
                    controller.updateSnapshot(snapshot);
                }
            });
            if (running && sampleHandler != null) {
                int seconds = prefs == null ? 2 : prefs.refreshIntervalSec();
                sampleHandler.postDelayed(this, Math.max(1, Math.min(5, seconds)) * 1000L);
            }
        }
    };

    private final BroadcastReceiver batteryReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (sampler != null) {
                sampler.updateBattery(parseBattery(intent));
            }
        }
    };

    public static void sync(Context context) {
        Intent intent = new Intent(context, OverlayService.class).setAction(ACTION_SYNC);
        try {
            context.startService(intent);
        } catch (Exception ignored) {
        }
    }

    public static void stop(Context context) {
        try {
            context.stopService(new Intent(context, OverlayService.class));
        } catch (Exception ignored) {
        }
    }

    @Override
    public void onCreate() {
        super.onCreate();
        createChannel();
        Notification notification = buildNotification();
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(NOTIF_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
        } else {
            startForeground(NOTIF_ID, notification);
        }
        prefs = Prefs.get(this);
        sampler = new Sampler(getApplicationContext());
        controller = new OverlayController(this);

        try {
            IntentFilter filter = new IntentFilter(Intent.ACTION_BATTERY_CHANGED);
            ContextCompat.registerReceiver(this, batteryReceiver, filter, ContextCompat.RECEIVER_EXPORTED);
            Intent sticky = registerReceiver(null, filter);
            if (sticky != null) {
                sampler.updateBattery(parseBattery(sticky));
            }
        } catch (Throwable ignored) {
        }

        sampleThread = new HandlerThread("carperf-lite-sample");
        sampleThread.start();
        sampleHandler = new Handler(sampleThread.getLooper());
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (controller != null) {
            controller.reconcile();
        }
        if (!running) {
            running = true;
            if (sampleHandler != null) {
                sampleHandler.post(sampleTask);
            }
        }
        return START_STICKY;
    }

    @Nullable
    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public void onDestroy() {
        running = false;
        if (sampleHandler != null) {
            sampleHandler.removeCallbacksAndMessages(null);
        }
        if (sampleThread != null) {
            sampleThread.quitSafely();
        }
        try {
            unregisterReceiver(batteryReceiver);
        } catch (Throwable ignored) {
        }
        if (controller != null) {
            controller.hide();
        }
        mainHandler.removeCallbacksAndMessages(null);
        super.onDestroy();
    }

    private Sampler.BatteryInfo parseBattery(Intent intent) {
        int level = intent.getIntExtra("level", 0);
        int scale = intent.getIntExtra("scale", 100);
        int tempTenths = intent.getIntExtra("temperature", -1);
        int voltage = intent.getIntExtra("voltage", 0);
        int status = intent.getIntExtra("status", 0);
        boolean present = intent.getBooleanExtra("present", false);
        return BatteryParser.parse(level, scale, tempTenths, voltage, status, present);
    }

    private void createChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationManager nm = getSystemService(NotificationManager.class);
            if (nm != null && nm.getNotificationChannel(CHANNEL_ID) == null) {
                NotificationChannel channel = new NotificationChannel(CHANNEL_ID,
                        "悬浮窗服务", NotificationManager.IMPORTANCE_LOW);
                channel.setShowBadge(false);
                channel.setDescription("保持车机性能显示悬浮窗持续刷新");
                nm.createNotificationChannel(channel);
            }
        }
    }

    private Notification buildNotification() {
        Intent open = new Intent(this, MainActivity.class);
        open.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        int piFlags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= 23) {
            piFlags |= PendingIntent.FLAG_IMMUTABLE;
        }
        PendingIntent pi = PendingIntent.getActivity(this, 0, open, piFlags);
        return new NotificationCompat.Builder(this, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_stat_monitor)
                .setContentTitle("车机性能显示")
                .setContentText("悬浮窗正在刷新（点击回到设置）")
                .setOngoing(true)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .setContentIntent(pi)
                .build();
    }
}
