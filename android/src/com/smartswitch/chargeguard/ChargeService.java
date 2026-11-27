package com.smartswitch.chargeguard;

import android.app.AlarmManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.net.wifi.WifiManager;
import android.os.BatteryManager;
import android.os.IBinder;
import android.os.PowerManager;
import android.os.SystemClock;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Foreground service: keeps battery between LOW% and HIGH% by switching the Tuya plug.
 * Checks on every battery-level change and on a periodic alarm (survives Doze).
 */
public class ChargeService extends Service {
    public static final String ACTION_CHECK = "com.smartswitch.chargeguard.CHECK";
    private static final String CH = "guard";
    private static final int NOTIF_ID = 1;

    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private WifiManager.WifiLock wifiLock;
    private int lastLevel = -1;
    private boolean lastPowered;

    private final BroadcastReceiver batteryReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context c, Intent i) {
            int level = pct(i);
            boolean powered = i.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0;
            if (level != lastLevel || powered != lastPowered) {
                boolean first = lastLevel < 0;
                lastLevel = level;
                lastPowered = powered;
                if (!first) check("battery " + level + "%" + (powered ? " (충전중)" : ""));
            }
        }
    };

    public static void start(Context c) {
        Intent i = new Intent(c, ChargeService.class).setAction(ACTION_CHECK);
        c.startForegroundService(i);
    }

    public static void stop(Context c) {
        c.stopService(new Intent(c, ChargeService.class));
        AlarmManager am = (AlarmManager) c.getSystemService(ALARM_SERVICE);
        am.cancel(alarmIntent(c));
    }

    @Override
    public void onCreate() {
        super.onCreate();
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        NotificationChannel ch = new NotificationChannel(CH, "충전 가드", NotificationManager.IMPORTANCE_LOW);
        nm.createNotificationChannel(ch);
        startForeground(NOTIF_ID, notif("시작 중..."));

        WifiManager wm = (WifiManager) getApplicationContext().getSystemService(WIFI_SERVICE);
        wifiLock = wm.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "chargeguard:wifi");
        wifiLock.setReferenceCounted(false);
        wifiLock.acquire();

        registerReceiver(batteryReceiver, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        Prefs.log(this, "서비스 시작");
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        startForeground(NOTIF_ID, notif(statusLine()));
        check(intent == null ? "재시작" : "주기 점검");
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        try {
            unregisterReceiver(batteryReceiver);
        } catch (Exception ignored) {
        }
        if (wifiLock != null && wifiLock.isHeld()) wifiLock.release();
        worker.shutdownNow();
        Prefs.log(this, "서비스 종료");
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    private void check(final String reason) {
        scheduleNext();
        worker.execute(new Runnable() {
            @Override
            public void run() {
                PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
                PowerManager.WakeLock wl = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "chargeguard:check");
                wl.acquire(60_000);
                try {
                    doCheck(reason);
                } finally {
                    if (wl.isHeld()) wl.release();
                }
            }
        });
    }

    private void doCheck(String reason) {
        SharedPreferences p = Prefs.get(this);
        if (!Prefs.configured(this)) {
            Prefs.log(this, "설정 없음 - 플러그 정보를 먼저 저장하세요");
            return;
        }
        Intent bi = registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        int level = pct(bi);
        boolean powered = bi != null && bi.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0;
        int high = p.getInt(Prefs.HIGH, 80), low = p.getInt(Prefs.LOW, 40);

        boolean desired = p.getBoolean(Prefs.DESIRED_ON, true);
        if (level >= high) desired = false;
        else if (level <= low) desired = true;
        p.edit().putBoolean(Prefs.DESIRED_ON, desired).apply();

        String result = null;
        for (int attempt = 1; attempt <= 3 && result == null; attempt++) {
            TuyaClient t = Prefs.client(this);
            try {
                t.connect();
                Boolean cur = t.getSwitch();
                if (cur != null && cur == desired) {
                    result = "플러그 " + onOff(cur) + " 유지";
                } else {
                    Boolean after = t.setSwitch(desired);
                    result = "플러그 " + onOff(cur) + " → " + onOff(after != null ? after : desired);
                    Prefs.log(this, "[" + reason + "] 배터리 " + level + "% → 플러그 " + onOff(desired));
                }
                p.edit().putString(Prefs.LAST_PLUG, onOff(desired))
                        .putLong(Prefs.LAST_CHECK, System.currentTimeMillis()).apply();
            } catch (Exception e) {
                Prefs.log(this, "[" + reason + "] 통신 실패(" + attempt + "/3): " + e.getClass().getSimpleName()
                        + ": " + e.getMessage());
                SystemClock.sleep(3000L * attempt);
            } finally {
                t.close();
            }
        }
        if (result == null) result = "플러그 통신 실패";
        String line = "배터리 " + level + "%" + (powered ? "⚡" : "") + " · 목표 " + onOff(desired)
                + " (" + low + "~" + high + "%) · " + result;
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        nm.notify(NOTIF_ID, notif(line));
    }

    private String statusLine() {
        SharedPreferences p = Prefs.get(this);
        return "목표 " + (p.getBoolean(Prefs.DESIRED_ON, true) ? "ON" : "OFF")
                + " (" + p.getInt(Prefs.LOW, 40) + "~" + p.getInt(Prefs.HIGH, 80) + "%)";
    }

    private void scheduleNext() {
        int min = Math.max(1, Prefs.get(this).getInt(Prefs.INTERVAL, 5));
        AlarmManager am = (AlarmManager) getSystemService(ALARM_SERVICE);
        am.setExactAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP,
                SystemClock.elapsedRealtime() + min * 60_000L, alarmIntent(this));
    }

    private static PendingIntent alarmIntent(Context c) {
        Intent i = new Intent(c, ChargeService.class).setAction(ACTION_CHECK);
        return PendingIntent.getForegroundService(c, 0, i, PendingIntent.FLAG_UPDATE_CURRENT);
    }

    private Notification notif(String text) {
        PendingIntent open = PendingIntent.getActivity(this, 0,
                new Intent(this, MainActivity.class), PendingIntent.FLAG_UPDATE_CURRENT);
        return new Notification.Builder(this, CH)
                .setSmallIcon(R.drawable.ic_launcher)
                .setContentTitle("충전 가드 동작 중")
                .setContentText(text)
                .setStyle(new Notification.BigTextStyle().bigText(text))
                .setContentIntent(open)
                .setOngoing(true)
                .build();
    }

    static int pct(Intent i) {
        if (i == null) return -1;
        int level = i.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
        int scale = i.getIntExtra(BatteryManager.EXTRA_SCALE, 100);
        return scale > 0 ? Math.round(level * 100f / scale) : level;
    }

    static String onOff(Boolean b) {
        return b == null ? "?" : (b ? "ON" : "OFF");
    }
}
