package com.carperf.monitor;

import com.carperf.util.ProcFiles;

import java.util.List;

/** 读取 /proc/stat 与 cpufreq，计算整机与每核 CPU 占用率。 */
public class CpuReader {

    public static class CpuData {
        public float totalPct = -1f;
        public float[] corePct = new float[0];
        public int[] coreFreqMhz = new int[0];
        public int avgFreqMhz = 0;
        public int coreCount = 0;
    }

    public static class CpuTimes {
        public long total;
        public long idle;

        public CpuTimes(long total, long idle) {
            this.total = total;
            this.idle = idle;
        }
    }

    private final int nCores;
    private final long[] prevTotal;
    private final long[] prevIdle;

    public CpuReader() {
        nCores = Runtime.getRuntime().availableProcessors();
        prevTotal = new long[nCores + 1];
        prevIdle = new long[nCores + 1];
    }

    public CpuData read() {
        CpuData data = new CpuData();
        data.coreCount = nCores;
        float[] corePct = new float[nCores];
        java.util.Arrays.fill(corePct, -1f);

        List<String> lines = ProcFiles.readLines("/proc/stat");
        if (lines != null) {
            float totalPct = -1f;
            for (String line : lines) {
                if (line.startsWith("cpu ")) {
                    totalPct = update(0, line);
                } else if (line.startsWith("cpu")) {
                    int idx = parseCoreIndex(line);
                    if (idx >= 0 && idx < nCores) {
                        corePct[idx] = update(idx + 1, line);
                    }
                } else if (line.startsWith("intr")) {
                    break;
                }
            }
            if (totalPct < 0f) {
                totalPct = averageValid(corePct);
            }
            data.totalPct = totalPct;
        }

        int[] freqs = new int[nCores];
        int freqSum = 0;
        int freqCount = 0;
        for (int i = 0; i < nCores; i++) {
            int f = readFreqMhz(i);
            freqs[i] = f;
            if (f > 0) {
                freqSum += f;
                freqCount++;
            }
        }
        data.corePct = corePct;
        data.coreFreqMhz = freqs;
        data.avgFreqMhz = freqCount > 0 ? freqSum / freqCount : 0;
        return data;
    }

    private float update(int slot, String line) {
        CpuTimes t = parseCpuLine(line);
        if (t == null) {
            return -1f;
        }
        if (prevTotal[slot] == 0) {
            prevTotal[slot] = t.total;
            prevIdle[slot] = t.idle;
            return -1f;
        }
        float pct = calcUsage(prevTotal[slot], prevIdle[slot], t.total, t.idle);
        prevTotal[slot] = t.total;
        prevIdle[slot] = t.idle;
        return pct;
    }

    /** 解析形如 "cpu  123 45 67 890 12 0 0 0 0 0" 的累计时间（jiffies）。 */
    public static CpuTimes parseCpuLine(String line) {
        if (line == null) {
            return null;
        }
        String[] parts = line.trim().split("\\s+");
        if (parts.length < 5) {
            return null;
        }
        long[] values = new long[Math.min(parts.length - 1, 8)];
        try {
            for (int i = 0; i < values.length; i++) {
                values[i] = Long.parseLong(parts[i + 1]);
            }
        } catch (NumberFormatException e) {
            return null;
        }
        long total = 0;
        for (long v : values) {
            total += v;
        }
        // user nice system idle iowait irq softirq steal
        long idle = values[3] + (values.length > 4 ? values[4] : 0);
        return new CpuTimes(total, idle);
    }

    public static float calcUsage(long prevTotal, long prevIdle, long curTotal, long curIdle) {
        long dt = curTotal - prevTotal;
        if (dt <= 0) {
            return -1f;
        }
        long di = curIdle - prevIdle;
        if (di < 0) {
            di = 0;
        }
        if (di > dt) {
            di = dt;
        }
        float pct = 100f * (1f - (float) di / (float) dt);
        if (pct < 0f) {
            pct = 0f;
        } else if (pct > 100f) {
            pct = 100f;
        }
        return pct;
    }

    private static int parseCoreIndex(String line) {
        int n = 0;
        boolean any = false;
        for (int i = 3; i < line.length(); i++) {
            char ch = line.charAt(i);
            if (ch >= '0' && ch <= '9') {
                n = n * 10 + (ch - '0');
                any = true;
            } else {
                return (any && Character.isWhitespace(ch)) ? n : -1;
            }
        }
        return -1;
    }

    private static int readFreqMhz(int core) {
        String base = "/sys/devices/system/cpu/cpu" + core + "/cpufreq/";
        long khz = ProcFiles.readLong(base + "scaling_cur_freq");
        if (khz == ProcFiles.INVALID || khz <= 0) {
            khz = ProcFiles.readLong(base + "cpuinfo_cur_freq");
        }
        if (khz == ProcFiles.INVALID || khz <= 0) {
            return 0;
        }
        return (int) (khz / 1000);
    }

    private static float averageValid(float[] values) {
        float sum = 0f;
        int count = 0;
        for (float v : values) {
            if (v >= 0f) {
                sum += v;
                count++;
            }
        }
        return count > 0 ? sum / count : -1f;
    }
}
