package com.smartswitch.chargeguard;

import android.content.Context;
import android.content.SharedPreferences;

import java.io.File;
import java.io.FileOutputStream;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/** Settings + a small rolling log file. */
public final class Prefs {
    public static final String IP = "ip", DEV_ID = "dev_id", LOCAL_KEY = "local_key", VERSION = "version";
    public static final String HIGH = "high", LOW = "low", INTERVAL = "interval_min";
    public static final String ENABLED = "enabled", DESIRED_ON = "desired_on";
    public static final String LAST_PLUG = "last_plug", LAST_CHECK = "last_check";

    private Prefs() {
    }

    public static SharedPreferences get(Context c) {
        return c.getSharedPreferences("chargeguard", Context.MODE_PRIVATE);
    }

    public static boolean configured(Context c) {
        SharedPreferences p = get(c);
        return !p.getString(IP, "").isEmpty() && !p.getString(DEV_ID, "").isEmpty()
                && !p.getString(LOCAL_KEY, "").isEmpty();
    }

    public static TuyaClient client(Context c) {
        SharedPreferences p = get(c);
        return new TuyaClient(p.getString(DEV_ID, ""), p.getString(IP, ""),
                p.getString(LOCAL_KEY, ""), p.getString(VERSION, "3.4"));
    }

    private static final Object LOCK = new Object();
    private static final long MAX_LOG = 64 * 1024;

    public static void log(Context c, String msg) {
        String line = new SimpleDateFormat("MM-dd HH:mm:ss", Locale.US).format(new Date()) + "  " + msg + "\n";
        synchronized (LOCK) {
            File f = new File(c.getFilesDir(), "log.txt");
            try {
                if (f.length() > MAX_LOG) {
                    String tail = readTail(f, MAX_LOG / 2);
                    try (FileOutputStream o = new FileOutputStream(f, false)) {
                        o.write(tail.getBytes(StandardCharsets.UTF_8));
                    }
                }
                try (FileOutputStream o = new FileOutputStream(f, true)) {
                    o.write(line.getBytes(StandardCharsets.UTF_8));
                }
            } catch (Exception ignored) {
            }
        }
        android.util.Log.i("ChargeGuard", msg);
    }

    public static String readLog(Context c, long maxBytes) {
        synchronized (LOCK) {
            File f = new File(c.getFilesDir(), "log.txt");
            try {
                return readTail(f, maxBytes);
            } catch (Exception e) {
                return "";
            }
        }
    }

    private static String readTail(File f, long maxBytes) throws Exception {
        if (!f.exists()) return "";
        try (RandomAccessFile r = new RandomAccessFile(f, "r")) {
            long start = Math.max(0, r.length() - maxBytes);
            r.seek(start);
            byte[] b = new byte[(int) (r.length() - start)];
            r.readFully(b);
            String s = new String(b, StandardCharsets.UTF_8);
            int nl = s.indexOf('\n');
            return (start > 0 && nl >= 0) ? s.substring(nl + 1) : s;
        }
    }
}
