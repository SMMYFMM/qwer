package com.carperf.widget;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.util.AttributeSet;
import android.view.View;

import com.carperf.monitor.CpuReader;

/** 每核心占用率迷你柱状图。 */
public class CoreBarsView extends View {

    private final Paint trackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint barPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();
    private final float density;
    private float[] data = new float[0];

    public CoreBarsView(Context context) {
        this(context, null);
    }

    public CoreBarsView(Context context, AttributeSet attrs) {
        super(context, attrs);
        density = context.getResources().getDisplayMetrics().density;
        trackPaint.setColor(Color.parseColor("#1AFFFFFF"));
        barPaint.setStyle(Paint.Style.FILL);
        textPaint.setColor(Color.parseColor("#6B7A8C"));
        textPaint.setTextSize(9f * density);
        textPaint.setTextAlign(Paint.Align.CENTER);
        textPaint.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
    }

    public void setData(float[] pct) {
        data = pct == null ? new float[0] : pct;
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
        int n = data.length;
        if (n == 0) {
            canvas.drawText("--", w / 2f, h / 2f + 3f * density, textPaint);
            return;
        }
        float bottom = h - 1f * density;
        float top = 1f * density;
        float gap = 4f * density;
        float barW = Math.min(16f * density, (w - gap * (n - 1)) / n);
        float totalW = barW * n + gap * (n - 1);
        float startX = (w - totalW) / 2f;
        float radius = Math.min(barW / 2f, 3f * density);

        for (int i = 0; i < n; i++) {
            float x = startX + i * (barW + gap);
            rect.set(x, top, x + barW, bottom);
            canvas.drawRoundRect(rect, radius, radius, trackPaint);

            float pct = data[i];
            if (pct < 0f) {
                pct = 0f;
            }
            pct = Math.min(100f, pct);
            float fullH = bottom - top;
            float fillH = Math.max(2f * density, fullH * pct / 100f);
            int color;
            if (pct >= 85f) {
                color = Color.parseColor("#FF5E6C");
            } else if (pct >= 60f) {
                color = Color.parseColor("#FFB454");
            } else {
                color = Color.parseColor("#2DE2C4");
            }
            barPaint.setColor(color);
            rect.set(x, bottom - fillH, x + barW, bottom);
            canvas.drawRoundRect(rect, radius, radius, barPaint);
        }
    }
}
