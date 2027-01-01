package com.authorityclosers.salesxray;

import android.app.job.JobInfo;
import android.app.job.JobParameters;
import android.app.job.JobScheduler;
import android.app.job.JobService;
import android.content.ComponentName;
import android.content.Context;
import android.provider.CallLog;

/**
 * A call-history change wakes the scoped log and any outstanding after-call question.
 * JobScheduler triggers run once, so re-arm after the callback and after boot or update.
 */
public class AfterCallJob extends JobService {
    static final int JOB_ID = CaptureTriggerJob.JOB_ID + 1;

    // The service callbacks and completion claim this single run under the same monitor.
    private CallLogSource running;

    static boolean canFinish(Object running, Object completed, boolean cancelled) {
        return running != null && running == completed && !cancelled;
    }

    @Override public synchronized boolean onStartJob(JobParameters params) {
        Context c = getApplicationContext();
        if (BuildConfig.DIRECT || !CallLogSync.isOn(c)) return false;
        CallLogSource source = PhoneEnvironment.source(c);
        running = source;
        new Thread(() -> {
            boolean matched = false;
            try { matched = CallLogSync.providerChanged(c, source); }
            finally { finish(params, c, source, matched); }
        }, "sx-after-call").start();
        return true;
    }

    private synchronized void finish(JobParameters params, Context c, CallLogSource source, boolean matched) {
        if (!canFinish(running, source, source.cancellation.isCanceled())) return;
        running = null;
        if (matched) CallLogSync.enqueue(c);
        jobFinished(params, false);
        arm(c);
    }

    @Override public synchronized boolean onStopJob(JobParameters params) {
        if (running != null) running.cancel();
        running = null;
        return CallLogSync.isOn(this);
    }

    static synchronized void restoreMissing(Context c) {
        JobScheduler jobs = c.getSystemService(JobScheduler.class);
        if (jobs != null && jobs.getPendingJob(JOB_ID) == null && CallLogSync.isOn(c)) arm(c);
    }

    /** Watch only for local company matching. */
    static synchronized void arm(Context c) {
        JobScheduler jobs = c.getSystemService(JobScheduler.class);
        if (jobs == null) return;
        try {
            if (BuildConfig.DIRECT) return;
            if (!CallLogSync.isOn(c)) {
                jobs.cancel(JOB_ID);
                return;
            }
            jobs.schedule(new JobInfo.Builder(JOB_ID, new ComponentName(c, AfterCallJob.class))
                .addTriggerContentUri(new JobInfo.TriggerContentUri(CallLog.Calls.CONTENT_URI, JobInfo.TriggerContentUri.FLAG_NOTIFY_FOR_DESCENDANTS))
                .setTriggerContentUpdateDelay(CaptureTrigger.UPDATE_DELAY_MS)
                .setTriggerContentMaxDelay(CaptureTrigger.MAX_DELAY_MS)
                .build());
        } catch (RuntimeException refused) { AutoCapture.log("after-call", "arm refused " + refused.getClass().getSimpleName()); }
    }
}
