package com.carperf.util;

import java.io.BufferedReader;
import java.io.FileReader;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/** 轻量级 proc/sysfs 读取工具，所有异常都吞掉并返回失败哨兵值。 */
public final class ProcFiles {

    public static final long INVALID = Long.MIN_VALUE;

    private ProcFiles() {
    }

    public static List<String> readLines(String path) {
        List<String> out = new ArrayList<>();
        try (BufferedReader br = new BufferedReader(new FileReader(path))) {
            String line;
            while ((line = br.readLine()) != null) {
                out.add(line);
            }
            return out;
        } catch (IOException | SecurityException e) {
            return null;
        }
    }

    public static String readFirstLine(String path) {
        try (BufferedReader br = new BufferedReader(new FileReader(path))) {
            return br.readLine();
        } catch (IOException | SecurityException e) {
            return null;
        }
    }

    public static String readTrimmed(String path) {
        String s = readFirstLine(path);
        return s == null ? null : s.trim();
    }

    public static long readLong(String path) {
        String s = readTrimmed(path);
        if (s == null || s.isEmpty()) {
            return INVALID;
        }
        try {
            return Long.parseLong(s);
        } catch (NumberFormatException e) {
            return INVALID;
        }
    }

    public static float readFloat(String path) {
        String s = readTrimmed(path);
        if (s == null || s.isEmpty()) {
            return Float.NaN;
        }
        try {
            return Float.parseFloat(s);
        } catch (NumberFormatException e) {
            return Float.NaN;
        }
    }

    public static boolean isReadableFile(String path) {
        try {
            java.io.File f = new java.io.File(path);
            return f.isFile() && f.canRead();
        } catch (SecurityException e) {
            return false;
        }
    }
}
