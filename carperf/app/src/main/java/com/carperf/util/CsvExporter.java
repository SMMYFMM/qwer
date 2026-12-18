package com.carperf.util;

import android.content.Context;
import android.database.Cursor;
import android.os.Build;
import android.os.Environment;

import com.carperf.data.MetricsStore;

import java.io.BufferedWriter;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/** 将指定时间范围的历史采样导出为 CSV。 */
public final class CsvExporter {

    private static final String HEADER =
            "time,timestamp_ms,cpu_pct,cpu_freq_mhz,cpu_temp_c,mem_pct,mem_avail_mb,swap_pct,"
                    + "batt_pct,batt_temp_c,batt_mv,batt_status,gpu_pct,gpu_freq_mhz,net_rx_bps,net_tx_bps,"
                    + "storage_pct,load1,extra";

    /** 导出顺序对应的 Cursor 列索引（跳过 session_id）。 */
    private static final int[] COLS = {2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16, 17};
    /** 与 COLS 对齐：true 表示按两位小数输出。 */
    private static final boolean[] IS_FLOAT = {true, false, true, true, false, true, true, true,
            false, false, true, false, false, false, true, true};

    private CsvExporter() {
    }

    public static File export(Context context, long startTs, long endTs) throws IOException {
        File dir = exportDir(context);
        if (!dir.exists() && !dir.mkdirs()) {
            throw new IOException("无法创建导出目录: " + dir.getAbsolutePath());
        }
        String name = "carperf_" + new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(new Date()) + ".csv";
        File file = new File(dir, name);
        SimpleDateFormat sdf = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US);
        Cursor c = MetricsStore.get(context).rawSamplesCursor(startTs, endTs);
        try (BufferedWriter w = new BufferedWriter(new OutputStreamWriter(
                new FileOutputStream(file), StandardCharsets.UTF_8))) {
            w.write('\uFEFF');
            w.write(HEADER);
            w.write('\n');
            while (c.moveToNext()) {
                long ts = c.getLong(0);
                w.write(sdf.format(new Date(ts)));
                w.write(',');
                w.write(String.valueOf(ts));
                for (int i = 0; i < COLS.length; i++) {
                    int col = COLS[i];
                    w.write(',');
                    if (c.isNull(col)) {
                        continue;
                    }
                    if (IS_FLOAT[i]) {
                        w.write(String.format(Locale.US, "%.2f", c.getDouble(col)));
                    } else {
                        w.write(String.valueOf(c.getLong(col)));
                    }
                }
                w.write(',');
                String extra = c.getString(18);
                w.write(escape(extra == null ? "" : extra));
                w.write('\n');
            }
        } finally {
            c.close();
        }
        return file;
    }

    public static File exportDir(Context context) {
        if (Build.VERSION.SDK_INT <= 28) {
            return new File(Environment.getExternalStorageDirectory(), "CarPerf/exports");
        }
        File base = context.getExternalFilesDir(null);
        return new File(base != null ? base : context.getFilesDir(), "exports");
    }

    public static String escape(String field) {
        if (field == null) {
            return "";
        }
        boolean needQuote = field.contains(",") || field.contains("\"") || field.contains("\n")
                || field.contains("\r") || field.contains(";");
        if (!needQuote) {
            return field;
        }
        return "\"" + field.replace("\"", "\"\"") + "\"";
    }
}
