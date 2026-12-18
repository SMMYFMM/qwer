package com.carperf.ui;

import android.Manifest;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.PowerManager;
import android.provider.Settings;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import com.carperf.R;
import com.carperf.data.MetricsStore;
import com.carperf.model.MetricSnapshot;
import com.carperf.overlay.OverlayView;
import com.carperf.util.Formatters;
import com.carperf.util.Prefs;
import com.carperf.util.SystemInfo;
import com.carperf.widget.SegmentedControl;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** 设置面板：采集、悬浮窗、告警、权限、设备诊断。 */
public class SettingsPanel {

    public interface Host {
        void onConfigChanged();

        void requestOverlayPermission();

        void requestNotificationPermission();

        void requestStoragePermission();

        void requestBatteryOptimization();

        void openAppDetails();

        void onClearDataRequested();

        void onUiScaleChanged();

        void onLocalAdbAuthRequested();

        void onToast(String message);
    }

    private static final int[] INTERVALS = {1000, 2000, 5000};
    private static final int[] RETENTIONS = {1, 3, 7, 30};
    private static final int[] UI_SCALES = {80, 100, 110, 125, 150};

    private final Context ctx;
    private final Prefs prefs;
    private final Host host;
    private final MetricsStore store;
    private final View root;

    private final SegmentedControl segInterval;
    private final SegmentedControl segRetention;
    private final SegmentedControl segUiScale;
    private final SegmentedControl segStyle;
    private final View swBoot;
    private final View swOverlay;
    private final View swCoreLoads;
    private final View swNet;
    private final View swLock;
    private final com.google.android.material.slider.Slider sliderAlpha;
    private final com.google.android.material.slider.Slider sliderScale;
    private final com.google.android.material.slider.Slider sliderTemp;
    private final com.google.android.material.slider.Slider sliderMem;
    private final TextView tvAlpha;
    private final TextView tvScale;
    private final TextView tvTemp;
    private final TextView tvMem;
    private final OverlayView preview;
    private final TextView tvStorageUsage;
    private final TextView btnClear;
    private final TextView tvAdb;
    private final TextView tvDiagnostics;
    private final TextView btnLocalAdb;
    private final TextView btnCopyAdb;
    private final TextView btnCopyDiag;
    private final TextView btnPermOverlay;
    private final TextView btnPermNotify;
    private final TextView btnPermStorage;
    private final TextView btnPermBattery;
    private final TextView btnPermAutostart;
    private final View dotPermOverlay;
    private final View dotPermNotify;
    private final View dotPermStorage;
    private final View dotPermBattery;
    private final View dotPermAutostart;
    private final View rowPermNotify;
    private final View rowPermStorage;

    private boolean loading = true;
    private String diagnosticText = "";
    private String adbCommands = "";

    public SettingsPanel(Context context, ViewGroup container, Prefs prefs, Host host) {
        this.ctx = context;
        this.prefs = prefs;
        this.host = host;
        this.store = MetricsStore.get(context);
        root = LayoutInflater.from(context).inflate(R.layout.panel_settings, container, false);
        container.addView(root);

        segInterval = root.findViewById(R.id.seg_interval);
        segRetention = root.findViewById(R.id.seg_retention);
        segUiScale = root.findViewById(R.id.seg_ui_scale);
        segStyle = root.findViewById(R.id.seg_overlay_style);
        swBoot = root.findViewById(R.id.sw_boot);
        swOverlay = root.findViewById(R.id.sw_overlay);
        swCoreLoads = root.findViewById(R.id.sw_spark);
        swNet = root.findViewById(R.id.sw_net);
        swLock = root.findViewById(R.id.sw_lock);
        sliderAlpha = root.findViewById(R.id.slider_alpha);
        sliderScale = root.findViewById(R.id.slider_scale);
        sliderTemp = root.findViewById(R.id.slider_temp);
        sliderMem = root.findViewById(R.id.slider_mem);
        tvAlpha = root.findViewById(R.id.tv_alpha_value);
        tvScale = root.findViewById(R.id.tv_scale_value);
        tvTemp = root.findViewById(R.id.tv_temp_value);
        tvMem = root.findViewById(R.id.tv_mem_value);
        preview = root.findViewById(R.id.overlay_preview);
        tvStorageUsage = root.findViewById(R.id.tv_storage_usage);
        btnClear = root.findViewById(R.id.btn_clear);
        tvAdb = root.findViewById(R.id.tv_adb_commands);
        tvDiagnostics = root.findViewById(R.id.tv_diagnostics);
        btnLocalAdb = root.findViewById(R.id.btn_local_adb);
        btnCopyAdb = root.findViewById(R.id.btn_copy_adb);
        btnCopyDiag = root.findViewById(R.id.btn_copy_diag);
        btnPermOverlay = root.findViewById(R.id.btn_perm_overlay);
        btnPermNotify = root.findViewById(R.id.btn_perm_notify);
        btnPermStorage = root.findViewById(R.id.btn_perm_storage);
        btnPermBattery = root.findViewById(R.id.btn_perm_battery);
        btnPermAutostart = root.findViewById(R.id.btn_perm_autostart);
        dotPermOverlay = root.findViewById(R.id.dot_perm_overlay);
        dotPermNotify = root.findViewById(R.id.dot_perm_notify);
        dotPermStorage = root.findViewById(R.id.dot_perm_storage);
        dotPermBattery = root.findViewById(R.id.dot_perm_battery);
        dotPermAutostart = root.findViewById(R.id.dot_perm_autostart);
        rowPermNotify = root.findViewById(R.id.row_perm_notify);
        rowPermStorage = root.findViewById(R.id.row_perm_storage);

        setupOptions();
        setupListeners();
        adbCommands = buildAdbCommands();
        tvAdb.setText(adbCommands);
    }

    public View getView() {
        return root;
    }

    public void onShown() {
        refreshAll();
    }

    public void refreshAll() {
        loadState();
        refreshPermissionStates();
        refreshDiagnostics();
        updatePreview(store.getLastSnapshot(), store.getHistoryCopy());
    }

    private void setupOptions() {
        segInterval.setOptions(new String[]{"1 秒", "2 秒", "5 秒"});
        segRetention.setOptions(new String[]{"1 天", "3 天", "7 天", "30 天"});
        segUiScale.setOptions(new String[]{"80%", "100%", "110%", "125%", "150%"});
        segStyle.setOptions(new String[]{"极简条", "胶囊", "仪表盘"});
        if (Build.VERSION.SDK_INT < 33) {
            rowPermNotify.setVisibility(View.GONE);
        }
        if (Build.VERSION.SDK_INT > 28) {
            rowPermStorage.setVisibility(View.GONE);
        }
        dotPermAutostart.setBackgroundResource(R.drawable.bg_dot_amber);
    }

    private void setupListeners() {
        segInterval.setOnSelectListener(i -> {
            if (loading) {
                return;
            }
            prefs.setSamplingIntervalMs(INTERVALS[i]);
            host.onConfigChanged();
        });
        segRetention.setOnSelectListener(i -> {
            if (loading) {
                return;
            }
            prefs.setRetentionDays(RETENTIONS[i]);
            host.onConfigChanged();
            tvStorageUsage.setText(storageUsageText());
        });
        segUiScale.setOnSelectListener(i -> {
            if (loading) {
                return;
            }
            prefs.setUiScalePercent(UI_SCALES[i]);
            host.onUiScaleChanged();
        });
        segStyle.setOnSelectListener(i -> {
            if (loading) {
                return;
            }
            prefs.setOverlayStyle(i);
            preview.setStyle(i);
            host.onConfigChanged();
        });

        swBoot.setOnClickListener(v -> {
            if (loading) {
                return;
            }
            prefs.setAutoRecordOnBoot(((android.widget.CompoundButton) swBoot).isChecked());
            host.onConfigChanged();
        });

        swOverlay.setOnClickListener(v -> {
            if (loading) {
                return;
            }
            boolean checked = ((android.widget.CompoundButton) swOverlay).isChecked();
            if (checked && !Settings.canDrawOverlays(ctx)) {
                ((android.widget.CompoundButton) swOverlay).setChecked(false);
                host.requestOverlayPermission();
                return;
            }
            prefs.setOverlayEnabled(checked);
            host.onConfigChanged();
            updatePreview(store.getLastSnapshot(), store.getHistoryCopy());
        });

        swCoreLoads.setOnClickListener(v -> {
            if (loading) {
                return;
            }
            boolean checked = ((android.widget.CompoundButton) swCoreLoads).isChecked();
            prefs.setOverlayShowCoreLoads(checked);
            preview.setShowCoreLoads(checked);
            host.onConfigChanged();
        });

        swNet.setOnClickListener(v -> {
            if (loading) {
                return;
            }
            boolean checked = ((android.widget.CompoundButton) swNet).isChecked();
            prefs.setOverlayShowNet(checked);
            preview.setShowNet(checked);
            host.onConfigChanged();
        });

        swLock.setOnClickListener(v -> {
            if (loading) {
                return;
            }
            prefs.setOverlayLocked(((android.widget.CompoundButton) swLock).isChecked());
            host.onConfigChanged();
        });

        sliderAlpha.addOnChangeListener((slider, value, fromUser) -> {
            tvAlpha.setText(Math.round(value) + "%");
            preview.setAlpha(Math.max(0.3f, Math.min(1f, value / 100f)));
        });
        sliderAlpha.addOnSliderTouchListener(new com.google.android.material.slider.Slider.OnSliderTouchListener() {
            @Override
            public void onStartTrackingTouch(com.google.android.material.slider.Slider slider) {
            }

            @Override
            public void onStopTrackingTouch(com.google.android.material.slider.Slider slider) {
                prefs.setOverlayAlphaPercent(Math.round(slider.getValue()));
                host.onConfigChanged();
            }
        });

        sliderScale.addOnChangeListener((slider, value, fromUser) -> tvScale.setText(Math.round(value) + "%"));
        sliderScale.addOnSliderTouchListener(new com.google.android.material.slider.Slider.OnSliderTouchListener() {
            @Override
            public void onStartTrackingTouch(com.google.android.material.slider.Slider slider) {
            }

            @Override
            public void onStopTrackingTouch(com.google.android.material.slider.Slider slider) {
                prefs.setOverlayScalePercent(Math.round(slider.getValue()));
                host.onConfigChanged();
            }
        });

        sliderTemp.addOnChangeListener((slider, value, fromUser) -> {
            tvTemp.setText(Math.round(value) + "°C");
            preview.setThresholds(value, sliderMem.getValue());
        });
        sliderTemp.addOnSliderTouchListener(new com.google.android.material.slider.Slider.OnSliderTouchListener() {
            @Override
            public void onStartTrackingTouch(com.google.android.material.slider.Slider slider) {
            }

            @Override
            public void onStopTrackingTouch(com.google.android.material.slider.Slider slider) {
                prefs.setTempThreshold(slider.getValue());
                host.onConfigChanged();
            }
        });

        sliderMem.addOnChangeListener((slider, value, fromUser) -> {
            tvMem.setText(Math.round(value) + "%");
            preview.setThresholds(sliderTemp.getValue(), value);
        });
        sliderMem.addOnSliderTouchListener(new com.google.android.material.slider.Slider.OnSliderTouchListener() {
            @Override
            public void onStartTrackingTouch(com.google.android.material.slider.Slider slider) {
            }

            @Override
            public void onStopTrackingTouch(com.google.android.material.slider.Slider slider) {
                prefs.setMemThreshold(slider.getValue());
                host.onConfigChanged();
            }
        });

        btnClear.setOnClickListener(v -> host.onClearDataRequested());
        btnPermOverlay.setOnClickListener(v -> host.requestOverlayPermission());
        btnPermNotify.setOnClickListener(v -> host.requestNotificationPermission());
        btnPermStorage.setOnClickListener(v -> host.requestStoragePermission());
        btnPermBattery.setOnClickListener(v -> host.requestBatteryOptimization());
        btnPermAutostart.setOnClickListener(v -> host.openAppDetails());
        btnLocalAdb.setOnClickListener(v -> host.onLocalAdbAuthRequested());
        btnCopyAdb.setOnClickListener(v -> copyText(adbCommands, "ADB 命令已复制"));
        btnCopyDiag.setOnClickListener(v -> copyText(diagnosticText, "诊断信息已复制"));
    }

    private void loadState() {
        loading = true;
        segInterval.setSelectedIndex(indexOf(INTERVALS, prefs.samplingIntervalMs(), 0));
        segRetention.setSelectedIndex(indexOf(RETENTIONS, prefs.retentionDays(), 1));
        segUiScale.setSelectedIndex(indexOf(UI_SCALES, prefs.uiScalePercent(), 1));
        // 默认索引 1 对应 100%
        segStyle.setSelectedIndex(prefs.overlayStyle());
        ((android.widget.CompoundButton) swBoot).setChecked(prefs.autoRecordOnBoot());
        ((android.widget.CompoundButton) swCoreLoads).setChecked(prefs.overlayShowCoreLoads());
        ((android.widget.CompoundButton) swNet).setChecked(prefs.overlayShowNet());
        ((android.widget.CompoundButton) swLock).setChecked(prefs.overlayLocked());

        float alpha = snap(prefs.overlayAlphaPercent(), 40f, 5f, 100f);
        sliderAlpha.setValue(alpha);
        tvAlpha.setText(Math.round(alpha) + "%");
        preview.setAlpha(alpha / 100f);

        float scale = snap(prefs.overlayScalePercent(), 70f, 5f, 200f);
        sliderScale.setValue(scale);
        tvScale.setText(Math.round(scale) + "%");

        float temp = snap(prefs.tempThreshold(), 60f, 1f, 95f);
        sliderTemp.setValue(temp);
        tvTemp.setText(Math.round(temp) + "°C");

        float mem = snap(prefs.memThreshold(), 70f, 1f, 95f);
        sliderMem.setValue(mem);
        tvMem.setText(Math.round(mem) + "%");

        preview.setStyle(prefs.overlayStyle());
        preview.setShowCoreLoads(prefs.overlayShowCoreLoads());
        preview.setShowNet(prefs.overlayShowNet());
        preview.setThresholds(temp, mem);
        loading = false;
    }

    public void refreshPermissionStates() {
        boolean overlayOk = Settings.canDrawOverlays(ctx);
        if (prefs.overlayEnabled() && !overlayOk) {
            prefs.setOverlayEnabled(false);
        }
        loading = true;
        ((android.widget.CompoundButton) swOverlay).setChecked(prefs.overlayEnabled() && overlayOk);
        loading = false;
        setPermState(dotPermOverlay, btnPermOverlay, overlayOk);

        if (Build.VERSION.SDK_INT >= 33) {
            boolean notifyOk = ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                    == PackageManager.PERMISSION_GRANTED;
            setPermState(dotPermNotify, btnPermNotify, notifyOk);
        }
        if (Build.VERSION.SDK_INT <= 28) {
            boolean storageOk = ctx.checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                    == PackageManager.PERMISSION_GRANTED;
            setPermState(dotPermStorage, btnPermStorage, storageOk);
        }
        try {
            PowerManager pm = (PowerManager) ctx.getSystemService(Context.POWER_SERVICE);
            boolean ignoring = pm != null && pm.isIgnoringBatteryOptimizations(ctx.getPackageName());
            setPermState(dotPermBattery, btnPermBattery, ignoring);
            if (ignoring) {
                btnPermBattery.setText("已加入");
            }
        } catch (Exception ignored) {
        }
        tvStorageUsage.setText(storageUsageText());
    }

    private void setPermState(View dot, TextView btn, boolean ok) {
        dot.setBackgroundResource(ok ? R.drawable.bg_dot_green : R.drawable.bg_dot_amber);
        btn.setText(ok ? "已授权" : "去开启");
        btn.setTextColor(ctx.getColor(ok ? R.color.text_dim : R.color.text));
    }

    private String storageUsageText() {
        return "占用 " + Formatters.fileSize(store.databaseSizeBytes())
                + " · 保留 " + prefs.retentionDays() + " 天";
    }

    public void refreshDiagnostics() {
        try {
            diagnosticText = SystemInfo.buildDiagnostics(ctx);
        } catch (Throwable t) {
            diagnosticText = "诊断信息生成失败: " + t.getMessage();
        }
        tvDiagnostics.setText(diagnosticText);
    }

    public void updatePreview(MetricSnapshot snapshot, List<MetricSnapshot> history) {
        MetricSnapshot s = snapshot;
        List<MetricSnapshot> h = history;
        if (s == null) {
            h = demoHistory();
            s = h.get(h.size() - 1);
        } else if (h == null || h.size() < 2) {
            List<MetricSnapshot> demo = demoHistory();
            demo.set(demo.size() - 1, s);
            h = demo;
        }
        preview.setStyle(prefs.overlayStyle());
        preview.setShowCoreLoads(prefs.overlayShowCoreLoads());
        preview.setShowNet(prefs.overlayShowNet());
        preview.setThresholds(prefs.tempThreshold(), prefs.memThreshold());
        preview.setRecording(prefs.recording());
        preview.setData(s, h);
    }

    private String buildAdbCommands() {
        String pkg = ctx.getPackageName();
        return "adb shell appops set " + pkg + " SYSTEM_ALERT_WINDOW allow\n"
                + "adb shell pm grant " + pkg + " android.permission.WRITE_EXTERNAL_STORAGE\n"
                + "adb shell dumpsys deviceidle whitelist +" + pkg + "\n"
                + "adb shell appops set " + pkg + " GET_USAGE_STATS allow\n"
                + "adb shell pm grant " + pkg + " android.permission.DUMP\n"
                + "adb shell am start -n " + pkg + "/.ui.MainActivity";
    }

    private void copyText(String text, String toast) {
        try {
            ClipboardManager cm = (ClipboardManager) ctx.getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null) {
                cm.setPrimaryClip(ClipData.newPlainText("CarPerf", text));
                host.onToast(toast);
            }
        } catch (Exception e) {
            host.onToast("复制失败");
        }
    }

    private static float snap(float value, float from, float step, float to) {
        value = Math.max(from, Math.min(to, value));
        return from + Math.round((value - from) / step) * step;
    }

    private static int indexOf(int[] values, int target, int fallback) {
        for (int i = 0; i < values.length; i++) {
            if (values[i] == target) {
                return i;
            }
        }
        return fallback;
    }

    // ---------- 预览演示数据 ----------

    private static MetricSnapshot demoSnapshot() {
        MetricSnapshot s = new MetricSnapshot();
        s.ts = System.currentTimeMillis();
        s.cpuPct = 24.6f;
        s.cpuFreqMhz = 1800;
        s.coreCount = 8;
        s.corePct = new float[]{12, 28, 41, 16, 55, 34, 19, 8};
        s.coreFreqMhz = new int[]{1800, 1800, 2200, 1800, 2400, 2200, 1800, 1800};
        s.memPct = 58.4f;
        s.memTotalMb = 6000;
        s.memAvailMb = 2496;
        s.swapPct = 18f;
        s.cpuTemp = 46.2f;
        s.battTemp = 33.5f;
        s.battPct = 100;
        s.battMv = 12200;
        s.batteryPresent = true;
        s.gpuPct = 31f;
        s.gpuFreqMhz = 500;
        s.netRxBps = 1258291;
        s.netTxBps = 131072;
        s.netType = "Wi-Fi";
        s.storagePct = 62.4f;
        s.storageFreeMb = 14600;
        s.load1 = 0.82f;
        return s;
    }

    private static List<MetricSnapshot> demoHistory() {
        List<MetricSnapshot> list = new ArrayList<>();
        long now = System.currentTimeMillis();
        for (int i = 0; i < 60; i++) {
            MetricSnapshot s = demoSnapshot();
            s.ts = now - (59 - i) * 1000L;
            double wave = Math.sin(i / 5.0) * 10;
            s.cpuPct = Math.max(3f, Math.min(96f, 22f + (float) wave + (i % 7 == 0 ? 14f : 0f)));
            s.memPct = 58f + (float) Math.sin(i / 9.0) * 3f;
            s.cpuTemp = 45f + (float) Math.sin(i / 12.0) * 3f + i * 0.05f;
            s.netRxBps = (long) (900_000 + Math.sin(i / 3.0) * 600_000);
            s.netTxBps = (long) (120_000 + Math.cos(i / 4.0) * 60_000);
            list.add(s);
        }
        return list;
    }
}
