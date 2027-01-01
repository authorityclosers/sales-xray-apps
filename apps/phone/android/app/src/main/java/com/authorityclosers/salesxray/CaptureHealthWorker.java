package com.authorityclosers.salesxray;

import android.content.Context;
import androidx.annotation.NonNull;
import androidx.work.Worker;
import androidx.work.WorkerParameters;

/** Setup reports survive process death and upload-off; WorkManager restores the schedule after boot. */
public class CaptureHealthWorker extends Worker {
    public CaptureHealthWorker(@NonNull Context c, @NonNull WorkerParameters p) { super(c, p); }
    @NonNull @Override public Result doWork() {
        if (!BuildConfig.DIRECT) return Result.success();
        try {
            AutoCapture.restoreSoon(getApplicationContext());
            CaptureHealth.report(getApplicationContext(), new CaptureApi(getApplicationContext()));
            return Result.success();
        } catch (Exception temporary) {
            // Before the paired API lands, a 404 is retried too; it must never be reported as sent.
            return Result.retry();
        }
    }
}
