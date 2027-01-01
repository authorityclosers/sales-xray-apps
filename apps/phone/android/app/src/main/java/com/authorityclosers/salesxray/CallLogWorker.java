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
            Context c = getApplicationContext();
            CallLogSync.retirePreviousConsent(c);
            String state = CallLogSync.run(c).optString("state");
            if (BuildConfig.DIRECT || CallLogSync.isOn(c)) AfterCall.look(c, false);
            // Company dials travel only via matched provider rows in the scoped outbox.
            if (BuildConfig.DIRECT) TrackedCalls.sync(c);
            return "offline".equals(state) || "error".equals(state) || "server".equals(state)
                ? Result.retry() : Result.success();
        } catch (Exception temporary) {
            return Result.retry();
        }
    }
}
