package com.solarhub.app;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** Makes sure background refresh is scheduled after a reboot or an app update. */
public class BootReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        RefreshJobService.schedule(context);
    }
}
