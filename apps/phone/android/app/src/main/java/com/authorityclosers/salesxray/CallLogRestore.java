package com.authorityclosers.salesxray;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** JobScheduler content triggers do not survive a restart. Restore without reopening the page. */
public final class CallLogRestore extends BroadcastReceiver {
    @Override public void onReceive(Context c, Intent intent) {
        boolean boot = Intent.ACTION_BOOT_COMPLETED.equals(intent.getAction());
        if (!boot && !Intent.ACTION_MY_PACKAGE_REPLACED.equals(intent.getAction())) return;
        PendingResult result = goAsync();
        new Thread(() -> {
            try {
                if (!BuildConfig.DIRECT) RecordingFolder.releaseOldGrants(c);
                if (!CallLogSync.isOn(c)) return;
                CallLogSync.prefs(c).edit().putString("state", boot ? "restarted" : "updated").commit();
                CallLogHealth.publish(c);
                CallLogSync.schedule(c);
                CallLogSync.enqueue(c);
            } finally { result.finish(); }
        }, "call-log-restore").start();
    }
}
