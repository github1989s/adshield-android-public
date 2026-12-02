package com.adshield.app;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.net.VpnService;

/** Turns protection back on after the phone restarts (if it was on before). */
public class BootReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        String a = intent.getAction();
        if (!Intent.ACTION_BOOT_COMPLETED.equals(a) && !Intent.ACTION_MY_PACKAGE_REPLACED.equals(a)) return;
        if (!Prefs.isEnabled(context)) return;
        if (VpnService.prepare(context) != null) return; // needs the user's OK again
        context.startForegroundService(
                new Intent(context, AdBlockVpnService.class).setAction(AdBlockVpnService.ACTION_START));
    }
}
