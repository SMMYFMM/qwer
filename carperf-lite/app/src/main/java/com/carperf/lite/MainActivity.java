package com.carperf.lite;

import android.Manifest;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.text.method.LinkMovementMethod;
import android.text.util.Linkify;
import android.view.View;
import android.widget.CompoundButton;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;

import com.carperf.model.MetricSnapshot;
import com.carperf.overlay.OverlayView;
import com.carperf.util.Prefs;
import com.google.android.material.slider.Slider;

/** 精简版唯一界面：只控制悬浮窗开关、样式、缩放、透明度与锁定。 */
public class MainActivity extends AppCompatActivity {

    private static final int REQ_NOTIFY = 11;

    private static final String DISCLAIMER =
            "1. 本应用（车机性能显示）的性能监测功能在设备本地运行，CPU、内存、温度等监测数据仅在本机读取与显示，不会上传。为统计使用人数与活跃情况，本应用集成了友盟+移动统计 SDK（友盟同欣（北京）科技有限公司），会收集设备标识符、应用使用与运行状态等信息用于匿名统计分析；详情请查阅友盟隐私政策：https://www.umeng.com/page/policy\n\n"
            + "2. 请在遵守当地法律法规及车辆使用安全规范的前提下使用本应用。驾驶过程中请勿操作本应用或长时间注视悬浮窗；因使用本应用产生的任何直接或间接损失，开发者不承担任何责任。\n\n"
            + "3. 本应用展示的 CPU、内存、温度、GPU、网络速度等数据来源于 Android 系统接口及设备内核提供的节点，受车机硬件、系统版本、温控策略及厂商定制影响，可能存在偏差、延迟或部分指标不可用，仅供日常参考，不作为专业检测、维修诊断或安全决策依据。\n\n"
            + "4. 悬浮窗依赖系统“显示在其他应用上层”权限及前台服务；部分车机系统可能限制后台运行、自启动或悬浮窗显示，本应用无法保证在所有车型和系统版本上均可正常使用。\n\n"
            + "5. 本应用与任何汽车厂商、系统厂商无关。继续使用即表示您已阅读并同意本免责声明。";

    private Prefs prefs;
    private OverlayView preview;
    private CompoundButton swOverlay;
    private CompoundButton swLock;
    private CompoundButton swAutostart;
    private TextView tvStatus;
    private TextView tvScale;
    private TextView tvAlpha;
    private TextView styleBar;
    private TextView styleCapsule;
    private TextView styleDashboard;
    private TextView btnDisclaimer;
    private ScrollView scrollPanel;
    private TextView tvScrollHint;
    private final TextView[] rateButtons = new TextView[5];
    private Slider sliderScale;
    private Slider sliderAlpha;
    private boolean loading = false;
    private boolean pendingEnable = false;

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
        setContentView(R.layout.activity_main);
        bindViews();
        setupPreview();
        setupListeners();
        loadState();
        refreshStatus();
        setupScrollHint();
        if (!prefs.disclaimerAccepted()) {
            showDisclaimerDialog(true);
        }
    }

    private void bindViews() {
        preview = findViewById(R.id.preview);
        swOverlay = findViewById(R.id.sw_overlay);
        swLock = findViewById(R.id.sw_lock);
        swAutostart = findViewById(R.id.sw_autostart);
        tvStatus = findViewById(R.id.tv_status);
        tvScale = findViewById(R.id.tv_scale);
        tvAlpha = findViewById(R.id.tv_alpha);
        styleBar = findViewById(R.id.style_bar);
        styleCapsule = findViewById(R.id.style_capsule);
        styleDashboard = findViewById(R.id.style_dashboard);
        btnDisclaimer = findViewById(R.id.btn_disclaimer);
        scrollPanel = findViewById(R.id.scroll_panel);
        tvScrollHint = findViewById(R.id.tv_scroll_hint);
        rateButtons[0] = findViewById(R.id.rate_1);
        rateButtons[1] = findViewById(R.id.rate_2);
        rateButtons[2] = findViewById(R.id.rate_3);
        rateButtons[3] = findViewById(R.id.rate_4);
        rateButtons[4] = findViewById(R.id.rate_5);
        sliderScale = findViewById(R.id.slider_scale);
        sliderAlpha = findViewById(R.id.slider_alpha);
    }

    private void setupPreview() {
        MetricSnapshot demo = new MetricSnapshot();
        demo.ts = System.currentTimeMillis();
        demo.cpuPct = 37f;
        demo.memPct = 58f;
        demo.memAvailMb = 4096;
        demo.cpuTemp = 46f;
        demo.coreCount = 6;
        demo.corePct = new float[]{12f, 28f, 41f, 16f, 55f, 34f};
        demo.coreFreqMhz = new int[]{1800, 1800, 2200, 1800, 2400, 2200};
        demo.netRxBps = 128L * 1024L;
        demo.netTxBps = 32L * 1024L;
        demo.gpuPct = 22f;
        preview.setShowCoreLoads(true);
        preview.setShowNet(true);
        preview.setRecording(false);
        preview.setThresholds(prefs.tempThreshold(), prefs.memThreshold());
        preview.setData(demo, null);
    }

    private void setupListeners() {
        swOverlay.setOnClickListener(v -> {
            if (loading) {
                return;
            }
            boolean checked = swOverlay.isChecked();
            if (checked && !Settings.canDrawOverlays(this)) {
                setSwitchChecked(swOverlay, false);
                pendingEnable = true;
                toast("请先允许“显示在其他应用上层”");
                openOverlaySettings();
                return;
            }
            if (checked) {
                enableOverlay();
            } else {
                disableOverlay();
            }
        });

        swLock.setOnClickListener(v -> {
            if (loading) {
                return;
            }
            prefs.setOverlayLocked(swLock.isChecked());
            syncIfActive();
        });

        swAutostart.setOnClickListener(v -> {
            if (loading) {
                return;
            }
            boolean checked = swAutostart.isChecked();
            prefs.setAutoStartOnBoot(checked);
            if (checked && !prefs.overlayEnabled()) {
                toast("开机自启已开启；请同时打开上方“显示悬浮窗”");
            }
        });

        styleBar.setOnClickListener(v -> selectStyle(Prefs.STYLE_BAR));
        styleCapsule.setOnClickListener(v -> selectStyle(Prefs.STYLE_CAPSULE));
        styleDashboard.setOnClickListener(v -> selectStyle(Prefs.STYLE_DASHBOARD));

        for (int i = 0; i < rateButtons.length; i++) {
            final int seconds = i + 1;
            rateButtons[i].setOnClickListener(v -> selectRefreshInterval(seconds));
        }

        btnDisclaimer.setOnClickListener(v -> showDisclaimerDialog(false));

        sliderScale.addOnChangeListener((slider, value, fromUser) ->
                tvScale.setText(Math.round(value) + "%"));
        sliderScale.addOnSliderTouchListener(new Slider.OnSliderTouchListener() {
            @Override
            public void onStartTrackingTouch(Slider slider) {
            }

            @Override
            public void onStopTrackingTouch(Slider slider) {
                if (loading) {
                    return;
                }
                prefs.setOverlayScalePercent(Math.round(slider.getValue()));
                syncIfActive();
            }
        });

        sliderAlpha.addOnChangeListener((slider, value, fromUser) -> {
            tvAlpha.setText(Math.round(value) + "%");
            preview.setAlpha(Math.max(0.3f, Math.min(1f, value / 100f)));
        });
        sliderAlpha.addOnSliderTouchListener(new Slider.OnSliderTouchListener() {
            @Override
            public void onStartTrackingTouch(Slider slider) {
            }

            @Override
            public void onStopTrackingTouch(Slider slider) {
                if (loading) {
                    return;
                }
                prefs.setOverlayAlphaPercent(Math.round(slider.getValue()));
                syncIfActive();
            }
        });
    }

    private void setupStyleButton(TextView button, boolean selected) {
        if (selected) {
            button.setBackgroundResource(R.drawable.bg_button_primary);
            button.setTextColor(getResources().getColor(R.color.cyan_dark, getTheme()));
            button.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        } else {
            button.setBackgroundResource(R.drawable.bg_button_ghost);
            button.setTextColor(getResources().getColor(R.color.text, getTheme()));
            button.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        }
    }

    private void updateStyleButtons() {
        int style = prefs.overlayStyle();
        setupStyleButton(styleBar, style == Prefs.STYLE_BAR);
        setupStyleButton(styleCapsule, style == Prefs.STYLE_CAPSULE);
        setupStyleButton(styleDashboard, style == Prefs.STYLE_DASHBOARD);
    }

    private void selectStyle(int style) {
        if (prefs.overlayStyle() == style) {
            return;
        }
        prefs.setOverlayStyle(style);
        preview.setStyle(style);
        updateStyleButtons();
        syncIfActive();
    }

    private void updateRateButtons() {
        int current = prefs.refreshIntervalSec();
        for (int i = 0; i < rateButtons.length; i++) {
            setupStyleButton(rateButtons[i], current == i + 1);
        }
    }

    private void selectRefreshInterval(int seconds) {
        int clamped = Math.max(1, Math.min(5, seconds));
        if (prefs.refreshIntervalSec() == clamped) {
            return;
        }
        prefs.setRefreshIntervalSec(clamped);
        updateRateButtons();
        syncIfActive();
    }

    private void loadState() {
        loading = true;
        swLock.setChecked(prefs.overlayLocked());
        swAutostart.setChecked(prefs.autoStartOnBoot());
        int style = prefs.overlayStyle();
        preview.setStyle(style);
        updateStyleButtons();
        updateRateButtons();

        float scale = clampStep(prefs.overlayScalePercent(), 70f, 200f, 5f);
        sliderScale.setValue(scale);
        tvScale.setText(Math.round(scale) + "%");

        float alpha = clampStep(prefs.overlayAlphaPercent(), 40f, 100f, 5f);
        sliderAlpha.setValue(alpha);
        tvAlpha.setText(Math.round(alpha) + "%");
        preview.setAlpha(Math.max(0.3f, Math.min(1f, alpha / 100f)));

        setSwitchChecked(swOverlay, isOverlayActive());
        loading = false;
    }

    private void setSwitchChecked(CompoundButton button, boolean checked) {
        boolean prev = loading;
        loading = true;
        button.setChecked(checked);
        loading = prev;
    }

    private boolean isOverlayActive() {
        return prefs.overlayEnabled() && Settings.canDrawOverlays(this);
    }

    private void enableOverlay() {
        prefs.setOverlayEnabled(true);
        requestNotificationPermissionIfNeeded();
        OverlayService.sync(this);
        refreshStatus();
    }

    private void disableOverlay() {
        prefs.setOverlayEnabled(false);
        OverlayService.stop(this);
        refreshStatus();
    }

    private void syncIfActive() {
        if (isOverlayActive()) {
            OverlayService.sync(this);
        }
    }

    private void refreshStatus() {
        boolean active = isOverlayActive();
        if (active) {
            tvStatus.setText("悬浮窗运行中");
            tvStatus.setTextColor(getResources().getColor(R.color.cyan, getTheme()));
        } else if (prefs.overlayEnabled()) {
            tvStatus.setText("等待悬浮窗权限");
            tvStatus.setTextColor(getResources().getColor(R.color.amber, getTheme()));
        } else {
            tvStatus.setText("悬浮窗未开启");
            tvStatus.setTextColor(getResources().getColor(R.color.text_dim, getTheme()));
        }
    }

    private void openOverlaySettings() {
        Intent intent = new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:" + getPackageName()));
        try {
            startActivity(intent);
        } catch (Exception e) {
            try {
                startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION));
            } catch (Exception ignored) {
                toast("无法打开悬浮窗权限设置，请手动开启");
            }
        }
    }

    private void setupScrollHint() {
        scrollPanel.getViewTreeObserver().addOnScrollChangedListener(this::updateScrollHint);
        scrollPanel.getViewTreeObserver().addOnGlobalLayoutListener(this::updateScrollHint);
        scrollPanel.post(this::updateScrollHint);
        tvScrollHint.setOnClickListener(v -> scrollPanel.smoothScrollBy(0, dp(160)));
    }

    private void updateScrollHint() {
        boolean canScrollDown = scrollPanel != null && scrollPanel.canScrollVertically(1);
        tvScrollHint.setVisibility(canScrollDown ? View.VISIBLE : View.GONE);
    }

    private int dp(float value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private void showDisclaimerDialog(boolean firstRun) {
        AlertDialog.Builder builder = new AlertDialog.Builder(this)
                .setTitle("免责声明")
                .setMessage(DISCLAIMER)
                .setCancelable(false)
                .setPositiveButton(firstRun ? "同意并继续" : "我知道了", (dialog, which) -> {
                    if (firstRun) {
                        prefs.setDisclaimerAccepted(true);
                        UmengAnalytics.onResume(this);
                    }
                });
        if (firstRun) {
            builder.setNegativeButton("退出", (dialog, which) -> finish());
        }
        AlertDialog dialog = builder.create();
        dialog.show();
        try {
            TextView message = dialog.findViewById(android.R.id.message);
            if (message != null) {
                Linkify.addLinks(message, Linkify.WEB_URLS);
                message.setMovementMethod(LinkMovementMethod.getInstance());
            }
        } catch (Throwable ignored) {
        }
    }

    private void requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, REQ_NOTIFY);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        UmengAnalytics.onResume(this);
        if (pendingEnable) {
            pendingEnable = false;
            if (Settings.canDrawOverlays(this)) {
                enableOverlay();
            }
            loadState();
        } else {
            refreshStatus();
            updateStyleButtons();
            updateRateButtons();
        }
        scrollPanel.post(this::updateScrollHint);
    }

    @Override
    protected void onPause() {
        UmengAnalytics.onPause(this);
        super.onPause();
    }

    private void toast(String message) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show();
    }

    private static float clampStep(int value, float min, float max, float step) {
        float v = Math.max(min, Math.min(max, value));
        return Math.round(v / step) * step;
    }
}
