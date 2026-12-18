package com.carperf.monitor;

import android.content.Context;
import android.os.Environment;
import android.os.StatFs;
import android.os.SystemClock;

import com.carperf.model.MetricSnapshot;
import com.carperf.util.ProcFiles;

/** 汇总所有采集器，产出一次完整快照。 */
public class Sampler {

    public static class BatteryInfo {
        public float pct = -1f;
        public float temp = -1f;
        public int mv = 0;
        public int status = 0;
        public boolean present = false;
    }

    private final CpuReader cpuReader = new CpuReader();
    private final MemReader memReader = new MemReader();
    private final ThermalReader thermalReader = new ThermalReader();
    private final GpuReader gpuReader = new GpuReader();
    private final NetReader netReader;
    private volatile BatteryInfo battery = new BatteryInfo();

    private long lastStorageTime = 0;
    private float cachedStoragePct = -1f;
    private long cachedStorageFreeMb = 0;

    public Sampler(Context context) {
        netReader = new NetReader(context);
        // 预热：首次读取建立 CPU / 流量基线，避免第一个采样点出现 0 或尖峰
        cpuReader.read();
        netReader.read();
    }

    public void updateBattery(BatteryInfo info) {
        if (info != null) {
            battery = info;
        }
    }

    public MetricSnapshot collect() {
        MetricSnapshot s = new MetricSnapshot();
        s.ts = System.currentTimeMillis();

        try {
            CpuReader.CpuData c = cpuReader.read();
            s.cpuPct = c.totalPct;
            s.cpuFreqMhz = c.avgFreqMhz;
            s.coreCount = c.coreCount;
            s.corePct = c.corePct;
            s.coreFreqMhz = c.coreFreqMhz;
        } catch (Throwable ignored) {
        }

        try {
            MemReader.MemData m = memReader.read();
            s.memPct = m.usedPct;
            s.memTotalMb = m.totalKb / 1024;
            s.memAvailMb = m.availKb / 1024;
            s.swapPct = m.swapPct;
        } catch (Throwable ignored) {
        }

        try {
            s.cpuTemp = thermalReader.read().primary;
        } catch (Throwable ignored) {
        }

        try {
            GpuReader.GpuData g = gpuReader.read();
            s.gpuPct = g.pct;
            s.gpuFreqMhz = g.freqMhz;
        } catch (Throwable ignored) {
        }

        try {
            NetReader.NetData n = netReader.read();
            s.netRxBps = n.rxBps;
            s.netTxBps = n.txBps;
            s.netType = n.type;
        } catch (Throwable ignored) {
        }

        try {
            s.load1 = loadAvg();
        } catch (Throwable ignored) {
        }

        BatteryInfo b = battery;
        s.batteryPresent = b.present;
        s.battPct = b.pct;
        s.battTemp = b.temp;
        s.battMv = b.mv;
        s.battStatus = b.status;

        updateStorage(s);
        return s;
    }

    public ThermalReader thermal() {
        return thermalReader;
    }

    public GpuReader gpu() {
        return gpuReader;
    }

    private void updateStorage(MetricSnapshot s) {
        long now = SystemClock.elapsedRealtime();
        if (cachedStoragePct < 0f || now - lastStorageTime > 5000) {
            try {
                StatFs fs = new StatFs(Environment.getDataDirectory().getAbsolutePath());
                long total = fs.getTotalBytes();
                long avail = fs.getAvailableBytes();
                if (total > 0) {
                    cachedStoragePct = 100f * (total - avail) / total;
                    cachedStorageFreeMb = avail / (1024L * 1024L);
                }
            } catch (Throwable ignored) {
            }
            lastStorageTime = now;
        }
        s.storagePct = cachedStoragePct;
        s.storageFreeMb = cachedStorageFreeMb;
    }

    private static float loadAvg() {
        String line = ProcFiles.readFirstLine("/proc/loadavg");
        return parseLoad1(line);
    }

    public static float parseLoad1(String line) {
        if (line == null || line.isEmpty()) {
            return -1f;
        }
        int sp = line.indexOf(' ');
        String first = sp > 0 ? line.substring(0, sp) : line;
        try {
            return Float.parseFloat(first.trim());
        } catch (NumberFormatException e) {
            return -1f;
        }
    }
}
