package com.authorityclosers.salesxray;

import android.content.Context;
import androidx.annotation.NonNull;
import androidx.work.Worker;
import androidx.work.WorkerParameters;

/** Persistent twelve-hour wake-up; uploads still pass all consent, identity and decline gates. */
public final class CaptureWifiFallback extends Worker {
    public CaptureWifiFallback(@NonNull Context c, @NonNull WorkerParameters p) { super(c, p); }
    @NonNull public Result doWork() {
        if (!BuildConfig.DIRECT) return Result.success();
        String id = getInputData().getString("id");
        if (id == null) return Result.success();
        try {
            AutoCapture.wifiCap(getApplicationContext(), id, System.currentTimeMillis());
            return Result.success();
        } catch (Exception unavailable) { return Result.retry(); }
    }
}
