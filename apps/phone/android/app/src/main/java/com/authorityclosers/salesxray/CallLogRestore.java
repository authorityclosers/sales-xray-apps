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
                CallLogSync.restore(c, boot);
            } finally { result.finish(); }
        }, "call-log-restore").start();
    }
}
