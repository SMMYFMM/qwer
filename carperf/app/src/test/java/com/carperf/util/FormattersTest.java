package com.carperf.util;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class FormattersTest {

    @Test
    public void percentAndTemp() {
        assertEquals("--", Formatters.pct(-1f));
        assertEquals("24%", Formatters.pct(23.6f));
        assertEquals("--", Formatters.temp(-1f));
        assertEquals("46°C", Formatters.temp(46.4f));
        assertEquals("--", Formatters.pctNumber(-0.1f));
    }

    @Test
    public void frequency() {
        assertEquals("--", Formatters.freq(0));
        assertEquals("800 MHz", Formatters.freq(800));
        assertEquals("1.80 GHz", Formatters.freq(1800));
        assertEquals("1.80G", Formatters.freqShort(1800));
        assertEquals("800M", Formatters.freqShort(800));
    }

    @Test
    public void memoryAndSpeed() {
        assertEquals("2.0 GB", Formatters.mbToGb(2048));
        assertEquals("--", Formatters.mbToGb(0));
        assertEquals("512 B", Formatters.fileSize(512));
        assertEquals("1.5 KB", Formatters.fileSize(1536));
        assertEquals("1.5 MB", Formatters.fileSize(1572864));
        assertEquals("1.5 KB/s", Formatters.speed(1536));
        assertEquals("2.00 MB/s", Formatters.speed(2 * 1024 * 1024));
        assertEquals("1.5M/s", Formatters.speedHud(1572864));
        assertEquals("128K/s", Formatters.speedHud(131072));
        assertEquals("--", Formatters.speedHud(-1));
    }

    @Test
    public void durations() {
        assertEquals("00:00", Formatters.duration(0));
        assertEquals("01:01:01", Formatters.duration(3661000));
        assertEquals("2 分钟", Formatters.durationShort(125000));
        assertEquals("1.1 小时", Formatters.durationShort(4000000));
    }

    @Test
    public void csvEscaping() {
        assertEquals("plain", CsvExporter.escape("plain"));
        assertEquals("\"a,b\"", CsvExporter.escape("a,b"));
        assertEquals("\"he said \"\"hi\"\"\"", CsvExporter.escape("he said \"hi\""));
        assertEquals("\"cores=12,34;net=Wi-Fi\"", CsvExporter.escape("cores=12,34;net=Wi-Fi"));
        assertEquals("", CsvExporter.escape(null));
    }
}
