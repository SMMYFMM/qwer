package com.carperf.util;

import android.content.Context;
import android.content.SharedPreferences;

/** 全局设置与持久化状态。 */
public class Prefs {

    public static final int STYLE_BAR = 0;
    public static final int STYLE_CAPSULE = 1;
    public static final int STYLE_DASHBOARD = 2;

    private static final String NAME = "carperf_prefs";
    private static volatile Prefs instance;
    private final SharedPreferences sp;

    private Prefs(Context context) {
        sp = context.getApplicationContext().getSharedPreferences(NAME, Context.MODE_PRIVATE);
        // 首次启动按车机 DPI 给出合适的默认缩放，避免 160dpi 车机上界面过小
        if (!sp.contains("defaults_initialized")) {
            int dpi = context.getResources().getDisplayMetrics().densityDpi;
            int uiScale = 100;
            int overlayScale = 110;
            if (dpi <= 170) {
                uiScale = 125;
                overlayScale = 160;
            } else if (dpi <= 220) {
                overlayScale = 120;
            } else if (dpi >= 300) {
                uiScale = 80;
                overlayScale = 90;
            }
            sp.edit()
                    .putInt("ui_scale", uiScale)
                    .putInt("overlay_scale", overlayScale)
                    .putBoolean("defaults_initialized", true)
                    .apply();
        }
    }

    public static Prefs get(Context context) {
        if (instance == null) {
            synchronized (Prefs.class) {
                if (instance == null) {
                    instance = new Prefs(context);
                }
            }
        }
        return instance;
    }

    // ---------- 采集与记录 ----------
    public int samplingIntervalMs() {
        return sp.getInt("sampling_interval_ms", 1000);
    }

    public void setSamplingIntervalMs(int ms) {
        sp.edit().putInt("sampling_interval_ms", ms).apply();
    }

    public int retentionDays() {
        return sp.getInt("retention_days", 3);
    }

    public void setRetentionDays(int days) {
        sp.edit().putInt("retention_days", days).apply();
    }

    public boolean autoRecordOnBoot() {
        return sp.getBoolean("auto_record_boot", false);
    }

    public void setAutoRecordOnBoot(boolean v) {
        sp.edit().putBoolean("auto_record_boot", v).apply();
    }

    public boolean recording() {
        return sp.getBoolean("recording", false);
    }

    public void setRecording(boolean v) {
        sp.edit().putBoolean("recording", v).apply();
    }

    // ---------- 悬浮窗 ----------
    public boolean overlayEnabled() {
        return sp.getBoolean("overlay_enabled", false);
    }

    public void setOverlayEnabled(boolean v) {
        sp.edit().putBoolean("overlay_enabled", v).apply();
    }

    public int overlayStyle() {
        return sp.getInt("overlay_style", STYLE_CAPSULE);
    }

    public void setOverlayStyle(int style) {
        sp.edit().putInt("overlay_style", style).apply();
    }

    public int overlayAlphaPercent() {
        return sp.getInt("overlay_alpha", 90);
    }

    public void setOverlayAlphaPercent(int pct) {
        sp.edit().putInt("overlay_alpha", pct).apply();
    }

    public int overlayScalePercent() {
        return sp.getInt("overlay_scale", 100);
    }

    public void setOverlayScalePercent(int pct) {
        sp.edit().putInt("overlay_scale", pct).apply();
    }

    public boolean overlayLocked() {
        return sp.getBoolean("overlay_locked", false);
    }

    public void setOverlayLocked(boolean v) {
        sp.edit().putBoolean("overlay_locked", v).apply();
    }

    public boolean autoStartOnBoot() {
        return sp.getBoolean("auto_start_boot", false);
    }

    public void setAutoStartOnBoot(boolean v) {
        sp.edit().putBoolean("auto_start_boot", v).apply();
    }

    /** 精简版性能刷新间隔（秒），1–5 可选，默认 2 秒。 */
    public int refreshIntervalSec() {
        int v = sp.getInt("lite_refresh_sec", 2);
        return Math.max(1, Math.min(5, v));
    }

    public void setRefreshIntervalSec(int seconds) {
        sp.edit().putInt("lite_refresh_sec", Math.max(1, Math.min(5, seconds))).apply();
    }

    public boolean disclaimerAccepted() {
        return sp.getBoolean("disclaimer_accepted", false);
    }

    public void setDisclaimerAccepted(boolean v) {
        sp.edit().putBoolean("disclaimer_accepted", v).apply();
    }

    /** 沿用旧 key（overlay_spark）保持升级兼容；现在表示悬浮窗是否显示每核负载。 */
    public boolean overlayShowCoreLoads() {
        return sp.getBoolean("overlay_spark", true);
    }

    public void setOverlayShowCoreLoads(boolean v) {
        sp.edit().putBoolean("overlay_spark", v).apply();
    }

    public boolean overlayShowNet() {
        return sp.getBoolean("overlay_net", true);
    }

    public void setOverlayShowNet(boolean v) {
        sp.edit().putBoolean("overlay_net", v).apply();
    }

    public int overlayX() {
        return sp.getInt("overlay_x", Integer.MIN_VALUE);
    }

    public int overlayY() {
        return sp.getInt("overlay_y", Integer.MIN_VALUE);
    }

    public void setOverlayPosition(int x, int y) {
        sp.edit().putInt("overlay_x", x).putInt("overlay_y", y).apply();
    }

    // ---------- 告警阈值 ----------
    public float tempThreshold() {
        return sp.getFloat("temp_threshold", 80f);
    }

    public void setTempThreshold(float v) {
        sp.edit().putFloat("temp_threshold", v).apply();
    }

    public float memThreshold() {
        return sp.getFloat("mem_threshold", 90f);
    }

    public void setMemThreshold(float v) {
        sp.edit().putFloat("mem_threshold", v).apply();
    }

    // ---------- 界面 ----------
    public int uiScalePercent() {
        return sp.getInt("ui_scale", 100);
    }

    public void setUiScalePercent(int pct) {
        sp.edit().putInt("ui_scale", pct).apply();
    }
}
