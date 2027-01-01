package com.authorityclosers.salesxray;

import android.Manifest;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.os.Build;
import android.provider.CallLog;
import android.telecom.PhoneAccount;
import android.telecom.PhoneAccountHandle;
import android.telecom.TelecomManager;
import android.telephony.TelephonyManager;
import androidx.core.content.ContextCompat;
import androidx.work.Constraints;
import androidx.work.ExistingPeriodicWorkPolicy;
import androidx.work.NetworkType;
import androidx.work.PeriodicWorkRequest;
import androidx.work.WorkManager;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * Logs every work call (UX study item 5), including ones made from the phone
 * dialer. When the app opens and every 15 minutes it reads the phone's call
 * history since the last look, keeps the calls on the work SIM whose number is
 * one of the seller's leads, and sends just those to Sales Xray on the seller's
 * own session. The leads' numbers come fresh from Sales Xray each time and are
 * not kept on the phone. A number that matches no lead never leaves the phone.
 * A call placed from a lead in the app goes marked as the app's own: it gives
 * that Call-button dial the phone's own seconds and is never a second call,
 * and it goes again until Sales Xray says it timed the dial, which the app
 * logs only when the seller comes back to it (orchestrator, 3 Nov 2026). A
 * logged call that connected then waits for its recording (RecordingQueue).
 */
final class CallLogSync {

    static final String WORK = "sx-call-log";
    private static final String PREFS = "sx_call_log";
    private static final String DISCLOSURE = "company_native_disclosure_v2";
    static final String SESSION = "confirmed_session";
    private static final String PROVISIONAL = "offline_matches";
    private static final String CONFIRMED = "confirmed_at";
    private static final String LOCAL_PAGE = "local_page";
    private static final String LOCAL_ID = "checked_provider_id";
    private static final String INSERTION = "provider_boundary";
    private static final String ANCHOR_ID = "provider_anchor";
    private static final String ANCHOR_DATE = "provider_anchor_date";
    private static final String BOOT = "window_boot";
    private static final String CLOCK = "window_clock";
    private static final String READ_FROM = "window_start";
    private static final String EPOCH = "consent_epoch";
    private static final String HEARTBEAT = "/v1/sales-xray/call-ai/capture-setup/call-log-health";
    private static final String ON = "on";
    private static final String SIM = "sim";
    private static final String SIM_ALT = "sim_alt";
    private static final String SINCE = "since";
    private static final String SINCE_ID = "since_id";
    private static final String DEEP_ID = "deep_id";
    private static final String CONSENT_FROM = "consent_from_v1";
    private static final String REPAIR_VERSION = "repair_version";
    private static final String OUTBOX = "pending_rows_v1:";
    private static final String DEVICE = "device";
    private static final String PERSON = "person";
    private static final String LAST_SYNC = "last_sync";
    private static final String LAST_LOGGED = "last_logged";
    private static final String STATE = "state";
    private static final String IN_APP = "in_app";
    /** The in-app calls' rows still to time their dial (CallLogRules.keepPending). */
    private static final String IN_APP_PENDING = "in_app_pending";
    private static final String UNKNOWN = "unknown";
    private static final String IGNORED = "ignored";
    /** The first read after logging was first turned on runs until this moment: it fills dials 30 days back. */
    private static final String BACKFILL_UNTIL = "backfill_until";
    /** That first read finished on this phone; it never runs again. */
    private static final String BACKFILLED = "backfilled";
    /**
     * The earliest call this logging may read: where it started when it was turned on
     * (or the person on the phone changed). A look back ("Sync now" with days) never
     * reaches before it, so calls made while logging was off are still never sent.
     */
    private static final String FLOOR = "floor";
    /**
     * The floor reaches the whole history once (owner, 20 Nov 2026: "find my old calls should
     * be there automated as well, and not just seven days, every call"): phones set up before
     * it kept their enable day as the floor. Turning logging off and on again still starts then.
     */
    private static final String FLOOR_ALL = "floor_all_v1";
    /** A read of the whole call history is going on from here (ms), a read at a time. */
    private static final String DEEP_AT = "deep_at";
    /** The last read of the whole call history finished then (ms); it runs again a day later. */
    private static final String DEEP_FULL = "deep_from_floor";
    private static final String DEEP_DONE = "deep_done";
    private static final long UNKNOWN_KEEP_MS = 7L * 24 * 60 * 60 * 1000;
    private static final int UNKNOWN_MAX = 30;
    private static final long RESUME_GAP_MS = 60_000;
    private static final int MAX_ROWS = 600;
    private static final int BATCH = 100;
    private static final int MAX_READ = 2 * 1024 * 1024;

    private static final ExecutorService IO = Executors.newSingleThreadExecutor();
    private static final Object LOCK = new Object();
    /** Short storage transactions only: never held across HTTP or a call-log scan. */
    private static final Object SCOPE_LOCK = new Object();
    private static volatile long lastStart;
    private static volatile boolean stopUnsaved;

    static boolean stopUnsaved() { return stopUnsaved; }
    private static java.io.File stopFile(Context c) {
        return new java.io.File(c.getNoBackupFilesDir(), "company-checks-stopped");
    }
    // Only the serialized check owns a source. Off cancels it without waiting for LOCK.
    private static CallLogSource checking;

    private CallLogSync() {}

    static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    static void authorize(Context context, String identity) {
        synchronized (SCOPE_LOCK) {
            retirePreviousConsent(context);
            authorizeLocked(context, identity);
        }
    }

    private static void authorizeLocked(Context context, String identity) {
        SharedPreferences prefs = prefs(context);
        SharedPreferences.Editor edit = prefs.edit();
        String previous = prefs.getString("workspace_identity", "");
        if (identity.isEmpty() || (prefs.getBoolean(ON, false) && !identity.equals(previous)))
            throw new IllegalStateException("other_company");
        if (!identity.equals(previous)) {
            // Retain the previous account's legacy rows locally, never migrate them to a new account.
            edit.remove(LeadIndex.KEY).remove(LOCAL_ID).remove(LOCAL_PAGE).putString("legacy_pending:" + previous, prefs.getString(IN_APP_PENDING, "[]"))
                .putString(IN_APP_PENDING, "[]").putString(IN_APP, "")
                .remove(CONSENT_FROM).remove(PERSON).remove(LAST_SYNC).remove(LAST_LOGGED)
                .remove(CallLogHealth.CHECKED).remove(CallLogHealth.LOGGED).remove(WorkSim.LINES).remove(WorkSim.CHOICE);
        }
        if (!edit.putString("workspace_identity", identity).commit())
            throw new IllegalStateException("call_identity_not_saved");
    }

    static boolean isOn(Context context) {
        // A worker can run before the package-replaced receiver or the first page.
        SharedPreferences p = prefs(context);
        return supported(context) && p.getBoolean(ON, false) && (BuildConfig.DIRECT || !stopUnsaved && !stopFile(context).exists())
            && (BuildConfig.DIRECT || (p.getBoolean(DISCLOSURE, false) && p.contains(INSERTION) && p.getLong(CONSENT_FROM, 0) > 0
                && p.getString("consent_origin", "").equals(LeadAlerts.serverUrl(context))));
    }

    /** Retire earlier logging before any component can inspect queued data. Ordinary
     * starts do not initialize WorkManager, contact the server or read the provider. */
    static void retireLegacyAtStart(Context context) {
        if (BuildConfig.DIRECT) return;
        synchronized (SCOPE_LOCK) {
            SharedPreferences p = prefs(context);
            if (stopFile(context).exists()) { setOnLocked(context, false, ""); return; }
            if (p.getBoolean(DISCLOSURE, false) || p.getBoolean("manual_dials_only", false)) return;
            boolean retired = TrackedCalls.retireMeasurements(context);
            SharedPreferences.Editor legacy = p.edit();
            for (String key : p.getAll().keySet())
                if (key.startsWith(OUTBOX) || key.startsWith("legacy_pending:")) legacy.remove(key);
            legacy.remove(IN_APP).remove(IN_APP_PENDING).remove(UNKNOWN).remove(SIM).remove(SIM_ALT)
                .remove(WorkSim.MODE).remove(WorkSim.LINES).remove(WorkSim.CHOICE).remove(PROVISIONAL)
                .putBoolean("manual_dials_only", retired && !p.getBoolean(ON, false)).commit();
            if (p.getBoolean(ON, false)) {
                setOnLocked(context, false, "");
                return;
            }
        }
    }

    /** An existing Android grant is separate from agreeing to the company disclosure. */
    static void retirePreviousConsent(Context context) {
        if (BuildConfig.DIRECT) return;
        synchronized (SCOPE_LOCK) {
            SharedPreferences p = prefs(context);
            if (!p.getBoolean(ON, false) || isOn(context)) return;
            // No heartbeat for earlier consent. The page sees Off until its affirmative action.
            setOnLocked(context, false, "");
        }
    }

    /** This build declares corporate CRM call-history access. */
    static boolean supported(Context context) {
        return Permissions.declared(context, Manifest.permission.READ_CALL_LOG);
    }

    /** Call history, and the phone's SIMs (to tell the work SIM). */
    static String[] wanted() {
        if (!BuildConfig.DIRECT) return new String[] { Manifest.permission.READ_CALL_LOG };
        return new String[] { Manifest.permission.READ_CALL_LOG, Manifest.permission.READ_PHONE_STATE };
    }

    static void requestAccess(android.app.Activity activity, int request) {
        PermissionAsks.asked(activity, wanted());
        androidx.core.app.ActivityCompat.requestPermissions(activity, wanted(), request);
    }

    static boolean hasAccess(Context context) {
        for (String permission : wanted()) if (!granted(context, permission)) return false;
        return true;
    }

    static boolean hasHistoryAccess(Context context) {
        return granted(context, Manifest.permission.READ_CALL_LOG);
    }

    private static boolean granted(Context context, String permission) {
        return ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED;
    }

    static int boot(Context c) {
        return android.provider.Settings.Global.getInt(c.getContentResolver(), android.provider.Settings.Global.BOOT_COUNT, -1);
    }

    private static SharedPreferences.Editor boundary(Context c, SharedPreferences.Editor edit, long id, long now) {
        return edit.putLong(INSERTION, id).putLong(READ_FROM, now).putLong(SINCE, now).putLong(SINCE_ID, -1)
            .remove(ANCHOR_ID).remove(ANCHOR_DATE).remove(LOCAL_ID).remove(LOCAL_PAGE).remove(DEEP_AT).remove(DEEP_ID)
            .remove(DEEP_FULL).remove(DEEP_DONE).remove(IN_APP).remove(BACKFILL_UNTIL)
            .putInt(BOOT, boot(c)).putLong(CLOCK, now - android.os.SystemClock.elapsedRealtime());
    }

    static long epoch(Context c) { return prefs(c).getLong(EPOCH, 0); }

    static void signOut(Context c) {
        if (BuildConfig.DIRECT) setOn(c, false, "");
        else synchronized (SCOPE_LOCK) { close(c, epoch(c), "signed_out"); }
    }

    // Approval survives a session. Only the verified outbox survives the end of its interval.
    static void close(Context c, long epoch, String reason) {
        synchronized (SCOPE_LOCK) {
            if (BuildConfig.DIRECT || !isOn(c) || epoch != epoch(c)) return;
            SharedPreferences p = prefs(c);
            if (checking != null) checking.cancel();
            if (!p.edit().remove(SESSION).remove(PROVISIONAL).remove(LeadIndex.KEY).remove(LOCAL_ID).remove(LOCAL_PAGE)
                    .remove(IN_APP).putLong(EPOCH, epoch + 1).putString(STATE, reason).commit())
                throw new IllegalStateException("session_not_saved");
            AfterCallNotice.clear(c);
            CallLogHealth.publish(c);
        }
    }

    static void observeCookies(Context c, String token) {
        synchronized (SCOPE_LOCK) {
            SharedPreferences p = prefs(c);
            if (p.contains(SESSION) && !token.equals(p.getString(SESSION, "")))
                close(c, epoch(c), "signed_out");
        }
    }

    static void verifiedSeller(Context c, String verified) {
        synchronized (SCOPE_LOCK) {
            if (!verified.equals(prefs(c).getString("workspace_identity", "")))
                close(c, epoch(c), "other_company");
        }
    }

    static void sessionChanged(Context context) {
        Context app = context.getApplicationContext();
        observeCookies(app, CompanySession.token(app));
        if (isOn(app)) IO.execute(() -> run(app));
    }

    /** No HTTP during Off. An unchanged, verified owner may discard even offline. */
    static String stopFromPage(Context c) {
        synchronized (SCOPE_LOCK) {
            if (!BuildConfig.DIRECT && isOn(c)) {
                String token = CompanySession.token(c);
                if (token.isEmpty() || !token.equals(prefs(c).getString(SESSION, ""))) {
                    close(c, epoch(c), "other_company");
                    return "other_company";
                }
            }
            return setOnLocked(c, false, "") ? "off" : "stop_not_saved";
        }
    }

    static boolean setOn(Context context, boolean on, String sim) {
        if (on && !BuildConfig.DIRECT) return false;
        synchronized (SCOPE_LOCK) { return setOnLocked(context, on, sim); }
    }

    static boolean accept(Context c, CompanyConsent.Yes yes, String verified) {
        return accept(c, yes, verified, PhoneEnvironment.source(c));
    }

    static boolean accept(Context c, CompanyConsent.Yes yes, String verified, CallLogSource source) {
        if (yes == null || !yes.scope.equals(verified) || !hasAccess(c)) return false;
        return acceptAt(c, yes, verified, source.newestId());
    }

    static boolean acceptAt(Context c, CompanyConsent.Yes yes, String verified, long insertion) {
        synchronized (SCOPE_LOCK) {
            if (CompanySession.token(c).isEmpty() || yes == null || !yes.consume(verified, LeadAlerts.serverUrl(c)) || !hasAccess(c) || insertion < 0) return false;
            authorize(c, verified);
            return setOnLocked(c, true, "", insertion);
        }
    }

    private static boolean setOnLocked(Context context, boolean on, String sim) {
        return setOnLocked(context, on, sim, 0);
    }

    private static boolean setOnLocked(Context context, boolean on, String sim, long insertion) {
        SharedPreferences prefs = prefs(context);
        String chosen = sim == null ? "" : sim;
        if (on && !supported(context)) return false;
        if (on && prefs.getString("workspace_identity", "").isEmpty()) return false;
        boolean wasOn = isOn(context);
        if (on && !BuildConfig.DIRECT && !hasAccess(context)) return false;
        if (on && stopUnsaved) return false;
        if (!prefs.getBoolean(ON, false) && !on && !stopUnsaved && !stopFile(context).exists()) return true;
        boolean companyStop = !on && !BuildConfig.DIRECT;
        boolean cleaned = true;
        if (companyStop) {
            stopUnsaved = true;
            if (checking != null) checking.cancel();
            // A separate tombstone also covers process death between the two preference files.
            try { stopFile(context).createNewFile(); } catch (IOException unavailable) { /* Check the commit below. */ }
        }
        SharedPreferences.Editor edit = prefs.edit().putBoolean(ON, on);
        if (!BuildConfig.DIRECT) {
            edit.putBoolean(DISCLOSURE, on).putString("consent_origin", on ? LeadAlerts.serverUrl(context) : "")
                .remove(LeadIndex.KEY).remove(LOCAL_ID).remove(LOCAL_PAGE).remove(READ_FROM).remove(PROVISIONAL).remove(SESSION).remove(CONFIRMED);
            if (on) edit.putString(SESSION, CompanySession.token(context)).putLong(CONFIRMED, System.currentTimeMillis());
        }
        if (on) {
            long now = System.currentTimeMillis();
            if (!wasOn) {
                // The disclosure promises from now on, including the first enable.
                boundary(context, edit, insertion, now)
                    .putLong(SINCE, now).putLong(SINCE_ID, -1).putLong(FLOOR, now)
                    .putLong(CONSENT_FROM, now).putBoolean(FLOOR_ALL, true)
                    .remove(WorkSim.CHOICE).remove(WorkSim.LINES).remove(WorkSim.MODE).remove(WorkSim.LAYOUT).remove(WorkSim.IDENTIFIED)
                    .remove(LAST_SYNC).remove(LAST_LOGGED).remove(DEEP_DONE).remove(REPAIR_VERSION)
                    .remove(CallLogHealth.CHECKED).remove(CallLogHealth.LOGGED).remove(IN_APP)
                    .remove(IN_APP_PENDING).remove(OUTBOX + prefs.getString("workspace_identity", ""))
                    .remove(BACKFILL_UNTIL).remove(DEEP_AT).remove(DEEP_ID).remove(DEEP_FULL).putString(STATE, "never");
            }
            if (prefs.getString(DEVICE, null) == null) edit.putString(DEVICE, UUID.randomUUID().toString());
            if (!BuildConfig.DIRECT && !wasOn) {
                int ready = WorkSim.ready(context);
                edit.putBoolean(WorkSim.MULTIPLE, ready > 1);
                if (ready == 1) edit.putString(WorkSim.MODE, "single");
            }
            if (BuildConfig.DIRECT && (!wasOn || !chosen.isEmpty()))
                edit.putString(SIM, chosen).putString(SIM_ALT, subscriptionOf(context, chosen));
        } else {
            edit.putString(STATE, "off");
            if (!BuildConfig.DIRECT) {
                cleaned = TrackedCalls.retireMeasurements(context);
                edit.putBoolean("manual_dials_only", cleaned);
                edit.remove(OUTBOX + prefs.getString("workspace_identity", "")).remove(IN_APP_PENDING)
                    .remove(IN_APP).remove(WorkSim.CHOICE).remove(WorkSim.LINES).remove(WorkSim.MODE).remove(WorkSim.LAYOUT).remove(WorkSim.IDENTIFIED)
                    .remove(CONSENT_FROM).remove(DEEP_AT).remove(DEEP_ID).remove(DEEP_FULL);
            }
        }
        long epoch = prefs.getLong(EPOCH, 0) + 1;
        edit.putLong(EPOCH, epoch);
        if (companyStop) {
            boolean saved = PhoneEnvironment.saveStop(edit);
            if (!saved) saved = PhoneEnvironment.saveStop(edit.putLong(EPOCH, epoch + 1));
            stopUnsaved = !saved || !cleaned;
            if (!stopUnsaved && stopFile(context).exists()) stopUnsaved = !stopFile(context).delete();
        } else if (!edit.commit()) return false;
        Context app = context.getApplicationContext();
        if (on) {
            schedule(app);
            enqueue(app);
        } else {
            WorkManager work = WorkManager.getInstance(app);
            if (BuildConfig.DIRECT) work.cancelUniqueWork(WORK);
            // The worker class tag covers periodic, immediate, per-dial and prior-version jobs.
            else {
                work.cancelAllWorkByTag(CallLogWorker.class.getName());
                work.cancelUniqueWork(LeadIndex.KEY);
            }
            String scope = prefs.getString("workspace_identity", "");
            if (BuildConfig.DIRECT && wasOn) IO.execute(() -> {
                synchronized (LOCK) {
                    if (prefs.getLong(EPOCH, 0) == epoch) sendOff(app, scope, new CallLogSource(app));
                }
            });
        }
        if (!on) { AfterCallJob.arm(app); AfterCallNotice.clear(app); }
        CallLogHealth.publish(app);
        return !stopUnsaved;
    }

    static void restore(Context c, boolean boot) {
        synchronized (SCOPE_LOCK) {
            retirePreviousConsent(c);
            expireIndex(c);
            if (!isOn(c)) return;
            prefs(c).edit().putString(STATE, boot ? "restarted" : "updated").commit();
            CallLogHealth.publish(c);
            scheduleLocked(c);
            enqueue(c);
        }
    }

    static void schedule(Context c) {
        synchronized (SCOPE_LOCK) {
            if (isOn(c)) scheduleLocked(c);
        }
    }

    private static void scheduleLocked(Context c) {
        // Run offline too, so the page and the notification can explain the delay.
        WorkManager.getInstance(c).enqueueUniquePeriodicWork(WORK, ExistingPeriodicWorkPolicy.UPDATE,
            new PeriodicWorkRequest.Builder(CallLogWorker.class, 15, TimeUnit.MINUTES).build());
        AfterCallJob.arm(c);
    }

    static void enqueue(Context c) { enqueue(c, false); }

    private static void enqueue(Context c, boolean more) {
        synchronized (SCOPE_LOCK) {
            if (!isOn(c)) return;
            WorkManager.getInstance(c).enqueueUniqueWork(WORK + "-now", more ? androidx.work.ExistingWorkPolicy.APPEND_OR_REPLACE : androidx.work.ExistingWorkPolicy.KEEP,
                new androidx.work.OneTimeWorkRequest.Builder(CallLogWorker.class).build());
        }
    }

    static boolean chooseSim(Context c, String id) {
        return BuildConfig.DIRECT && chooseSim(c, id, "");
    }

    static boolean chooseSim(Context c, String id, String verified) {
        synchronized (SCOPE_LOCK) {
            SharedPreferences p = prefs(c);
            if (!isOn(c) || id.isEmpty()) return false;
            SharedPreferences.Editor edit = p.edit();
            if (BuildConfig.DIRECT) {
                JSONArray choices = sims(c);
                boolean valid = false;
                for (int i = 0; i < choices.length(); i++) if (id.equals(choices.optJSONObject(i).optString("id"))) valid = true;
                if (!valid) return false;
                edit.putString(SIM, id).putString(SIM_ALT, subscriptionOf(c, id));
            } else {
                if (verified.isEmpty() || !verified.equals(p.getString("workspace_identity", "")) || !p.contains(SESSION)
                        || WorkSim.lookup(WorkSim.stored(p), id).isEmpty()) return false;
                if (!hasHistoryAccess(c) || !p.getBoolean(WorkSim.IDENTIFIED, false)
                        || !CompanySession.token(c).equals(p.getString(SESSION, ""))) return false;
                long insertion = PhoneEnvironment.source(c).newestId();
                if (insertion < 0) return false;
                boundary(c, edit, insertion, Math.max(System.currentTimeMillis(), p.getLong(READ_FROM, 0)));
                edit.putString(WorkSim.CHOICE, id);
            }
            return edit.putString(WorkSim.MODE, "chosen").putLong(EPOCH, p.getLong(EPOCH, 0) + 1).commit();
        }
    }

    static JSONObject status(Context context) {
        SharedPreferences prefs = prefs(context);
        JSONObject status = new JSONObject();
        try {
            status.put("on", isOn(context));
            // Only declared CRM call-history permissions are offered in this build.
            status.put("supported", supported(context));
            status.put("access", hasAccess(context));
            status.put("historyAccess", hasHistoryAccess(context));
            status.put("sims", BuildConfig.DIRECT || isOn(context) ? sims(context) : new JSONArray());
            status.put("sim", BuildConfig.DIRECT || isOn(context) ? prefs.getString(BuildConfig.DIRECT ? SIM : WorkSim.CHOICE, "") : "");
            long last = prefs.getLong(LAST_SYNC, 0);
            status.put("lastSyncMs", last > 0 ? last : JSONObject.NULL);
            status.put("lastLogged", prefs.getInt(LAST_LOGGED, 0));
            status.put("state", prefs.getString(STATE, "never"));
            status.put("message", CallLogHealth.message(status.optString("state")));
            status.put("fromMs", Math.max(prefs.getLong(CONSENT_FROM, 0), prefs.getLong(READ_FROM, 0)));
            String scope = prefs.getString("workspace_identity", "");
            status.put("pending", isOn(context) ? new JSONArray(prefs.getString(OUTBOX + scope, "[]")).length() + new JSONArray(prefs.getString(PROVISIONAL, "[]")).length() : 0);
            // The read of the whole call history: going on (from where), and when it last finished.
            long deepAt = prefs.getLong(DEEP_AT, -1);
            status.put("deepAtMs", deepAt >= 0 ? deepAt : JSONObject.NULL);
            long deepDone = prefs.getLong(DEEP_DONE, 0);
            status.put("deepDoneMs", deepDone > 0 ? deepDone : JSONObject.NULL);
        } catch (JSONException ignored) {}
        return status;
    }

    /** The phone's SIMs that place calls, with their names (needs READ_PHONE_STATE). */
    static JSONArray sims(Context context) {
        if (!BuildConfig.DIRECT) return WorkSim.labels(prefs(context));
        JSONArray list = new JSONArray();
        if (!granted(context, Manifest.permission.READ_PHONE_STATE)) return list;
        try {
            TelecomManager telecom = context.getSystemService(TelecomManager.class);
            if (telecom == null) return list;
            int index = 0;
            for (PhoneAccountHandle handle : telecom.getCallCapablePhoneAccounts()) {
                PhoneAccount account = telecom.getPhoneAccount(handle);
                if (account == null || !account.hasCapabilities(PhoneAccount.CAPABILITY_SIM_SUBSCRIPTION)) continue;
                index++;
                CharSequence label = account.getLabel();
                JSONObject sim = new JSONObject();
                sim.put("id", handle.getId());
                sim.put("label", label == null || label.length() == 0 ? "SIM " + index : label.toString());
                list.put(sim);
            }
        } catch (RuntimeException | JSONException ignored) {
            // An incomplete list cannot establish a single SIM.
            return new JSONArray();
        }
        return list;
    }

    /** Some phones write the SIM's subscription number in the call history instead of its id. */
    private static String subscriptionOf(Context context, String sim) {
        if (sim.isEmpty() || Build.VERSION.SDK_INT < 30 || !granted(context, Manifest.permission.READ_PHONE_STATE)) return "";
        try {
            TelecomManager telecom = context.getSystemService(TelecomManager.class);
            TelephonyManager telephony = context.getSystemService(TelephonyManager.class);
            if (telecom == null || telephony == null) return "";
            for (PhoneAccountHandle handle : telecom.getCallCapablePhoneAccounts()) {
                if (!sim.equals(handle.getId())) continue;
                int subscription = telephony.getSubscriptionId(handle);
                return subscription >= 0 ? String.valueOf(subscription) : "";
            }
        } catch (RuntimeException ignored) {
            // Unknown here: the SIM id alone is matched.
        }
        return "";
    }

    /** This install's own id (no phone or SIM number in it): call logging and the setup checklist use it. */
    static String deviceId(Context context) {
        synchronized (SCOPE_LOCK) {
            SharedPreferences prefs = prefs(context);
            String device = prefs.getString(DEVICE, null);
            if (device == null) {
                device = UUID.randomUUID().toString();
                prefs.edit().putString(DEVICE, device).apply();
            }
            return device;
        }
    }

    /** Work calls with numbers that aren't leads, newest first (they never leave the phone by themselves). */
    static JSONArray unknown(Context context) {
        if ("play".equals(Permissions.store(context))) return new JSONArray();
        try {
            JSONArray stored = new JSONArray(prefs(context).getString(UNKNOWN, "[]"));
            return CallLogRules.keepUnknown(stored, null, null, 0, null, 0, System.currentTimeMillis(), UNKNOWN_KEEP_MS, UNKNOWN_MAX);
        } catch (JSONException error) {
            return new JSONArray();
        }
    }

    /** The in-app calls' rows still to time their dial; none when the kept list can't be read. */
    private static JSONArray pending(SharedPreferences prefs) {
        try {
            return new JSONArray(prefs.getString(IN_APP_PENDING, "[]"));
        } catch (JSONException error) {
            return new JSONArray();
        }
    }

    /** "Not a lead": never offer this number again. */
    static void ignore(Context context, String number) {
        String key = CallLogRules.key(number);
        if (key.length() < 6) return;
        synchronized (LOCK) {
            SharedPreferences prefs = prefs(context);
            String ignored = prefs.getString(IGNORED, "");
            String kept = CallLogRules.addIgnored(ignored, key, 200);
            prefs.edit().putString(IGNORED, kept).putString(UNKNOWN, CallLogRules.dropUnknown(unknown(context), key).toString()).apply();
        }
    }

    /** Saved as a lead: the next sync logs its calls on the lead, so drop it here. */
    static void forget(Context context, String number) {
        String key = CallLogRules.key(number);
        synchronized (LOCK) {
            prefs(context).edit().putString(UNKNOWN, CallLogRules.dropUnknown(unknown(context), key).toString()).apply();
        }
    }

    /** Pin before dialing. Never wait on LOCK: the background sync holds it across HTTP. */
    static void rememberInApp(Context context, String number, long startedMs) {
        synchronized (SCOPE_LOCK) {
            SharedPreferences prefs = prefs(context);
            if (!BuildConfig.DIRECT && !isOn(context)) return;
            String line = BuildConfig.DIRECT ? CallLogRules.inAppLine(number, startedMs) : CaptureRules.canonicalPhone(number) + "," + startedMs;
            if (!prefs.edit().putString(IN_APP, CallLogRules.keepInApp(prefs.getString(IN_APP, ""), line, System.currentTimeMillis())).commit())
                throw new IllegalStateException("call_pin_not_saved");
        }
    }

    /** A delayed, persistent catch-up scheduled BEFORE dialing, with no foreground service. */
    static void afterDial(Context context, long started) {
        synchronized (SCOPE_LOCK) {
            if (!isOn(context)) return;
            WorkManager.getInstance(context).enqueueUniqueWork(BuildConfig.DIRECT ? "sx-call-log-after:" + started : "sx-call-log-after-company",
                androidx.work.ExistingWorkPolicy.KEEP,
                new androidx.work.OneTimeWorkRequest.Builder(CallLogWorker.class)
                    .setInitialDelay(1, TimeUnit.MINUTES)
                    .setConstraints(new Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()).build());
        }
    }

    /** Soon after the app opens, at most once a minute, off the main thread. */
    static void soon(Context context) {
        Context app = context.getApplicationContext();
        if (!isOn(app)) { sessionChanged(app); return; }
        CallLogHealth.publish(app);
        long now = System.currentTimeMillis();
        if (now >= lastStart && now - lastStart < RESUME_GAP_MS && "ok".equals(prefs(app).getString(STATE, "")) && hasHistoryAccess(app)) return;
        lastStart = now;
        IO.execute(() -> { schedule(app); run(app); });
    }

    static void signInShown(Context context) { signOut(context); }

    /** Looks now (blocking) and says how it went. */
    static JSONObject run(Context context) {
        return run(context, 0);
    }

    /**
     * Looks now, and with {@code days} (at most 365) reads the call history that
     * far back again ("Find my old calls", 20 Nov 2026: before the page asks the
     * server which lead calls have no recording, the phone's lead calls must be
     * there). See CallLogRules.lookBackFrom for how far it really reaches. Without
     * days, the whole history is still read again once a day by itself (DEEP_*).
     */
    static JSONObject run(Context context, int days) {
        return run(context, days, PhoneEnvironment.source(context));
    }

    static JSONObject run(Context context, int days, CallLogSource source) {
        synchronized (LOCK) {
            SharedPreferences p = prefs(context);
            if (!isOn(context)) return status(context);
            String token = CompanySession.token(context);
            if (!BuildConfig.DIRECT) {
                observeCookies(context, token);
                if (token.isEmpty()) { signOut(context); return status(context); }
            }
            long epoch;
            String scope;
            synchronized (SCOPE_LOCK) {
                if (!isOn(context)) return status(context);
                epoch = p.getLong(EPOCH, 0);
                scope = p.getString("workspace_identity", "");
                checking = source;
            }
            try {
                if (!BuildConfig.DIRECT && hasHistoryAccess(context)) AfterCallJob.restoreMissing(context);
                Response book = source.book();
                if (!BuildConfig.DIRECT && !token.equals(CompanySession.token(context))) {
                    close(context, epoch, "signed_out");
                    return status(context);
                }
                if (book.code != 200 || book.body == null) {
                    if (!BuildConfig.DIRECT && (book.code == 0 || book.code >= 500))
                        stageLocal(context, source, scope, epoch);
                    state(context, epoch, failure(book.code));
                } else if (scope.isEmpty() || !scope.equals(CaptureRules.identity(new JSONObject(book.body)))) {
                    state(context, epoch, "other_company");
                } else if (active(context, scope, epoch)) {
                    if (!BuildConfig.DIRECT && !p.contains(SESSION)) {
                        if (!hasHistoryAccess(context)) { state(context, epoch, "no_access"); return status(context); }
                        long insertion = BuildConfig.DIRECT ? 0 : source.newestId();
                        if (insertion < 0) { state(context, epoch, "clock"); return status(context); }
                        long boundary = System.currentTimeMillis();
                        if (!token.equals(CompanySession.token(context)) || !checkpoint(context, scope, epoch,
                                boundary(context, p.edit().putString(SESSION, token), insertion, boundary))) return status(context);
                    }
                    if (!BuildConfig.DIRECT && !checkpoint(context, scope, epoch,
                            p.edit().putLong(CONFIRMED, System.currentTimeMillis()))) return status(context);
                    int logged = sync(context, days, source, book, scope, epoch, null);
                    if (logged > 0) PhoneBridge.signalActive("calls");
                    if (!active(context, scope, epoch)) return status(context);
                    if (!checkpoint(context, scope, epoch, p.edit().putLong(CallLogHealth.CHECKED, System.currentTimeMillis())))
                        return status(context);
                    String reason = p.getString(STATE, "");
                    if (!"signed_out".equals(reason) && !"other_company".equals(reason) && !"refused".equals(reason)) {
                        Response beat = heartbeat(context, source, scope);
                        if (!BuildConfig.DIRECT && beat.code == 200 && ("ok".equals(reason) || "battery".equals(reason))) {
                            synchronized (SCOPE_LOCK) {
                                if (active(context, scope, epoch) && hasHistoryAccess(context) && source.current())
                                    AfterCall.deliver(context, scope, Math.max(p.getLong(READ_FROM, 0), p.getLong(CONSENT_FROM, 0)));
                            }
                        }
                        if (beat.code == 401 || beat.code == 403 || beat.code == 409) state(context, epoch, failure(beat.code));
                        else if ("ok".equals(reason) && (beat.code == 0 || beat.code >= 500)) state(context, epoch, failure(beat.code));
                    }
                }
            } catch (SecurityException denied) {
                state(context, epoch, "no_access");
            } catch (RuntimeException | JSONException unavailable) {
                state(context, epoch, "error");
            } finally {
                synchronized (SCOPE_LOCK) { checking = null; }
                if (active(context, scope, epoch)) CallLogHealth.publish(context);
            }
        }
        // Lead calls that connected look for their recording (owner, 22 Oct).
        if (BuildConfig.DIRECT && RecordingQueue.look(context) > 0) {
            PhoneBridge.signalActive("recordings");
            RecordingQueue.announce(context, !MainActivity.inFront);
        }
        if (BuildConfig.DIRECT) AutoCapture.soon(context);
        return status(context);
    }

    private static String failure(int code) {
        if (code == 403 || code == 409) return "other_company";
        if (code >= 500) return "server";
        return CallLogRules.failure(code);
    }

    static void sendOff(Context c, String scope, CallLogSource source) {
        try {
            Response book = source.book();
            if (!isOn(c) && !scope.isEmpty() && book.code == 200 && book.body != null
                && scope.equals(CaptureRules.identity(new JSONObject(book.body)))) heartbeat(c, source, scope);
        } catch (JSONException | RuntimeException unavailable) { /* Never retry an off transition under a later login. */ }
    }

    private static Response heartbeat(Context c, CallLogSource source, String scope) throws JSONException {
        return source.post(HEARTBEAT, CallLogHealth.heartbeat(CallLogHealth.read(c), BuildConfig.VERSION_NAME).toString(), scope);
    }

    private static boolean active(Context c, String scope, long epoch) {
        if (!BuildConfig.DIRECT && prefs(c).contains(SESSION)) observeCookies(c, CompanySession.token(c));
        return isOn(c) && epoch == prefs(c).getLong(EPOCH, 0) && scope.equals(prefs(c).getString("workspace_identity", ""));
    }

    private static boolean checkpoint(Context context, String scope, long epoch, SharedPreferences.Editor edit) {
        synchronized (SCOPE_LOCK) {
            return active(context, scope, epoch) && edit.commit();
        }
    }

    static boolean expireIndex(Context c) {
        synchronized (SCOPE_LOCK) {
            SharedPreferences p = prefs(c);
            if (!p.contains(LeadIndex.KEY)) return true;
            try {
                if (!LeadIndex.expired(c, new JSONObject(p.getString(LeadIndex.KEY, "{}")))) return false;
            } catch (JSONException invalid) { /* Discard unreadable entries too. */ }
            if (p.edit().remove(LeadIndex.KEY).commit()) return true;
            return p.edit().remove(LeadIndex.KEY).putLong("index_retired", System.currentTimeMillis()).commit();
        }
    }

    /** Provider changes use local matching only. A stranger cannot wake the server or the page. */
    static boolean providerChanged(Context c, CallLogSource source) {
        synchronized (LOCK) {
            SharedPreferences p = prefs(c);
            String scope;
            long epoch;
            synchronized (SCOPE_LOCK) {
                if (!isOn(c) || BuildConfig.DIRECT || source.cancellation.isCanceled()) return false;
                checking = source;
                scope = p.getString("workspace_identity", "");
                epoch = p.getLong(EPOCH, 0);
            }
            try { return stageLocal(c, source, scope, epoch) > 0 && active(c, scope, epoch); }
            catch (RuntimeException unavailable) { return false; }
            finally { synchronized (SCOPE_LOCK) { checking = null; } }
        }
    }

    private static int stageLocal(Context c, CallLogSource source, String scope, long epoch) {
        observeCookies(c, CompanySession.token(c));
        if (!hasHistoryAccess(c) || !prefs(c).contains(SESSION)) return 0;
        expireIndex(c);
        LeadIndex local = LeadIndex.open(c, scope);
        if (local == null || !active(c, scope, epoch)) return 0;
        int matches = 0;
        SharedPreferences p = prefs(c);
        Response snapshot = new Response(200, local.snapshot.toString());
        do {
            long previous = p.getLong(LOCAL_PAGE, -1);
            matches += sync(c, 0, source, snapshot, scope, epoch, local);
            if (p.getLong(LOCAL_PAGE, -1) <= previous) break;
        } while (active(c, scope, epoch) && !source.cancellation.isCanceled());
        return matches;
    }

    private static int sync(Context context, int lookBackDays, CallLogSource source, Response book, String scope, long epoch, LeadIndex local) {
        SharedPreferences prefs = prefs(context);
        if (!hasHistoryAccess(context)) return state(context, epoch, "no_access");
        LeadBook leads;
        String person;
        int[] workDays = new int[0];
        int workStart = 0;
        int workEnd = 24 * 60;
        try {
            JSONObject json = new JSONObject(book.body);
            person = json.getString("person_id");
            // The team's work hours: a call outside them stays on the phone.
            JSONObject hours = json.optJSONObject("work_hours");
            if (hours != null) {
                JSONArray days = hours.optJSONArray("days");
                int start = CallLogRules.minutes(hours.optString("start"));
                int end = CallLogRules.minutes(hours.optString("end"));
                if (days != null && days.length() > 0 && start >= 0 && end > start) {
                    workDays = new int[days.length()];
                    for (int i = 0; i < days.length(); i++) workDays[i] = days.optInt(i, -1);
                    workStart = start;
                    workEnd = end;
                }
            }
            leads = new LeadBook(json);
            if (local == null && !BuildConfig.DIRECT) {
                String cache = null;
                try { cache = LeadIndex.build(context, scope, leads.since, hours); }
                catch (Exception unavailable) { /* Online matching still works without secure storage. */ }
                synchronized (SCOPE_LOCK) {
                    if (!checkpoint(context, scope, epoch, prefs.edit().putString(LeadIndex.KEY, cache))) return 0;
                    if (cache != null) LeadIndex.scheduleExpiry(context);
                }
            }
        } catch (JSONException error) {
            return state(context, epoch, "error");
        }
        if (!active(context, scope, epoch)) return 0;
        long now = System.currentTimeMillis();
        if (!person.equals(prefs.getString(PERSON, person))) return state(context, epoch, "other_company");
        // Upgrade old installations to an explicit cutoff. Existing server history stays as it is.
        if (!prefs.contains(CONSENT_FROM)) {
            long cutoff = prefs.getLong(FLOOR, 0);
            if (cutoff <= 0) cutoff = now;
            if (!checkpoint(context, scope, epoch, prefs.edit().putLong(CONSENT_FROM, cutoff).putLong(FLOOR, cutoff)
                .putLong(SINCE, Math.max(cutoff, prefs.getLong(SINCE, cutoff)))
                .remove(BACKFILL_UNTIL).remove(DEEP_AT).remove(DEEP_ID).remove(DEEP_FULL))) return state(context, epoch, "error");
        }
        if (!checkpoint(context, scope, epoch, prefs.edit().putString(PERSON, person))) return state(context, epoch, "error");

        long since = prefs.getLong(SINCE, now);
        long sinceId = prefs.getLong(SINCE_ID, -1);
        long consent = prefs.getLong(CONSENT_FROM, now);
        long floor = Math.max(consent, prefs.getLong(READ_FROM, 0));
        if (floor <= 0) return state(context, epoch, "error");
        if (!BuildConfig.DIRECT) {
            source.afterId = prefs.getLong(INSERTION, -1);
            if (source.afterId < 0) return state(context, epoch, "clock");
            long bootWall = now - android.os.SystemClock.elapsedRealtime();
            int boot = boot(context);
            long latest = source.newestId();
            long anchor = prefs.getLong(ANCHOR_ID, 0);
            if (latest < 0) return state(context, epoch, "error");
            boolean timeChanged = boot == prefs.getInt(BOOT, -1)
                && Math.abs(bootWall - prefs.getLong(CLOCK, bootWall)) > 60_000;
            if (now < floor || latest < Math.max(anchor, source.afterId) || timeChanged ||
                    (anchor > 0 && source.anchorDate(anchor, floor) != prefs.getLong(ANCHOR_DATE, -1))) {
                // The next pass starts forward of both the previous date floor and the new provider head.
                SharedPreferences.Editor reset = boundary(context, prefs.edit(), latest, Math.max(now, floor));
                if (!checkpoint(context, scope, epoch, reset)) return state(context, epoch, "error");
                return state(context, epoch, "clock");
            }
            SharedPreferences.Editor reference = prefs.edit().putInt(BOOT, boot).putLong(CLOCK, bootWall);
            if (latest > Math.max(anchor, source.afterId)) {
                long date = source.anchorDate(latest, floor);
                if (date > 0) reference.putLong(ANCHOR_ID, latest).putLong(ANCHOR_DATE, date);
            }
            if (!checkpoint(context, scope, epoch, reference)) return 0;
        }
        WorkSim line;
        try (Cursor accounts = source.lines(floor)) {
            int ready = source.ready();
            line = WorkSim.discover(prefs, ready, accounts, floor, source.cancellation);
            if (BuildConfig.DIRECT) {
                JSONArray available = sims(context);
                String chosen = prefs.getString(SIM, "");
                boolean valid = false;
                for (int i = 0; i < available.length(); i++)
                    if (chosen.equals(available.optJSONObject(i).optString("id"))) valid = true;
                if (!chosen.isEmpty() && !valid) return state(context, epoch, "choose_sim");
                if (valid) line = new WorkSim(2, new JSONArray().put(new JSONObject()
                    .put("account", chosen).put("id", chosen)), chosen);
                else if (available.length() > 1) line = new WorkSim(2, line.lines, "");
            }
            String layout = source.layout();
            int count = line.lines.length();
            boolean identified = ready > 0 && count == ready && !layout.isEmpty();
            SharedPreferences.Editor discovered = prefs.edit().putString(WorkSim.LAYOUT, layout)
                .putBoolean(WorkSim.IDENTIFIED, identified)
                .putBoolean(WorkSim.MULTIPLE, prefs.getBoolean(WorkSim.MULTIPLE, false) || ready > 1 || count > 1);
            if (!BuildConfig.DIRECT && (!layout.equals(prefs.getString(WorkSim.LAYOUT, layout))
                    || count > ready && ready > 0 || ready == 0 && prefs.contains(WorkSim.CHOICE))) {
                long head = source.newestId();
                if (head < 0) return state(context, epoch, "error");
                boundary(context, discovered, head, now).remove(WorkSim.CHOICE).remove(WorkSim.LINES)
                    .putBoolean(WorkSim.MULTIPLE, true).putBoolean(WorkSim.IDENTIFIED, false).putString(WorkSim.MODE, "ask");
                if (!checkpoint(context, scope, epoch, discovered)) return 0;
                return state(context, epoch, "choose_sim");
            }
            if (!checkpoint(context, scope, epoch, discovered.putString(WorkSim.LINES, line.lines.toString())
                    .putString(WorkSim.MODE, line.mode))) return 0;
            if ("ask".equals(line.mode)) return state(context, epoch, "choose_sim");
        } catch (JSONException unreadable) { return state(context, epoch, "error"); }
        long until = prefs.getLong(BACKFILL_UNTIL, 0);
        boolean backfill = until > 0 && since < until;
        long deepAt = prefs.getLong(DEEP_AT, -1);
        long deepId = prefs.getLong(DEEP_ID, -1);
        boolean repairing = deepAt >= floor && prefs.getBoolean(DEEP_FULL, false);
        String version = AppUserAgent.current();
        if (!version.equals(prefs.getString(REPAIR_VERSION, ""))) {
            // Repair once after an update, bounded by the disclosure's cutoff.
            deepAt = floor;
            deepId = -1;
        }
        if (!backfill) {
            // "Sync now" with days, or the daily read of the whole history: a look back that goes on
            // a read at a time (MAX_ROWS) until it reaches the last read's start.
            long asked = CallLogRules.lookBackFrom(since, floor, now, lookBackDays);
            if (asked < since && (deepAt < 0 || asked < deepAt)) { deepAt = asked; deepId = -1; }
            if (CallLogRules.deepDue(repairing, prefs.getLong(DEEP_DONE, 0), now)) {
                deepAt = floor;
                deepId = -1;
            }
            if (deepAt >= 0) deepAt = Math.max(deepAt, floor);
        }
        boolean deep = !backfill && deepAt >= 0 && CallLogRules.afterCursor(since, sinceId, deepAt, deepId);
        // An explicit or repair look back stays inside the consent period.
        long from = Math.max(floor, backfill ? since : deep ? deepAt : since);
        long fromId = deep ? deepId : sinceId;
        long observed = prefs.getLong(LOCAL_ID, 0);
        if (local != null) {
            source.idOrder = true;
            // Revisit recent IDs once per trigger to pick up a delayed duration or account.
            source.afterId = Math.max(source.afterId, prefs.getLong(LOCAL_PAGE, Math.max(0, observed - 64)));
            from = floor;
            fromId = -1;
        }
        long lastRow = from;
        long lastRowId = fromId;
        String sim = prefs.getString(SIM, "");
        String alt = prefs.getString(SIM_ALT, "");
        String inApp = prefs.getString(IN_APP, "");
        List<JSONObject> calls = new ArrayList<>();
        // What each sent row was, to queue the connected ones for their recording.
        Map<String, JSONObject> sentRows = new HashMap<>();
        JSONArray unknown = unknown(context);
        String notLeads = prefs.getString(IGNORED, "");
        // The in-app calls' rows read now, and those read before that have not timed their dial yet.
        JSONArray pending = pending(prefs);
        long newest = since;
        long newestId = sinceId;
        int rows = 0;
        String[] columns = {
            CallLog.Calls._ID,
            CallLog.Calls.NUMBER,
            CallLog.Calls.DATE,
            CallLog.Calls.DURATION,
            CallLog.Calls.TYPE,
            CallLog.Calls.PHONE_ACCOUNT_ID,
            CallLog.Calls.PHONE_ACCOUNT_COMPONENT_NAME,
        };
        if (!active(context, scope, epoch)) return 0;
        try (Cursor cursor = source.history(columns, floor, from, fromId)) {
            if (cursor == null) return state(context, epoch, "error");
            while (rows < MAX_ROWS && !source.cancellation.isCanceled() && cursor.moveToNext()) {
                source.cancellation.throwIfCanceled();
                rows++;
                long date = cursor.getLong(2);
                long rowId = cursor.getLong(0);
                if (!BuildConfig.DIRECT && rowId <= source.afterId) continue;
                observed = Math.max(observed, rowId);
                if (date < floor || date > now) continue;
                if (CallLogRules.afterCursor(date, rowId, newest, newestId)) { newest = date; newestId = rowId; }
                lastRow = date;
                lastRowId = rowId;
                // OEM codes (OnePlus Wi-Fi 100/101) read as Android's own; raw_type stays the provider's.
                String direction = CallLogRules.direction(CallLogRules.normalType(cursor.getInt(4), cursor.getLong(3), false));
                if (direction == null) continue;
                if (!CallLogRules.inWorkHours(date, workDays, workStart, workEnd)) continue;
                String account = BuildConfig.DIRECT ? (cursor.isNull(5) ? "" : cursor.getString(5)) : WorkSim.handle(cursor, 5, 6);
                boolean workLine = BuildConfig.DIRECT && !sim.isEmpty()
                    ? CallLogRules.onWorkSim(account, sim, alt) : BuildConfig.DIRECT || line.accepts(account);
                if (!workLine) continue;
                String key = BuildConfig.DIRECT ? CallLogRules.key(cursor.getString(1)) : CaptureRules.canonicalPhone(cursor.getString(1));
                // A number that is not a lead's never leaves the phone. A real
                // conversation with one is kept here to offer "Save as lead?".
                if (local != null && LeadIndex.expired(context, local.snapshot)) { expireIndex(context); return 0; }
                String number = local == null ? leads.match(cursor.getString(1), date) : local.match(cursor.getString(1), date);
                if (number == null) {
                    // A row read before (a look back) was already offered as "Save as lead?" once.
                    if (date > since && !"play".equals(Permissions.store(context)) && CallLogRules.worthSaving(key, direction, cursor.getLong(3), notLeads)) {
                        unknown = CallLogRules.keepUnknown(unknown, cursor.getString(1), key, date, direction, cursor.getLong(3), now, UNKNOWN_KEEP_MS, UNKNOWN_MAX);
                    }
                    continue;
                }
                // A call placed from a lead in the app: it times that dial, never a call of its own.
                boolean own = "outgoing".equals(direction) && CallLogRules.placedInApp(inApp, key, date)
                    && !TrackedCalls.nearPin(context, scope, number, date);
                JSONObject call = new JSONObject();
                // Stays in local storage only. Revalidate on replay after a line change.
                call.put("localAccount", account);
                call.put("log_id", String.valueOf(cursor.getLong(0)));
                call.put("number", number);
                call.put("started_at", CallLogRules.iso(date));
                call.put("duration_seconds", Math.max(0, Math.min(14400, cursor.getLong(3))));
                call.put("direction", direction);
                if (own) {
                    call.put("in_app", true);
                }
                JSONObject pin = null;
                if (local == null && "outgoing".equals(direction)) {
                    int type = cursor.getInt(4);
                    long seconds = cursor.getLong(3);
                    synchronized (SCOPE_LOCK) {
                        if (!active(context, scope, epoch) || source.cancellation.isCanceled()) return 0;
                        pin = TrackedCalls.observe(context, scope, number, date, String.valueOf(rowId), type, seconds);
                    }
                }
                // Direct can reconcile the dial independently. Company keeps the provider
                // receipt in its outbox without assigning it to either possible dial.
                if (BuildConfig.DIRECT && pin == null && "outgoing".equals(direction) && TrackedCalls.covers(context, scope, number, date, String.valueOf(rowId))) continue;
                if (pin != null) {
                    // The pin's stable UUID joins worker-first and browser-first arrivals.
                    TrackedCalls.decorate(call, pin);
                } else {
                    call.put("confirmation", "call_log").put("raw_type", cursor.getInt(4));
                }
                calls.add(call);
                sentRows.put(
                    String.valueOf(cursor.getLong(0)),
                    new JSONObject()
                        .put("key", key)
                        .put("startedMs", date)
                        .put("seconds", Math.max(0, Math.min(14400, cursor.getLong(3))))
                        .put("direction", direction)
                );
            }
        } catch (RuntimeException | JSONException error) {
            return state(context, epoch, "error");
        }
        for (int i = 0; local == null && i < pending.length(); i++) {
            JSONObject item = pending.optJSONObject(i);
            if (item != null && !sentRows.containsKey(item.optString("log_id"))) calls.add(CallLogRules.sendable(item));
        }

        String outboxKey = local == null ? OUTBOX + scope : PROVISIONAL;
        JSONArray outbox;
        int previousCount;
        try {
            JSONArray saved = new JSONArray(prefs.getString(outboxKey, "[]"));
            previousCount = saved.length();
            if (local == null && !BuildConfig.DIRECT)
                saved = PendingCallRules.merge(saved, leads.eligible(new JSONArray(prefs.getString(PROVISIONAL, "[]"))));
            outbox = PendingCallRules.merge(saved, new JSONArray(calls));
        } catch (JSONException corrupt) {
            // Preserve unreadable storage for recovery; never advance the cursor over it.
            return state(context, epoch, "error");
        }
        SharedPreferences.Editor staged = prefs.edit().putString(outboxKey, outbox.toString());
        if (source.cancellation.isCanceled()) return 0;
        if (local == null) staged.remove(PROVISIONAL);
        if (local != null) {
            staged.putLong(LOCAL_ID, observed);
            if (rows == MAX_ROWS) staged.putLong(LOCAL_PAGE, observed);
            else staged.remove(LOCAL_PAGE);
        }
        if (local != null && LeadIndex.expired(context, local.snapshot)) { expireIndex(context); return 0; }
        if (!checkpoint(context, scope, epoch, staged)) return state(context, epoch, "error");
        if (local != null) return outbox.length() - previousCount;
        // Re-check the current authenticated lead book for EVERY replay. An old lead number or
        // another workspace's queue never leaks through a retry. Ineligible rows stay on-device.
        calls.clear();
        try {
            JSONArray eligible = PendingCallRules.eligible(leads.eligible(outbox), leads.numbers, consent, BuildConfig.DIRECT ? null : line);
            for (int i = 0; i < eligible.length(); i++) {
                JSONObject row = eligible.getJSONObject(i);
                calls.add(row);
                if (!sentRows.containsKey(row.optString("log_id"))) {
                    sentRows.put(row.getString("log_id"), new JSONObject()
                        .put("key", CallLogRules.key(row.getString("number")))
                        .put("startedMs", CallLogRules.startedMs(row.getString("started_at")))
                        .put("seconds", row.getLong("duration_seconds"))
                        .put("direction", row.getString("direction")));
                }
            }
        } catch (JSONException invalid) { return state(context, epoch, "error"); }
        int logged = 0;
        String device = deviceId(context);
        for (int start = 0; start < calls.size(); start += BATCH) {
            JSONArray batch = new JSONArray(calls.subList(start, Math.min(calls.size(), start + BATCH)));
            JSONObject body = new JSONObject();
            try {
                body.put("device_id", device).put("calls", batch);
                if (backfill) body.put("backfill", true);
            } catch (JSONException error) { return state(context, epoch, "error"); }
            if (!active(context, scope, epoch)) return 0;
            if (!hasHistoryAccess(context)) return state(context, epoch, "no_access");
            Response sent = source.post("/v1/lead-desk/phone-log", body.toString(), scope);
            if (sent.code != 200 || sent.body == null) return state(context, epoch, failure(sent.code));
            try {
                if (!active(context, scope, epoch)) return 0;
                JSONObject answer = new JSONObject(sent.body);
                if (!PendingCallRules.complete(answer, batch.length())) return state(context, epoch, "error");
                logged += answer.getInt("logged");
                // Save recording references before retiring rows, so process death cannot lose them.
                List<JSONObject> waiting = new ArrayList<>();
                if (BuildConfig.DIRECT) {
                    for (JSONObject call : CallLogRules.waitingCalls(answer.optJSONArray("calls"), sentRows)) {
                        if (now - call.optLong("startedMs") <= CallLogRules.QUEUE_KEEP_MS) waiting.add(call);
                    }
                }
                synchronized (SCOPE_LOCK) {
                    if (!active(context, scope, epoch)) return 0;
                    if (BuildConfig.DIRECT) RecordingQueue.add(context, waiting);
                    outbox = PendingCallRules.acknowledge(outbox, batch, answer);
                    SharedPreferences.Editor saved = prefs.edit().putString(outboxKey, outbox.toString());
                    if (answer.optInt("logged") > 0) saved.putLong(CallLogHealth.LOGGED, System.currentTimeMillis());
                    if (!checkpoint(context, scope, epoch, saved)) return state(context, epoch, "error");
                }
            } catch (JSONException invalid) {
                return state(context, epoch, "error");
            }
        }
        SharedPreferences.Editor done = prefs
            .edit()
            .putString(UNKNOWN, unknown.toString())
            .putString(IN_APP_PENDING, "[]") // Legacy entries were moved to the durable scoped outbox.
            .putLong(SINCE, newest)
            .putLong(SINCE_ID, newestId)
            .putString(REPAIR_VERSION, version)
            .putLong(LAST_SYNC, now)
            .putInt(LAST_LOGGED, logged)
            .putString(STATE, CallLogHealth.limited(context) ? "battery" : "ok");
        // The first read reached its end (or the history did): it never runs again.
        if (until > 0 && (newest >= until || rows < MAX_ROWS)) done.remove(BACKFILL_UNTIL).putBoolean(BACKFILLED, true);
        // An overlap never advances the daily repair clock. Carry the starting boundary
        // through every page, including the first scan when the forward cursor is at floor.
        boolean full = !backfill && ((from == floor && fromId < 0) || (repairing && from == deepAt && fromId == deepId));
        if (!backfill) {
            done.remove(DEEP_AT).remove(DEEP_ID).remove(DEEP_FULL);
            if (rows == MAX_ROWS && (deep || full)) {
                done.putLong(DEEP_AT, lastRow).putLong(DEEP_ID, lastRowId).putBoolean(DEEP_FULL, full);
            } else if (rows < MAX_ROWS) {
                if (full) done.putLong(DEEP_DONE, now);
                if (!deep && newest > floor)
                    done.putLong(DEEP_AT, Math.max(floor, newest - 15 * 60_000L)).putLong(DEEP_ID, -1);
            }
        }
        if (!checkpoint(context, scope, epoch, done)) return state(context, epoch, "error");
        if (rows == MAX_ROWS && CallLogRules.afterCursor(lastRow, lastRowId, from, fromId)) enqueue(context, true);
        return logged;
    }

    private static int state(Context context, long epoch, String state) {
        synchronized (SCOPE_LOCK) {
            SharedPreferences p = prefs(context);
            if (p.getLong(EPOCH, 0) == epoch && isOn(context)) {
                if (!BuildConfig.DIRECT && ("signed_out".equals(state) || "other_company".equals(state))) {
                    close(context, epoch, state);
                } else if (BuildConfig.DIRECT || p.contains(SESSION) || !"offline".equals(state) && !"server".equals(state)) {
                    p.edit().putString(STATE, state).commit();
                }
            }
        }
        return 0;
    }

    static final class Response {

        final int code;
        final String body;

        Response(int code, String body) {
            this.code = code;
            this.body = body;
        }
    }

    /** A JSON request on the seller's session (the web view's cookies), as the page would send it. */
    static Response request(CallLogSource source, String method, String address, String origin, String cookies, String body, String identity) {
        HttpURLConnection connection = null;
        try {
            connection = (HttpURLConnection) new URL(address).openConnection();
            source.attach(connection);
            connection.setRequestMethod(method);
            connection.setConnectTimeout(10_000);
            connection.setReadTimeout(20_000);
            connection.setInstanceFollowRedirects(false);
            connection.setRequestProperty("Accept", "application/json");
            if (identity != null) connection.setRequestProperty("X-Auto-Capture-Identity", identity);
            SessionCookies.attach(connection, cookies);
            connection.setRequestProperty("User-Agent", AppUserAgent.current() + " (call-log)");
            if (body != null) {
                // Sales Xray takes a signed-in change only from its own site.
                connection.setRequestProperty("Origin", origin);
                connection.setRequestProperty("Content-Type", "application/json");
                connection.setDoOutput(true);
                try (OutputStream out = connection.getOutputStream()) {
                    source.cancellation.throwIfCanceled();
                    out.write(body.getBytes(StandardCharsets.UTF_8));
                }
            }
            source.cancellation.throwIfCanceled();
            int code = connection.getResponseCode();
            if (code != 200) return new Response(code, null);
            try (InputStream stream = connection.getInputStream()) {
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] buffer = new byte[8192];
                int count;
                int total = 0;
                while ((count = stream.read(buffer)) > 0) {
                    total += count;
                    if (total > MAX_READ) return new Response(-1, null);
                    out.write(buffer, 0, count);
                }
                return new Response(code, out.toString(StandardCharsets.UTF_8.name()));
            }
        } catch (IOException | RuntimeException error) {
            return new Response(0, null);
        } finally {
            if (connection != null) connection.disconnect();
        }
    }
}
