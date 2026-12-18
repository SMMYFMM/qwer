package com.carperf.model;

/** 一次采样得到的完整性能快照。未知/不可用的数值统一使用 -1 表示。 */
public class MetricSnapshot {
    public long ts;
    public float cpuPct = -1f;
    public int cpuFreqMhz = 0;
    public int coreCount = 0;
    public float[] corePct = new float[0];
    public int[] coreFreqMhz = new int[0];

    public float memPct = -1f;
    public long memTotalMb = 0;
    public long memAvailMb = 0;
    public float swapPct = -1f;

    public float cpuTemp = -1f;
    public float battTemp = -1f;
    public float battPct = -1f;
    public int battMv = 0;
    public int battStatus = 0;
    public boolean batteryPresent = false;

    public float gpuPct = -1f;
    public int gpuFreqMhz = 0;

    public long netRxBps = -1;
    public long netTxBps = -1;
    public String netType = "";

    public float storagePct = -1f;
    public long storageFreeMb = 0;

    public float load1 = -1f;

    /** 主温度：优先 SoC/CPU 温度，其次电池温度。 */
    public float primaryTemp() {
        if (cpuTemp >= 0f) {
            return cpuTemp;
        }
        if (battTemp >= 0f) {
            return battTemp;
        }
        return -1f;
    }

    public String encodeExtra() {
        StringBuilder sb = new StringBuilder();
        if (corePct != null && corePct.length > 0) {
            sb.append("cores=");
            for (int i = 0; i < corePct.length; i++) {
                if (i > 0) {
                    sb.append(',');
                }
                sb.append(corePct[i] < 0f ? -1 : Math.round(corePct[i]));
            }
            sb.append(';');
        }
        if (netType != null && !netType.isEmpty()) {
            sb.append("net=").append(netType);
        }
        return sb.toString();
    }
}
