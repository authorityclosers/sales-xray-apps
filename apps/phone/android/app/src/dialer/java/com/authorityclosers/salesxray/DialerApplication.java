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

/** Finish the upgrade before starting the web engine, alerts or any activity. */
public final class DialerApplication extends Application {
    private boolean ready;
    boolean ready() { return ready; }

    @Override public void onCreate() {
        super.onCreate();
        // A failed commit can still change the in-memory preferences. Retry only in a new process.
        try {
            migrate();
            ready = true;
        } catch (RuntimeException unavailable) {
            return;
        }
        WebViewStart.ifOpening(this);
        AppUserAgent.remember(this);
        NightMode.applySaved(this);

    }

    private SharedPreferences prefs(String name) {
        return getSharedPreferences(name, MODE_PRIVATE);
    }

    private static void removeTree(File file) {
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
        if (Build.VERSION.SDK_INT >= 26) {
            for (String channel : new String[] {"review_alerts", "after_call", "auto_capture", "capture_attention",
                    "call_recordings", "call_recorder", "in_app_recorder"})
                notifications.deleteNotificationChannel(channel);
        } else {
            for (int id : new int[] {42, 43, 44, 45}) notifications.cancel(id);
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
        removeTree(new File(files, "shared"));
        removeTree(new File(files, "live-web"));
        // If interrupted after this commit, don't overwrite the saved starts on retry.
        if (!target.contains("rows")) {
            SharedPreferences.Editor migration = target.edit();
            if (!migration.putString("rows", starts(migration).toString()).commit())
                throw new IllegalStateException("dial_migration");
        }
        for (String name : new String[] {
            "sx_calls", "sx_tracked_calls_v1", "sx_call_log", "sx_auto_capture", "sx_capture_scan",
            "sx_capture_health", "sx_recording_queue", "sx_recordings", "sx_recording_reason",
            "sx_recording_folders", "sx_recorder", "sx_call_recorder", "sx_outcomes", "sx_setup",
            "sx_permission_asks", "sx_speech"
        }) {
            if (!prefs(name).getAll().isEmpty() && !prefs(name).edit().clear().commit())
                throw new IllegalStateException("preferences_cleanup");
        }
        if (!prefs("sx_telemetry").edit().clear().commit()
                || !target.edit().putBoolean("clean", true).commit())
            throw new IllegalStateException("cleanup_incomplete");
    }

    private JSONArray starts(SharedPreferences.Editor migration) {
        JSONArray kept = new JSONArray();
        long now = System.currentTimeMillis();
        SharedPreferences tracked = prefs("sx_tracked_calls_v1");
        try {
            if (tracked.contains("calls")) {
                JSONArray rows = new JSONArray(tracked.getString("calls", "[]"));
                for (int i = 0; i < rows.length(); i++) {
                    JSONObject row = rows.optJSONObject(i);
                    if (row != null) retain(kept, row, row.optString("identity"), row.optString("appCallId"), now);
                }
            } else {
                // 1.0.154 kept one lead start without an id. Never assign it to the next person signing in.
                SharedPreferences history = prefs("sx_call_log");
                String scope = history.getString("workspace_identity", "");
                String person = history.getString("person", "");
                String raw = prefs("sx_calls").getString("last", null);
                if (raw != null && !person.isEmpty() && scope.endsWith(":" + person)) {
                    JSONObject row = new JSONObject(raw);
                    if (!row.has("appCallId") && !row.has("identity"))
                        retain(kept, row, scope, java.util.UUID.randomUUID().toString(), now);
                    if (kept.length() == 1) migration.putBoolean("legacy", true);
                }
            }
        } catch (JSONException | ClassCastException unreadable) {
            // An unreadable old queue must never make the original measurements available.
        }
        return kept;
    }

    boolean checkLegacy() { return prefs("sx_lead_dials").getBoolean("legacy", false); }

    boolean finishLegacy(String queued) {
        if (!ready) return false;
        if (!checkLegacy()) return true;
        SharedPreferences target = prefs("sx_lead_dials");
        try {
            JSONArray rows = new JSONArray(target.getString("rows", "[]"));
            SharedPreferences.Editor edit = target.edit().remove("legacy");
            if (rows.length() == 1 && alreadyQueued(rows.getJSONObject(0), new JSONArray(queued)))
                edit.putString("rows", "[]");
            ready = edit.commit();
        } catch (JSONException | RuntimeException failure) {
            ready = false;
        }
        return ready;
    }

    static boolean alreadyQueued(JSONObject start, JSONArray queued) throws JSONException {
        // Web writes use person:company, phone starts use company:person.
        String[] scope = start.getString("identity").split(":");
        String writer = scope[1] + ":" + scope[0];
        for (int i = 0; i < queued.length(); i++) {
            JSONArray call = queued.getJSONArray(i);
            if (writer.equals(call.getString(0)) && start.getString("leadId").equals(call.getString(1))) return true;
        }
        return false;
    }

    static void retain(JSONArray kept, JSONObject row, String scope, String id, long now) throws JSONException {
        String lead = row.optString("leadId");
        long at = row.optLong("startedMs");
        if (row.optBoolean("handled") || !LeadDials.scoped(scope) || lead.isEmpty() || id.isEmpty() || at <= 0) return;
        // Apply the old question's freshness rule before discarding measurements.
        boolean legacy = !row.has("appCallId");
        boolean missed = Boolean.FALSE.equals(row.opt("connected"))
            || ("call_log".equals(row.optString("confirmation")) && row.optLong("durationSeconds", -1) == 0);
        long since = legacy ? at : row.optLong("endedMs", at);
        if ((legacy || missed) && now - since > 30 * 60_000L) return;
        kept.put(LeadDials.start(scope, lead, id, at));
    }
}
