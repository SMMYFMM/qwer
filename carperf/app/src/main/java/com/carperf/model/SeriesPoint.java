package com.carperf.model;

/** 图表用的聚合数据点。 */
public class SeriesPoint {
    public long ts;
    public float cpu = -1f;
    public float mem = -1f;
    public float temp = -1f;

    public SeriesPoint() {
    }

    public SeriesPoint(long ts, float cpu, float mem, float temp) {
        this.ts = ts;
        this.cpu = cpu;
        this.mem = mem;
        this.temp = temp;
    }

    public static SeriesPoint from(MetricSnapshot s) {
        return new SeriesPoint(s.ts, s.cpuPct, s.memPct, s.primaryTemp());
    }
}
