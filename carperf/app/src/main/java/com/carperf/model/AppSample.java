package com.carperf.model;

/** 单次应用占用采样（CPU 为整机占比，内存为 PSS）。不可用字段保持 -1。 */
public class AppSample {
    public String pkg;
    public String label = "";
    public float cpuPct = -1f;
    public float memMb = -1f;
    public float fgSec = 0f;
    public long rxBytes = -1;
    public long txBytes = -1;
}
