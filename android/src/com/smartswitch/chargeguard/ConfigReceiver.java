package com.smartswitch.chargeguard;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.util.Base64;

import org.json.JSONObject;

import java.nio.charset.StandardCharsets;

/**
 * Imports plug settings from adb (protected by DUMP permission, so only shell/system can send):
 * adb shell am broadcast -a com.smartswitch.chargeguard.CONFIG -n com.smartswitch.chargeguard/.ConfigReceiver --es cfg BASE64JSON
 */
public class ConfigReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context c, Intent i) {
        try {
            String b64 = i.getStringExtra("cfg");
            JSONObject o = new JSONObject(new String(Base64.decode(b64, Base64.DEFAULT), StandardCharsets.UTF_8));
            SharedPreferences.Editor e = Prefs.get(c).edit();
            if (o.has("ip")) e.putString(Prefs.IP, o.getString("ip"));
            if (o.has("dev_id")) e.putString(Prefs.DEV_ID, o.getString("dev_id"));
            if (o.has("local_key")) e.putString(Prefs.LOCAL_KEY, o.getString("local_key"));
            if (o.has("version")) e.putString(Prefs.VERSION, o.getString("version"));
            if (o.has("high")) e.putInt(Prefs.HIGH, o.getInt("high"));
            if (o.has("low")) e.putInt(Prefs.LOW, o.getInt("low"));
            if (o.has("interval_min")) e.putInt(Prefs.INTERVAL, o.getInt("interval_min"));
            boolean start = o.optBoolean("start", false);
            if (start) e.putBoolean(Prefs.ENABLED, true);
            e.apply();
            Prefs.log(c, "설정 가져옴 (adb)");
            if (start && Prefs.configured(c)) ChargeService.start(c);
            setResultCode(1);
            setResultData("ok");
        } catch (Exception ex) {
            Prefs.log(c, "설정 가져오기 실패: " + ex.getMessage());
            setResultCode(0);
            setResultData("error: " + ex.getMessage());
        }
    }
}
