package com.furina.norootclone.manager;

import android.util.Log;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/** 环形诊断日志，方便在没有 root 的手机上排查沙箱兼容问题。 */
public final class LogCollector {
    private static final int MAX_LINES = 400;
    private static final StringBuilder BUFFER = new StringBuilder();

    private LogCollector() {}

    public static synchronized void i(String tag, String message) {
        append("I", tag, message);
        Log.i(tag, message);
    }

    public static synchronized void w(String tag, String message) {
        append("W", tag, message);
        Log.w(tag, message);
    }

    public static synchronized void e(String tag, String message, Throwable t) {
        append("E", tag, message + (t == null ? "" : "\n" + android.util.Log.getStackTraceString(t)));
        Log.e(tag, message, t);
    }

    private static void append(String level, String tag, String message) {
        String time = new SimpleDateFormat("HH:mm:ss.SSS", Locale.US).format(new Date());
        BUFFER.append('[').append(time).append("] ").append(level).append('/')
                .append(tag).append(": ").append(message).append('\n');
        if (BUFFER.length() > MAX_LINES * 200) {
            int cut = BUFFER.indexOf("\n", BUFFER.length() / 2);
            if (cut > 0) BUFFER.delete(0, cut + 1);
        }
    }

    public static synchronized String dump() {
        return BUFFER.toString();
    }

    public static synchronized void clear() {
        BUFFER.setLength(0);
    }
}
