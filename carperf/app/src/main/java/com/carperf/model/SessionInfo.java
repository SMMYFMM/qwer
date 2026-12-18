package com.carperf.model;

/** 一次录制会话的摘要。 */
public class SessionInfo {
    public long id;
    public long startTs;
    public long endTs;
    public long sampleCount;
    public float avgCpu = -1f;
    public float maxTemp = -1f;
}
