package com.carperf.monitor;

import android.os.SystemClock;

import com.carperf.util.ProcFiles;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/** 读取 /sys/class/thermal 下的温度传感器，自动识别常见毫度/十分度单位。 */
public class ThermalReader {

    public static class ThermalData {
        public float primary = -1f;
        public String primaryLabel = "";
    }

    private static class Zone {
        final String type;
        final String tempPath;
        final boolean preferred;

        Zone(String type, String tempPath, boolean preferred) {
            this.type = type;
            this.tempPath = tempPath;
            this.preferred = preferred;
        }
    }

    private List<Zone> zones = new ArrayList<>();
    private long lastScan = 0;

    private void ensureScan() {
        long now = SystemClock.elapsedRealtime();
        if (!zones.isEmpty() || (lastScan != 0 && now - lastScan < 30000)) {
            return;
        }
        scan();
    }

    private void scan() {
        lastScan = SystemClock.elapsedRealtime();
        List<Zone> found = new ArrayList<>();
        File dir = new File("/sys/class/thermal");
        File[] files = dir.listFiles();
        if (files == null) {
            return;
        }
        Arrays.sort(files, (a, b) -> a.getName().compareTo(b.getName()));
        for (File f : files) {
            if (!f.getName().startsWith("thermal_zone")) {
                continue;
            }
            String typePath = new File(f, "type").getAbsolutePath();
            String tempPath = new File(f, "temp").getAbsolutePath();
            if (!ProcFiles.isReadableFile(tempPath)) {
                continue;
            }
            String type = ProcFiles.readTrimmed(typePath);
            if (type == null || type.isEmpty()) {
                type = f.getName();
            }
            boolean preferred = type.toLowerCase(Locale.US)
                    .matches(".*(cpu|soc|tsens|ap|cluster|gpu|mali|core|board|mtktscpu|xpu|little|big).*");
            found.add(new Zone(type, tempPath, preferred));
            zones = found;
        }
    }

    public ThermalData read() {
        ensureScan();
        ThermalData data = new ThermalData();
        float bestAll = -1f;
        String bestAllLabel = "";
        float bestPref = -1f;
        String bestPrefLabel = "";
        for (Zone z : zones) {
            long raw = ProcFiles.readLong(z.tempPath);
            if (raw == ProcFiles.INVALID) {
                continue;
            }
            float t = normalizeTemp(raw);
            if (t < 0f) {
                continue;
            }
            if (t > bestAll) {
                bestAll = t;
                bestAllLabel = z.type;
            }
            if (z.preferred && t > bestPref) {
                bestPref = t;
                bestPrefLabel = z.type;
            }
        }
        if (bestPref >= 0f) {
            data.primary = bestPref;
            data.primaryLabel = bestPrefLabel;
        } else if (bestAll >= 0f) {
            data.primary = bestAll;
            data.primaryLabel = bestAllLabel;
        }
        return data;
    }

    /** 将内核上报的原始温度归一到摄氏度；异常值返回 -1。 */
    public static float normalizeTemp(long raw) {
        if (raw == 0 || raw == ProcFiles.INVALID) {
            return -1f;
        }
        long abs = Math.abs(raw);
        float v;
        if (abs >= 1000) {
            v = raw / 1000f;
        } else if (abs >= 200) {
            v = raw / 10f;
        } else {
            v = raw;
        }
        if (v < -20f || v > 150f) {
            return -1f;
        }
        return v;
    }

    public String diagnose() {
        scan();
        if (zones.isEmpty()) {
            return "未发现可读的温度节点（/sys/class/thermal 不可读）";
        }
        StringBuilder sb = new StringBuilder();
        for (Zone z : zones) {
            long raw = ProcFiles.readLong(z.tempPath);
            float t = normalizeTemp(raw);
            if (sb.length() > 0) {
                sb.append('\n');
            }
            sb.append(z.type).append(": ").append(t >= 0f ? String.format(Locale.US, "%.1f°C", t) : "N/A");
        }
        return sb.toString();
    }
}
