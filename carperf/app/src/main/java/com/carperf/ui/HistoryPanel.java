package com.carperf.ui;

import android.content.Context;
import android.graphics.Typeface;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.carperf.R;
import com.carperf.data.MetricsStore;
import com.carperf.model.AppUsageInfo;
import com.carperf.model.EventInfo;
import com.carperf.model.RangeStats;
import com.carperf.model.SeriesPoint;
import com.carperf.model.SessionInfo;
import com.carperf.monitor.AppUsageCollector;
import com.carperf.util.Formatters;
import com.carperf.util.Prefs;
import com.carperf.widget.SegmentedControl;
import com.carperf.widget.TrendChartView;

import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** 历史趋势与告警事件面板。 */
public class HistoryPanel {

    public interface Host {
        void onExportRequested(long startTs, long endTs);

        void onToast(String message);
    }

    private static final long[] RANGE_MS = {
            10 * 60 * 1000L,
            60 * 60 * 1000L,
            6 * 60 * 60 * 1000L,
            24 * 60 * 60 * 1000L,
            7 * 24 * 60 * 60 * 1000L
    };
    private static final int MAX_CHART_POINTS = 240;

    private final Context ctx;
    private final Prefs prefs;
    private final Host host;
    private final View root;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final ExecutorService executor = Executors.newSingleThreadExecutor();

    private final SegmentedControl segRange;
    private final TextView btnExport;
    private final LinearLayout sessionChips;
    private final TextView tvStatAvgCpu;
    private final TextView tvStatPeakCpu;
    private final TextView tvStatAvgMem;
    private final TextView tvStatPeakMem;
    private final TextView tvStatMaxTemp;
    private final TextView tvStatSamples;
    private final TextView tvChartRange;
    private final TrendChartView chart;
    private final TextView tvAppsMeta;
    private final TextView tvAppsNote;
    private final LinearLayout appsContainer;
    private final TextView tvAppsEmpty;
    private final TextView tvEventsCount;
    private final LinearLayout eventsContainer;
    private final TextView tvEventsEmpty;

    private int rangeIndex = 1;
    private Long selectedSessionId = null;
    private long selectedStartTs = 0;
    private long selectedEndTs = 0;
    private boolean visible = false;
    private int generation = 0;
    private String sessionsSignature = "";
    private long currentStart = 0;
    private long currentEnd = 0;
    private long currentCount = 0;
    private boolean destroyed = false;

    private final Runnable refreshTask = new Runnable() {
        @Override
        public void run() {
            if (!visible || destroyed) {
                return;
            }
            reload();
            mainHandler.postDelayed(this, 5000);
        }
    };

    public HistoryPanel(Context context, ViewGroup container, Prefs prefs, Host host) {
        this.ctx = context;
        this.prefs = prefs;
        this.host = host;
        root = LayoutInflater.from(context).inflate(R.layout.panel_history, container, false);
        container.addView(root);

        segRange = root.findViewById(R.id.seg_range);
        btnExport = root.findViewById(R.id.btn_export);
        sessionChips = root.findViewById(R.id.session_chips);
        tvStatAvgCpu = root.findViewById(R.id.tv_stat_avg_cpu);
        tvStatPeakCpu = root.findViewById(R.id.tv_stat_peak_cpu);
        tvStatAvgMem = root.findViewById(R.id.tv_stat_avg_mem);
        tvStatPeakMem = root.findViewById(R.id.tv_stat_peak_mem);
        tvStatMaxTemp = root.findViewById(R.id.tv_stat_max_temp);
        tvStatSamples = root.findViewById(R.id.tv_stat_samples);
        tvChartRange = root.findViewById(R.id.tv_chart_range);
        chart = root.findViewById(R.id.chart_history);
        tvAppsMeta = root.findViewById(R.id.tv_apps_meta);
        tvAppsNote = root.findViewById(R.id.tv_apps_note);
        appsContainer = root.findViewById(R.id.apps_container);
        tvAppsEmpty = root.findViewById(R.id.tv_apps_empty);
        tvEventsCount = root.findViewById(R.id.tv_events_count);
        eventsContainer = root.findViewById(R.id.events_container);
        tvEventsEmpty = root.findViewById(R.id.tv_events_empty);

        segRange.setOptions(new String[]{"10 分钟", "1 小时", "6 小时", "24 小时", "7 天"});
        segRange.setSelectedIndex(rangeIndex);
        segRange.setOnSelectListener(index -> {
            rangeIndex = index;
            selectedSessionId = null;
            sessionsSignature = "";
            generation++;
            reload();
        });
        chart.setTempThreshold(prefs.tempThreshold());
        btnExport.setOnClickListener(v -> {
            if (currentCount > 0) {
                host.onExportRequested(currentStart, currentEnd);
            } else {
                host.onToast("当前时间范围没有可导出的数据");
            }
        });
        btnExport.setEnabled(false);
        btnExport.setAlpha(0.45f);
    }

    public View getView() {
        return root;
    }

    public void onShown() {
        visible = true;
        chart.setTempThreshold(prefs.tempThreshold());
        mainHandler.removeCallbacks(refreshTask);
        reload();
        mainHandler.postDelayed(refreshTask, 5000);
    }

    public void onHidden() {
        visible = false;
        mainHandler.removeCallbacks(refreshTask);
        generation++;
    }

    public void forceReload() {
        if (visible) {
            reload();
        }
    }

    public void destroy() {
        destroyed = true;
        visible = false;
        mainHandler.removeCallbacks(refreshTask);
        executor.shutdownNow();
    }

    private void reload() {
        if (!visible || destroyed) {
            return;
        }
        final long now = System.currentTimeMillis();
        final long start;
        final long end;
        if (selectedSessionId != null) {
            start = selectedStartTs;
            end = selectedEndTs > 0 ? selectedEndTs : now;
        } else {
            start = now - RANGE_MS[rangeIndex];
            end = now;
        }
        final int gen = ++generation;
        executor.execute(() -> {
            if (destroyed) {
                return;
            }
            MetricsStore store = MetricsStore.get(ctx);
            List<SeriesPoint> pts = store.querySeries(start, end, MAX_CHART_POINTS);
            RangeStats stats = store.queryStats(start, end);
            List<AppUsageInfo> apps = store.queryAppUsage(start, end, 12);
            List<EventInfo> events = store.queryEvents(start, end, 12);
            List<SessionInfo> sessions = store.querySessions();
            mainHandler.post(() -> {
                if (destroyed || !visible || gen != generation) {
                    return;
                }
                bind(pts, stats, apps, events, sessions, start, end);
            });
        });
    }

    private void bind(List<SeriesPoint> pts, RangeStats stats, List<AppUsageInfo> apps,
                      List<EventInfo> events, List<SessionInfo> sessions, long start, long end) {
        currentStart = start;
        currentEnd = end;
        currentCount = stats.count;

        chart.setTempThreshold(prefs.tempThreshold());
        chart.setPoints(pts);

        tvStatAvgCpu.setText(Formatters.pct(stats.avgCpu));
        tvStatPeakCpu.setText(Formatters.pct(stats.maxCpu));
        tvStatAvgMem.setText(Formatters.pct(stats.avgMem));
        tvStatPeakMem.setText(Formatters.pct(stats.maxMem));
        tvStatMaxTemp.setText(Formatters.temp(stats.maxTemp));
        tvStatSamples.setText(stats.count > 0 ? String.format(Locale.US, "%,d", stats.count) : "--");

        long span = Math.max(0, end - start);
        if (stats.count == 0) {
            tvChartRange.setText("暂无数据");
        } else if (selectedSessionId != null) {
            tvChartRange.setText("会话 · " + Formatters.durationShort(span));
        } else if (span > 24 * 60 * 60 * 1000L) {
            tvChartRange.setText(Formatters.dateTime(start) + " – " + Formatters.dateTime(end));
        } else {
            tvChartRange.setText(Formatters.clockMinute(start) + " – " + Formatters.clockMinute(end));
        }

        boolean canExport = stats.count > 0;
        btnExport.setEnabled(canExport);
        btnExport.setAlpha(canExport ? 1f : 0.45f);

        // 选中会话若已结束，同步 endTs，下次刷新用精确范围
        if (selectedSessionId != null) {
            for (SessionInfo s : sessions) {
                if (s.id == selectedSessionId && s.endTs > 0) {
                    selectedEndTs = s.endTs;
                    break;
                }
            }
        }
        bindSessionChips(sessions);
        bindApps(apps, stats.count);
        bindEvents(events, span);
    }

    private void bindApps(List<AppUsageInfo> apps, long sampleCount) {
        appsContainer.removeAllViews();
        boolean usage = AppUsageCollector.hasUsageAccess(ctx);
        boolean dump = AppUsageCollector.hasDumpPermission(ctx);
        tvAppsMeta.setText("每 5 秒采样");

        String note;
        if (!usage && !dump) {
            note = "尚未授权应用占用：在「设置 → ADB 快速授权」执行命令后可统计各应用 CPU / 内存 / 前台时长。";
        } else if (!dump) {
            note = "已授权前台时长 / 流量；各应用 CPU / 内存需再执行 DUMP 授权命令（见「设置 → ADB 快速授权」）。";
        } else if (!usage) {
            note = "已授权 CPU / 内存；前台时长需再执行 GET_USAGE_STATS 授权命令（见「设置 → ADB 快速授权」）。";
        } else {
            note = "CPU 为整机占比，内存为 PSS；以下为当前时间范围内的均值 / 峰值。";
        }
        tvAppsNote.setText(note);
        tvAppsNote.setVisibility(View.VISIBLE);

        if (apps == null || apps.isEmpty()) {
            if (sampleCount <= 0) {
                tvAppsEmpty.setText("当前时间范围没有采样数据。");
            } else if (!usage && !dump) {
                tvAppsEmpty.setText("暂无应用占用数据：执行「设置 → ADB 快速授权」中的命令后重新录制即可。");
            } else {
                tvAppsEmpty.setText("当前时间范围没有应用占用数据；应用占用仅在录制时每 5 秒采集一次。");
            }
            tvAppsEmpty.setVisibility(View.VISIBLE);
            return;
        }
        tvAppsEmpty.setVisibility(View.GONE);
        int rank = 1;
        for (AppUsageInfo app : apps) {
            appsContainer.addView(buildAppRow(app, rank++));
        }
    }

    private View buildAppRow(AppUsageInfo app, int rank) {
        LinearLayout box = new LinearLayout(ctx);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(0, dp(6), 0, dp(6));

        LinearLayout top = new LinearLayout(ctx);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);

        TextView idx = new TextView(ctx);
        idx.setText(String.valueOf(rank));
        idx.setTextSize(11f);
        idx.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        idx.setTextColor(ctx.getColor(rank <= 3 ? R.color.cyan_bright : R.color.text_mute));
        top.addView(idx, new LinearLayout.LayoutParams(dp(20), ViewGroup.LayoutParams.WRAP_CONTENT));

        TextView name = new TextView(ctx);
        name.setText(app.label != null && !app.label.isEmpty() ? app.label : app.pkg);
        name.setTextSize(12.5f);
        name.setSingleLine(true);
        name.setEllipsize(android.text.TextUtils.TruncateAt.END);
        name.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        name.setTextColor(ctx.getColor(R.color.text));
        top.addView(name, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView pkg = new TextView(ctx);
        pkg.setText(app.pkg);
        pkg.setTextSize(9.5f);
        pkg.setSingleLine(true);
        pkg.setEllipsize(android.text.TextUtils.TruncateAt.END);
        pkg.setTextColor(ctx.getColor(R.color.text_mute));
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        plp.setMarginStart(dp(8));
        top.addView(pkg, plp);

        box.addView(top);

        StringBuilder sb = new StringBuilder();
        if (app.maxCpu >= 0f) {
            appendPart(sb, "CPU 均 " + fmtPct(app.avgCpu) + " / 峰 " + fmtPct(app.maxCpu));
        }
        if (app.maxMem >= 0f) {
            appendPart(sb, "内存 均 " + Math.round(Math.max(0f, app.avgMem)) + "MB / 峰 "
                    + Math.round(Math.max(0f, app.maxMem)) + "MB");
        }
        if (app.fgSec >= 0.5f) {
            appendPart(sb, "前台 " + Formatters.durationShort((long) (app.fgSec * 1000f)));
        }
        if (app.rxBytes > 0 || app.txBytes > 0) {
            appendPart(sb, "流量 ↓" + Formatters.fileSize(Math.max(0, app.rxBytes))
                    + " ↑" + Formatters.fileSize(Math.max(0, app.txBytes)));
        }
        TextView metrics = new TextView(ctx);
        metrics.setText(sb.length() > 0 ? sb.toString() : "无可用指标");
        metrics.setTextSize(10.5f);
        metrics.setTextColor(ctx.getColor(R.color.text_dim));
        metrics.setLineSpacing(dp(2), 1f);
        LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        mlp.setMarginStart(dp(20));
        mlp.topMargin = dp(2);
        box.addView(metrics, mlp);
        return box;
    }

    private static void appendPart(StringBuilder sb, String part) {
        if (sb.length() > 0) {
            sb.append("  ·  ");
        }
        sb.append(part);
    }

    private static String fmtPct(float v) {
        if (v < 0f) {
            return "--";
        }
        if (v >= 10f) {
            return String.format(Locale.US, "%.0f%%", v);
        }
        return String.format(Locale.US, "%.1f%%", v);
    }

    private void bindSessionChips(List<SessionInfo> sessions) {
        StringBuilder sig = new StringBuilder();
        sig.append(selectedSessionId == null ? "all" : selectedSessionId);
        int shown = 0;
        for (SessionInfo s : sessions) {
            if (shown >= 15) {
                break;
            }
            sig.append('|').append(s.id).append(':').append(s.startTs).append(':')
                    .append(s.endTs);
            shown++;
        }
        if (sig.toString().equals(sessionsSignature)) {
            return;
        }
        sessionsSignature = sig.toString();
        sessionChips.removeAllViews();
        addSessionChip("全部记录", null, selectedSessionId == null);
        long now = System.currentTimeMillis();
        for (int i = 0; i < sessions.size() && i < 15; i++) {
            SessionInfo s = sessions.get(i);
            long dur = Math.max(0, (s.endTs > 0 ? s.endTs : now) - s.startTs);
            String label = Formatters.dateTime(s.startTs) + " · " + Formatters.durationShort(dur)
                    + (s.endTs <= 0 ? " · 录制中" : "");
            addSessionChip(label, s, selectedSessionId != null && selectedSessionId == s.id);
        }
    }

    private void addSessionChip(String label, SessionInfo session, boolean active) {
        TextView chip = new TextView(ctx);
        chip.setText(label);
        chip.setTextSize(11.5f);
        chip.setSingleLine(true);
        chip.setGravity(Gravity.CENTER);
        chip.setPadding(dp(12), dp(6), dp(12), dp(6));
        chip.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        chip.setBackgroundResource(active ? R.drawable.bg_chip_active : R.drawable.bg_chip);
        chip.setTextColor(ctx.getColor(active ? R.color.cyan_bright : R.color.text_dim));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMarginEnd(dp(6));
        chip.setOnClickListener(v -> {
            selectedSessionId = session == null ? null : session.id;
            if (session != null) {
                selectedStartTs = session.startTs;
                selectedEndTs = session.endTs;
            }
            sessionsSignature = "";
            generation++;
            reload();
        });
        sessionChips.addView(chip, lp);
    }

    private void bindEvents(List<EventInfo> events, long spanMs) {
        eventsContainer.removeAllViews();
        tvEventsCount.setText(events.size() + " 条");
        if (events.isEmpty()) {
            tvEventsEmpty.setVisibility(View.VISIBLE);
            return;
        }
        tvEventsEmpty.setVisibility(View.GONE);
        for (EventInfo e : events) {
            LinearLayout row = new LinearLayout(ctx);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(0, dp(5), 0, dp(5));

            View dot = new View(ctx);
            int dotRes = e.level >= 2 ? R.drawable.bg_dot_red
                    : (e.level == 1 ? R.drawable.bg_dot_amber : R.drawable.bg_dot_green);
            dot.setBackgroundResource(dotRes);
            LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(dp(7), dp(7));
            row.addView(dot, dlp);

            TextView msg = new TextView(ctx);
            msg.setText(e.message);
            msg.setTextSize(12f);
            msg.setTextColor(ctx.getColor(R.color.text));
            LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            mlp.setMarginStart(dp(9));
            row.addView(msg, mlp);

            TextView time = new TextView(ctx);
            time.setText(spanMs > 24 * 60 * 60 * 1000L ? Formatters.dateTime(e.ts) : Formatters.clockMinute(e.ts));
            time.setTextSize(10f);
            time.setTextColor(ctx.getColor(R.color.text_mute));
            LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            tlp.setMarginStart(dp(8));
            row.addView(time, tlp);

            eventsContainer.addView(row);
        }
    }

    private int dp(float v) {
        return Math.round(v * ctx.getResources().getDisplayMetrics().density);
    }
}
