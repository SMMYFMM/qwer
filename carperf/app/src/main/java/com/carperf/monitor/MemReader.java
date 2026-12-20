package com.carperf.monitor;

import com.carperf.util.ProcFiles;

import java.util.List;

/** 读取 /proc/meminfo。 */
public class MemReader {

    public static class MemData {
        public long totalKb;
        public long availKb;
        public long swapTotalKb;
        public long swapFreeKb;
        public float usedPct = -1f;
        public float swapPct = -1f;
    }

    public MemData read() {
        List<String> lines = ProcFiles.readLines("/proc/meminfo");
        if (lines == null) {
            return new MemData();
        }
        return parse(lines);
    }

    public static MemData parse(List<String> lines) {
        MemData d = new MemData();
        long memFree = -1;
        long buffers = 0;
        long cached = 0;
        long sReclaimable = 0;
        for (String line : lines) {
            String[] parts = line.split("\\s+");
            if (parts.length < 2) {
                continue;
            }
            long kb;
            try {
                kb = Long.parseLong(parts[1]);
            } catch (NumberFormatException e) {
                continue;
            }
            switch (parts[0]) {
                case "MemTotal:":
                    d.totalKb = kb;
                    break;
                case "MemAvailable:":
                    d.availKb = kb;
                    break;
                case "MemFree:":
                    memFree = kb;
                    break;
                case "Buffers:":
                    buffers = kb;
                    break;
                case "Cached:":
                    cached = kb;
                    break;
                case "SReclaimable:":
                    sReclaimable = kb;
                    break;
                case "SwapTotal:":
                    d.swapTotalKb = kb;
                    break;
                case "SwapFree:":
                    d.swapFreeKb = kb;
                    break;
                default:
                    break;
            }
        }
        if (d.availKb <= 0 && memFree >= 0) {
            d.availKb = memFree + buffers + cached + sReclaimable;
        }
        if (d.totalKb > 0) {
            long used = d.totalKb - d.availKb;
            if (used < 0) {
                used = 0;
            }
            d.usedPct = 100f * used / d.totalKb;
        }
        if (d.swapTotalKb > 0) {
            d.swapPct = 100f * (d.swapTotalKb - d.swapFreeKb) / d.swapTotalKb;
            if (d.swapPct < 0f) {
                d.swapPct = 0f;
            }
        } else {
            d.swapPct = 0f;
        }
        return d;
    }
}
