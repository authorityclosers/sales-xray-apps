package com.authorityclosers.salesxray;

import android.app.job.JobInfo;
import android.app.job.JobParameters;
import android.app.job.JobScheduler;
import android.app.job.JobService;
import android.content.ComponentName;
import android.content.Context;
import android.provider.CallLog;

/**
 * Runs when the call history changes after a call placed from the app, also with the app closed, so "How did the call
 * go?" is still asked (AfterCall). Armed only while such a call waits for its answer. A job of the app's own, like
 * CaptureTriggerJob: WorkManager reschedules its own jobs when a closed app's process starts again.
 */
public class AfterCallJob extends JobService {
    static final int JOB_ID = CaptureTriggerJob.JOB_ID + 1;

    @Override public boolean onStartJob(JobParameters params) {
        Context c = getApplicationContext();
        new Thread(() -> {
            try {
                CallLogSync.enqueue(c);
                AfterCall.look(c, true);
            }
            catch (RuntimeException unexpected) { AutoCapture.log("after-call", "look failed " + unexpected.getClass().getSimpleName()); }
            finally {
                jobFinished(params, false);
                arm(c);
            }
        }, "sx-after-call").start();
        return true;
    }

    @Override public boolean onStopJob(JobParameters params) { return false; }

    /** Waits for the next change to the call history while a call waits for its answer; else nothing is scheduled. */
    static void arm(Context c) {
        JobScheduler jobs = c.getSystemService(JobScheduler.class);
        if (jobs == null) return;
        try {
            if (!CallLogSync.isOn(c) && !AfterCallRules.waits(TrackedCalls.all(c), System.currentTimeMillis())) { jobs.cancel(JOB_ID); return; }
            jobs.schedule(new JobInfo.Builder(JOB_ID, new ComponentName(c, AfterCallJob.class))
                .addTriggerContentUri(new JobInfo.TriggerContentUri(CallLog.Calls.CONTENT_URI, JobInfo.TriggerContentUri.FLAG_NOTIFY_FOR_DESCENDANTS))
                .setTriggerContentUpdateDelay(CaptureTrigger.UPDATE_DELAY_MS)
                .setTriggerContentMaxDelay(CaptureTrigger.MAX_DELAY_MS)
                .build());
        } catch (RuntimeException refused) { AutoCapture.log("after-call", "arm refused " + refused.getClass().getSimpleName()); }
    }
}
