package com.carperf.ui;

import android.content.Context;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import com.carperf.R;
import com.carperf.model.MetricSnapshot;
import com.carperf.model.SeriesPoint;
import com.carperf.util.Formatters;
import com.carperf.util.Prefs;
import com.carperf.widget.CoreBarsView;
import com.carperf.widget.RingGaugeView;
import com.carperf.widget.TrendChartView;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** 实时监控面板。 */
public class DashboardPanel {

    private final Context ctx;
    private final Prefs prefs;
    private final View root;
    private final RingGaugeView ringCpu;
    private final RingGaugeView ringMem;
    private final RingGaugeView ringTemp;
    private final CoreBarsView cores;
    private final TrendChartView chart;
    private final TextView tvCpuFreq;
    private final TextView tvCpuSub;
    private final TextView tvMemUsed;
    private final TextView tvMemTotal;
    private final TextView tvSwap;
    private final TextView tvTempStatus;
    private final TextView tvBattTemp;
    private final TextView tvBattVolt;
    private final TextView tvLiveRange;
    private final TextView tvNetType;
    private final TextView tvNet;
    private final TextView tvStorageLabel;
    private final TextView tvStorage;
    private final TextView tvGpu;
    private final TextView tvLoadLabel;
    private final TextView tvLoad;

    private final int colorCyan;
    private final int colorViolet;
    private final int colorAmber;
    private final int colorDanger;
    private final int colorGreen;
    private final int colorDim;

    public DashboardPanel(Context context, ViewGroup container, Prefs prefs) {
        this.ctx = context;
        this.prefs = prefs;
        root = LayoutInflater.from(context).inflate(R.layout.panel_dashboard, container, false);
        container.addView(root);

        ringCpu = root.findViewById(R.id.ring_cpu);
        ringMem = root.findViewById(R.id.ring_mem);
        ringTemp = root.findViewById(R.id.ring_temp);
        cores = root.findViewById(R.id.cores);
        chart = root.findViewById(R.id.chart_live);
        tvCpuFreq = root.findViewById(R.id.tv_cpu_freq);
        tvCpuSub = root.findViewById(R.id.tv_cpu_sub);
        tvMemUsed = root.findViewById(R.id.tv_mem_used);
        tvMemTotal = root.findViewById(R.id.tv_mem_total);
        tvSwap = root.findViewById(R.id.tv_swap);
        tvTempStatus = root.findViewById(R.id.tv_temp_status);
        tvBattTemp = root.findViewById(R.id.tv_batt_temp);
        tvBattVolt = root.findViewById(R.id.tv_batt_volt);
        tvLiveRange = root.findViewById(R.id.tv_live_range);
        tvNetType = root.findViewById(R.id.tv_net_type);
        tvNet = root.findViewById(R.id.tv_net);
        tvStorageLabel = root.findViewById(R.id.tv_storage_label);
        tvStorage = root.findViewById(R.id.tv_storage);
        tvGpu = root.findViewById(R.id.tv_gpu);
        tvLoadLabel = root.findViewById(R.id.tv_load_label);
        tvLoad = root.findViewById(R.id.tv_load);

        colorCyan = context.getColor(R.color.cyan);
        colorViolet = context.getColor(R.color.violet);
        colorAmber = context.getColor(R.color.amber);
        colorDanger = context.getColor(R.color.danger);
        colorGreen = context.getColor(R.color.green);
        colorDim = context.getColor(R.color.text_dim);

        ringCpu.setColor(colorCyan);
        ringMem.setColor(colorViolet);
        ringTemp.setColor(colorAmber);
        chart.setTempThreshold(prefs.tempThreshold());
    }

    public View getView() {
        return root;
    }

    public void update(MetricSnapshot s, List<MetricSnapshot> history) {
        if (s == null) {
            return;
        }
        float tempThreshold = prefs.tempThreshold();
        float memThreshold = prefs.memThreshold();

        // CPU
        float cpu = s.cpuPct;
        ringCpu.setValue(cpu, 100f, "%");
        ringCpu.setColor(cpu >= 90f ? colorAmber : colorCyan);
        tvCpuFreq.setText(Formatters.freq(s.cpuFreqMhz));
        cores.setData(s.corePct);
        String load = s.load1 >= 0f ? String.format(Locale.US, "%.2f", s.load1) : "--";
        tvCpuSub.setText(s.coreCount + " 核心 · 负载 " + load);

        // 内存
        ringMem.setValue(s.memPct, 100f, "%");
        ringMem.setColor(s.memPct >= memThreshold ? colorDanger : colorViolet);
        long usedMb = Math.max(0, s.memTotalMb - s.memAvailMb);
        tvMemUsed.setText(Formatters.mbToGb(usedMb));
        tvMemTotal.setText("总计 " + Formatters.mbToGb(s.memTotalMb));
        tvSwap.setText(s.swapPct >= 0f
                ? "交换 " + Math.round(s.swapPct) + "%"
                : "交换 --");

        // 温度
        float temp = s.primaryTemp();
        String tempSub = s.cpuTemp >= 0f ? "SoC" : (s.battTemp >= 0f ? "电池" : "");
        ringTemp.setValue(temp, 100f, "°C", tempSub);
        if (temp < 0f) {
            ringTemp.setColor(colorDim);
            tvTempStatus.setText("不可用");
            tvTempStatus.setTextColor(colorDim);
        } else if (temp >= tempThreshold + 8f) {
            ringTemp.setColor(colorDanger);
            tvTempStatus.setText("过热");
            tvTempStatus.setTextColor(colorDanger);
        } else if (temp >= tempThreshold) {
            ringTemp.setColor(colorDanger);
            tvTempStatus.setText("偏高");
            tvTempStatus.setTextColor(colorAmber);
        } else {
            ringTemp.setColor(colorAmber);
            tvTempStatus.setText("正常");
            tvTempStatus.setTextColor(colorGreen);
        }
        tvBattTemp.setText(s.battTemp >= 0f
                ? "电池 " + Math.round(s.battTemp) + "°C"
                : "电池 未检测");
        tvBattVolt.setText(s.battMv > 0 ? String.format(Locale.US, "电压 %.1f V", s.battMv / 1000f) : "电压 --");

        // 趋势
        List<SeriesPoint> pts = new ArrayList<>(history.size());
        for (MetricSnapshot m : history) {
            pts.add(SeriesPoint.from(m));
        }
        chart.setTempThreshold(tempThreshold);
        chart.setPoints(pts);
        if (history.size() < 2) {
            tvLiveRange.setText("等待采样");
        } else {
            long span = history.get(history.size() - 1).ts - history.get(0).ts;
            tvLiveRange.setText("最近 " + Formatters.durationShort(span));
        }

        // 系统状态
        tvNetType.setText(s.netType.isEmpty() ? "--" : s.netType);
        if (s.netRxBps < 0 && s.netTxBps < 0) {
            tvNet.setText("--");
        } else {
            tvNet.setText("↓" + Formatters.speedHud(s.netRxBps) + "  ↑" + Formatters.speedHud(s.netTxBps));
        }
        tvStorageLabel.setText(s.storagePct >= 0f
                ? "存储 · 剩 " + Formatters.mbToGb(s.storageFreeMb)
                : "存储");
        tvStorage.setText(Formatters.pct(s.storagePct));

        if (s.gpuPct >= 0f || s.gpuFreqMhz > 0) {
            String pct = s.gpuPct >= 0f ? Formatters.pct(s.gpuPct) : "--";
            String freq = s.gpuFreqMhz > 0 ? Formatters.freqShort(s.gpuFreqMhz) : "--";
            tvGpu.setText(pct + " · " + freq);
            tvGpu.setTextColor(colorCyan);
        } else {
            tvGpu.setText("N/A");
            tvGpu.setTextColor(colorDim);
        }
        tvLoadLabel.setText("系统负载 · " + s.coreCount + " 核");
        tvLoad.setText(load);
    }
}
