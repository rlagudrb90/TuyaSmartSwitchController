package com.smartswitch.chargeguard;

import android.app.Activity;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.BatteryManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.PowerManager;
import android.provider.Settings;
import android.text.InputType;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

public class MainActivity extends Activity {
    private EditText ip, devId, key, version, high, low, interval;
    private TextView status, log;
    private final Handler ui = new Handler();
    private final Runnable refresher = new Runnable() {
        @Override
        public void run() {
            refresh();
            ui.postDelayed(this, 2000);
        }
    };

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        int pad = dp(16);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(pad, pad, pad, pad);

        TextView title = new TextView(this);
        title.setText("충전 가드");
        title.setTextSize(24);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        root.addView(title);

        LinearLayout helpRow = row(root);
        button(helpRow, "📖 사용법 보기 (처음이면 꼭 읽어주세요)", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                startActivity(new Intent(MainActivity.this, HelpActivity.class));
            }
        });

        status = new TextView(this);
        status.setTextSize(16);
        status.setPadding(0, dp(8), 0, dp(8));
        root.addView(status);

        ip = field(root, "플러그 IP", InputType.TYPE_CLASS_TEXT);
        devId = field(root, "디바이스 ID", InputType.TYPE_CLASS_TEXT);
        key = field(root, "Local key (비워두면 기존 값 유지)",
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        version = field(root, "프로토콜 버전 (3.3 / 3.4)", InputType.TYPE_CLASS_TEXT);
        high = field(root, "이 % 이상이면 끄기", InputType.TYPE_CLASS_NUMBER);
        low = field(root, "이 % 이하이면 켜기", InputType.TYPE_CLASS_NUMBER);
        interval = field(root, "주기 점검 간격 (분)", InputType.TYPE_CLASS_NUMBER);

        LinearLayout row1 = row(root);
        button(row1, "저장 후 시작", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (save()) {
                    Prefs.get(MainActivity.this).edit().putBoolean(Prefs.ENABLED, true).apply();
                    ChargeService.start(MainActivity.this);
                    toast("시작됨");
                }
            }
        });
        button(row1, "중지", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Prefs.get(MainActivity.this).edit().putBoolean(Prefs.ENABLED, false).apply();
                ChargeService.stop(MainActivity.this);
                toast("중지됨 (플러그 상태는 그대로)");
            }
        });
        LinearLayout row2 = row(root);
        button(row2, "플러그 켜기", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                manual(true);
            }
        });
        button(row2, "플러그 끄기", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                manual(false);
            }
        });
        LinearLayout row3 = row(root);
        button(row3, "배터리 최적화 해제", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                requestIgnoreOptimizations();
            }
        });

        TextView logTitle = new TextView(this);
        logTitle.setText("로그");
        logTitle.setTypeface(Typeface.DEFAULT_BOLD);
        logTitle.setPadding(0, dp(12), 0, dp(4));
        root.addView(logTitle);
        log = new TextView(this);
        log.setTypeface(Typeface.MONOSPACE);
        log.setTextSize(11);
        log.setTextColor(Color.DKGRAY);
        root.addView(log);

        ScrollView sv = new ScrollView(this);
        sv.addView(root);
        setContentView(sv);
        load();

        SharedPreferences p = Prefs.get(this);
        if (b == null && !Prefs.configured(this) && !p.getBoolean("help_shown", false)) {
            p.edit().putBoolean("help_shown", true).apply();
            startActivity(new Intent(this, HelpActivity.class));
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        ui.post(refresher);
    }

    @Override
    protected void onPause() {
        ui.removeCallbacks(refresher);
        super.onPause();
    }

    private void load() {
        SharedPreferences p = Prefs.get(this);
        ip.setText(p.getString(Prefs.IP, ""));
        devId.setText(p.getString(Prefs.DEV_ID, ""));
        key.setText("");
        key.setHint(p.getString(Prefs.LOCAL_KEY, "").isEmpty() ? "Local key (필수)" : "Local key: 설정됨 (비워두면 유지)");
        version.setText(p.getString(Prefs.VERSION, "3.4"));
        high.setText(String.valueOf(p.getInt(Prefs.HIGH, 80)));
        low.setText(String.valueOf(p.getInt(Prefs.LOW, 40)));
        interval.setText(String.valueOf(p.getInt(Prefs.INTERVAL, 5)));
    }

    private boolean save() {
        int h, l, iv;
        try {
            h = Integer.parseInt(high.getText().toString().trim());
            l = Integer.parseInt(low.getText().toString().trim());
            iv = Integer.parseInt(interval.getText().toString().trim());
        } catch (NumberFormatException e) {
            toast("숫자를 확인하세요");
            return false;
        }
        if (l < 5 || h > 100 || l + 5 > h) {
            toast("켜기 % 는 끄기 % 보다 5 이상 작아야 합니다");
            return false;
        }
        String v = version.getText().toString().trim();
        if (!v.equals("3.3") && !v.equals("3.4")) {
            toast("버전은 3.3 또는 3.4");
            return false;
        }
        SharedPreferences.Editor e = Prefs.get(this).edit()
                .putString(Prefs.IP, ip.getText().toString().trim())
                .putString(Prefs.DEV_ID, devId.getText().toString().trim())
                .putString(Prefs.VERSION, v)
                .putInt(Prefs.HIGH, h).putInt(Prefs.LOW, l).putInt(Prefs.INTERVAL, Math.max(1, iv));
        String k = key.getText().toString();
        if (!k.isEmpty()) {
            if (k.length() != 16) {
                toast("Local key 는 16자입니다");
                return false;
            }
            e.putString(Prefs.LOCAL_KEY, k);
        }
        e.apply();
        if (!Prefs.configured(this)) {
            toast("IP / ID / Local key 를 모두 입력하세요");
            return false;
        }
        load();
        Prefs.log(this, "설정 저장 (" + l + "~" + h + "%)");
        return true;
    }

    private void manual(final boolean on) {
        if (!save()) return;
        new Thread(new Runnable() {
            @Override
            public void run() {
                TuyaClient t = Prefs.client(MainActivity.this);
                try {
                    t.connect();
                    Boolean r = t.setSwitch(on);
                    Prefs.log(MainActivity.this, "수동 " + (on ? "켜기" : "끄기") + " → " + ChargeService.onOff(r));
                } catch (Exception ex) {
                    Prefs.log(MainActivity.this, "수동 제어 실패: " + ex.getClass().getSimpleName() + ": " + ex.getMessage());
                } finally {
                    t.close();
                }
            }
        }).start();
    }

    private void requestIgnoreOptimizations() {
        PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
        if (pm.isIgnoringBatteryOptimizations(getPackageName())) {
            toast("이미 해제되어 있습니다");
            return;
        }
        Intent i = new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                Uri.parse("package:" + getPackageName()));
        startActivity(i);
    }

    private void refresh() {
        Intent bi = registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        int level = ChargeService.pct(bi);
        boolean powered = bi != null && bi.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0;
        SharedPreferences p = Prefs.get(this);
        PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
        String s = "배터리 " + level + "% " + (powered ? "(충전 중)" : "(방전 중)")
                + "\n서비스: " + (p.getBoolean(Prefs.ENABLED, false) ? "실행" : "중지")
                + " · 목표 플러그 " + (p.getBoolean(Prefs.DESIRED_ON, true) ? "ON" : "OFF")
                + "\n배터리 최적화: " + (pm.isIgnoringBatteryOptimizations(getPackageName()) ? "해제됨 ✓" : "적용 중 (해제 필요)");
        status.setText(s);
        log.setText(Prefs.readLog(this, 6000));
    }

    private EditText field(LinearLayout parent, String hint, int type) {
        TextView label = new TextView(this);
        label.setText(hint);
        label.setTextSize(12);
        label.setPadding(0, dp(6), 0, 0);
        parent.addView(label);
        EditText e = new EditText(this);
        e.setInputType(type);
        e.setSingleLine(true);
        parent.addView(e);
        return e;
    }

    private LinearLayout row(LinearLayout parent) {
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setPadding(0, dp(6), 0, 0);
        parent.addView(r);
        return r;
    }

    private void button(LinearLayout parent, String text, View.OnClickListener l) {
        Button b = new Button(this);
        b.setText(text);
        b.setOnClickListener(l);
        parent.addView(b, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    private void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_SHORT).show();
    }
}
