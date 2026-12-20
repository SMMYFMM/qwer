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

    /** 全样式统一的次级字号：标签 11，数据 16（大号主指标 24）。 */
    private static final float SIZE_LABEL = 11f;
    private static final float SIZE_VALUE = 16f;
    private static final float SIZE_MAIN = 24f;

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
    private boolean showCoreLoads = true;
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
            return 440f;
        }
        if (mode == Prefs.STYLE_CAPSULE) {
            return 360f;
        }
        return 420f;
    }

    public static float designHeight(int mode) {
        if (mode == Prefs.STYLE_BAR) {
            return 78f;
        }
        if (mode == Prefs.STYLE_CAPSULE) {
            return 122f;
        }
        return 214f;
    }

    public void setStyle(int mode) {
        this.mode = mode;
        invalidate();
    }

    public void setShowCoreLoads(boolean show) {
        this.showCoreLoads = show;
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
        drawGlass(c, w, h, 18f);
        MetricSnapshot s = snapshot;
        int dotColor = recording ? COLOR_DANGER : COLOR_CYAN;
        drawGlowDot(c, 20f, 22f, 3.2f, dotColor);

        float baseline1 = 28f;
        float x = 34f;
        x = drawInlineMetric(c, x, "CPU", s == null ? "--" : Formatters.pct(s.cpuPct), COLOR_CYAN, baseline1);
        x = drawInlineMetric(c, x + 10f, "内存", s == null ? "--" : Formatters.pct(s.memPct), COLOR_VIOLET, baseline1);
        float temp = s == null ? -1f : s.primaryTemp();
        int tempColor = temp < 0f ? COLOR_DIM : (temp >= tempThreshold ? COLOR_DANGER : COLOR_AMBER);
        float endX = drawInlineMetric(c, x + 10f, "温度",
                temp < 0f ? "--" : Math.round(temp) + "°C", tempColor, baseline1);

        if (showNet) {
            long rx = s == null ? -1 : s.netRxBps;
            long tx = s == null ? -1 : s.netTxBps;
            String net = "↓ " + Formatters.speedHud(rx) + "  ↑ " + Formatters.speedHud(tx);
            float maxNetW = Math.max(40f, w - 18f - endX - 10f);
            float netSize = fitSize(net, SIZE_VALUE, tfMed, maxNetW);
            drawText(c, net, w - 18f, baseline1, netSize, 0xFFD6E0EB, tfMed, Paint.Align.RIGHT);
        }

        // 第二行：每个核心的实时负载，长条模式也完整显示
        if (showCoreLoads && s != null && s.corePct != null && s.corePct.length > 0) {
            int n = s.corePct.length;
            float areaX = 20f;
            float areaW = w - 40f;
            float colW = areaW / n;
            float valueBaseline = 56f;
            float barTop = 61f;
            float barH = 3.5f;
            for (int i = 0; i < n; i++) {
                float colLeft = areaX + colW * i;
                float pct = s.corePct[i];
                float safePct = pct < 0f ? 0f : Math.min(100f, pct);
                String label = "C" + i;
                String val = pct < 0f ? "--" : Math.round(safePct) + "%";
                float lw = measure(label, SIZE_LABEL, tfMed);
                float vSize = fitSize(val, SIZE_VALUE, tfBold, Math.max(12f, colW - lw - 9f));
                float vw = measure(val, vSize, tfBold);
                float total = lw + 3f + vw;
                float startX = colLeft + Math.max(2f, (colW - total) / 2f);
                int color = pct < 0f ? COLOR_MUTE
                        : (safePct >= 85f ? COLOR_DANGER : (safePct >= 60f ? COLOR_AMBER : COLOR_CYAN));
                drawText(c, label, startX, valueBaseline, SIZE_LABEL, COLOR_DIM, tfMed, Paint.Align.LEFT);
                drawText(c, val, startX + lw + 3f, valueBaseline, vSize, color, tfBold, Paint.Align.LEFT);

                float barW = Math.max(10f, colW - 12f);
                float bx = colLeft + (colW - barW) / 2f;
                fillPaint.setStyle(Paint.Style.FILL);
                fillPaint.setShader(null);
                fillPaint.setColor(0x24FFFFFF);
                rect.set(bx, barTop, bx + barW, barTop + barH);
                c.drawRoundRect(rect, barH / 2f, barH / 2f, fillPaint);
                if (pct > 0f) {
                    float fw = Math.max(barH, barW * safePct / 100f);
                    fillPaint.setColor(color);
                    rect.set(bx, barTop, bx + Math.min(barW, fw), barTop + barH);
                    c.drawRoundRect(rect, barH / 2f, barH / 2f, fillPaint);
                }
            }
        } else {
            String info = s == null ? "每核负载 --"
                    : "平均负载 " + loadPercent(s) + " · " + s.coreCount + " 核";
            drawText(c, info, w / 2f, 58f, SIZE_VALUE, COLOR_MUTE, tfMed, Paint.Align.CENTER);
        }
    }

    private void drawCapsule(Canvas c, float w, float h) {
        drawGlass(c, w, h, 22f);
        MetricSnapshot s = snapshot;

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
            drawText(c, labels[i], x, 24f, SIZE_LABEL, COLOR_DIM, tfMed, Paint.Align.LEFT);
            drawText(c, values[i], x, 57f, SIZE_MAIN, colors[i], tfBold, Paint.Align.LEFT);
        }

        if (showCoreLoads) {
            drawCoreLoads(c, 16f, 66f, showNet ? 244f : w - 32f, 48f, s, false);
        } else {
            String info = s == null ? "每核负载 --"
                    : "平均负载 " + loadPercent(s) + " · " + s.coreCount + " 核";
            drawText(c, info, 16f, 99f, SIZE_VALUE, COLOR_MUTE, tfMed, Paint.Align.LEFT);
        }

        if (showNet) {
            long rx = s == null ? -1 : s.netRxBps;
            long tx = s == null ? -1 : s.netTxBps;
            drawText(c, "↓ " + Formatters.speedCompact(rx), w - 16f, 90f, SIZE_VALUE, COLOR_NET, tfMed, Paint.Align.RIGHT);
            drawText(c, "↑ " + Formatters.speedCompact(tx), w - 16f, 111f, SIZE_VALUE, COLOR_DIM, tfMed, Paint.Align.RIGHT);
        }
    }

    private void drawDashboard(Canvas c, float w, float h) {
        drawGlass(c, w, h, 22f);
        MetricSnapshot s = snapshot;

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
            subs[0] = s.coreCount + " 核";
            subs[1] = "可用 " + Formatters.mbToGb(s.memAvailMb).replace(" ", "");
            subs[2] = temp < 0f ? "不可用" : (temp >= tempThreshold + 8f ? "过热" : (temp >= tempThreshold ? "偏高" : "正常"));
        }
        String[] units = {"%", "%", "°C"};

        for (int i = 0; i < 3; i++) {
            float cx = 16f + colW * i + colW / 2f;
            drawText(c, labels[i], cx, 27f, SIZE_LABEL, COLOR_DIM, tfMed, Paint.Align.CENTER);
            drawHudRing(c, cx, 85f, 39f, 6.5f, values[i], 100f, units[i], subs[i], colors[i]);
        }

        float boxY = 136f;
        float boxH = 66f;
        float boxW = showNet ? 264f : w - 32f;
        drawSoftBox(c, 16f, boxY, boxW, boxH, 14f);
        if (showCoreLoads) {
            drawCoreLoads(c, 26f, boxY, boxW - 20f, boxH, s, true);
        } else {
            String info = s == null ? "每核负载 --"
                    : "平均负载 " + loadPercent(s) + " · " + s.coreCount + " 核";
            drawText(c, info, 16f + boxW / 2f, boxY + boxH / 2f + 8f, SIZE_VALUE,
                    COLOR_MUTE, tfMed, Paint.Align.CENTER);
        }

        if (showNet) {
            long rx = s == null ? -1 : s.netRxBps;
            long tx = s == null ? -1 : s.netTxBps;
            drawText(c, "↓ " + Formatters.speedCompact(rx), w - 16f, 170f, SIZE_VALUE, COLOR_NET, tfBold, Paint.Align.RIGHT);
            drawText(c, "↑ " + Formatters.speedCompact(tx), w - 16f, 195f, SIZE_VALUE, COLOR_DIM, tfBold, Paint.Align.RIGHT);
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
        float labelSize = SIZE_LABEL;
        float valueSize = SIZE_VALUE;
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
        float numSize = SIZE_MAIN;
        float unitSize = 10f;
        float nw = measure(num, numSize, tfBold);
        float uw = unit.isEmpty() ? 0f : measure(unit, unitSize, tfMed);
        float gap = unit.isEmpty() ? 0f : 0.8f;
        float total = nw + gap + uw;
        float startX = cx - total / 2f;
        float hasSub = sub.isEmpty() ? 0f : 3f;
        float baseY = cy + numSize * 0.34f - hasSub;
        drawText(c, num, startX, baseY, numSize, COLOR_TEXT, tfBold, Paint.Align.LEFT);
        if (!unit.isEmpty()) {
            drawText(c, unit, startX + nw + gap, baseY - 0.4f, unitSize, COLOR_DIM, tfMed, Paint.Align.LEFT);
        }
        if (!sub.isEmpty()) {
            drawText(c, sub, cx, baseY + 16f, 10.5f, COLOR_DIM, tfMed, Paint.Align.CENTER);
        }
    }

    /** 在指定区域按列显示每个 CPU 核心的实时负载（百分比 + 迷你进度条）；roomy=true 用于仪表盘。 */
    private void drawCoreLoads(Canvas c, float x, float y, float w, float h, MetricSnapshot s, boolean roomy) {
        if (s == null || s.corePct == null || s.corePct.length == 0) {
            String fallback = s == null ? "每核负载 --"
                    : "平均负载 " + loadPercent(s) + " · " + s.coreCount + " 核";
            drawText(c, fallback, x + w / 2f, y + h / 2f + 3f,
                    SIZE_VALUE, COLOR_MUTE, tfMed, Paint.Align.CENTER);
            return;
        }
        int n = s.corePct.length;
        float colW = w / n;
        float labelSize = SIZE_LABEL;
        float baseValueSize = SIZE_VALUE;
        float labelY = roomy ? y + 20f : y + 14f;
        float valueY = roomy ? y + 42f : y + 35f;
        float barTop = roomy ? y + 50f : y + 41f;
        float barH = roomy ? 4f : 3.5f;
        for (int i = 0; i < n; i++) {
            float cx = x + colW * (i + 0.5f);
            float pct = s.corePct[i];
            float safePct = pct < 0f ? 0f : Math.min(100f, pct);
            drawText(c, "C" + i, cx, labelY, labelSize, COLOR_MUTE, tfMed, Paint.Align.CENTER);
            String value = pct < 0f ? "--" : Math.round(safePct) + "%";
            float size = fitSize(value, baseValueSize, tfBold, colW - 2f);
            int color = pct < 0f ? COLOR_MUTE
                    : (safePct >= 85f ? COLOR_DANGER : (safePct >= 60f ? COLOR_AMBER : COLOR_CYAN));
            drawText(c, value, cx, valueY, size, color, tfBold, Paint.Align.CENTER);

            float barW = Math.max(8f, colW - 10f);
            float bx = cx - barW / 2f;
            fillPaint.setStyle(Paint.Style.FILL);
            fillPaint.setShader(null);
            fillPaint.setColor(0x24FFFFFF);
            rect.set(bx, barTop, bx + barW, barTop + barH);
            c.drawRoundRect(rect, barH / 2f, barH / 2f, fillPaint);
            if (pct > 0f) {
                float fw = Math.max(barH, barW * safePct / 100f);
                fillPaint.setColor(color);
                rect.set(bx, barTop, bx + Math.min(barW, fw), barTop + barH);
                c.drawRoundRect(rect, barH / 2f, barH / 2f, fillPaint);
            }
        }
    }

    private static String loadPercent(MetricSnapshot s) {
        if (s == null || s.cpuPct < 0f) {
            return "--";
        }
        return Math.round(s.cpuPct) + "%";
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
