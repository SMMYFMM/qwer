package com.carperf.widget;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.util.AttributeSet;
import android.view.View;

/** 270° 圆弧仪表，中心显示数值 + 单位 + 可选副标签。 */
public class RingGaugeView extends View {

    private final Paint trackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint glowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint arcPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint capPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint valuePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint unitPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint subPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF oval = new RectF();

    private float value = -1f;
    private float max = 100f;
    private String unit = "%";
    private String sub = "";
    private int color = Color.parseColor("#2DE2C4");
    private final float density;

    public RingGaugeView(Context context) {
        this(context, null);
    }

    public RingGaugeView(Context context, AttributeSet attrs) {
        super(context, attrs);
        density = context.getResources().getDisplayMetrics().density;
        setupPaints();
        setWillNotDraw(false);
    }

    private void setupPaints() {
        float stroke = 7f * density;
        trackPaint.setStyle(Paint.Style.STROKE);
        trackPaint.setStrokeWidth(stroke);
        trackPaint.setStrokeCap(Paint.Cap.ROUND);
        trackPaint.setColor(Color.parseColor("#1AFFFFFF"));

        glowPaint.setStyle(Paint.Style.STROKE);
        glowPaint.setStrokeWidth(stroke * 2.2f);
        glowPaint.setStrokeCap(Paint.Cap.ROUND);

        arcPaint.setStyle(Paint.Style.STROKE);
        arcPaint.setStrokeWidth(stroke);
        arcPaint.setStrokeCap(Paint.Cap.ROUND);

        capPaint.setStyle(Paint.Style.FILL);

        valuePaint.setColor(Color.parseColor("#F1F6FB"));
        valuePaint.setTypeface(Typeface.create("sans-serif", Typeface.BOLD));
        valuePaint.setFontFeatureSettings("tnum");
        valuePaint.setTextAlign(Paint.Align.LEFT);

        unitPaint.setColor(Color.parseColor("#93A3B5"));
        unitPaint.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        unitPaint.setFontFeatureSettings("tnum");
        unitPaint.setTextAlign(Paint.Align.LEFT);

        subPaint.setColor(Color.parseColor("#7A8A9C"));
        subPaint.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        subPaint.setTextAlign(Paint.Align.CENTER);
    }

    /** value 为原始值（如 46），max 为满量程（如 100）。 */
    public void setValue(float value, float max, String unit) {
        setValue(value, max, unit, "");
    }

    public void setValue(float value, float max, String unit, String sub) {
        this.value = value;
        this.max = max;
        this.unit = unit == null ? "" : unit;
        this.sub = sub == null ? "" : sub;
        invalidate();
    }

    public void setColor(int color) {
        this.color = color;
        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) {
            return;
        }
        float size = Math.min(w, h);
        float stroke = 7f * density;
        float pad = stroke * 0.5f + 2f * density;
        float left = (w - size) / 2f + pad;
        float top = (h - size) / 2f + pad;
        oval.set(left, top, left + size - 2f * pad, top + size - 2f * pad);

        final float startAngle = 135f;
        final float sweepTotal = 270f;
        canvas.drawArc(oval, startAngle, sweepTotal, false, trackPaint);

        float frac = value < 0f ? 0f : Math.max(0f, Math.min(1f, value / Math.max(0.001f, max)));
        float sweep = sweepTotal * frac;
        if (sweep > 0.8f) {
            glowPaint.setColor(withAlpha(color, 48));
            canvas.drawArc(oval, startAngle, sweep, false, glowPaint);
            arcPaint.setColor(color);
            canvas.drawArc(oval, startAngle, sweep, false, arcPaint);

            double rad = Math.toRadians(startAngle + sweep);
            float cx = oval.centerX() + oval.width() * 0.5f * (float) Math.cos(rad);
            float cy = oval.centerY() + oval.height() * 0.5f * (float) Math.sin(rad);
            capPaint.setColor(mixWithWhite(color, 0.45f));
            canvas.drawCircle(cx, cy, stroke * 0.62f, capPaint);
        }

        String num = value < 0f ? "--" : String.valueOf(Math.round(value));
        float vs = size * 0.25f;
        float us = vs * 0.46f;
        valuePaint.setTextSize(vs);
        unitPaint.setTextSize(us);
        subPaint.setTextSize(size * 0.092f);

        float numW = valuePaint.measureText(num);
        float unitW = unit.isEmpty() ? 0f : unitPaint.measureText(unit);
        float gap = unit.isEmpty() ? 0f : 1.2f * density;
        float totalW = numW + gap + unitW;
        float startX = w / 2f - totalW / 2f;
        float hasSub = sub.isEmpty() ? 0f : size * 0.095f;
        float baseY = h / 2f + vs * 0.34f - hasSub * 0.45f;
        canvas.drawText(num, startX, baseY, valuePaint);
        if (!unit.isEmpty()) {
            canvas.drawText(unit, startX + numW + gap, baseY - vs * 0.04f, unitPaint);
        }
        if (!sub.isEmpty()) {
            canvas.drawText(sub, w / 2f, baseY + size * 0.155f, subPaint);
        }
    }

    private static int withAlpha(int color, int alpha) {
        return (color & 0x00FFFFFF) | ((alpha & 0xFF) << 24);
    }

    private static int mixWithWhite(int color, float ratio) {
        int r = (int) (Color.red(color) + (255 - Color.red(color)) * ratio);
        int g = (int) (Color.green(color) + (255 - Color.green(color)) * ratio);
        int b = (int) (Color.blue(color) + (255 - Color.blue(color)) * ratio);
        return Color.rgb(Math.min(255, r), Math.min(255, g), Math.min(255, b));
    }
}
