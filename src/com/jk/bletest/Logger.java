package com.jk.bletest;

import android.content.Context;
import android.os.Environment;

import java.io.BufferedWriter;
import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStreamWriter;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/** 日志：同时输出到界面和文件，文件路径 /sdcard/Android/data/com.jk.bletest/files/jk_bms_log.txt */
public class Logger {

    private static final SimpleDateFormat TS =
            new SimpleDateFormat("HH:mm:ss.SSS", Locale.US);
    private static final SimpleDateFormat DATE =
            new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US);

    private static File logFile;
    private static final Object LOCK = new Object();
    private static StringBuilder memBuf = new StringBuilder();
    private static final int MEM_MAX = 60000;

    public static void init(Context ctx) {
        try {
            File dir = ctx.getExternalFilesDir(null);
            if (dir == null) dir = ctx.getFilesDir();
            if (!dir.exists()) dir.mkdirs();
            logFile = new File(dir, "jk_bms_log.txt");
            // 不再删除旧日志：改成追加模式，每次启动加一条会话分隔线，
            // 这样多次测试的记录都能保留下来。
            boolean isNew = !logFile.exists();
            synchronized (LOCK) {
                BufferedWriter w = new BufferedWriter(new OutputStreamWriter(
                        new FileOutputStream(logFile, true), "UTF-8"));
                if (!isNew) {
                    w.write("\n\n");
                    w.write("===== 新会话 " + DATE.format(new Date()) + " =====\n");
                } else {
                    w.write("===== JK BMS 调试日志 创建于 " + DATE.format(new Date()) + " =====\n");
                }
                w.write("设备: " + android.os.Build.MANUFACTURER + " " + android.os.Build.MODEL
                        + "  Android " + android.os.Build.VERSION.RELEASE
                        + " (API " + android.os.Build.VERSION.SDK_INT + ")\n");
                w.write("==================================================\n");
                w.close();
            }
        } catch (Exception e) {
            logFile = null;
        }
    }

    public static String getPath() {
        return logFile == null ? "(未初始化)" : logFile.getAbsolutePath();
    }

    public static File getFile() { return logFile; }

    public static void i(String tag, String msg) {
        String line = TS.format(new Date()) + " [" + tag + "] " + msg;
        synchronized (LOCK) {
            memBuf.append(line).append('\n');
            if (memBuf.length() > MEM_MAX) memBuf.delete(0, memBuf.length() - MEM_MAX);
        }
        if (logFile != null) {
            try {
                BufferedWriter w = new BufferedWriter(new OutputStreamWriter(
                        new FileOutputStream(logFile, true), "UTF-8"));
                w.write(line);
                w.write('\n');
                w.close();
            } catch (Exception ignored) { }
        }
    }

    public static String recent() {
        synchronized (LOCK) {
            return memBuf.toString();
        }
    }

    /** 清空日志（内存 + 文件） */
    public static void clear() {
        synchronized (LOCK) {
            memBuf.setLength(0);
        }
        if (logFile != null) {
            try {
                if (logFile.exists()) logFile.delete();
                BufferedWriter w = new BufferedWriter(new OutputStreamWriter(
                        new FileOutputStream(logFile, true), "UTF-8"));
                w.write("===== 日志已清空 " + DATE.format(new Date()) + " =====\n");
                w.close();
            } catch (Exception ignored) { }
        }
    }

    public static void clearMem() {
        synchronized (LOCK) { memBuf.setLength(0); }
    }
}
