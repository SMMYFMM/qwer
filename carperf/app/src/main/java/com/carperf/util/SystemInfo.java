package com.carperf.util;

import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Build;
import android.util.DisplayMetrics;

import com.carperf.data.MetricsStore;
import com.carperf.monitor.AppUsageCollector;
import com.carperf.monitor.GpuReader;
import com.carperf.monitor.MemReader;
import com.carperf.monitor.ThermalReader;

import java.util.List;
import java.util.Locale;

/** 设备与传感器诊断信息，方便在未知车机上排查采集能力。 */
public final class SystemInfo {

    private SystemInfo() {
    }

    public static String cpuModel() {
        List<String> lines = ProcFiles.readLines("/proc/cpuinfo");
        if (lines == null) {
            return "未知";
        }
        String hardware = null;
        String model = null;
        for (String line : lines) {
            String lower = line.toLowerCase(Locale.US);
            if (lower.startsWith("hardware")) {
                hardware = valueAfterColon(line);
            } else if (lower.startsWith("model name") || lower.startsWith("processor\t:") && line.contains("AArch")) {
                model = valueAfterColon(line);
            }
        }
        if (hardware != null && !hardware.isEmpty()) {
            return model != null && !model.isEmpty() ? hardware + " / " + model : hardware;
        }
        return model != null && !model.isEmpty() ? model : "未知";
    }

    private static String valueAfterColon(String line) {
        int idx = line.indexOf(':');
        return idx >= 0 ? line.substring(idx + 1).trim() : "";
    }

    public static String screenInfo(Context context) {
        DisplayMetrics dm = context.getResources().getDisplayMetrics();
        return dm.widthPixels + "×" + dm.heightPixels + " · " + dm.densityDpi + " dpi";
    }

    public static String appVersion(Context context) {
        try {
            return context.getPackageManager().getPackageInfo(context.getPackageName(), 0).versionName;
        } catch (PackageManager.NameNotFoundException e) {
            return "1.1.0";
        }
    }

    public static String buildDiagnostics(Context context) {
        StringBuilder sb = new StringBuilder();
        sb.append("CarPerf 诊断信息\n");
        sb.append("应用版本: ").append(appVersion(context)).append('\n');
        sb.append("设备: ").append(Build.MANUFACTURER).append(' ').append(Build.MODEL).append('\n');
        sb.append("系统: Android ").append(Build.VERSION.RELEASE)
                .append(" (API ").append(Build.VERSION.SDK_INT).append(")\n");
        sb.append("屏幕: ").append(screenInfo(context)).append('\n');
        sb.append("界面缩放: ").append(Prefs.get(context).uiScalePercent()).append("%\n");
        sb.append("CPU: ").append(cpuModel())
                .append(" · ").append(Runtime.getRuntime().availableProcessors()).append(" 核\n");

        MemReader.MemData mem = new MemReader().read();
        if (mem.totalKb > 0) {
            sb.append(String.format(Locale.US, "内存: %.1f GB（可用 %.1f GB）\n",
                    mem.totalKb / 1048576f, mem.availKb / 1048576f));
        }

        sb.append("GPU 节点:\n").append(new GpuReader().diagnose()).append('\n');
        sb.append("温度传感器:\n").append(new ThermalReader().diagnose()).append('\n');
        sb.append("数据库: ").append(MetricsStore.get(context).databasePath())
                .append("（").append(Formatters.fileSize(MetricsStore.get(context).databaseSizeBytes())).append("）\n");
        Prefs p = Prefs.get(context);
        sb.append("采样间隔: ").append(p.samplingIntervalMs()).append(" ms\n");
        sb.append("保留时长: ").append(p.retentionDays()).append(" 天\n");
        sb.append("告警阈值: 温度 ").append(Math.round(p.tempThreshold())).append("°C / 内存 ")
                .append(Math.round(p.memThreshold())).append("%\n");
        sb.append("应用占用权限: 使用情况访问 ")
                .append(AppUsageCollector.hasUsageAccess(context) ? "已授权" : "未授权")
                .append(" · DUMP ")
                .append(AppUsageCollector.hasDumpPermission(context) ? "已授权" : "未授权");
        return sb.toString();
    }
}
