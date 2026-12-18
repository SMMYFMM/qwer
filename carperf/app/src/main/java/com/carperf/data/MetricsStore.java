package com.carperf.data;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.os.Handler;
import android.os.Looper;

import com.carperf.model.AppSample;
import com.carperf.model.AppUsageInfo;
import com.carperf.model.EventInfo;
import com.carperf.model.MetricSnapshot;
import com.carperf.model.RangeStats;
import com.carperf.model.SeriesPoint;
import com.carperf.model.SessionInfo;

import java.io.File;
import java.util.ArrayList;
import java.util.LinkedList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** 内存实时环 + SQLite 历史数据的统一入口。 */
public class MetricsStore {

    public interface Listener {
        void onSnapshot(MetricSnapshot snapshot, List<MetricSnapshot> history);
    }

    public static final int MAX_HISTORY = 180;

    private static volatile MetricsStore instance;

    private final Context appContext;
    private final DbHelper helper;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final ExecutorService writer = Executors.newSingleThreadExecutor();
    private final LinkedList<MetricSnapshot> history = new LinkedList<>();
    private final CopyOnWriteArrayList<Listener> listeners = new CopyOnWriteArrayList<>();
    private volatile MetricSnapshot lastSnapshot;
    private volatile long activeSessionId = -1;
    private volatile long activeSessionStartTs = 0;

    private MetricsStore(Context context) {
        appContext = context.getApplicationContext();
        helper = new DbHelper(appContext);
    }

    public static MetricsStore get(Context context) {
        if (instance == null) {
            synchronized (MetricsStore.class) {
                if (instance == null) {
                    instance = new MetricsStore(context);
                }
            }
        }
        return instance;
    }

    // ---------------- 实时数据 ----------------

    public void publish(MetricSnapshot snapshot) {
        mainHandler.post(() -> {
            lastSnapshot = snapshot;
            history.addLast(snapshot);
            while (history.size() > MAX_HISTORY) {
                history.removeFirst();
            }
            List<MetricSnapshot> copy = new ArrayList<>(history);
            for (Listener l : listeners) {
                try {
                    l.onSnapshot(snapshot, copy);
                } catch (Throwable ignored) {
                }
            }
        });
    }

    public MetricSnapshot getLastSnapshot() {
        return lastSnapshot;
    }

    public List<MetricSnapshot> getHistoryCopy() {
        return new ArrayList<>(history);
    }

    public void addListener(Listener l) {
        if (l != null && !listeners.contains(l)) {
            listeners.add(l);
        }
    }

    public void removeListener(Listener l) {
        listeners.remove(l);
    }

    // ---------------- 会话 ----------------

    public long createSession(long startTs, int intervalMs) {
        ContentValues v = new ContentValues();
        v.put("start_ts", startTs);
        v.put("interval_ms", intervalMs);
        v.put("label", "录制会话");
        try {
            long id = helper.getWritableDatabase().insert("sessions", null, v);
            if (id > 0) {
                activeSessionId = id;
                activeSessionStartTs = startTs;
            }
            return id;
        } catch (Exception e) {
            return -1;
        }
    }

    public void endSession(long sessionId, long endTs) {
        ContentValues v = new ContentValues();
        v.put("end_ts", endTs);
        try {
            helper.getWritableDatabase().update("sessions", v, "id=?", new String[]{String.valueOf(sessionId)});
        } catch (Exception ignored) {
        }
        if (sessionId == activeSessionId) {
            activeSessionId = -1;
            activeSessionStartTs = 0;
        }
    }

    public long getActiveSessionStartTs() {
        return activeSessionStartTs;
    }

    public void closeOpenSessions() {
        try {
            helper.getWritableDatabase().execSQL(
                    "UPDATE sessions SET end_ts = COALESCE((SELECT MAX(ts) FROM samples WHERE session_id = sessions.id), start_ts) WHERE end_ts IS NULL");
        } catch (Exception ignored) {
        }
    }

    // ---------------- 写入 ----------------

    public void recordSampleAsync(long sessionId, MetricSnapshot s) {
        if (sessionId <= 0 || s == null) {
            return;
        }
        writer.execute(() -> {
            try {
                ContentValues v = new ContentValues();
                v.put("session_id", sessionId);
                v.put("ts", s.ts);
                v.put("cpu_pct", s.cpuPct);
                v.put("cpu_freq_mhz", s.cpuFreqMhz);
                v.put("cpu_temp", s.cpuTemp);
                v.put("mem_pct", s.memPct);
                v.put("mem_avail_mb", s.memAvailMb);
                v.put("swap_pct", s.swapPct);
                v.put("batt_pct", s.battPct);
                v.put("batt_temp", s.battTemp);
                v.put("batt_mv", s.battMv);
                v.put("batt_status", s.battStatus);
                v.put("gpu_pct", s.gpuPct);
                v.put("gpu_freq_mhz", s.gpuFreqMhz);
                v.put("net_rx_bps", s.netRxBps);
                v.put("net_tx_bps", s.netTxBps);
                v.put("storage_pct", s.storagePct);
                v.put("load1", s.load1);
                v.put("extra", s.encodeExtra());
                helper.getWritableDatabase().insert("samples", null, v);
            } catch (Exception ignored) {
            }
        });
    }

    public void recordAppUsageAsync(long sessionId, long ts, List<AppSample> list) {
        if (sessionId <= 0 || list == null || list.isEmpty()) {
            return;
        }
        writer.execute(() -> {
            try {
                SQLiteDatabase db = helper.getWritableDatabase();
                db.beginTransaction();
                try {
                    for (AppSample a : list) {
                        if (a == null || a.pkg == null || a.pkg.isEmpty()) {
                            continue;
                        }
                        ContentValues v = new ContentValues();
                        v.put("session_id", sessionId);
                        v.put("ts", ts);
                        v.put("pkg", a.pkg);
                        v.put("label", a.label);
                        v.put("cpu_pct", a.cpuPct);
                        v.put("mem_mb", a.memMb);
                        v.put("fg_sec", a.fgSec);
                        v.put("rx_bytes", a.rxBytes);
                        v.put("tx_bytes", a.txBytes);
                        db.insert("app_samples", null, v);
                    }
                    db.setTransactionSuccessful();
                } finally {
                    db.endTransaction();
                }
            } catch (Exception ignored) {
            }
        });
    }

    public void addEventAsync(long sessionId, String type, int level, String message) {
        writer.execute(() -> {
            try {
                ContentValues v = new ContentValues();
                v.put("ts", System.currentTimeMillis());
                v.put("session_id", sessionId);
                v.put("type", type);
                v.put("level", level);
                v.put("message", message);
                helper.getWritableDatabase().insert("events", null, v);
            } catch (Exception ignored) {
            }
        });
    }

    public void cleanupAsync(int retentionDays) {
        final long cutoff = System.currentTimeMillis() - Math.max(1, retentionDays) * 86400000L;
        writer.execute(() -> {
            try {
                SQLiteDatabase db = helper.getWritableDatabase();
                db.delete("samples", "ts < ?", new String[]{String.valueOf(cutoff)});
                db.delete("app_samples", "ts < ?", new String[]{String.valueOf(cutoff)});
                db.delete("events", "ts < ?", new String[]{String.valueOf(cutoff)});
                db.delete("sessions", "COALESCE(end_ts, start_ts) < ?", new String[]{String.valueOf(cutoff)});
            } catch (Exception ignored) {
            }
        });
    }

    public void clearAllAsync(Runnable onDone) {
        writer.execute(() -> {
            try {
                SQLiteDatabase db = helper.getWritableDatabase();
                db.delete("samples", null, null);
                db.delete("app_samples", null, null);
                db.delete("events", null, null);
                db.delete("sessions", null, null);
            } catch (Exception ignored) {
            }
            if (onDone != null) {
                mainHandler.post(onDone);
            }
        });
    }

    // ---------------- 查询 ----------------

    public List<SessionInfo> querySessions() {
        List<SessionInfo> out = new ArrayList<>();
        String sql = "SELECT s.id, s.start_ts, COALESCE(s.end_ts, 0), COUNT(p.id),"
                + " AVG(CASE WHEN p.cpu_pct>=0 THEN p.cpu_pct END),"
                + " MAX(CASE WHEN p.cpu_temp>=0 THEN p.cpu_temp WHEN p.batt_temp>=0 THEN p.batt_temp END)"
                + " FROM sessions s LEFT JOIN samples p ON p.session_id = s.id"
                + " GROUP BY s.id ORDER BY s.start_ts DESC LIMIT 30";
        try (Cursor c = helper.getReadableDatabase().rawQuery(sql, null)) {
            while (c.moveToNext()) {
                SessionInfo s = new SessionInfo();
                s.id = c.getLong(0);
                s.startTs = c.getLong(1);
                s.endTs = c.getLong(2);
                s.sampleCount = c.getLong(3);
                s.avgCpu = getFloatOrNeg(c, 4);
                s.maxTemp = getFloatOrNeg(c, 5);
                out.add(s);
            }
        } catch (Exception ignored) {
        }
        return out;
    }

    public List<SeriesPoint> querySeries(long startTs, long endTs, int maxPoints) {
        List<SeriesPoint> out = new ArrayList<>();
        long spanMs = Math.max(1000L, endTs - startTs);
        long bucketSec = Math.max(1L, (long) Math.ceil(spanMs / 1000.0 / Math.max(1, maxPoints)));
        String sql = "SELECT (ts / 1000 / " + bucketSec + ") * " + bucketSec + " * 1000 AS b,"
                + " AVG(CASE WHEN cpu_pct>=0 THEN cpu_pct END),"
                + " AVG(CASE WHEN mem_pct>=0 THEN mem_pct END),"
                + " AVG(CASE WHEN cpu_temp>=0 THEN cpu_temp WHEN batt_temp>=0 THEN batt_temp END)"
                + " FROM samples WHERE ts>=? AND ts<=? GROUP BY b ORDER BY b ASC";
        try (Cursor c = helper.getReadableDatabase().rawQuery(sql,
                new String[]{String.valueOf(startTs), String.valueOf(endTs)})) {
            while (c.moveToNext()) {
                out.add(new SeriesPoint(c.getLong(0), getFloatOrNeg(c, 1), getFloatOrNeg(c, 2), getFloatOrNeg(c, 3)));
            }
        } catch (Exception ignored) {
        }
        return out;
    }

    public RangeStats queryStats(long startTs, long endTs) {
        RangeStats st = new RangeStats();
        String sql = "SELECT COUNT(*),"
                + " AVG(CASE WHEN cpu_pct>=0 THEN cpu_pct END),"
                + " MAX(CASE WHEN cpu_pct>=0 THEN cpu_pct END),"
                + " AVG(CASE WHEN mem_pct>=0 THEN mem_pct END),"
                + " MAX(CASE WHEN mem_pct>=0 THEN mem_pct END),"
                + " AVG(CASE WHEN cpu_temp>=0 THEN cpu_temp WHEN batt_temp>=0 THEN batt_temp END),"
                + " MAX(CASE WHEN cpu_temp>=0 THEN cpu_temp WHEN batt_temp>=0 THEN batt_temp END),"
                + " MIN(ts), MAX(ts),"
                + " AVG(CASE WHEN net_rx_bps>=0 THEN net_rx_bps END),"
                + " AVG(CASE WHEN net_tx_bps>=0 THEN net_tx_bps END)"
                + " FROM samples WHERE ts>=? AND ts<=?";
        try (Cursor c = helper.getReadableDatabase().rawQuery(sql,
                new String[]{String.valueOf(startTs), String.valueOf(endTs)})) {
            if (c.moveToFirst()) {
                st.count = c.getLong(0);
                st.avgCpu = getFloatOrNeg(c, 1);
                st.maxCpu = getFloatOrNeg(c, 2);
                st.avgMem = getFloatOrNeg(c, 3);
                st.maxMem = getFloatOrNeg(c, 4);
                st.avgTemp = getFloatOrNeg(c, 5);
                st.maxTemp = getFloatOrNeg(c, 6);
                st.minTs = c.isNull(7) ? 0 : c.getLong(7);
                st.maxTs = c.isNull(8) ? 0 : c.getLong(8);
                st.avgNetRxBps = c.isNull(9) ? -1 : Math.round(c.getDouble(9));
                st.avgNetTxBps = c.isNull(10) ? -1 : Math.round(c.getDouble(10));
            }
        } catch (Exception ignored) {
        }
        return st;
    }

    public List<AppUsageInfo> queryAppUsage(long startTs, long endTs, int limit) {
        List<AppUsageInfo> out = new ArrayList<>();
        String sql = "SELECT pkg, MAX(label), COUNT(*),"
                + " AVG(CASE WHEN cpu_pct>=0 THEN cpu_pct END),"
                + " MAX(CASE WHEN cpu_pct>=0 THEN cpu_pct END),"
                + " AVG(CASE WHEN mem_mb>=0 THEN mem_mb END),"
                + " MAX(CASE WHEN mem_mb>=0 THEN mem_mb END),"
                + " SUM(CASE WHEN fg_sec>0 THEN fg_sec ELSE 0 END),"
                + " SUM(CASE WHEN rx_bytes>0 THEN rx_bytes ELSE 0 END),"
                + " SUM(CASE WHEN tx_bytes>0 THEN tx_bytes ELSE 0 END)"
                + " FROM app_samples WHERE ts>=? AND ts<=? GROUP BY pkg"
                + " ORDER BY COALESCE(MAX(CASE WHEN cpu_pct>=0 THEN cpu_pct END),0) DESC,"
                + " COALESCE(MAX(CASE WHEN mem_mb>=0 THEN mem_mb END),0) DESC,"
                + " SUM(CASE WHEN fg_sec>0 THEN fg_sec ELSE 0 END) DESC"
                + " LIMIT ?";
        try (Cursor c = helper.getReadableDatabase().rawQuery(sql,
                new String[]{String.valueOf(startTs), String.valueOf(endTs), String.valueOf(Math.max(1, limit))})) {
            while (c.moveToNext()) {
                AppUsageInfo info = new AppUsageInfo();
                info.pkg = c.getString(0);
                info.label = c.isNull(1) || c.getString(1) == null || c.getString(1).isEmpty()
                        ? info.pkg : c.getString(1);
                info.samples = c.getLong(2);
                info.avgCpu = getFloatOrNeg(c, 3);
                info.maxCpu = getFloatOrNeg(c, 4);
                info.avgMem = getFloatOrNeg(c, 5);
                info.maxMem = getFloatOrNeg(c, 6);
                info.fgSec = c.isNull(7) ? 0f : (float) c.getDouble(7);
                info.rxBytes = c.isNull(8) ? 0 : c.getLong(8);
                info.txBytes = c.isNull(9) ? 0 : c.getLong(9);
                out.add(info);
            }
        } catch (Exception ignored) {
        }
        return out;
    }

    public List<EventInfo> queryEvents(long startTs, long endTs, int limit) {
        List<EventInfo> out = new ArrayList<>();
        try (Cursor c = helper.getReadableDatabase().rawQuery(
                "SELECT id, ts, level, type, message FROM events WHERE ts>=? AND ts<=? ORDER BY ts DESC LIMIT ?",
                new String[]{String.valueOf(startTs), String.valueOf(endTs), String.valueOf(limit)})) {
            while (c.moveToNext()) {
                EventInfo e = new EventInfo();
                e.id = c.getLong(0);
                e.ts = c.getLong(1);
                e.level = c.getInt(2);
                e.type = c.getString(3);
                e.message = c.getString(4);
                out.add(e);
            }
        } catch (Exception ignored) {
        }
        return out;
    }

    public Cursor rawSamplesCursor(long startTs, long endTs) {
        return helper.getReadableDatabase().rawQuery(
                "SELECT ts, session_id, cpu_pct, cpu_freq_mhz, cpu_temp, mem_pct, mem_avail_mb, swap_pct,"
                        + " batt_pct, batt_temp, batt_mv, batt_status, gpu_pct, gpu_freq_mhz, net_rx_bps,"
                        + " net_tx_bps, storage_pct, load1, extra FROM samples WHERE ts>=? AND ts<=? ORDER BY ts ASC",
                new String[]{String.valueOf(startTs), String.valueOf(endTs)});
    }

    public long databaseSizeBytes() {
        File db = appContext.getDatabasePath(DbHelper.DB_NAME);
        long size = db.exists() ? db.length() : 0;
        File wal = new File(db.getAbsolutePath() + "-wal");
        if (wal.exists()) {
            size += wal.length();
        }
        return size;
    }

    public String databasePath() {
        return appContext.getDatabasePath(DbHelper.DB_NAME).getAbsolutePath();
    }

    private static float getFloatOrNeg(Cursor c, int idx) {
        if (c.isNull(idx)) {
            return -1f;
        }
        return (float) c.getDouble(idx);
    }
}
