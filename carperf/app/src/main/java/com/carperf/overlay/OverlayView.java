package com.carperf.overlay;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;

import com.carperf.model.MetricSnapshot;
import com.carperf.util.Formatters;
import com.carperf.util.Prefs;

import java.util.List;

/** 悬浮窗绘制本体：极简条 / 胶囊 / 仪表盘三种形态，内部使用 dp 坐标系自适应缩放。 */
public class OverlayView extends View {

    public interface InteractionListener {
        void onDragStart();

        void onDrag(float dx, float dy);

        void onDragEnd();

        void onTap();
    }

    private static final int COLOR_TEXT = 0xFFF1F6FB;
    private static final int COLOR_DIM = 0xFF93A3B5;
    private static final int COLOR_MUTE = 0xFF6B7A8C;
    private static final int COLOR_CYAN = 0xFF2DE2C4;
    private static final int COLOR_VIOLET = 0xFF8C7BFF;
    private static final int COLOR_AMBER = 0xFFFFB454;
    private static final int COLOR_DANGER = 0xFFFF5E6C;
    private static final int COLOR_NET = 0xFFE6EEF6;

    private static final int BG_START = 0xF416212D;
    private static final int BG_END = 0xF30A1017;

    private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint ringTrack = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint ringArc = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint ringGlow = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();

    private final Typeface tfBold = Typeface.create("sans-serif", Typeface.BOLD);
    private final Typeface tfMed = Typeface.create("sans-serif-medium", Typeface.NORMAL);
    private final Typeface tfReg = Typeface.create("sans-serif", Typeface.NORMAL);

    private final float density;
    private final int touchSlop;

    private int mode = Prefs.STYLE_CAPSULE;
    private MetricSnapshot snapshot;
    private boolean recording = false;
    private boolean showCoreFreqs = true;
    private boolean showNet = true;
    private float tempThreshold = 80f;
    private float memThreshold = 90f;

    private InteractionListener interactionListener;
    private float downRawX;
    private float downRawY;
    private boolean dragging;

    public OverlayView(Context context) {
        this(context, null);
    }

    public OverlayView(Context context, android.util.AttributeSet attrs) {
        super(context, attrs);
        density = context.getResources().getDisplayMetrics().density;
        touchSlop = ViewConfiguration.get(context).getScaledTouchSlop();
        setupPaints();
    }

    private void setupPaints() {
        strokePaint.setStyle(Paint.Style.STROKE);
        textPaint.setFontFeatureSettings("tnum");
        ringTrack.setStyle(Paint.Style.STROKE);
        ringTrack.setStrokeCap(Paint.Cap.ROUND);
        ringTrack.setColor(0x26FFFFFF);
        ringArc.setStyle(Paint.Style.STROKE);
        ringArc.setStrokeCap(Paint.Cap.ROUND);
        ringGlow.setStyle(Paint.Style.STROKE);
        ringGlow.setStrokeCap(Paint.Cap.ROUND);
    }

    public static float designWidth(int mode) {
        if (mode == Prefs.STYLE_BAR) {
            return 348f;
        }
        if (mode == Prefs.STYLE_CAPSULE) {
            return 332f;
        }
        return 420f;
    }

    public static float designHeight(int mode) {
        if (mode == Prefs.STYLE_BAR) {
            return 52f;
        }
        if (mode == Prefs.STYLE_CAPSULE) {
            return 112f;
        }
        return 224f;
    }

    public void setStyle(int mode) {
        this.mode = mode;
        invalidate();
    }

    public void setShowCoreFreqs(boolean show) {
        this.showCoreFreqs = show;
        invalidate();
    }

    public void setShowNet(boolean show) {
        this.showNet = show;
        invalidate();
    }

    public void setRecording(boolean recording) {
        this.recording = recording;
        invalidate();
    }

    public void setThresholds(float temp, float mem) {
        this.tempThreshold = temp;
        this.memThreshold = mem;
        invalidate();
    }

    public void setData(MetricSnapshot snapshot, List<MetricSnapshot> history) {
        this.snapshot = snapshot;
        invalidate();
    }

    public void setInteractionListener(InteractionListener listener) {
        this.interactionListener = listener;
        setClickable(listener != null);
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (interactionListener == null) {
            return super.onTouchEvent(event);
        }
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downRawX = event.getRawX();
                downRawY = event.getRawY();
                dragging = false;
                interactionListener.onDragStart();
                return true;
            case MotionEvent.ACTION_MOVE: {
                float dx = event.getRawX() - downRawX;
                float dy = event.getRawY() - downRawY;
                if (!dragging && Math.hypot(dx, dy) > touchSlop) {
                    dragging = true;
                }
                if (dragging) {
                    interactionListener.onDrag(dx, dy);
                }
                return true;
            }
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL: {
                boolean wasDragging = dragging;
                dragging = false;
                if (wasDragging) {
                    interactionListener.onDragEnd();
                } else if (event.getActionMasked() == MotionEvent.ACTION_UP) {
                    interactionListener.onTap();
                }
                return true;
            }
            default:
                return super.onTouchEvent(event);
        }
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) {
            return;
        }
        float dw = designWidth(mode);
        float dh = designHeight(mode);
        float scale = Math.min(w / (dw * density), h / (dh * density));
        if (scale <= 0f) {
            return;
        }
        canvas.save();
        canvas.translate((w - dw * density * scale) / 2f, (h - dh * density * scale) / 2f);
        canvas.scale(scale * density, scale * density);
        if (mode == Prefs.STYLE_BAR) {
            drawBar(canvas, dw, dh);
        } else if (mode == Prefs.STYLE_CAPSULE) {
            drawCapsule(canvas, dw, dh);
        } else {
            drawDashboard(canvas, dw, dh);
        }
        canvas.restore();
    }

    // ---------------- 三种样式 ----------------

    private void drawBar(Canvas c, float w, float h) {
        drawGlass(c, w, h, h / 2f);
        MetricSnapshot s = snapshot;
        float cy = h / 2f + 4.2f;
        int dotColor = recording ? COLOR_DANGER : COLOR_CYAN;
        drawGlowDot(c, 19f, h / 2f, 3.4f, dotColor);

        float x = 32f;
        x = drawInlineMetric(c, x, "CPU", s == null ? "--" : Formatters.pct(s.cpuPct), COLOR_CYAN, cy);
        x = drawInlineMetric(c, x + 13f, "内存", s == null ? "--" : Formatters.pct(s.memPct), COLOR_VIOLET, cy);
        float temp = s == null ? -1f : s.primaryTemp();
        int tempColor = temp < 0f ? COLOR_DIM : (temp >= tempThreshold ? COLOR_DANGER : COLOR_AMBER);
        drawInlineMetric(c, x + 13f, "温度", temp < 0f ? "--" : Math.round(temp) + "°C", tempColor, cy);

        if (showNet) {
            String net;
            if (s == null || (s.netRxBps < 0 && s.netTxBps < 0)) {
                net = "网络 --";
            } else {
                net = "↓" + Formatters.speedHud(s.netRxBps) + " ↑" + Formatters.speedHud(s.netTxBps);
            }
            drawText(c, net, w - 17f, h / 2f + 3.6f, 10f, 0xFFD6E0EB, tfMed, Paint.Align.RIGHT);
        }
    }

    private void drawCapsule(Canvas c, float w, float h) {
        drawGlass(c, w, h, 22f);
        MetricSnapshot s = snapshot;

        drawGlowDot(c, 18f, 18f, 3f, recording ? COLOR_DANGER : COLOR_CYAN);
        drawSpacedText(c, "CARPERF", 27f, 21.4f, 9f, COLOR_DIM, tfBold, 0.12f, Paint.Align.LEFT);

        String st = recording ? "REC" : "LIVE";
        int stColor = recording ? COLOR_DANGER : COLOR_CYAN;
        drawText(c, st, w - 16f, 21.4f, 9f, stColor, tfBold, Paint.Align.RIGHT);
        float stW = measure(st, 9f, tfBold);
        if (recording) {
            drawGlowDot(c, w - 16f - stW - 7f, 18f, 2.2f, COLOR_DANGER);
        }

        float colW = (w - 32f) / 3f;
        String[] labels = {"CPU", "内存", "温度"};
        String[] values = new String[3];
        int[] colors = new int[3];
        values[0] = s == null ? "--" : Formatters.pct(s.cpuPct);
        colors[0] = s != null && s.cpuPct >= 90f ? COLOR_AMBER : COLOR_CYAN;
        values[1] = s == null ? "--" : Formatters.pct(s.memPct);
        colors[1] = s != null && s.memPct >= memThreshold ? COLOR_DANGER : COLOR_VIOLET;
        float temp = s == null ? -1f : s.primaryTemp();
        values[2] = temp < 0f ? "--" : Math.round(temp) + "°C";
        colors[2] = temp < 0f ? COLOR_DIM : (temp >= tempThreshold ? COLOR_DANGER : COLOR_AMBER);

        for (int i = 0; i < 3; i++) {
            float x = 16f + colW * i;
            drawText(c, labels[i], x, 41f, 9.5f, COLOR_DIM, tfMed, Paint.Align.LEFT);
            drawText(c, values[i], x, 65f, 23f, colors[i], tfBold, Paint.Align.LEFT);
        }

        if (showCoreFreqs) {
            drawCoreFreqs(c, 16f, 76f, showNet ? 224f : w - 32f, 27f, s, false);
        } else if (s != null) {
            String info = "频率 " + Formatters.freqShort(s.cpuFreqMhz) + " · " + s.coreCount + " 核";
            drawText(c, info, 16f, 96f, 9.5f, COLOR_MUTE, tfMed, Paint.Align.LEFT);
        }

        if (showNet) {
            long rx = s == null ? -1 : s.netRxBps;
            long tx = s == null ? -1 : s.netTxBps;
            drawText(c, "↓ " + Formatters.speedCompact(rx), w - 16f, 88f, 10.5f, COLOR_NET, tfMed, Paint.Align.RIGHT);
            drawText(c, "↑ " + Formatters.speedCompact(tx), w - 16f, 103f, 10.5f, COLOR_DIM, tfMed, Paint.Align.RIGHT);
        }
    }

    private void drawDashboard(Canvas c, float w, float h) {
        drawGlass(c, w, h, 22f);
        MetricSnapshot s = snapshot;

        drawGlowDot(c, 20f, 19f, 3.1f, recording ? COLOR_DANGER : COLOR_CYAN);
        drawSpacedText(c, "CARPERF", 29f, 22.4f, 9.5f, COLOR_TEXT, tfBold, 0.12f, Paint.Align.LEFT);
        drawText(c, "· 车机性能", 91f, 22.4f, 9.5f, COLOR_DIM, tfMed, Paint.Align.LEFT);

        String st = recording ? "REC" : "LIVE";
        int stColor = recording ? COLOR_DANGER : COLOR_CYAN;
        drawText(c, st, w - 16f, 22.4f, 9.5f, stColor, tfBold, Paint.Align.RIGHT);
        float stW = measure(st, 9.5f, tfBold);
        String netType = s == null || s.netType.isEmpty() ? "网络 --" : s.netType;
        drawText(c, netType + " ·", w - 16f - stW - 8f, 22.4f, 9.5f, COLOR_DIM, tfMed, Paint.Align.RIGHT);

        float colW = (w - 32f) / 3f;
        String[] labels = {"CPU", "内存", "温度"};
        float cpu = s == null ? -1f : s.cpuPct;
        float mem = s == null ? -1f : s.memPct;
        float temp = s == null ? -1f : s.primaryTemp();
        float[] values = {cpu, mem, temp};
        int cpuColor = cpu >= 90f ? COLOR_AMBER : COLOR_CYAN;
        int memColor = mem >= memThreshold ? COLOR_DANGER : COLOR_VIOLET;
        int tempColor = temp < 0f ? COLOR_AMBER : (temp >= tempThreshold ? COLOR_DANGER : COLOR_AMBER);
        int[] colors = {cpuColor, memColor, tempColor};

        String[] subs = new String[3];
        if (s == null) {
            subs[0] = "--";
            subs[1] = "--";
            subs[2] = "--";
        } else {
            subs[0] = Formatters.freqShort(s.cpuFreqMhz) + " · " + s.coreCount + "核";
            subs[1] = "可用 " + Formatters.mbToGb(s.memAvailMb).replace(" ", "");
            subs[2] = temp < 0f ? "不可用" : (temp >= tempThreshold + 8f ? "过热" : (temp >= tempThreshold ? "偏高" : "正常"));
        }
        String[] units = {"%", "%", "°C"};

        for (int i = 0; i < 3; i++) {
            float cx = 16f + colW * i + colW / 2f;
            drawText(c, labels[i], cx, 46f, 9.5f, COLOR_DIM, tfMed, Paint.Align.CENTER);
            drawHudRing(c, cx, 94f, 33f, 5.5f, values[i], 100f, units[i], subs[i], colors[i]);
        }

        float boxY = 146f;
        float boxH = 62f;
        float boxW = showNet ? 252f : w - 32f;
        drawSoftBox(c, 16f, boxY, boxW, boxH, 14f);
        if (showCoreFreqs) {
            drawCoreFreqs(c, 26f, boxY + 12f, boxW - 20f, boxH - 18f, s, true);
        } else {
            String info = s == null ? "核心频率 --"
                    : "平均频率 " + Formatters.freqShort(s.cpuFreqMhz) + " · " + s.coreCount + " 核";
            drawText(c, info, 16f + boxW / 2f, boxY + boxH / 2f + 3.5f, 9.5f,
                    COLOR_MUTE, tfMed, Paint.Align.CENTER);
        }

        if (showNet) {
            long rx = s == null ? -1 : s.netRxBps;
            long tx = s == null ? -1 : s.netTxBps;
            drawText(c, "↓ " + Formatters.speedCompact(rx), w - 16f, 168f, 11.5f, COLOR_NET, tfMed, Paint.Align.RIGHT);
            drawText(c, "↑ " + Formatters.speedCompact(tx), w - 16f, 186f, 11.5f, COLOR_DIM, tfMed, Paint.Align.RIGHT);
            String freq = s == null ? "--" : Formatters.freqShort(s.cpuFreqMhz) + " · " + s.coreCount + "核";
            drawText(c, freq, w - 16f, 203f, 9f, COLOR_MUTE, tfMed, Paint.Align.RIGHT);
        }
    }

    // ---------------- 绘制辅助 ----------------

    private void drawGlass(Canvas c, float w, float h, float radius) {
        fillPaint.setStyle(Paint.Style.FILL);
        fillPaint.setShader(new LinearGradient(0f, 0f, w, h, BG_START, BG_END, Shader.TileMode.CLAMP));
        rect.set(0f, 0f, w, h);
        c.drawRoundRect(rect, radius, radius, fillPaint);
        fillPaint.setShader(null);
        strokePaint.setStrokeWidth(1f);
        strokePaint.setColor(0x38FFFFFF);
        c.drawRoundRect(rect, radius, radius, strokePaint);
    }

    private void drawSoftBox(Canvas c, float x, float y, float w, float h, float radius) {
        fillPaint.setStyle(Paint.Style.FILL);
        fillPaint.setShader(null);
        fillPaint.setColor(0x99070C12);
        rect.set(x, y, x + w, y + h);
        c.drawRoundRect(rect, radius, radius, fillPaint);
        strokePaint.setStrokeWidth(1f);
        strokePaint.setColor(0x14FFFFFF);
        c.drawRoundRect(rect, radius, radius, strokePaint);
    }

    private void drawGlowDot(Canvas c, float cx, float cy, float r, int color) {
        fillPaint.setStyle(Paint.Style.FILL);
        fillPaint.setShader(null);
        fillPaint.setColor(withAlpha(color, 60));
        c.drawCircle(cx, cy, r * 2.2f, fillPaint);
        fillPaint.setColor(color);
        c.drawCircle(cx, cy, r, fillPaint);
    }

    private float drawInlineMetric(Canvas c, float x, String label, String value, int color, float baseline) {
        float labelSize = 10.5f;
        float valueSize = 13.5f;
        float lw = measure(label, labelSize, tfMed);
        float vw = measure(value, valueSize, tfBold);
        drawText(c, label, x, baseline, labelSize, COLOR_DIM, tfMed, Paint.Align.LEFT);
        drawText(c, value, x + lw + 3f, baseline, valueSize, color, tfBold, Paint.Align.LEFT);
        return x + lw + 3f + vw;
    }

    private void drawHudRing(Canvas c, float cx, float cy, float radius, float strokeW,
                             float value, float max, String unit, String sub, int color) {
        rect.set(cx - radius, cy - radius, cx + radius, cy + radius);
        ringTrack.setStrokeWidth(strokeW);
        c.drawArc(rect, 135f, 270f, false, ringTrack);

        float frac = value < 0f ? 0f : Math.min(1f, Math.max(0f, value / max));
        float sweep = 270f * frac;
        if (sweep > 1f) {
            ringGlow.setColor(withAlpha(color, 55));
            ringGlow.setStrokeWidth(strokeW * 2f);
            c.drawArc(rect, 135f, sweep, false, ringGlow);
            ringArc.setColor(color);
            ringArc.setStrokeWidth(strokeW);
            c.drawArc(rect, 135f, sweep, false, ringArc);

            double a = Math.toRadians(135f + sweep);
            fillPaint.setStyle(Paint.Style.FILL);
            fillPaint.setShader(null);
            fillPaint.setColor(mixWhite(color, 0.45f));
            c.drawCircle(cx + radius * (float) Math.cos(a), cy + radius * (float) Math.sin(a), strokeW * 0.62f, fillPaint);
        }

        String num = value < 0f ? "--" : String.valueOf(Math.round(value));
        float numSize = 19f;
        float unitSize = 8.5f;
        float nw = measure(num, numSize, tfBold);
        float uw = unit.isEmpty() ? 0f : measure(unit, unitSize, tfMed);
        float gap = unit.isEmpty() ? 0f : 0.8f;
        float total = nw + gap + uw;
        float startX = cx - total / 2f;
        float hasSub = sub.isEmpty() ? 0f : 2.5f;
        float baseY = cy + numSize * 0.34f - hasSub;
        drawText(c, num, startX, baseY, numSize, COLOR_TEXT, tfBold, Paint.Align.LEFT);
        if (!unit.isEmpty()) {
            drawText(c, unit, startX + nw + gap, baseY - 0.4f, unitSize, COLOR_DIM, tfMed, Paint.Align.LEFT);
        }
        if (!sub.isEmpty()) {
            drawText(c, sub, cx, baseY + 12.5f, 8f, COLOR_DIM, tfMed, Paint.Align.CENTER);
        }
    }

    /** 在指定区域按列显示每个 CPU 核心的实时频率；roomy=true 用于仪表盘，字号更大。 */
    private void drawCoreFreqs(Canvas c, float x, float y, float w, float h, MetricSnapshot s, boolean roomy) {
        if (s == null || s.coreFreqMhz == null || s.coreFreqMhz.length == 0) {
            String fallback = s == null ? "核心频率 --"
                    : "频率 " + Formatters.freqShort(s.cpuFreqMhz) + " · " + s.coreCount + " 核";
            drawText(c, fallback, x + w / 2f, y + h / 2f + 3f,
                    roomy ? 9.5f : 9f, COLOR_MUTE, tfMed, Paint.Align.CENTER);
            return;
        }
        int n = s.coreFreqMhz.length;
        float colW = w / n;
        float labelSize = roomy ? 7.8f : 7f;
        float baseValueSize = roomy ? 11.5f : 9.2f;
        float labelY = roomy ? y + 10f : y + 8f;
        float valueY = roomy ? y + 32f : y + 24f;
        for (int i = 0; i < n; i++) {
            float cx = x + colW * (i + 0.5f);
            drawText(c, "C" + i, cx, labelY, labelSize, COLOR_MUTE, tfMed, Paint.Align.CENTER);
            int mhz = s.coreFreqMhz[i];
            String value = mhz > 0 ? Formatters.freqShort(mhz) : "--";
            float size = fitSize(value, baseValueSize, tfBold, colW - 1.5f);
            float pct = (s.corePct != null && i < s.corePct.length) ? s.corePct[i] : -1f;
            int color = mhz <= 0 ? COLOR_MUTE
                    : (pct >= 85f ? COLOR_DANGER : (pct >= 60f ? COLOR_AMBER : COLOR_CYAN));
            drawText(c, value, cx, valueY, size, color, tfBold, Paint.Align.CENTER);
        }
    }

    private float fitSize(String text, float baseSize, Typeface tf, float maxWidth) {
        if (maxWidth <= 0f) {
            return baseSize;
        }
        textPaint.setTextSize(baseSize);
        textPaint.setTypeface(tf);
        textPaint.setLetterSpacing(0f);
        float measured = textPaint.measureText(text);
        if (measured <= maxWidth || measured <= 0f) {
            return baseSize;
        }
        return Math.max(6f, baseSize * maxWidth / measured);
    }

    private void drawText(Canvas c, String text, float x, float y, float size, int color,
                          Typeface tf, Paint.Align align) {
        textPaint.setTextSize(size);
        textPaint.setColor(color);
        textPaint.setTypeface(tf);
        textPaint.setTextAlign(align);
        textPaint.setLetterSpacing(0f);
        c.drawText(text, x, y, textPaint);
    }

    private void drawSpacedText(Canvas c, String text, float x, float y, float size, int color,
                                Typeface tf, float spacing, Paint.Align align) {
        textPaint.setTextSize(size);
        textPaint.setColor(color);
        textPaint.setTypeface(tf);
        textPaint.setTextAlign(align);
        textPaint.setLetterSpacing(spacing);
        c.drawText(text, x, y, textPaint);
        textPaint.setLetterSpacing(0f);
    }

    private float measure(String text, float size, Typeface tf) {
        textPaint.setTextSize(size);
        textPaint.setTypeface(tf);
        textPaint.setLetterSpacing(0f);
        return textPaint.measureText(text);
    }

    private static int withAlpha(int color, int alpha) {
        return (color & 0x00FFFFFF) | ((alpha & 0xFF) << 24);
    }

    private static int mixWhite(int color, float ratio) {
        int r = (int) (Color.red(color) + (255 - Color.red(color)) * ratio);
        int g = (int) (Color.green(color) + (255 - Color.green(color)) * ratio);
        int b = (int) (Color.blue(color) + (255 - Color.blue(color)) * ratio);
        return Color.rgb(Math.min(255, r), Math.min(255, g), Math.min(255, b));
    }
}
