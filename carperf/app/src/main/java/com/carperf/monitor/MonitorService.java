package com.carperf.monitor;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.BatteryManager;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.provider.Settings;
import android.util.Log;

import androidx.core.app.NotificationCompat;
import androidx.core.content.ContextCompat;

import com.carperf.R;
import com.carperf.data.MetricsStore;
import com.carperf.model.AppSample;
import com.carperf.model.MetricSnapshot;
import com.carperf.overlay.OverlayController;
import com.carperf.ui.MainActivity;
import com.carperf.util.Formatters;
import com.carperf.util.Prefs;

import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

/** 常驻前台服务：定时采样、落库、告警判定与悬浮窗同步。 */
public class MonitorService extends Service {

    private static final String TAG = "CarPerf";
    public static final String ACTION_RECONFIG = "com.carperf.monitor.action.RECONFIG";
    private static final String CHANNEL_ID = "carperf_monitor";
    private static final int NOTIF_ID = 1001;

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private ScheduledExecutorService scheduler;
    private ScheduledFuture<?> sampleFuture;
    private ExecutorService appExecutor;
    private volatile boolean appCollecting = false;
    private long lastAppCollectTs = 0;
    private static final long APP_USAGE_INTERVAL_MS = 5000L;
    private volatile int intervalMs = 1000;
    private Sampler sampler;
    private AppUsageCollector appCollector;
    private MetricsStore store;
    private Prefs prefs;
    private OverlayController overlay;
    private volatile long currentSessionId = -1;
    private volatile MetricSnapshot latest;
    private int tick = 0;
    private boolean tempAlert = false;
    private boolean memAlert = false;
    private boolean batteryRegistered = false;
    private PowerManager.WakeLock wakeLock;

    private final BroadcastReceiver batteryReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (intent != null && Intent.ACTION_BATTERY_CHANGED.equals(intent.getAction())) {
                applyBatteryIntent(intent);
            }
        }
    };

    public static void start(Context context) {
        try {
            ContextCompat.startForegroundService(context, new Intent(context, MonitorService.class));
        } catch (Exception ignored) {
        }
    }

    public static void reconfig(Context context) {
        try {
            Intent i = new Intent(context, MonitorService.class);
            i.setAction(ACTION_RECONFIG);
            ContextCompat.startForegroundService(context, i);
        } catch (Exception ignored) {
        }
    }

    /** 应用退到后台且没有录制/悬浮窗任务时停止服务。 */
    public static void stopIfIdle(Context context) {
        Prefs p = Prefs.get(context);
        boolean overlayActive = p.overlayEnabled() && Settings.canDrawOverlays(context);
        if (!p.recording() && !overlayActive) {
            try {
                context.stopService(new Intent(context, MonitorService.class));
            } catch (Exception ignored) {
            }
        }
    }

    @Override
    public void onCreate() {
        super.onCreate();
        prefs = Prefs.get(this);
        store = MetricsStore.get(this);
        sampler = new Sampler(this);
        appCollector = new AppUsageCollector(this);
        appExecutor = Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, "carperf-app-usage");
            t.setDaemon(true);
            return t;
        });
        intervalMs = normalizeInterval(prefs.samplingIntervalMs());
        overlay = new OverlayController(this);

        createChannel();
        startForeground(NOTIF_ID, buildNotification(null));

        try {
            Intent sticky = ContextCompat.registerReceiver(this, batteryReceiver,
                    new IntentFilter(Intent.ACTION_BATTERY_CHANGED), ContextCompat.RECEIVER_EXPORTED);
            if (sticky != null) {
                applyBatteryIntent(sticky);
            }
            batteryRegistered = true;
        } catch (Exception ignored) {
        }

        // 进程异常退出可能留下未闭合会话，先收口
        store.closeOpenSessions();

        scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "carperf-sampler");
            t.setDaemon(true);
            return t;
        });
        scheduleSampling();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        reconcile();
        boolean keep = prefs.recording() || (prefs.overlayEnabled() && Settings.canDrawOverlays(this));
        return keep ? START_STICKY : START_NOT_STICKY;
    }

    private void scheduleSampling() {
        if (sampleFuture != null) {
            sampleFuture.cancel(false);
        }
        if (scheduler != null && !scheduler.isShutdown()) {
            sampleFuture = scheduler.scheduleAtFixedRate(this::sampleOnce, 0, intervalMs, TimeUnit.MILLISECONDS);
        }
    }

    /** 读取偏好后同步会话、采样间隔、悬浮窗与通知。 */
    private void reconcile() {
        int wanted = normalizeInterval(prefs.samplingIntervalMs());
        if (wanted != intervalMs) {
            intervalMs = wanted;
            scheduleSampling();
        }

        boolean rec = prefs.recording();
        if (rec && currentSessionId <= 0) {
            long id = store.createSession(System.currentTimeMillis(), intervalMs);
            if (id > 0) {
                currentSessionId = id;
                lastAppCollectTs = 0;
                if (appCollector != null) {
                    appCollector.reset();
                }
            }
        } else if (!rec && currentSessionId > 0) {
            store.endSession(currentSessionId, System.currentTimeMillis());
            currentSessionId = -1;
        }

        // 录制期间持有 Partial WakeLock，避免息屏后采样被休眠打断；12 小时自动释放兜底
        if (rec && wakeLock == null) {
            try {
                PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
                if (pm != null) {
                    wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "CarPerf:record");
                    wakeLock.setReferenceCounted(false);
                    wakeLock.acquire(12 * 60 * 60 * 1000L);
                }
            } catch (Exception ignored) {
            }
        } else if (!rec && wakeLock != null) {
            try {
                wakeLock.release();
            } catch (Exception ignored) {
            }
            wakeLock = null;
        }

        overlay.reconcile();
        mainHandler.post(() -> updateNotification(latest));
        store.cleanupAsync(prefs.retentionDays());
    }

    private void sampleOnce() {
        try {
            MetricSnapshot s = sampler.collect();
            latest = s;
            store.publish(s);

            long sid = currentSessionId;
            if (sid > 0 && prefs.recording()) {
                store.recordSampleAsync(sid, s);
                maybeCollectAppUsage(sid, s);
            }
            checkAlerts(s);

            int t = tick++;
            if (t % 5 == 0) {
                mainHandler.post(() -> updateNotification(latest));
            }
            if (t > 0 && t % 1800 == 0) {
                store.cleanupAsync(prefs.retentionDays());
            }
        } catch (Throwable t) {
            Log.w(TAG, "sample failed", t);
        }
    }

    private void maybeCollectAppUsage(long sessionId, MetricSnapshot s) {
        long elapsed = SystemClock.elapsedRealtime();
        if (elapsed - lastAppCollectTs < APP_USAGE_INTERVAL_MS || appCollecting) {
            return;
        }
        lastAppCollectTs = elapsed;
        final int cores = s.coreCount > 0 ? s.coreCount : Runtime.getRuntime().availableProcessors();
        appCollecting = true;
        try {
            appExecutor.execute(() -> {
                try {
                    long now = System.currentTimeMillis();
                    List<AppSample> apps = appCollector.collect(now, cores);
                    if (apps != null && !apps.isEmpty()) {
                        store.recordAppUsageAsync(sessionId, now, apps);
                    }
                } catch (Throwable ignored) {
                } finally {
                    appCollecting = false;
                }
            });
        } catch (Throwable t) {
            appCollecting = false;
        }
    }

    private void checkAlerts(MetricSnapshot s) {
        long sid = currentSessionId > 0 ? currentSessionId : 0;

        float temp = s.cpuTemp >= 0f ? s.cpuTemp : s.battTemp;
        float tTh = prefs.tempThreshold();
        if (temp >= 0f) {
            if (!tempAlert && temp >= tTh) {
                tempAlert = true;
                int level = temp >= tTh + 8f ? 2 : 1;
                store.addEventAsync(sid, "TEMP_HIGH", level,
                        "SoC 温度 " + Math.round(temp) + "°C，超过阈值 " + Math.round(tTh) + "°C");
            } else if (tempAlert && temp <= tTh - 4f) {
                tempAlert = false;
                store.addEventAsync(sid, "TEMP_RECOVER", 0,
                        "温度回落至 " + Math.round(temp) + "°C，告警解除");
            }
        }

        float mem = s.memPct;
        float mTh = prefs.memThreshold();
        if (mem >= 0f) {
            if (!memAlert && mem >= mTh) {
                memAlert = true;
                store.addEventAsync(sid, "MEM_HIGH", 1,
                        "内存占用 " + Math.round(mem) + "%，超过阈值 " + Math.round(mTh) + "%");
            } else if (memAlert && mem <= mTh - 3f) {
                memAlert = false;
                store.addEventAsync(sid, "MEM_RECOVER", 0,
                        "内存回落至 " + Math.round(mem) + "%，告警解除");
            }
        }
    }

    private void applyBatteryIntent(Intent intent) {
        boolean present = intent.getBooleanExtra(BatteryManager.EXTRA_PRESENT, true);
        int level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
        int scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100);
        int temp = intent.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, -1);
        int voltage = intent.getIntExtra(BatteryManager.EXTRA_VOLTAGE, -1);
        int status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, 0);
        sampler.updateBattery(BatteryParser.parse(level, scale, temp, voltage, status, present));
    }

    private static int normalizeInterval(int ms) {
        if (ms == 2000 || ms == 5000) {
            return ms;
        }
        return 1000;
    }

    private void createChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationManager nm = getSystemService(NotificationManager.class);
            if (nm != null && nm.getNotificationChannel(CHANNEL_ID) == null) {
                NotificationChannel ch = new NotificationChannel(CHANNEL_ID,
                        getString(R.string.channel_name), NotificationManager.IMPORTANCE_LOW);
                ch.setDescription(getString(R.string.channel_desc));
                ch.setShowBadge(false);
                nm.createNotificationChannel(ch);
            }
        }
    }

    private Notification buildNotification(MetricSnapshot s) {
        Intent open = new Intent(this, MainActivity.class);
        open.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent pi = PendingIntent.getActivity(this, 0, open,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        String title = prefs.recording() ? "CarPerf 正在记录性能" : "CarPerf 正在监控";
        String text;
        if (s == null) {
            text = "等待采集数据…";
        } else {
            StringBuilder sb = new StringBuilder();
            sb.append("CPU ").append(Formatters.pct(s.cpuPct));
            sb.append(" · 内存 ").append(Formatters.pct(s.memPct));
            float t = s.primaryTemp();
            if (t >= 0f) {
                sb.append(" · ").append(Math.round(t)).append("°C");
            }
            sb.append(prefs.recording() ? " · 后台记录中" : " · 点击查看仪表盘");
            text = sb.toString();
        }
        return new NotificationCompat.Builder(this, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_stat_monitor)
                .setContentTitle(title)
                .setContentText(text)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setCategory(NotificationCompat.CATEGORY_SERVICE)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .setContentIntent(pi)
                .build();
    }

    private void updateNotification(MetricSnapshot s) {
        try {
            NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null) {
                nm.notify(NOTIF_ID, buildNotification(s));
            }
        } catch (Exception ignored) {
        }
    }

    @Override
    public void onDestroy() {
        if (sampleFuture != null) {
            sampleFuture.cancel(false);
        }
        if (scheduler != null) {
            scheduler.shutdownNow();
        }
        if (appExecutor != null) {
            appExecutor.shutdownNow();
        }
        if (currentSessionId > 0) {
            store.endSession(currentSessionId, System.currentTimeMillis());
            currentSessionId = -1;
        }
        if (overlay != null) {
            overlay.hide();
        }
        if (wakeLock != null) {
            try {
                wakeLock.release();
            } catch (Exception ignored) {
            }
            wakeLock = null;
        }
        if (batteryRegistered) {
            try {
                unregisterReceiver(batteryReceiver);
            } catch (Exception ignored) {
            }
            batteryRegistered = false;
        }
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
