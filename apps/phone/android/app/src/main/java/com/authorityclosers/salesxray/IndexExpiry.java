package com.authorityclosers.salesxray;

import android.content.Context;
import androidx.annotation.NonNull;
import androidx.work.Worker;
import androidx.work.WorkerParameters;

/** Age out the private index even while access is paused. Never reads calls or uses the network. */
public final class IndexExpiry extends Worker {
    public IndexExpiry(@NonNull Context context, @NonNull WorkerParameters params) { super(context, params); }

    @NonNull @Override public Result doWork() {
        return CallLogSync.expireIndex(getApplicationContext()) ? Result.success() : Result.retry();
    }
}
