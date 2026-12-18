package com.carperf.model;

/** 时间段统计信息。 */
public class RangeStats {
    public long count;
    public float avgCpu = -1f;
    public float maxCpu = -1f;
    public float avgMem = -1f;
    public float maxMem = -1f;
    public float avgTemp = -1f;
    public float maxTemp = -1f;
    public long minTs;
    public long maxTs;
    public long avgNetRxBps = -1;
    public long avgNetTxBps = -1;
}
