package com.carperf.monitor;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.Arrays;

public class ReadersTest {

    @Test
    public void cpuLineParsing() {
        CpuReader.CpuTimes t = CpuReader.parseCpuLine("cpu  100 0 100 800 0 0 0 0 0 0");
        assertNotNull(t);
        assertEquals(1000, t.total);
        assertEquals(800, t.idle);
    }

    @Test
    public void cpuUsageCalculation() {
        assertEquals(40f, CpuReader.calcUsage(1000, 800, 2000, 1400), 0.01f);
        assertEquals(0f, CpuReader.calcUsage(1000, 800, 2000, 2000), 0.01f);
        assertEquals(-1f, CpuReader.calcUsage(1000, 800, 1000, 800), 0.01f);
        assertEquals(100f, CpuReader.calcUsage(1000, 0, 2000, 0), 0.01f);
        assertTrue(CpuReader.parseCpuLine("bad line") == null);
    }

    @Test
    public void meminfoParsingWithAvailable() {
        MemReader.MemData d = MemReader.parse(Arrays.asList(
                "MemTotal:        8192000 kB",
                "MemFree:         1000000 kB",
                "MemAvailable:    3145728 kB",
                "Buffers:          100000 kB",
                "Cached:           500000 kB",
                "SReclaimable:      50000 kB",
                "SwapTotal:       2097152 kB",
                "SwapFree:        2097152 kB"));
        assertEquals(8192000, d.totalKb);
        assertEquals(3145728, d.availKb);
        assertEquals(61.6f, d.usedPct, 0.1f);
        assertEquals(0f, d.swapPct, 0.01f);
    }

    @Test
    public void meminfoFallbackWithoutAvailable() {
        MemReader.MemData d = MemReader.parse(Arrays.asList(
                "MemTotal:        4000000 kB",
                "MemFree:         1000000 kB",
                "Buffers:          100000 kB",
                "Cached:           500000 kB",
                "SReclaimable:      50000 kB",
                "SwapTotal:       1000000 kB",
                "SwapFree:         800000 kB"));
        assertEquals(1650000, d.availKb);
        assertEquals(58.75f, d.usedPct, 0.1f);
        assertEquals(20f, d.swapPct, 0.01f);
    }

    @Test
    public void thermalNormalization() {
        assertEquals(45f, ThermalReader.normalizeTemp(45000), 0.01f);
        assertEquals(85f, ThermalReader.normalizeTemp(85000), 0.01f);
        assertEquals(45f, ThermalReader.normalizeTemp(450), 0.01f);
        assertEquals(85f, ThermalReader.normalizeTemp(85), 0.01f);
        assertEquals(-1f, ThermalReader.normalizeTemp(0), 0.01f);
        assertEquals(-1f, ThermalReader.normalizeTemp(200000), 0.01f);
        assertEquals(-1f, ThermalReader.normalizeTemp(160), 0.01f);
        assertEquals(-5f, ThermalReader.normalizeTemp(-5000), 0.01f);
    }

    @Test
    public void gpuNormalization() {
        assertEquals(45f, GpuReader.normalizeLoad(45), 0.01f);
        assertEquals(45.6f, GpuReader.normalizeLoad(456), 0.01f);
        assertEquals(100f, GpuReader.normalizeLoad(100), 0.01f);
        assertEquals(-1f, GpuReader.normalizeLoad(1001), 0.01f);
        assertEquals(-1f, GpuReader.normalizeLoad(-1), 0.01f);
        assertEquals(500, GpuReader.normalizeFreq(500000000L));
        assertEquals(500, GpuReader.normalizeFreq(500000L));
        assertEquals(500, GpuReader.normalizeFreq(500L));
        assertEquals(0, GpuReader.normalizeFreq(0));
    }

    @Test
    public void batteryParsing() {
        Sampler.BatteryInfo b = BatteryParser.parse(50, 100, 345, 12200, 2, true);
        assertEquals(50f, b.pct, 0.01f);
        assertEquals(34.5f, b.temp, 0.01f);
        assertEquals(12200, b.mv);
        assertEquals(2, b.status);
        assertTrue(b.present);

        Sampler.BatteryInfo empty = BatteryParser.parse(0, 100, 0, 1000, 0, false);
        assertEquals(-1f, empty.pct, 0.01f);
        assertEquals(-1f, empty.temp, 0.01f);
        assertEquals(0, empty.mv);
        assertTrue(!empty.present);
    }

    @Test
    public void loadAverageParsing() {
        assertEquals(0.85f, Sampler.parseLoad1("0.85 0.72 0.61 2/950 1234"), 0.001f);
        assertEquals(-1f, Sampler.parseLoad1(null), 0.001f);
        assertEquals(-1f, Sampler.parseLoad1("abc def"), 0.001f);
    }
}
