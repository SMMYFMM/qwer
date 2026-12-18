package com.carperf.monitor;

import android.os.SystemClock;

import com.carperf.util.ProcFiles;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** 尝试从高通 KGSL / 通用 devfreq 节点读取 GPU 负载与频率；不可读时优雅降级。 */
public class GpuReader {

    public static class GpuData {
        public float pct = -1f;
        public int freqMhz = 0;
    }

    private String loadPath;
    private String freqPath;
    private long lastScan = 0;

    public GpuData read() {
        long now = SystemClock.elapsedRealtime();
        if (loadPath == null && freqPath == null && now - lastScan > 60000) {
            scan();
        }
        GpuData d = new GpuData();
        if (loadPath != null) {
            long raw = ProcFiles.readLong(loadPath);
            if (raw != ProcFiles.INVALID) {
                d.pct = normalizeLoad(raw);
            }
        }
        if (freqPath != null) {
            long raw = ProcFiles.readLong(freqPath);
            if (raw != ProcFiles.INVALID) {
                d.freqMhz = normalizeFreq(raw);
            }
        }
        return d;
    }

    private void scan() {
        lastScan = SystemClock.elapsedRealtime();
        List<String> loads = new ArrayList<>();
        List<String> freqs = new ArrayList<>();

        loads.add("/sys/class/kgsl/kgsl-3d0/gpu_busy_percentage");
        loads.add("/sys/kernel/debug/kgsl/kgsl-3d0/gpu_busy_percentage");
        loads.add("/sys/class/kgsl/kgsl-3d0/device/gpu_busy_percentage");
        freqs.add("/sys/class/kgsl/kgsl-3d0/gpuclk");
        freqs.add("/sys/class/kgsl/kgsl-3d0/devfreq/cur_freq");
        freqs.add("/sys/class/kgsl/kgsl-3d0/device/devfreq/cur_freq");

        File devfreq = new File("/sys/class/devfreq");
        File[] entries = devfreq.listFiles();
        if (entries != null) {
            for (File dir : entries) {
                String name = ProcFiles.readTrimmed(new File(dir, "name").getAbsolutePath());
                String key = (dir.getName() + " " + (name == null ? "" : name)).toLowerCase(Locale.US);
                if (key.contains("gpu") || key.contains("kgsl") || key.contains("mali")) {
                    freqs.add(new File(dir, "cur_freq").getAbsolutePath());
                    loads.add(new File(dir, "load").getAbsolutePath());
                    loads.add(new File(dir, "gpu_load").getAbsolutePath());
                    loads.add(new File(dir, "utilisation").getAbsolutePath());
                }
            }
        }

        loadPath = firstReadable(loads);
        freqPath = firstReadable(freqs);
    }

    private static String firstReadable(List<String> candidates) {
        for (String p : candidates) {
            if (ProcFiles.isReadableFile(p)) {
                return p;
            }
        }
        return null;
    }

    public static float normalizeLoad(long raw) {
        if (raw < 0) {
            return -1f;
        }
        if (raw <= 100) {
            return raw;
        }
        if (raw <= 1000) {
            return raw / 10f;
        }
        return -1f;
    }

    public static int normalizeFreq(long raw) {
        if (raw <= 0) {
            return 0;
        }
        if (raw >= 1_000_000L) {
            return (int) (raw / 1_000_000L);
        }
        if (raw >= 10_000L) {
            return (int) (raw / 1000L);
        }
        return (int) raw;
    }

    public String diagnose() {
        scan();
        StringBuilder sb = new StringBuilder();
        sb.append("负载节点: ").append(loadPath != null ? loadPath : "不可用");
        sb.append('\n').append("频率节点: ").append(freqPath != null ? freqPath : "不可用");
        if (loadPath == null && freqPath == null) {
            sb.append("\n当前内核未向第三方应用开放 GPU 统计节点，GPU 指标将显示 N/A。");
        }
        return sb.toString();
    }
}
