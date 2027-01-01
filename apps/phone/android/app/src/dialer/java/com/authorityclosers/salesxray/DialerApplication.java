package com.authorityclosers.salesxray;

import android.app.Application;
import android.app.NotificationManager;
import android.os.Build;
import android.app.job.JobScheduler;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.UriPermission;
import android.database.sqlite.SQLiteDatabase;
import android.system.ErrnoException;
import android.system.Os;
import android.system.OsConstants;
import java.io.File;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** One bounded attempt per cold start. The seller can always use the embedded pages. */
public final class DialerApplication extends Application {
    static final long DAY = 86_400_000L;
    static final long LIMIT = 10_000L;
    private volatile boolean ready, finished, deferred;
    private volatile boolean skipped;
    private boolean complete;
    private long deadline;
    private long nativeMillis;
    long nativeMillis() { return nativeMillis; }

    boolean complete() { return complete; }
    boolean ready() { return ready; }
    boolean finished() { return finished; }
    boolean deferred() { return deferred; }
    long deadline() { return deadline; }
    static boolean due(int failures, long last, long now) {
        return failures < 3 || now < last || now - last >= DAY;
    }

    @Override public void onCreate() {
        super.onCreate();
        deadline = android.os.SystemClock.uptimeMillis() + LIMIT;
        new Thread(() -> {
            try {
                SharedPreferences attempts = prefs("sx_preparation");
                if (!due(attempts.getInt("failures", 0), attempts.getLong("last", 0), System.currentTimeMillis())) {
                    skipped = true;
                    return;
                }
                migrate();
                checkTime();
                ready = true;
            } catch (RuntimeException unavailable) {
                // The activity owns the single deadline and the fallback.
            } finally {
                nativeMillis = android.os.SystemClock.uptimeMillis() - (deadline - LIMIT);
                finished = true;
            }
        }, "company-start").start();
        WebViewStart.ifOpening(this);
        AppUserAgent.remember(this);
        NightMode.applySaved(this);
    }

    void result(boolean success) {
        if (deferred) return;
        deferred = !success;
        complete = success;
        if (skipped) return;
        try {
            SharedPreferences attempts = prefs("sx_preparation");
            if (success) {
                attempts.edit().remove("failures").remove("last").apply();
            } else {
                attempts.edit().putInt("failures", Math.min(3, attempts.getInt("failures", 0) + 1))
                    .putLong("last", System.currentTimeMillis()).apply();
            }
        } catch (RuntimeException unavailable) {
            // Even an unreadable retry counter must not prevent opening.
        }
    }

    boolean takeNotice() {
        if (!deferred) return false;
        SharedPreferences attempts = prefs("sx_preparation");
        long now = System.currentTimeMillis();
        if (!due(3, attempts.getLong("notice", 0), now)) return false;
        attempts.edit().putLong("notice", now).apply();
        return true;
    }

    private void checkTime() {
        if (deferred || android.os.SystemClock.uptimeMillis() >= deadline)
            throw new IllegalStateException("deferred");
    }

    private SharedPreferences prefs(String name) {
        return getSharedPreferences(name, MODE_PRIVATE);
    }

    private void removeTree(File file) {
        checkTime();
        try {
            // Unlink symbolic links without walking into their targets.
            if (OsConstants.S_ISDIR(Os.lstat(file.getPath()).st_mode)) {
                File[] children = file.listFiles();
                if (children == null) throw new IllegalStateException("files_cleanup");
                for (File child : children) removeTree(child);
            }
            Os.remove(file.getPath());
        } catch (ErrnoException error) {
            if (error.errno != OsConstants.ENOENT) throw new IllegalStateException("files_cleanup", error);
        }
    }

    private void migrate() {
        SharedPreferences target = prefs("sx_lead_dials");
        checkTime();
        new LocalCopies(this).prepare(this);
        checkTime();
        if (target.getBoolean("clean", false)) return;
        // These releases only scheduled phone work. No WorkManager runtime in this build.
        JobScheduler scheduler = getSystemService(JobScheduler.class);
        for (android.app.job.JobInfo job : scheduler.getAllPendingJobs()) {
            String service = job.getService().getClassName();
            if (service.equals("androidx.work.impl.background.systemjob.SystemJobService")
                    || service.endsWith(".CaptureTriggerJob") || service.endsWith(".AfterCallJob"))
                scheduler.cancel(job.getId());
        }
        NotificationManager notifications = getSystemService(NotificationManager.class);
        notifications.cancel(7480);
        if (Build.VERSION.SDK_INT >= 26) {
            for (String channel : new String[] {"review_alerts", "after_call", "auto_capture", "capture_attention",
                    "call_recordings", "call_recorder", "in_app_recorder", "call_outcomes"})
                notifications.deleteNotificationChannel(channel);
        } else {
            // Before channels, some IDs were hashes of jobs that may no longer exist.
            notifications.cancelAll();
        }
        String db = "androidx.work.workdb";
        for (File file : new File[] {getDatabasePath(db), new File(getNoBackupFilesDir(), db)}) {
            SQLiteDatabase.deleteDatabase(file);
            if (file.exists()) throw new IllegalStateException("work_cleanup");
        }
        for (UriPermission grant : getContentResolver().getPersistedUriPermissions()) {
            if (!android.provider.DocumentsContract.isTreeUri(grant.getUri())) continue;
            int flags = (grant.isReadPermission() ? Intent.FLAG_GRANT_READ_URI_PERMISSION : 0)
                | (grant.isWritePermission() ? Intent.FLAG_GRANT_WRITE_URI_PERMISSION : 0);
            try {
                getContentResolver().releasePersistableUriPermission(grant.getUri(), flags);
            } catch (SecurityException revoked) {
                // Already revoked by the provider.
            }
        }
        File files = getFilesDir();
        if (files == null) throw new IllegalStateException("files_cleanup");
        removeTree(new File(files, "live-web"));
        // If interrupted after this commit, don't overwrite the saved starts on retry.
        checkTime();
        if (!target.contains("startsImported")) {
            // The seller can already have made new calls after a deferred first attempt.
            String original = target.getString("rows", "[]");
            JSONArray rows = combine(original, starts(), target.getString("closedPerson", ""));
            checkTime();
            if (!target.edit().putString("rows", rows.toString()).putBoolean("startsImported", true).commit()) {
                target.edit().putString("rows", original).remove("startsImported").apply();
                throw new IllegalStateException("dial_migration");
            }
        }
        for (String name : new String[] {
            "sx_calls", "sx_tracked_calls_v1", "sx_call_log", "sx_auto_capture", "sx_capture_scan",
            "sx_capture_health", "sx_recording_queue", "sx_recordings", "sx_recording_reason",
            "sx_recording_folders", "sx_recorder", "sx_call_recorder", "sx_outcomes", "sx_setup",
            "sx_permission_asks", "sx_speech"
        }) {
            checkTime();
            if (!prefs(name).getAll().isEmpty() && !prefs(name).edit().clear().commit())
                throw new IllegalStateException("preferences_cleanup");
        }
        if (!prefs("sx_telemetry").edit().clear().commit()
                || !target.edit().putBoolean("clean", true).commit())
            throw new IllegalStateException("cleanup_incomplete");
    }

    static JSONArray combine(String saved, JSONArray earlier, String closed) {
        JSONArray rows;
        try {
            rows = new JSONArray(saved);
        } catch (JSONException invalid) {
            throw new IllegalStateException("dial_store", invalid);
        }
        java.util.Set<String> ids = new java.util.HashSet<>();
        for (int i = 0; i < rows.length(); i++) {
            JSONObject row = rows.optJSONObject(i);
            if (row != null) ids.add(row.optString("appCallId"));
        }
        for (int i = 0; i < earlier.length(); i++) {
            JSONObject row = earlier.optJSONObject(i);
            if (row != null && !java.util.Arrays.asList(closed.split(",")).contains(
                    row.optString("identity").substring(row.optString("identity").indexOf(':') + 1))
                    && ids.add(row.optString("appCallId"))) rows.put(row);
        }
        return rows;
    }

    private JSONArray starts() {
        // Only tracked rows recorded the seller at dial time. The single start
        // in sx_calls has no owner, even when the current session is known.
        JSONArray kept = new JSONArray();
        long now = System.currentTimeMillis();
        try {
            JSONArray rows = new JSONArray(prefs("sx_tracked_calls_v1").getString("calls", "[]"));
            for (int i = 0; i < rows.length(); i++) {
                JSONObject row = rows.optJSONObject(i);
                if (row != null) retain(kept, row, now);
            }
        } catch (JSONException | ClassCastException unreadable) {
            // An unreadable old queue must never make the original measurements available.
        }
        return kept;
    }

    static void retain(JSONArray kept, JSONObject row, long now) throws JSONException {
        String scope = row.optString("identity");
        if (!(row.opt("appCallId") instanceof String) || !(row.opt("leadId") instanceof String)) return;
        String id = row.getString("appCallId");
        String lead = row.getString("leadId");
        long at = row.optLong("startedMs");
        if (row.optBoolean("handled") || !LeadDials.scoped(scope) || lead.isEmpty() || id.isEmpty() || at <= 0) return;
        // Apply the old question's freshness rule before discarding measurements.
        boolean missed = Boolean.FALSE.equals(row.opt("connected"))
            || ("call_log".equals(row.optString("confirmation")) && row.optLong("durationSeconds", -1) == 0);
        long since = row.optLong("endedMs", at);
        if (missed && now - since > 30 * 60_000L) return;
        kept.put(LeadDials.start(scope, lead, id, at));
    }
}
