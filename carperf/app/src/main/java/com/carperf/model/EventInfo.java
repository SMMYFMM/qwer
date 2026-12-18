package com.carperf.model;

/** 告警/系统事件。level: 0 恢复/信息，1 警告，2 严重。 */
public class EventInfo {
    public long id;
    public long ts;
    public int level;
    public String type = "";
    public String message = "";
}
