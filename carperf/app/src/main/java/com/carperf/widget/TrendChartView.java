package com.carperf.widget;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.DashPathEffect;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.util.AttributeSet;
import android.view.View;

import com.carperf.model.SeriesPoint;
import com.carperf.util.Formatters;

import java.util.ArrayList;
import java.util.List;

/** 多序列趋势图：CPU / 内存（0-100%）与温度（0-100°C 共用刻度）。 */
public class TrendChartView extends View {

    private static final int COLOR_CPU = Color.parseColor("#2DE2C4");
    private static final int COLOR_MEM = Color.parseColor("#8C7BFF");
    private static final int COLOR_TEMP = Color.parseColor("#FFB454");
    private static final int COLOR_TEXT = Color.parseColor("#6B7A8C");

    private final Paint gridPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint axisPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint cpuPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint memPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint tempPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint thresholdPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint emptyPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint dotPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF plot = new RectF();
    private final float density;

    private List<SeriesPoint> points = new ArrayList<>();
    private float tempThreshold = 80f;

    public TrendChartView(Context context) {
        this(context, null);
    }

    public TrendChartView(Context context, AttributeSet attrs) {
        super(context, attrs);
        density = context.getResources().getDisplayMetrics().density;
        gridPaint.setColor(Color.parseColor("#12FFFFFF"));
        gridPaint.setStrokeWidth(1f * density);

        axisPaint.setColor(COLOR_TEXT);
        axisPaint.setTextSize(9.5f * density);
        axisPaint.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));

        configureLine(cpuPaint, COLOR_CPU);
        configureLine(memPaint, COLOR_MEM);
        configureLine(tempPaint, COLOR_TEMP);

        thresholdPaint.setColor(Color.parseColor("#66FFB454"));
        thresholdPaint.setStyle(Paint.Style.STROKE);
        thresholdPaint.setStrokeWidth(1f * density);
        thresholdPaint.setPathEffect(new DashPathEffect(new float[]{4f * density, 4f * density}, 0));

        emptyPaint.setColor(Color.parseColor("#5E6C7D"));
        emptyPaint.setTextSize(12f * density);
        emptyPaint.setTextAlign(Paint.Align.CENTER);
        emptyPaint.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));

        dotPaint.setStyle(Paint.Style.FILL);
    }

    private void configureLine(Paint p, int color) {
        p.setColor(color);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(2f * density);
        p.setStrokeCap(Paint.Cap.ROUND);
        p.setStrokeJoin(Paint.Join.ROUND);
    }

    public void setPoints(List<SeriesPoint> pts) {
        points = pts == null ? new ArrayList<>() : new ArrayList<>(pts);
        invalidate();
    }

    public void setTempThreshold(float threshold) {
        tempThreshold = threshold;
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
        float left = 30f * density;
        float right = 8f * density;
        float top = 8f * density;
        float bottom = 20f * density;
        plot.set(left, top, w - right, h - bottom);
        if (plot.width() <= 4f || plot.height() <= 4f) {
            return;
        }

        // 网格与 Y 轴
        axisPaint.setTextAlign(Paint.Align.RIGHT);
        for (int i = 0; i <= 4; i++) {
            float y = plot.top + plot.height() * i / 4f;
            canvas.drawLine(plot.left, y, plot.right, y, gridPaint);
            String label = String.valueOf(100 - i * 25);
            canvas.drawText(label, plot.left - 6f * density, y + axisPaint.getTextSize() * 0.35f, axisPaint);
        }
        canvas.drawLine(plot.left, plot.top, plot.left, plot.bottom, gridPaint);

        // 温度阈值线
        if (tempThreshold > 0f && tempThreshold <= 100f) {
            float ty = plot.top + plot.height() * (1f - tempThreshold / 100f);
            canvas.drawLine(plot.left, ty, plot.right, ty, thresholdPaint);
        }

        if (points.size() < 2) {
            canvas.drawText("等待采样数据…", plot.centerX(), plot.centerY() + 4f * density, emptyPaint);
            return;
        }

        long minTs = points.get(0).ts;
        long maxTs = points.get(points.size() - 1).ts;
        if (maxTs <= minTs) {
            maxTs = minTs + 1000;
        }

        canvas.save();
        canvas.clipRect(plot);
        drawSeries(canvas, 0, cpuPaint, true, minTs, maxTs);
        drawSeries(canvas, 1, memPaint, false, minTs, maxTs);
        drawSeries(canvas, 2, tempPaint, false, minTs, maxTs);
        canvas.restore();

        // X 轴时间刻度
        long span = maxTs - minTs;
        axisPaint.setTextAlign(Paint.Align.CENTER);
        int ticks = 4;
        for (int i = 0; i < ticks; i++) {
            float fraction = i / (float) (ticks - 1);
            long t = minTs + (long) (span * fraction);
            String label;
            if (span < 10 * 60 * 1000L) {
                label = Formatters.clock(t);
            } else if (span < 24 * 3600 * 1000L) {
                label = Formatters.clockMinute(t);
            } else {
                label = Formatters.dateTime(t);
            }
            float x = plot.left + plot.width() * fraction;
            if (i == 0) {
                axisPaint.setTextAlign(Paint.Align.LEFT);
                x = plot.left;
            } else if (i == ticks - 1) {
                axisPaint.setTextAlign(Paint.Align.RIGHT);
                x = plot.right;
            }
            canvas.drawText(label, x, h - 4f * density, axisPaint);
        }
    }

    private void drawSeries(Canvas canvas, int which, Paint linePaint, boolean fill, long minTs, long maxTs) {
        Path line = new Path();
        Path area = new Path();
        boolean active = false;
        float lastX = 0f;
        float lastY = 0f;
        float lastValidX = 0f;
        float lastValidY = 0f;
        boolean hasLast = false;

        for (SeriesPoint p : points) {
            float v = which == 0 ? p.cpu : (which == 1 ? p.mem : p.temp);
            if (v < 0f) {
                if (active && fill) {
                    area.lineTo(lastX, plot.bottom);
                    area.close();
                }
                active = false;
                continue;
            }
            v = Math.min(100f, v);
            float x = plot.left + plot.width() * (p.ts - minTs) / (float) (maxTs - minTs);
            float y = plot.top + plot.height() * (1f - v / 100f);
            if (!active) {
                line.moveTo(x, y);
                if (fill) {
                    area.moveTo(x, plot.bottom);
                    area.lineTo(x, y);
                }
                active = true;
            } else {
                line.lineTo(x, y);
                if (fill) {
                    area.lineTo(x, y);
                }
            }
            lastX = x;
            lastY = y;
            lastValidX = x;
            lastValidY = y;
            hasLast = true;
        }
        if (active && fill) {
            area.lineTo(lastX, plot.bottom);
            area.close();
        }

        if (fill) {
            fillPaint.setShader(new LinearGradient(0f, plot.top, 0f, plot.bottom,
                    withAlpha(linePaint.getColor(), 70), withAlpha(linePaint.getColor(), 0), Shader.TileMode.CLAMP));
            canvas.drawPath(area, fillPaint);
        }
        canvas.drawPath(line, linePaint);
        if (hasLast) {
            dotPaint.setColor(linePaint.getColor());
            canvas.drawCircle(lastValidX, lastValidY, 2.6f * density, dotPaint);
            dotPaint.setColor(Color.parseColor("#F1F6FB"));
            canvas.drawCircle(lastValidX, lastValidY, 1.2f * density, dotPaint);
        }
    }

    private static int withAlpha(int color, int alpha) {
        return (color & 0x00FFFFFF) | ((alpha & 0xFF) << 24);
    }
}
