package com.authorityclosers.salesxray;

import android.Manifest;
import android.app.job.JobScheduler;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import androidx.annotation.NonNull;
import androidx.work.Configuration;
import androidx.work.ListenableWorker;
import androidx.work.WorkManager;
import androidx.work.Worker;
import androidx.work.WorkerFactory;
import androidx.work.WorkerParameters;

/** The first process after an update may be a scheduled job, before any screen opens. */
public final class DialerApplication extends SalesXrayApp {
    private static final Class<?>[] RETIRED = {
        CallLogWorker.class, CaptureTrigger.class, CaptureWatchWorker.class, CaptureUploadWorker.class,
        CaptureHealthWorker.class, CaptureNetWorker.class, CaptureWifiFallback.class, RecordingWatchWorker.class
    };

    private static boolean retired(String name) {
        for (Class<?> worker : RETIRED) if (worker.getName().equals(name)) return true;
        return false;
    }

    @Override public void onCreate() {
        super.onCreate();
        new Thread(this::retire, "sx-retire-history").start();
    }

    // An already dispatched job must be inert even before cancellation reaches WorkManager.
    @Override @NonNull public Configuration getWorkManagerConfiguration() {
        return new Configuration.Builder().setJobSchedulerJobIdRange(0, 999_999_999)
            .setWorkerFactory(new WorkerFactory() {
                @Override public ListenableWorker createWorker(@NonNull Context c, @NonNull String name,
                        @NonNull WorkerParameters params) {
                    if (!retired(name)) return null;
                    return new Worker(c, params) {
                        @NonNull @Override public Result doWork() { return Result.success(); }
                    };
                }
            }).build();
    }

    private void retire() {
        // Keep scoped outboxes, device and company identifiers, and every pending call.
        SharedPreferences history = getSharedPreferences("sx_call_log", MODE_PRIVATE);
        history.edit().putBoolean("on", false).remove("consent_from_v1").remove("sim").remove("sim_alt")
            .remove("floor").remove("floor_all_v1").remove("state").commit();
        getSharedPreferences("sx_permission_asks", MODE_PRIVATE).edit()
            .remove(Manifest.permission.READ_CALL_LOG).remove(Manifest.permission.RECORD_AUDIO)
            .remove(Manifest.permission.READ_PHONE_STATE).remove(Manifest.permission.READ_MEDIA_AUDIO)
            .remove(Manifest.permission.READ_EXTERNAL_STORAGE).commit();
        AutoCapture.prefs(this).edit().putBoolean("on", false).putString("stopped", CaptureRules.OFF)
            .remove("offByAppAt").commit();
        RecordingWatchWorker.prefs(this).edit().putBoolean(RecordingWatchWorker.WATCHING, false).commit();
        for (Uri tree : RecordingFolder.trees(this)) {
            try {
                getContentResolver().releasePersistableUriPermission(tree, Intent.FLAG_GRANT_READ_URI_PERMISSION);
            } catch (SecurityException lost) {
                // The provider already revoked this grant.
            }
        }
        getSharedPreferences("sx_recording_folders", MODE_PRIVATE).edit().remove("trees").commit();
        JobScheduler scheduler = getSystemService(JobScheduler.class);
        if (scheduler != null) {
            scheduler.cancel(CaptureTriggerJob.JOB_ID);
            scheduler.cancel(AfterCallJob.JOB_ID);
        }
        WorkManager work = WorkManager.getInstance(this);
        work.cancelAllWorkByTag("sx-auto-capture");
        for (Class<?> worker : RETIRED) {
            work.cancelAllWorkByTag(worker.getName());
        }
    }
}
