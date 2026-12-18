package com.carperf.model;

/** 时间范围内按应用聚合后的占用统计。不可用字段保持 -1。 */
public class AppUsageInfo {
    public String pkg;
    public String label;
    public long samples;
    public float avgCpu = -1f;
    public float maxCpu = -1f;
    public float avgMem = -1f;
    public float maxMem = -1f;
    public float fgSec = 0f;
    public long rxBytes = 0;
    public long txBytes = 0;
}
