package com.authorityclosers.salesxray;

import android.content.Context;
import androidx.annotation.NonNull;
import androidx.work.Worker;
import androidx.work.WorkerParameters;

/** Every 15 minutes while call logging is on: looks at the call history (CallLogSync). */
public class CallLogWorker extends Worker {

    public CallLogWorker(@NonNull Context context, @NonNull WorkerParameters params) {
        super(context, params);
    }

    @NonNull
    @Override
    public Result doWork() {
        try {
            AfterCall.look(getApplicationContext(), false);
            TrackedCalls.sync(getApplicationContext());
            String state = CallLogSync.run(getApplicationContext()).optString("state");
            return "offline".equals(state) || "error".equals(state) ? Result.retry() : Result.success();
        } catch (Exception temporary) {
            return Result.retry();
        }
    }
}
