package com.smartswitch.chargeguard;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

public class BootReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context c, Intent i) {
        if (Prefs.get(c).getBoolean(Prefs.ENABLED, false) && Prefs.configured(c)) {
            Prefs.log(c, "자동 시작: " + i.getAction());
            ChargeService.start(c);
        }
    }
}
