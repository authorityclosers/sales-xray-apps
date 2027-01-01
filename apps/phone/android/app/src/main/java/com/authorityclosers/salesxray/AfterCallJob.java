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

    @Override public boolean onStartJob(JobParameters params) {
        Context c = getApplicationContext();
        new Thread(() -> {
            try {
                if (!BuildConfig.DIRECT && !CallLogSync.providerChanged(c, new CallLogSource(c))) return;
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

    static synchronized void restoreMissing(Context c) {
        JobScheduler jobs = c.getSystemService(JobScheduler.class);
        if (jobs != null && jobs.getPendingJob(JOB_ID) == null && CallLogSync.isOn(c)) arm(c);
    }

    /** Watch while logging is enabled or a dial is awaiting its outcome. */
    static synchronized void arm(Context c) {
        JobScheduler jobs = c.getSystemService(JobScheduler.class);
        if (jobs == null) return;
        try {
            if (!CallLogSync.isOn(c) && (!BuildConfig.DIRECT || !AfterCallRules.waits(TrackedCalls.all(c), System.currentTimeMillis()))) {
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
