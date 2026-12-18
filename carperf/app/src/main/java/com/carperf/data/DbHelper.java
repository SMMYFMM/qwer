package com.carperf.data;

import android.content.Context;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

/** SQLite 存储结构：sessions / samples / events。 */
public class DbHelper extends SQLiteOpenHelper {

    public static final String DB_NAME = "carperf.db";
    private static final int VERSION = 1;

    public DbHelper(Context context) {
        super(context.getApplicationContext(), DB_NAME, null, VERSION);
        setWriteAheadLoggingEnabled(true);
    }

    @Override
    public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE sessions ("
                + "id INTEGER PRIMARY KEY AUTOINCREMENT,"
                + "start_ts INTEGER NOT NULL,"
                + "end_ts INTEGER,"
                + "label TEXT,"
                + "interval_ms INTEGER NOT NULL DEFAULT 1000)");
        db.execSQL("CREATE TABLE samples ("
                + "id INTEGER PRIMARY KEY AUTOINCREMENT,"
                + "session_id INTEGER NOT NULL,"
                + "ts INTEGER NOT NULL,"
                + "cpu_pct REAL,"
                + "cpu_freq_mhz INTEGER,"
                + "cpu_temp REAL,"
                + "mem_pct REAL,"
                + "mem_avail_mb INTEGER,"
                + "swap_pct REAL,"
                + "batt_pct REAL,"
                + "batt_temp REAL,"
                + "batt_mv INTEGER,"
                + "batt_status INTEGER,"
                + "gpu_pct REAL,"
                + "gpu_freq_mhz INTEGER,"
                + "net_rx_bps INTEGER,"
                + "net_tx_bps INTEGER,"
                + "storage_pct REAL,"
                + "load1 REAL,"
                + "extra TEXT)");
        db.execSQL("CREATE INDEX idx_samples_ts ON samples(ts)");
        db.execSQL("CREATE INDEX idx_samples_session ON samples(session_id, ts)");
        db.execSQL("CREATE TABLE events ("
                + "id INTEGER PRIMARY KEY AUTOINCREMENT,"
                + "ts INTEGER NOT NULL,"
                + "session_id INTEGER,"
                + "type TEXT NOT NULL,"
                + "level INTEGER NOT NULL DEFAULT 1,"
                + "message TEXT NOT NULL)");
        db.execSQL("CREATE INDEX idx_events_ts ON events(ts)");
    }

    @Override
    public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        // v1，无升级逻辑
    }
}
