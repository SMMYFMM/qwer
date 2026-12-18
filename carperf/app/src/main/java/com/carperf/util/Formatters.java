package com.carperf.util;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/** 统一的数值与时间格式化。 */
public final class Formatters {

    private Formatters() {
    }

    public static String pctNumber(float v) {
        return v < 0 ? "--" : String.valueOf(Math.round(v));
    }

    public static String pct(float v) {
        return v < 0 ? "--" : Math.round(v) + "%";
    }

    public static String tempNumber(float v) {
        return v < 0 ? "--" : String.valueOf(Math.round(v));
    }

    public static String temp(float v) {
        return v < 0 ? "--" : Math.round(v) + "°C";
    }

    public static String freq(int mhz) {
        if (mhz <= 0) {
            return "--";
        }
        if (mhz >= 1000) {
            return String.format(Locale.US, "%.2f GHz", mhz / 1000f);
        }
        return mhz + " MHz";
    }

    public static String freqShort(int mhz) {
        if (mhz <= 0) {
            return "--";
        }
        if (mhz >= 1000) {
            return String.format(Locale.US, "%.2fG", mhz / 1000f);
        }
        return mhz + "M";
    }

    public static String mbToGb(long mb) {
        if (mb <= 0) {
            return "--";
        }
        return String.format(Locale.US, "%.1f GB", mb / 1024f);
    }

    public static String fileSize(long bytes) {
        if (bytes < 0) {
            return "--";
        }
        if (bytes < 1024) {
            return bytes + " B";
        }
        if (bytes < 1024L * 1024L) {
            return String.format(Locale.US, "%.1f KB", bytes / 1024f);
        }
        if (bytes < 1024L * 1024L * 1024L) {
            return String.format(Locale.US, "%.1f MB", bytes / (1024f * 1024f));
        }
        return String.format(Locale.US, "%.2f GB", bytes / (1024f * 1024f * 1024f));
    }

    public static String speed(long bps) {
        if (bps < 0) {
            return "--";
        }
        if (bps < 1024) {
            return bps + " B/s";
        }
        if (bps < 1024L * 1024L) {
            return String.format(Locale.US, "%.1f KB/s", bps / 1024f);
        }
        return String.format(Locale.US, "%.2f MB/s", bps / (1024f * 1024f));
    }

    public static String speedCompact(long bps) {
        if (bps < 0) {
            return "--";
        }
        if (bps < 1024) {
            return bps + "B/s";
        }
        if (bps < 1024L * 1024L) {
            return String.format(Locale.US, "%.0fKB/s", bps / 1024f);
        }
        return String.format(Locale.US, "%.1fMB/s", bps / (1024f * 1024f));
    }

    public static String speedHud(long bps) {
        if (bps < 0) {
            return "--";
        }
        if (bps < 1024) {
            return bps + "B/s";
        }
        if (bps < 1024L * 1024L) {
            return Math.round(bps / 1024f) + "K/s";
        }
        return String.format(Locale.US, "%.1fM/s", bps / (1024f * 1024f));
    }

    public static String duration(long ms) {
        if (ms < 0) {
            ms = 0;
        }
        long totalSec = ms / 1000;
        long h = totalSec / 3600;
        long m = (totalSec % 3600) / 60;
        long s = totalSec % 60;
        if (h > 0) {
            return String.format(Locale.US, "%02d:%02d:%02d", h, m, s);
        }
        return String.format(Locale.US, "%02d:%02d", m, s);
    }

    public static String durationShort(long ms) {
        long s = Math.max(0, ms / 1000);
        if (s < 60) {
            return s + " 秒";
        }
        if (s < 3600) {
            return (s / 60) + " 分钟";
        }
        if (s < 86400) {
            return String.format(Locale.US, "%.1f 小时", s / 3600f);
        }
        return String.format(Locale.US, "%.1f 天", s / 86400f);
    }

    public static String clock(long ts) {
        return new SimpleDateFormat("HH:mm:ss", Locale.US).format(new Date(ts));
    }

    public static String clockMinute(long ts) {
        return new SimpleDateFormat("HH:mm", Locale.US).format(new Date(ts));
    }

    public static String dateTime(long ts) {
        return new SimpleDateFormat("MM-dd HH:mm", Locale.US).format(new Date(ts));
    }

    public static String dateTimeFull(long ts) {
        return new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(new Date(ts));
    }
}
