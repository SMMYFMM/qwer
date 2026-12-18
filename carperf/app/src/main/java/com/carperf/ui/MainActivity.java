package com.carperf.ui;

import android.Manifest;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.provider.Settings;
import android.util.TypedValue;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.FileProvider;

import com.carperf.R;
import com.carperf.data.MetricsStore;
import com.carperf.model.MetricSnapshot;
import com.carperf.monitor.AppUsageCollector;
import com.carperf.monitor.LocalAdbAuthorizer;
import com.carperf.monitor.LocalAdbClient;
import com.carperf.monitor.MonitorService;
import com.carperf.util.CsvExporter;
import com.carperf.util.Formatters;
import com.carperf.util.Prefs;
import com.carperf.util.SystemInfo;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import java.io.File;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** 单 Activity + 左侧导航：实时监控 / 历史记录 / 设置。 */
public class MainActivity extends AppCompatActivity implements MetricsStore.Listener {

    private static final int REQ_STORAGE = 100;
    private static final int REQ_NOTIFY = 101;

    private static final String[] TITLES = {"实时监控", "历史记录", "设置"};
    private static final String[] SUBTITLES = {"LIVE TELEMETRY", "HISTORY & INSIGHTS", "PREFERENCES & SYSTEM"};

    private Prefs prefs;
    private MetricsStore store;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ExecutorService ioExecutor = Executors.newSingleThreadExecutor();

    private View navLive;
    private View navHistory;
    private View navSettings;
    private ImageView iconLive;
    private ImageView iconHistory;
    private ImageView iconSettings;
    private ImageView iconOverlayChip;
    private TextView labelLive;
    private TextView labelHistory;
    private TextView labelSettings;
    private TextView tvTitle;
    private TextView tvSubtitle;
    private TextView tvOverlayChip;
    private TextView tvRecordStatus;
    private TextView btnRecord;
    private TextView tvRailStatus;
    private LinearLayout chipOverlay;
    private LinearLayout chipRecordStatus;
    private View recordDot;
    private ViewGroup content;

    private DashboardPanel dashboard;
    private HistoryPanel history;
    private SettingsPanel settings;

    private int currentTab = -1;
    private boolean overlayPermissionPending = false;
    private boolean storagePermissionPending = false;
    private long pendingExportStart = 0;
    private long pendingExportEnd = 0;

    @Override
    protected void attachBaseContext(Context newBase) {
        Context ctx = newBase;
        try {
            android.content.SharedPreferences sp =
                    newBase.getSharedPreferences("carperf_prefs", Context.MODE_PRIVATE);
            int scale;
            if (sp.contains("ui_scale")) {
                scale = sp.getInt("ui_scale", 100);
            } else {
                // 与 Prefs 的首次启动默认策略保持一致，避免首启与次启缩放不一致
                int dpi = newBase.getResources().getDisplayMetrics().densityDpi;
                scale = dpi <= 170 ? 125 : (dpi >= 300 ? 80 : 100);
            }
            if (scale != 100 && scale >= 60 && scale <= 180) {
                Configuration cfg = new Configuration(newBase.getResources().getConfiguration());
                cfg.densityDpi = Math.max(120, Math.round(cfg.densityDpi * scale / 100f));
                ctx = newBase.createConfigurationContext(cfg);
            }
        } catch (Throwable ignored) {
        }
        super.attachBaseContext(ctx);
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = Prefs.get(this);
        store = MetricsStore.get(this);
        setContentView(R.layout.activity_main);

        bindViews();
        setupNav();
        setupPanels();
        setupTopBar();
        selectTab(0);
        updateSamplingLabel();
        refreshTopBar();

        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, REQ_NOTIFY);
        }
    }

    private void bindViews() {
        navLive = findViewById(R.id.nav_live);
        navHistory = findViewById(R.id.nav_history);
        navSettings = findViewById(R.id.nav_settings);
        iconLive = findViewById(R.id.icon_live);
        iconHistory = findViewById(R.id.icon_history);
        iconSettings = findViewById(R.id.icon_settings);
        labelLive = findViewById(R.id.label_live);
        labelHistory = findViewById(R.id.label_history);
        labelSettings = findViewById(R.id.label_settings);
        tvTitle = findViewById(R.id.tv_title);
        tvSubtitle = findViewById(R.id.tv_subtitle);
        tvOverlayChip = findViewById(R.id.tv_overlay_chip);
        iconOverlayChip = findViewById(R.id.icon_overlay_chip);
        tvRecordStatus = findViewById(R.id.tv_record_status);
        btnRecord = findViewById(R.id.btn_record);
        tvRailStatus = findViewById(R.id.tv_rail_status);
        chipOverlay = findViewById(R.id.chip_overlay);
        chipRecordStatus = findViewById(R.id.chip_record_status);
        recordDot = findViewById(R.id.view_record_dot);
        content = findViewById(R.id.content);
    }

    private void setupNav() {
        navLive.setOnClickListener(v -> selectTab(0));
        navHistory.setOnClickListener(v -> selectTab(1));
        navSettings.setOnClickListener(v -> selectTab(2));
    }

    private void setupPanels() {
        dashboard = new DashboardPanel(this, content, prefs);
        history = new HistoryPanel(this, content, prefs, new HistoryPanel.Host() {
            @Override
            public void onExportRequested(long startTs, long endTs) {
                handleExport(startTs, endTs);
            }

            @Override
            public void onToast(String message) {
                toast(message);
            }
        });
        settings = new SettingsPanel(this, content, prefs, new SettingsPanel.Host() {
            @Override
            public void onConfigChanged() {
                MonitorService.start(MainActivity.this);
                MonitorService.reconfig(MainActivity.this);
                refreshTopBar();
                updateSamplingLabel();
                if (currentTab == 1) {
                    history.forceReload();
                }
                settings.updatePreview(store.getLastSnapshot(), store.getHistoryCopy());
            }

            @Override
            public void requestOverlayPermission() {
                MainActivity.this.requestOverlayPermission();
            }

            @Override
            public void requestNotificationPermission() {
                MainActivity.this.requestNotificationPermission();
            }

            @Override
            public void requestStoragePermission() {
                MainActivity.this.requestStoragePermission();
            }

            @Override
            public void requestBatteryOptimization() {
                MainActivity.this.requestBatteryOptimization();
            }

            @Override
            public void openAppDetails() {
                MainActivity.this.openAppDetails();
            }

            @Override
            public void onClearDataRequested() {
                confirmClearData();
            }

            @Override
            public void onUiScaleChanged() {
                toast("界面缩放已保存，正在重建界面…");
                recreate();
            }

            @Override
            public void onLocalAdbAuthRequested() {
                startLocalAdbAuth();
            }

            @Override
            public void onToast(String message) {
                toast(message);
            }
        });
    }

    private void setupTopBar() {
        chipOverlay.setOnClickListener(v -> toggleOverlayFromTopBar());
        btnRecord.setOnClickListener(v -> toggleRecording());
    }

    private void selectTab(int index) {
        if (index == currentTab) {
            return;
        }
        if (currentTab == 1 && history != null) {
            history.onHidden();
        }
        currentTab = index;
        if (dashboard != null) {
            dashboard.getView().setVisibility(index == 0 ? View.VISIBLE : View.GONE);
            history.getView().setVisibility(index == 1 ? View.VISIBLE : View.GONE);
            settings.getView().setVisibility(index == 2 ? View.VISIBLE : View.GONE);
        }
        tvTitle.setText(TITLES[index]);
        tvSubtitle.setText(SUBTITLES[index]);
        updateNavStates();
        if (index == 0 && dashboard != null) {
            MetricSnapshot s = store.getLastSnapshot();
            if (s != null) {
                dashboard.update(s, store.getHistoryCopy());
            }
        } else if (index == 1) {
            history.onShown();
        } else if (index == 2) {
            settings.onShown();
        }
    }

    private void updateNavStates() {
        styleNavItem(navLive, iconLive, labelLive, currentTab == 0);
        styleNavItem(navHistory, iconHistory, labelHistory, currentTab == 1);
        styleNavItem(navSettings, iconSettings, labelSettings, currentTab == 2);
    }

    private void styleNavItem(View item, ImageView icon, TextView label, boolean active) {
        int color = getColor(active ? R.color.cyan_bright : R.color.text_dim);
        icon.setColorFilter(color);
        label.setTextColor(color);
        label.setTypeface(Typeface.create("sans-serif", active ? Typeface.BOLD : Typeface.NORMAL));
        if (active) {
            item.setBackgroundResource(R.drawable.bg_nav_active);
        } else {
            TypedValue tv = new TypedValue();
            getTheme().resolveAttribute(android.R.attr.selectableItemBackground, tv, true);
            item.setBackgroundResource(tv.resourceId);
        }
    }

    private void updateSamplingLabel() {
        String status = "采样 " + (prefs.samplingIntervalMs() / 1000) + "s\nv" + SystemInfo.appVersion(this);
        tvRailStatus.setText(status);
    }

    private void refreshTopBar() {
        boolean overlayActive = prefs.overlayEnabled() && Settings.canDrawOverlays(this);
        chipOverlay.setBackgroundResource(overlayActive ? R.drawable.bg_chip_active : R.drawable.bg_chip);
        tvOverlayChip.setText(overlayActive ? "悬浮窗 开" : "悬浮窗 关");
        int overlayColor = getColor(overlayActive ? R.color.cyan_bright : R.color.text_dim);
        tvOverlayChip.setTextColor(overlayColor);
        iconOverlayChip.setColorFilter(overlayColor);

        boolean rec = prefs.recording();
        btnRecord.setText(rec ? "停止记录" : "开始记录");
        btnRecord.setBackgroundResource(rec ? R.drawable.bg_button_danger : R.drawable.bg_button_primary);
        btnRecord.setTextColor(getColor(rec ? R.color.danger : R.color.cyan_dark));
        chipRecordStatus.setBackgroundResource(rec ? R.drawable.bg_chip_record : R.drawable.bg_chip);
        recordDot.setBackgroundResource(rec ? R.drawable.bg_dot_red : R.drawable.bg_dot_dim);
        tvRecordStatus.setTextColor(getColor(rec ? R.color.text : R.color.text_dim));
        updateRecordStatus();
    }

    private void updateRecordStatus() {
        if (!prefs.recording()) {
            tvRecordStatus.setText("未记录");
            return;
        }
        long start = store.getActiveSessionStartTs();
        long elapsed = start > 0 ? Math.max(0, System.currentTimeMillis() - start) : 0;
        tvRecordStatus.setText("记录中 " + Formatters.duration(elapsed));
    }

    private void toggleRecording() {
        boolean target = !prefs.recording();
        prefs.setRecording(target);
        MonitorService.start(this);
        MonitorService.reconfig(this);
        refreshTopBar();
        if (currentTab == 1) {
            history.forceReload();
        }
        if (currentTab == 2) {
            settings.updatePreview(store.getLastSnapshot(), store.getHistoryCopy());
        }
        toast(target ? "开始记录 · 采样间隔 " + (prefs.samplingIntervalMs() / 1000) + " 秒" : "已停止记录");
    }

    private void toggleOverlayFromTopBar() {
        boolean active = prefs.overlayEnabled() && Settings.canDrawOverlays(this);
        if (active) {
            prefs.setOverlayEnabled(false);
            MonitorService.reconfig(this);
            refreshTopBar();
            if (currentTab == 2) {
                settings.refreshAll();
            }
            toast("悬浮窗已关闭");
        } else {
            requestOverlayPermission();
        }
    }

    private void requestOverlayPermission() {
        if (Settings.canDrawOverlays(this)) {
            prefs.setOverlayEnabled(true);
            MonitorService.start(this);
            MonitorService.reconfig(this);
            refreshTopBar();
            if (currentTab == 2) {
                settings.refreshAll();
            }
            toast("悬浮窗已开启");
            return;
        }
        overlayPermissionPending = true;
        try {
            Intent intent = new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:" + getPackageName()));
            startActivity(intent);
        } catch (Exception e) {
            overlayPermissionPending = false;
            showOverlayAdbDialog();
        }
    }

    private void showOverlayAdbDialog() {
        final String cmd = "adb shell appops set " + getPackageName() + " SYSTEM_ALERT_WINDOW allow";
        new MaterialAlertDialogBuilder(this)
                .setTitle("开启悬浮窗权限")
                .setMessage("当前系统未提供悬浮窗授权页面。\n请用 ADB 执行以下命令后重新打开悬浮窗：\n\n" + cmd)
                .setPositiveButton("复制命令", (d, w) -> {
                    copyToClipboard(cmd);
                    toast("命令已复制");
                })
                .setNegativeButton("关闭", null)
                .show();
    }

    private void requestNotificationPermission() {
        if (Build.VERSION.SDK_INT < 33) {
            return;
        }
        if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) {
            toast("通知权限已授权");
            return;
        }
        requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, REQ_NOTIFY);
    }

    private void requestStoragePermission() {
        if (Build.VERSION.SDK_INT > 28) {
            toast("当前系统无需存储权限即可导出");
            return;
        }
        if (checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED) {
            toast("存储权限已授权");
            return;
        }
        requestPermissions(new String[]{Manifest.permission.WRITE_EXTERNAL_STORAGE}, REQ_STORAGE);
    }

    private void requestBatteryOptimization() {
        try {
            PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
            if (pm != null && pm.isIgnoringBatteryOptimizations(getPackageName())) {
                toast("已在电池优化白名单中");
                return;
            }
            startActivity(new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                    Uri.parse("package:" + getPackageName())));
        } catch (Exception e) {
            try {
                startActivity(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS));
            } catch (Exception e2) {
                toast("无法打开电池优化设置");
            }
        }
    }

    private void openAppDetails() {
        try {
            startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.parse("package:" + getPackageName())));
        } catch (Exception e) {
            toast("无法打开应用详情");
        }
    }

    private void startLocalAdbAuth() {
        final java.util.concurrent.atomic.AtomicBoolean cancelled =
                new java.util.concurrent.atomic.AtomicBoolean(false);
        final AlertDialog[] dialogRef = new AlertDialog[1];
        dialogRef[0] = new MaterialAlertDialogBuilder(this)
                .setTitle("本机 ADB 一键授权")
                .setMessage("正在连接本机无线 ADB（127.0.0.1:5555）…\n\n若车机弹出「允许 USB 调试吗？」，请勾选「始终允许」并点击确定。")
                .setNegativeButton("取消", (d, w) -> cancelled.set(true))
                .show();
        final Context appCtx = getApplicationContext();
        Thread worker = new Thread(() -> {
            LocalAdbClient.Result result = LocalAdbAuthorizer.authorizeAll(appCtx,
                    () -> runOnUiThread(() -> {
                        if (dialogRef[0] != null && dialogRef[0].isShowing()) {
                            dialogRef[0].setMessage("已向车机请求 ADB 授权。\n\n请在系统弹窗中勾选「始终允许」并点击确定，完成后会自动授予全部权限。");
                        }
                    }),
                    cancelled::get);
            runOnUiThread(() -> onLocalAdbAuthFinished(result));
        }, "carperf-local-adb");
        worker.setDaemon(true);
        worker.start();
    }

    private void onLocalAdbAuthFinished(LocalAdbClient.Result result) {
        if (isFinishing() || isDestroyed()) {
            return;
        }
        if ("CANCELLED".equals(result.errorCode)) {
            toast("已取消本机授权");
            return;
        }
        if (!result.ok) {
            String msg;
            if ("CONNECT_FAILED".equals(result.errorCode)) {
                msg = result.errorMessage + "\n\n请确认：\n1. 车机开发者选项已开启 USB 调试，并开启“无线 ADB / ADB 网络调试”（默认端口 5555）；\n2. 车机已连接 Wi-Fi 或热点并可正常使用。";
            } else if ("AUTH_TIMEOUT".equals(result.errorCode) || "AUTH_FAILED".equals(result.errorCode)) {
                msg = result.errorMessage + "\n\n若没有看到系统授权弹窗，请解锁车机屏幕后重试；也可以复制设置页的 ADB 命令在电脑上执行。";
            } else {
                msg = "授权失败：" + result.errorMessage;
            }
            new MaterialAlertDialogBuilder(this)
                    .setTitle("本机授权未完成")
                    .setMessage(msg)
                    .setPositiveButton("好的", null)
                    .show();
            return;
        }
        boolean overlay = Settings.canDrawOverlays(this);
        boolean usage = AppUsageCollector.hasUsageAccess(this);
        boolean dump = AppUsageCollector.hasDumpPermission(this);
        if (overlay) {
            prefs.setOverlayEnabled(true);
            MonitorService.start(this);
            MonitorService.reconfig(this);
        }
        refreshTopBar();
        if (settings != null) {
            settings.refreshAll();
        }
        StringBuilder sb = new StringBuilder();
        sb.append("本机 ADB 命令已执行。\n\n");
        sb.append("悬浮窗权限：").append(overlay ? "已授权" : "未授权").append('\n');
        sb.append("应用占用（前台/流量）：").append(usage ? "已授权" : "未授权").append('\n');
        sb.append("应用占用（CPU/内存）：").append(dump ? "已授权" : "未授权").append('\n');
        if (result.output != null && !result.output.trim().isEmpty()) {
            sb.append("\n命令输出：\n").append(shortText(result.output.trim()));
        }
        boolean allOk = overlay && usage && dump;
        if (allOk) {
            sb.append("\n\n全部授权完成，重新开始录制即可看到应用占用排行。");
        } else {
            sb.append("\n\n部分权限未生效：可重启 CarPerf 后再次查看，或复制设置页的 ADB 命令在电脑上执行。");
        }
        new MaterialAlertDialogBuilder(this)
                .setTitle(allOk ? "本机授权完成" : "本机授权部分完成")
                .setMessage(sb.toString())
                .setPositiveButton("好的", null)
                .show();
    }

    private static String shortText(String text) {
        if (text == null) {
            return "";
        }
        String t = text.trim();
        if (t.length() > 500) {
            t = t.substring(0, 500) + "…";
        }
        return t;
    }

    private void confirmClearData() {
        new MaterialAlertDialogBuilder(this)
                .setTitle("清空历史数据")
                .setMessage("将删除全部采样、录制会话与告警事件，且无法恢复。")
                .setPositiveButton("清空", (d, w) -> store.clearAllAsync(() -> {
                    toast("历史数据已清空");
                    history.forceReload();
                    if (settings != null) {
                        settings.refreshPermissionStates();
                        settings.refreshDiagnostics();
                    }
                }))
                .setNegativeButton("取消", null)
                .show();
    }

    private void handleExport(long startTs, long endTs) {
        if (Build.VERSION.SDK_INT <= 28
                && checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) {
            storagePermissionPending = true;
            pendingExportStart = startTs;
            pendingExportEnd = endTs;
            requestPermissions(new String[]{Manifest.permission.WRITE_EXTERNAL_STORAGE}, REQ_STORAGE);
            return;
        }
        doExport(startTs, endTs);
    }

    private void doExport(long startTs, long endTs) {
        toast("正在导出 CSV…");
        final Context appCtx = getApplicationContext();
        ioExecutor.execute(() -> {
            try {
                File file = CsvExporter.export(appCtx, startTs, endTs);
                runOnUiThread(() -> {
                    if (!isFinishing() && !isDestroyed()) {
                        showExportResult(file);
                    }
                });
            } catch (Throwable t) {
                runOnUiThread(() -> toast("导出失败: " + t.getMessage()));
            }
        });
    }

    private void showExportResult(File file) {
        String path = file.getAbsolutePath();
        new MaterialAlertDialogBuilder(this)
                .setTitle("导出完成")
                .setMessage(path + "\n\n文件大小: " + Formatters.fileSize(file.length()))
                .setPositiveButton("分享", (d, w) -> shareFile(file))
                .setNeutralButton("复制路径", (d, w) -> {
                    copyToClipboard(path);
                    toast("路径已复制");
                })
                .setNegativeButton("关闭", null)
                .show();
    }

    private void shareFile(File file) {
        try {
            Uri uri = FileProvider.getUriForFile(this, getPackageName() + ".files", file);
            Intent send = new Intent(Intent.ACTION_SEND);
            send.setType("text/csv");
            send.putExtra(Intent.EXTRA_STREAM, uri);
            send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(Intent.createChooser(send, "分享 CSV"));
        } catch (Exception e) {
            toast("没有可用的分享应用，文件已保存在 " + file.getAbsolutePath());
        }
    }

    private void copyToClipboard(String text) {
        try {
            ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null) {
                cm.setPrimaryClip(ClipData.newPlainText("CarPerf", text));
            }
        } catch (Exception ignored) {
        }
    }

    private void toast(String message) {
        if (message != null) {
            android.widget.Toast.makeText(this, message, android.widget.Toast.LENGTH_SHORT).show();
        }
    }

    // ---------------- 生命周期 ----------------

    @Override
    protected void onStart() {
        super.onStart();
        MonitorService.start(this);
        store.addListener(this);
        if (currentTab == 1) {
            history.onShown();
        } else if (currentTab == 2) {
            settings.onShown();
        } else if (currentTab == 0) {
            MetricSnapshot s = store.getLastSnapshot();
            if (s != null) {
                dashboard.update(s, store.getHistoryCopy());
            }
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        handlePendingPermissions();
        refreshTopBar();
        if (currentTab == 2 && settings != null) {
            settings.refreshPermissionStates();
        }
    }

    private void handlePendingPermissions() {
        if (overlayPermissionPending) {
            overlayPermissionPending = false;
            if (Settings.canDrawOverlays(this)) {
                prefs.setOverlayEnabled(true);
                MonitorService.start(this);
                MonitorService.reconfig(this);
                if (settings != null) {
                    settings.refreshAll();
                }
                toast("悬浮窗已开启");
            } else {
                toast("尚未获得悬浮窗权限，可用 ADB 命令授权");
            }
        }
        if (storagePermissionPending) {
            storagePermissionPending = false;
            if (Build.VERSION.SDK_INT <= 28
                    && checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED) {
                if (pendingExportEnd > pendingExportStart) {
                    doExport(pendingExportStart, pendingExportEnd);
                }
            } else {
                toast("需要存储权限才能导出到公共目录");
            }
        }
    }

    @Override
    protected void onStop() {
        super.onStop();
        store.removeListener(this);
        if (history != null) {
            history.onHidden();
        }
        MonitorService.stopIfIdle(this);
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        selectTab(0);
    }

    @Override
    public void onBackPressed() {
        if (currentTab != 0) {
            selectTab(0);
        } else {
            super.onBackPressed();
        }
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        store.removeListener(this);
        if (history != null) {
            history.destroy();
        }
        ioExecutor.shutdownNow();
        handler.removeCallbacksAndMessages(null);
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, @NonNull String[] permissions,
                                           @NonNull int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_STORAGE) {
            boolean granted = grantResults.length > 0
                    && grantResults[0] == PackageManager.PERMISSION_GRANTED;
            boolean pending = storagePermissionPending;
            storagePermissionPending = false;
            if (pending && granted) {
                doExport(pendingExportStart, pendingExportEnd);
            } else if (pending) {
                toast("未获得存储权限，无法导出到公共目录");
            }
            if (settings != null) {
                settings.refreshPermissionStates();
            }
        } else if (requestCode == REQ_NOTIFY) {
            if (grantResults.length > 0 && grantResults[0] != PackageManager.PERMISSION_GRANTED) {
                toast("通知权限被拒绝，可能看不到前台服务通知");
            }
            if (settings != null) {
                settings.refreshPermissionStates();
            }
        }
    }

    // ---------------- 实时数据回调 ----------------

    @Override
    public void onSnapshot(MetricSnapshot snapshot, List<MetricSnapshot> historyList) {
        if (currentTab == 0 && dashboard != null) {
            dashboard.update(snapshot, historyList);
        } else if (currentTab == 2 && settings != null) {
            settings.updatePreview(snapshot, historyList);
        }
        if (prefs.recording()) {
            updateRecordStatus();
        }
    }
}
