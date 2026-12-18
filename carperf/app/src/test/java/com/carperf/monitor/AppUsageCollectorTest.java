package com.carperf.monitor;

import org.junit.Test;

import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class AppUsageCollectorTest {

    @Test
    public void parseCpuInfoAggregatesProcessesByPackage() {
        String out = "Load: 2.66 / 2.47 / 2.41\n"
                + "CPU usage from 10000ms to 0ms ago:\n"
                + "  12.5% 1234/com.example.app: 8% user + 4.5% kernel / faults: 10 minor\n"
                + "  3% 2345/com.example.app:service: 2% user + 1% kernel\n"
                + "  5% 999/system_server: 3% user + 2% kernel\n"
                + "  TOTAL: 20% user + 7% kernel\n";
        Map<String, Float> cpu = AppUsageCollector.parseCpuInfo(out);
        assertEquals(15.5f, cpu.get("com.example.app"), 0.01f);
        assertEquals(5f, cpu.get("system_server"), 0.01f);
        assertEquals(2, cpu.size());
    }

    @Test
    public void parseCpuInfoHandlesEmptyAndGarbage() {
        assertTrue(AppUsageCollector.parseCpuInfo(null).isEmpty());
        assertTrue(AppUsageCollector.parseCpuInfo("").isEmpty());
        assertTrue(AppUsageCollector.parseCpuInfo("Permission Denial: can't dump cpuinfo").isEmpty());
    }

    @Test
    public void parseMemInfoCompact() {
        String out = "Applications Memory Usage (in Kilobytes):\n"
                + "Total PSS by process:\n"
                + "    102,400K: com.example.app (pid 1234 / activities)\n"
                + "     50,000K: com.other (pid 2345)\n"
                + "Total PSS by OOM adjustment:\n"
                + "    200,000K: Foreground\n";
        Map<String, Float> mem = AppUsageCollector.parseMemInfo(out);
        assertEquals(100f, mem.get("com.example.app"), 0.01f);
        assertEquals(48.83f, mem.get("com.other"), 0.01f);
        assertEquals(2, mem.size());
    }

    @Test
    public void parseMemInfoDetailedFallback() {
        String out = "** MEMINFO in pid 1234 [com.example.app] **\n"
                + "                   Pss  Private  Private\n"
                + "        TOTAL   153600    100000\n"
                + "** MEMINFO in pid 2345 [com.other:remote] **\n"
                + "        TOTAL    51200     30000\n";
        Map<String, Float> mem = AppUsageCollector.parseMemInfo(out);
        assertEquals(150f, mem.get("com.example.app"), 0.01f);
        assertEquals(50f, mem.get("com.other"), 0.01f);
    }

    @Test
    public void dumpPermissionAndOutputDetection() {
        String denied = "Permission Denial: can't dump cpuinfo from from pid=1234, "
                + "uid=10000 without permission android.permission.DUMP";
        assertTrue(AppUsageCollector.isPermissionDenied(denied));
        assertFalse(AppUsageCollector.isValidCpuOutput(denied));

        String ok = "Load: 1.2 / 1.0 / 0.8\nCPU usage from 5000ms to 0ms ago:\n  1% 1/a: 1% user";
        assertFalse(AppUsageCollector.isPermissionDenied(ok));
        assertTrue(AppUsageCollector.isValidCpuOutput(ok));
        assertFalse(AppUsageCollector.isValidCpuOutput(null));
    }
}
