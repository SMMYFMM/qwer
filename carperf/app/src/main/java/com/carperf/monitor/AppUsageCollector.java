package com.carperf.monitor;

import android.app.AppOpsManager;
import android.app.usage.UsageEvents;
import android.app.usage.UsageStatsManager;
import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.net.TrafficStats;

import com.carperf.model.AppSample;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 应用级占用采集：
 * - 前台时长：UsageStatsManager（需 adb 授予 GET_USAGE_STATS appop）
 * - CPU / 内存：dumpsys cpuinfo / meminfo（需 adb 授予 DUMP 权限，部分 ROM 可能受限）
 * - 流量：TrafficStats 按 uid 差分（不可用时自动忽略）
 * 所有来源都做了降级，任一权限缺失不影响其余指标。
 */
public class AppUsageCollector {

    private static final Pattern CPU_LINE =
            Pattern.compile("^\\s*([0-9]+(?:\\.[0-9]+)?)%\\s+(\\d+)/(\\S+?):\\s");
    private static final Pattern MEM_COMPACT_LINE =
            Pattern.compile("^\\s*([0-9,]+)K:\\s+(\\S+)\\s+\\(pid\\s+\\d+");
    private static final Pattern MEM_BLOCK_HEADER =
            Pattern.compile("\\*\\*\\s+MEMINFO\\s+in\\s+pid\\s+\\d+\\s+\\[([^\\]]+)\\]\\s+\\*\\*");
    private static final Pattern MEM_TOTAL_LINE =
            Pattern.compile("^\\s+TOTAL\\s+([0-9,]+)");

    private static final int MAX_APPS = 12;
    private static final long DUMP_RETRY_MS = 30_000L;

    private final Context ctx;
    private final PackageManager pm;
    private final UsageStatsManager usm;
    private final AppOpsManager appOps;
    private final Map<String, String> labelCache = new HashMap<>();
    private final Map<String, Boolean> packageCache = new HashMap<>();
    private final Map<String, Integer> uidCache = new HashMap<>();
    private final Map<Integer, long[]> trafficCache = new HashMap<>();

    private boolean fgInit = false;
    private String fgPkg = null;
    private long fgStartTs = 0;
    private long lastFgQueryTs = 0;
    private boolean memCompactFailed = false;
    private long dumpRetryAfter = 0;

    public AppUsageCollector(Context context) {
        this.ctx = context.getApplicationContext();
        this.pm = ctx.getPackageManager();
        this.usm = (UsageStatsManager) ctx.getSystemService(Context.USAGE_STATS_SERVICE);
        this.appOps = (AppOpsManager) ctx.getSystemService(Context.APP_OPS_SERVICE);
    }

    private volatile boolean resetRequested = false;

    /** 新会话开始时重置前台状态与流量基线（在下一次采集线程内生效）。 */
    public void reset() {
        resetRequested = true;
    }

    private void doReset() {
        fgInit = false;
        fgPkg = null;
        fgStartTs = 0;
        lastFgQueryTs = 0;
        trafficCache.clear();
    }

    public static boolean hasUsageAccess(Context context) {
        try {
            AppOpsManager ops = (AppOpsManager) context.getSystemService(Context.APP_OPS_SERVICE);
            if (ops == null) {
                return false;
            }
            int uid = android.os.Process.myUid();
            String pkg = context.getPackageName();
            int mode = ops.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, uid, pkg);
            if (mode == AppOpsManager.MODE_DEFAULT) {
                return context.checkSelfPermission(android.Manifest.permission.PACKAGE_USAGE_STATS)
                        == PackageManager.PERMISSION_GRANTED;
            }
            return mode == AppOpsManager.MODE_ALLOWED;
        } catch (Throwable t) {
            return false;
        }
    }

    public static boolean hasDumpPermission(Context context) {
        try {
            return context.checkSelfPermission("android.permission.DUMP")
                    == PackageManager.PERMISSION_GRANTED;
        } catch (Throwable t) {
            return false;
        }
    }

    /** 采集一次应用占用。cores 用于把 dumpsys 的单核百分比换算为整机占比。 */
    public List<AppSample> collect(long now, int cores) {
        if (resetRequested) {
            resetRequested = false;
            doReset();
        }
        final int safeCores = Math.max(1, cores);
        Map<String, AppSample> map = new LinkedHashMap<>();

        // 1) 前台时长（UsageStats）
        Map<String, Float> fg = collectForeground(now);
        for (Map.Entry<String, Float> e : fg.entrySet()) {
            if (e.getValue() == null || e.getValue() <= 0f) {
                continue;
            }
            ensure(map, e.getKey()).fgSec += e.getValue();
        }

        // 2) CPU / 内存（dumpsys，需 DUMP 权限）
        if (now >= dumpRetryAfter) {
            String cpuOut = runDumpsys("cpuinfo");
            if (isValidCpuOutput(cpuOut)) {
                Map<String, Float> cpu = parseCpuInfo(cpuOut);
                for (Map.Entry<String, Float> e : cpu.entrySet()) {
                    String pkg = e.getKey();
                    if (!isPackage(pkg)) {
                        continue;
                    }
                    float pct = e.getValue() / safeCores;
                    if (pct < 0f) {
                        pct = 0f;
                    }
                    if (pct > 100f) {
                        pct = 100f;
                    }
                    ensure(map, pkg).cpuPct = pct;
                }
                readMemory(map, now);
            } else {
                dumpRetryAfter = now + DUMP_RETRY_MS;
            }
        }

        // 3) 过滤 + 选 Top N（CPU / 内存 / 前台分别取排行后合并）
        List<AppSample> top = selectTop(map);

        // 4) 流量差分（TrafficStats，按 uid）
        for (AppSample s : top) {
            s.label = labelFor(s.pkg);
            int uid = uidFor(s.pkg);
            if (uid >= 0) {
                long[] delta = trafficDelta(uid);
                if (delta != null) {
                    s.rxBytes = delta[0];
                    s.txBytes = delta[1];
                }
            }
        }
        return top;
    }

    private void readMemory(Map<String, AppSample> map, long now) {
        Map<String, Float> mem = null;
        if (!memCompactFailed) {
            String compactOut = runDumpsys("meminfo", "-s");
            mem = parseMemInfo(compactOut);
            if (mem.isEmpty()) {
                if (isPermissionDenied(compactOut)) {
                    dumpRetryAfter = now + DUMP_RETRY_MS;
                    return;
                }
                memCompactFailed = true;
            }
        }
        if (mem == null || mem.isEmpty()) {
            String fullOut = runDumpsys("meminfo");
            mem = parseMemInfo(fullOut);
            if (mem.isEmpty() && isPermissionDenied(fullOut)) {
                dumpRetryAfter = now + DUMP_RETRY_MS;
            }
        }
        for (Map.Entry<String, Float> e : mem.entrySet()) {
            String pkg = e.getKey();
            if (!isPackage(pkg)) {
                continue;
            }
            float mb = e.getValue();
            if (mb >= 0f) {
                ensure(map, pkg).memMb = mb;
            }
        }
    }

    @SuppressWarnings("deprecation")
    private Map<String, Float> collectForeground(long now) {
        Map<String, Float> delta = new HashMap<>();
        if (usm == null) {
            return delta;
        }
        try {
            if (!fgInit) {
                initForeground(now);
                return delta;
            }
            long queryStart = lastFgQueryTs;
            if (queryStart <= 0 || queryStart > now) {
                queryStart = now;
            }
            UsageEvents events = usm.queryEvents(queryStart, now);
            if (events != null) {
                UsageEvents.Event e = new UsageEvents.Event();
                while (events.hasNextEvent()) {
                    events.getNextEvent(e);
                    int type = e.getEventType();
                    long ts = e.getTimeStamp();
                    String pkg = e.getPackageName();
                    if (pkg == null || pkg.isEmpty() || ts <= 0 || ts > now) {
                        continue;
                    }
                    if (type == UsageEvents.Event.MOVE_TO_FOREGROUND) {
                        if (fgPkg != null && !fgPkg.equals(pkg)) {
                            addFg(delta, fgPkg, ts - fgStartTs);
                        }
                        if (!pkg.equals(fgPkg)) {
                            fgPkg = pkg;
                            fgStartTs = Math.max(queryStart, ts);
                        } else if (fgStartTs <= 0) {
                            fgStartTs = ts;
                        }
                    } else if (type == UsageEvents.Event.MOVE_TO_BACKGROUND) {
                        if (fgPkg != null && fgPkg.equals(pkg)) {
                            addFg(delta, fgPkg, ts - fgStartTs);
                            fgPkg = null;
                            fgStartTs = 0;
                        }
                    }
                }
            }
            if (fgPkg != null) {
                long from = Math.max(fgStartTs, lastFgQueryTs);
                if (now > from) {
                    addFg(delta, fgPkg, now - from);
                    fgStartTs = now;
                }
            }
        } catch (Throwable ignored) {
        }
        lastFgQueryTs = now;
        return delta;
    }

    private void initForeground(long now) {
        fgPkg = null;
        fgStartTs = now;
        try {
            UsageEvents events = usm.queryEvents(now - 6 * 60 * 60 * 1000L, now);
            if (events != null) {
                UsageEvents.Event e = new UsageEvents.Event();
                while (events.hasNextEvent()) {
                    events.getNextEvent(e);
                    int type = e.getEventType();
                    String pkg = e.getPackageName();
                    if (pkg == null || pkg.isEmpty()) {
                        continue;
                    }
                    if (type == UsageEvents.Event.MOVE_TO_FOREGROUND) {
                        fgPkg = pkg;
                    } else if (type == UsageEvents.Event.MOVE_TO_BACKGROUND) {
                        if (fgPkg != null && fgPkg.equals(pkg)) {
                            fgPkg = null;
                        }
                    }
                }
            }
        } catch (Throwable ignored) {
            fgPkg = null;
        }
        fgStartTs = now;
        lastFgQueryTs = now;
        fgInit = true;
    }

    private static void addFg(Map<String, Float> map, String pkg, long ms) {
        if (pkg == null || ms <= 0) {
            return;
        }
        float sec = ms / 1000f;
        Float old = map.get(pkg);
        map.put(pkg, (old == null ? 0f : old) + sec);
    }

    private List<AppSample> selectTop(Map<String, AppSample> map) {
        List<AppSample> all = new ArrayList<>();
        for (AppSample s : map.values()) {
            if (s == null || s.pkg == null || !isPackage(s.pkg)) {
                continue;
            }
            boolean hasCpu = s.cpuPct >= 0f;
            boolean hasMem = s.memMb >= 0f;
            boolean hasFg = s.fgSec > 0.05f;
            if (hasCpu || hasMem || hasFg) {
                all.add(s);
            }
        }
        if (all.isEmpty()) {
            return all;
        }
        final Map<String, AppSample> chosen = new LinkedHashMap<>();
        List<AppSample> sorted = new ArrayList<>(all);
        Collections.sort(sorted, new Comparator<AppSample>() {
            @Override
            public int compare(AppSample a, AppSample b) {
                return Float.compare(value(b.cpuPct), value(a.cpuPct));
            }
        });
        addTop(chosen, sorted, 6);

        sorted = new ArrayList<>(all);
        Collections.sort(sorted, new Comparator<AppSample>() {
            @Override
            public int compare(AppSample a, AppSample b) {
                return Float.compare(value(b.memMb), value(a.memMb));
            }
        });
        addTop(chosen, sorted, 6);

        sorted = new ArrayList<>(all);
        Collections.sort(sorted, new Comparator<AppSample>() {
            @Override
            public int compare(AppSample a, AppSample b) {
                return Float.compare(b.fgSec, a.fgSec);
            }
        });
        addTop(chosen, sorted, 3);

        List<AppSample> out = new ArrayList<>();
        for (AppSample s : chosen.values()) {
            if (out.size() >= MAX_APPS) {
                break;
            }
            out.add(s);
        }
        return out;
    }

    private static void addTop(Map<String, AppSample> chosen, List<AppSample> sorted, int count) {
        for (int i = 0; i < sorted.size() && i < count; i++) {
            AppSample s = sorted.get(i);
            if (!chosen.containsKey(s.pkg)) {
                chosen.put(s.pkg, s);
            }
        }
    }

    private static float value(float v) {
        return v < 0f ? -1f : v;
    }

    private AppSample ensure(Map<String, AppSample> map, String pkg) {
        AppSample s = map.get(pkg);
        if (s == null) {
            s = new AppSample();
            s.pkg = pkg;
            map.put(pkg, s);
        }
        return s;
    }

    private boolean isPackage(String pkg) {
        if (pkg == null || pkg.isEmpty()) {
            return false;
        }
        Boolean cached = packageCache.get(pkg);
        if (cached != null) {
            return cached;
        }
        boolean ok;
        try {
            pm.getApplicationInfo(pkg, 0);
            ok = true;
        } catch (Throwable t) {
            ok = false;
        }
        packageCache.put(pkg, ok);
        return ok;
    }

    private String labelFor(String pkg) {
        String cached = labelCache.get(pkg);
        if (cached != null) {
            return cached;
        }
        String label = pkg;
        try {
            ApplicationInfo ai = pm.getApplicationInfo(pkg, 0);
            CharSequence cs = pm.getApplicationLabel(ai);
            if (cs != null && cs.length() > 0) {
                label = cs.toString();
            }
        } catch (Throwable ignored) {
        }
        labelCache.put(pkg, label);
        return label;
    }

    private int uidFor(String pkg) {
        Integer cached = uidCache.get(pkg);
        if (cached != null) {
            return cached;
        }
        int uid = -1;
        try {
            uid = pm.getApplicationInfo(pkg, 0).uid;
        } catch (Throwable ignored) {
        }
        uidCache.put(pkg, uid);
        return uid;
    }

    private long[] trafficDelta(int uid) {
        try {
            long rx = TrafficStats.getUidRxBytes(uid);
            long tx = TrafficStats.getUidTxBytes(uid);
            if (rx == TrafficStats.UNSUPPORTED || tx == TrafficStats.UNSUPPORTED) {
                return null;
            }
            long[] prev = trafficCache.get(uid);
            long drx = 0;
            long dtx = 0;
            if (prev != null) {
                drx = rx >= prev[0] ? rx - prev[0] : 0;
                dtx = tx >= prev[1] ? tx - prev[1] : 0;
            }
            trafficCache.put(uid, new long[]{rx, tx});
            return new long[]{drx, dtx};
        } catch (Throwable t) {
            return null;
        }
    }

    // ---------------- dumpsys 调用 ----------------

    private String runDumpsys(String... args) {
        String[] cmd = new String[args.length + 1];
        cmd[0] = "/system/bin/dumpsys";
        System.arraycopy(args, 0, cmd, 1, args.length);
        String out = exec(cmd, 3500);
        if (out == null) {
            StringBuilder sb = new StringBuilder("dumpsys");
            for (String a : args) {
                sb.append(' ').append(a);
            }
            out = exec(new String[]{"/system/bin/sh", "-c", sb.toString()}, 3500);
        }
        return out;
    }

    private static String exec(String[] cmd, int timeoutMs) {
        Process p = null;
        try {
            p = new ProcessBuilder(cmd).redirectErrorStream(true).start();
            final InputStream in = p.getInputStream();
            final ByteArrayOutputStream bos = new ByteArrayOutputStream();
            Thread reader = new Thread(() -> {
                byte[] buf = new byte[4096];
                int n;
                try {
                    while ((n = in.read(buf)) > 0) {
                        bos.write(buf, 0, n);
                    }
                } catch (Throwable ignored) {
                }
            }, "carperf-dumpsys-reader");
            reader.setDaemon(true);
            reader.start();
            boolean finished = p.waitFor(timeoutMs, TimeUnit.MILLISECONDS);
            if (!finished) {
                try {
                    p.destroy();
                } catch (Throwable ignored) {
                }
                return null;
            }
            reader.join(500);
            return new String(bos.toByteArray(), StandardCharsets.UTF_8);
        } catch (Throwable t) {
            if (p != null) {
                try {
                    p.destroy();
                } catch (Throwable ignored) {
                }
            }
            return null;
        }
    }

    static boolean isPermissionDenied(String out) {
        if (out == null) {
            return true;
        }
        String lower = out.toLowerCase();
        return lower.contains("permission denial") || lower.contains("securityexception")
                || lower.contains("not allowed") || lower.contains("can't dump");
    }

    static boolean isValidCpuOutput(String out) {
        if (out == null || out.trim().isEmpty() || isPermissionDenied(out)) {
            return false;
        }
        return out.contains("CPU usage from") || out.contains("Load:");
    }

    // ---------------- 纯解析（可单测） ----------------

    public static Map<String, Float> parseCpuInfo(String output) {
        Map<String, Float> map = new LinkedHashMap<>();
        if (output == null) {
            return map;
        }
        String[] lines = output.split("\\r?\\n");
        for (String line : lines) {
            Matcher m = CPU_LINE.matcher(line);
            if (!m.find()) {
                continue;
            }
            float pct;
            try {
                pct = Float.parseFloat(m.group(1));
            } catch (NumberFormatException e) {
                continue;
            }
            String pkg = packageOf(m.group(3));
            if (pkg.isEmpty()) {
                continue;
            }
            Float old = map.get(pkg);
            map.put(pkg, (old == null ? 0f : old) + pct);
        }
        return map;
    }

    public static Map<String, Float> parseMemInfo(String output) {
        Map<String, Float> map = new LinkedHashMap<>();
        if (output == null) {
            return map;
        }
        String[] lines = output.split("\\r?\\n");
        for (String line : lines) {
            Matcher m = MEM_COMPACT_LINE.matcher(line);
            if (!m.find()) {
                continue;
            }
            long kb = parseLong(m.group(1));
            if (kb <= 0) {
                continue;
            }
            String pkg = packageOf(m.group(2));
            if (pkg.isEmpty()) {
                continue;
            }
            Float old = map.get(pkg);
            map.put(pkg, (old == null ? 0f : old) + kb / 1024f);
        }
        if (!map.isEmpty()) {
            return map;
        }
        // 回退解析逐进程 MEMINFO 块里的 TOTAL 行
        String current = null;
        for (String line : lines) {
            Matcher h = MEM_BLOCK_HEADER.matcher(line);
            if (h.find()) {
                current = packageOf(h.group(1));
                continue;
            }
            if (current != null) {
                Matcher t = MEM_TOTAL_LINE.matcher(line);
                if (t.find()) {
                    long kb = parseLong(t.group(1));
                    if (kb > 0 && !current.isEmpty()) {
                        Float old = map.get(current);
                        map.put(current, (old == null ? 0f : old) + kb / 1024f);
                    }
                    current = null;
                }
            }
        }
        return map;
    }

    private static String packageOf(String name) {
        if (name == null) {
            return "";
        }
        String n = name.trim();
        int colon = n.indexOf(':');
        if (colon > 0) {
            n = n.substring(0, colon);
        }
        return n;
    }

    private static long parseLong(String s) {
        if (s == null) {
            return -1;
        }
        try {
            return Long.parseLong(s.replace(",", "").trim());
        } catch (NumberFormatException e) {
            return -1;
        }
    }
}
