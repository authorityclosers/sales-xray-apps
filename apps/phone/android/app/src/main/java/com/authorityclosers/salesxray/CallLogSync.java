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
import android.webkit.CookieManager;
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

    private CallLogSync() {}

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    static void authorize(Context context, String identity) {
        synchronized (SCOPE_LOCK) { authorizeLocked(context, identity); }
    }

    private static void authorizeLocked(Context context, String identity) {
        SharedPreferences prefs = prefs(context);
        SharedPreferences.Editor edit = prefs.edit();
        String previous = prefs.getString("workspace_identity", "");
        if (!identity.equals(previous)) {
            // Retain the previous account's legacy rows locally, never migrate them to a new account.
            edit.putString("legacy_pending:" + previous, prefs.getString(IN_APP_PENDING, "[]"))
                .putString(IN_APP_PENDING, "[]").putString(IN_APP, "")
                .putBoolean(ON, false).remove(CONSENT_FROM);
        }
        if (!edit.putString("workspace_identity", identity).commit())
            throw new IllegalStateException("call_identity_not_saved");
    }

    static boolean isOn(Context context) {
        return supported(context) && prefs(context).getBoolean(ON, false);
    }

    /** This build declares corporate CRM call-history access. */
    static boolean supported(Context context) {
        return Permissions.declared(context, Manifest.permission.READ_CALL_LOG);
    }

    /** Call history, and the phone's SIMs (to tell the work SIM). */
    static String[] wanted() {
        return new String[] { Manifest.permission.READ_CALL_LOG, Manifest.permission.READ_PHONE_STATE };
    }

    static boolean hasAccess(Context context) {
        for (String permission : wanted()) if (!granted(context, permission)) return false;
        return true;
    }

    private static boolean granted(Context context, String permission) {
        return ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED;
    }

    /** Opt-in starts now, also on first enable; repairs never read before that cutoff. */
    static boolean setOn(Context context, boolean on, String sim) {
        synchronized (SCOPE_LOCK) { return setOnLocked(context, on, sim); }
    }

    private static boolean setOnLocked(Context context, boolean on, String sim) {
        SharedPreferences prefs = prefs(context);
        String chosen = sim == null ? "" : sim;
        if (on && !supported(context)) return false;
        if (on && chosen.isEmpty() && sims(context).length() > 1) return false;
        SharedPreferences.Editor edit = prefs.edit().putBoolean(ON, on);
        if (on) {
            long now = System.currentTimeMillis();
            if (!prefs.getBoolean(ON, false)) {
                // The disclosure promises from now on, including the first enable.
                edit.putLong(SINCE, now).putLong(SINCE_ID, -1).putLong(FLOOR, now)
                    .putLong(CONSENT_FROM, now).putBoolean(FLOOR_ALL, true)
                    .remove(BACKFILL_UNTIL).remove(DEEP_AT).remove(DEEP_ID).putString(STATE, "never");
            }
            if (prefs.getString(DEVICE, null) == null) edit.putString(DEVICE, UUID.randomUUID().toString());
            edit.putString(SIM, chosen).putString(SIM_ALT, subscriptionOf(context, chosen));
        }
        if (!edit.commit()) return false;
        WorkManager work = WorkManager.getInstance(context);
        if (on) {
            Constraints online = new Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build();
            PeriodicWorkRequest request = new PeriodicWorkRequest.Builder(CallLogWorker.class, 15, TimeUnit.MINUTES)
                .setConstraints(online)
                .build();
            work.enqueueUniquePeriodicWork(WORK, ExistingPeriodicWorkPolicy.KEEP, request);
        } else {
            work.cancelUniqueWork(WORK);
        }
        return on;
    }

    static JSONObject status(Context context) {
        SharedPreferences prefs = prefs(context);
        JSONObject status = new JSONObject();
        try {
            status.put("on", isOn(context));
            // Only declared CRM call-history permissions are offered in this build.
            status.put("supported", supported(context));
            status.put("access", hasAccess(context));
            status.put("sims", sims(context));
            status.put("sim", prefs.getString(SIM, ""));
            long last = prefs.getLong(LAST_SYNC, 0);
            status.put("lastSyncMs", last > 0 ? last : JSONObject.NULL);
            status.put("lastLogged", prefs.getInt(LAST_LOGGED, 0));
            status.put("state", prefs.getString(STATE, "never"));
            status.put("fromMs", prefs.getLong(CONSENT_FROM, 0));
            String scope = prefs.getString("workspace_identity", "");
            status.put("pending", new JSONArray(prefs.getString(OUTBOX + scope, "[]")).length());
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
            // No SIM list on this phone: every SIM counts.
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
            String line = CallLogRules.inAppLine(number, startedMs);
            if (!prefs.edit().putString(IN_APP, CallLogRules.keepInApp(prefs.getString(IN_APP, ""), line, System.currentTimeMillis())).commit())
                throw new IllegalStateException("call_pin_not_saved");
        }
    }

    /** A delayed, persistent catch-up scheduled BEFORE dialing, with no foreground service. */
    static void afterDial(Context context, long started) {
        if (!isOn(context)) return;
        WorkManager.getInstance(context).enqueueUniqueWork("sx-call-log-after:" + started,
            androidx.work.ExistingWorkPolicy.KEEP,
            new androidx.work.OneTimeWorkRequest.Builder(CallLogWorker.class)
                .setInitialDelay(1, TimeUnit.MINUTES)
                .setConstraints(new Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()).build());
    }

    /** Soon after the app opens, at most once a minute, off the main thread. */
    static void soon(Context context) {
        Context app = context.getApplicationContext();
        if (!isOn(app)) return;
        long now = System.currentTimeMillis();
        if (now - lastStart < RESUME_GAP_MS) return;
        lastStart = now;
        IO.execute(() -> run(app));
    }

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
        synchronized (LOCK) {
            int logged = sync(context, days);
            if (logged > 0) PhoneBridge.signalActive("calls");
        }
        // Lead calls that connected look for their recording (owner, 22 Oct).
        if (RecordingQueue.look(context) > 0) {
            PhoneBridge.signalActive("recordings");
            RecordingQueue.announce(context, !MainActivity.inFront);
        }
        AutoCapture.soon(context);
        return status(context);
    }

    private static boolean checkpoint(Context context, String scope, SharedPreferences.Editor edit) {
        synchronized (SCOPE_LOCK) {
            if (!isOn(context) || !scope.equals(prefs(context).getString("workspace_identity", ""))) return false;
            return edit.commit();
        }
    }

    private static int sync(Context context, int lookBackDays) {
        SharedPreferences prefs = prefs(context);
        final String scope = prefs.getString("workspace_identity", "");
        if (!isOn(context)) return 0;
        if (!granted(context, Manifest.permission.READ_CALL_LOG)) return state(context, "no_access");
        String base = LeadAlerts.serverUrl(context);
        if (base == null) return state(context, "error");
        String cookies;
        try {
            cookies = CookieManager.getInstance().getCookie(base);
        } catch (RuntimeException error) {
            cookies = null;
        }
        if (cookies == null || cookies.isEmpty()) {
            // Signed out on this phone while logging is on (B02): say so once, calls wait here.
            tellBlocked(context, "signed_out");
            return state(context, "signed_out");
        }

        Response book = request("GET", base + "/v1/lead-desk/phone-book", base, cookies, null);
        if (book.code != 200 || book.body == null) {
            // B02 (10 Dec 2026 sweep): a lapsed sign-in (401) or a refusal (403, e.g. an app too old for the server)
            // used to switch logging off here without a word, so calls stopped reaching leads until someone noticed.
            // Logging now stays on and paused: nothing is read or sent while the phone book is refused, the cursor
            // stays where it was, and the same person in the same workspace picks up from there once signed in (a
            // different person or workspace still switches it off below). The state tells the page what to show.
            String why = CallLogRules.bookFailure(book.code);
            if (CallLogRules.blocked(why)) tellBlocked(context, why);
            return state(context, why);
        }
        Map<String, String> numbers = new HashMap<>();
        String person;
        int[] workDays = new int[0];
        int workStart = 0;
        int workEnd = 24 * 60;
        try {
            JSONObject json = new JSONObject(book.body);
            String identity = CaptureRules.identity(json);
            if (identity.isEmpty() || !identity.equals(scope)) {
                setOn(context, false, "");
                return state(context, "signed_out");
            }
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
            JSONArray list = json.getJSONArray("numbers");
            for (int i = 0; i < list.length(); i++) {
                String number = list.optString(i);
                String key = CallLogRules.key(number);
                if (key.length() >= 6) numbers.put(key, number);
            }
        } catch (JSONException error) {
            return state(context, "error");
        }
        if (!isOn(context) || !scope.equals(prefs.getString("workspace_identity", ""))) return state(context, "signed_out");
        long now = System.currentTimeMillis();
        if (!person.equals(prefs.getString(PERSON, person))) {
            // Someone else signed in on this phone: their logging starts now, with no look back.
            if (!checkpoint(context, scope, prefs.edit().putString(PERSON, person).putLong(SINCE, now).putLong(SINCE_ID, -1)
                .putLong(FLOOR, now).putLong(CONSENT_FROM, now).putBoolean(FLOOR_ALL, true)
                .remove(DEEP_AT).remove(DEEP_ID).remove(BACKFILL_UNTIL))) return state(context, "error");
            return state(context, "ok");
        }
        // Upgrade old installations to an explicit cutoff. Existing server history stays as it is.
        if (!prefs.contains(CONSENT_FROM)) {
            long cutoff = prefs.getLong(FLOOR, 0);
            if (cutoff <= 0) cutoff = now;
            if (!checkpoint(context, scope, prefs.edit().putLong(CONSENT_FROM, cutoff).putLong(FLOOR, cutoff)
                .putLong(SINCE, Math.max(cutoff, prefs.getLong(SINCE, cutoff)))
                .remove(BACKFILL_UNTIL).remove(DEEP_AT).remove(DEEP_ID))) return state(context, "error");
        }
        if (!checkpoint(context, scope, prefs.edit().putString(PERSON, person))) return state(context, "error");

        long since = prefs.getLong(SINCE, now);
        long sinceId = prefs.getLong(SINCE_ID, -1);
        long floor = prefs.getLong(CONSENT_FROM, now);
        long until = prefs.getLong(BACKFILL_UNTIL, 0);
        boolean backfill = until > 0 && since < until;
        long deepAt = prefs.getLong(DEEP_AT, -1);
        long deepId = prefs.getLong(DEEP_ID, -1);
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
            if (deepAt < 0 && CallLogRules.deepDue(false, prefs.getLong(DEEP_DONE, 0), now)) {
                deepAt = floor;
                deepId = -1;
            }
            if (deepAt >= 0) deepAt = Math.max(deepAt, floor);
        }
        boolean deep = !backfill && deepAt >= 0 && CallLogRules.afterCursor(since, sinceId, deepAt, deepId);
        // An explicit or repair look back stays inside the consent period.
        long from = backfill ? since : deep ? deepAt : since;
        long fromId = deep ? deepId : sinceId;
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
        };
        try (
            Cursor cursor = context
                .getContentResolver()
                .query(
                    CallLog.Calls.CONTENT_URI,
                    columns,
                    CallLog.Calls.DATE + " >= ? AND (" + CallLog.Calls.DATE + " > ? OR (" +
                        CallLog.Calls.DATE + " = ? AND " + CallLog.Calls._ID + " > ?))",
                    new String[] { String.valueOf(floor), String.valueOf(from), String.valueOf(from), String.valueOf(fromId) },
                    CallLog.Calls.DATE + " ASC, " + CallLog.Calls._ID + " ASC"
                )
        ) {
            if (cursor == null) return state(context, "error");
            while (rows < MAX_ROWS && cursor.moveToNext()) {
                rows++;
                long date = cursor.getLong(2);
                long rowId = cursor.getLong(0);
                if (CallLogRules.afterCursor(date, rowId, newest, newestId)) { newest = date; newestId = rowId; }
                lastRow = date;
                lastRowId = rowId;
                String direction = CallLogRules.direction(cursor.getInt(4));
                if (direction == null) continue;
                if (!CallLogRules.inWorkHours(date, workDays, workStart, workEnd)) continue;
                String account = cursor.isNull(5) ? "" : cursor.getString(5);
                if (!CallLogRules.onWorkSim(account, sim, alt)) continue;
                String key = CallLogRules.key(cursor.getString(1));
                // A number that is not a lead's never leaves the phone. A real
                // conversation with one is kept here to offer "Save as lead?".
                String number = key.length() >= 6 ? numbers.get(key) : null;
                if (number != null && !CaptureRules.samePhone(cursor.getString(1), number)) number = null;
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
                call.put("log_id", String.valueOf(cursor.getLong(0)));
                call.put("number", number);
                call.put("started_at", CallLogRules.iso(date));
                call.put("duration_seconds", Math.max(0, Math.min(14400, cursor.getLong(3))));
                call.put("direction", direction);
                if (own) {
                    call.put("in_app", true);
                }
                JSONObject pin = "outgoing".equals(direction) ? TrackedCalls.observe(context, scope, number, date, String.valueOf(rowId), cursor.getInt(4), cursor.getLong(3)) : null;
                if (pin == null && "outgoing".equals(direction) && TrackedCalls.covers(context, scope, number, date, String.valueOf(rowId))) continue;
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
            return state(context, "error");
        }
        for (int i = 0; i < pending.length(); i++) {
            JSONObject item = pending.optJSONObject(i);
            if (item != null && !sentRows.containsKey(item.optString("log_id"))) calls.add(CallLogRules.sendable(item));
        }

        String outboxKey = OUTBOX + scope;
        JSONArray outbox;
        try {
            outbox = PendingCallRules.merge(new JSONArray(prefs.getString(outboxKey, "[]")), new JSONArray(calls));
        } catch (JSONException corrupt) {
            // Preserve unreadable storage for recovery; never advance the cursor over it.
            return state(context, "error");
        }
        if (!checkpoint(context, scope, prefs.edit().putString(outboxKey, outbox.toString()))) return state(context, "error");
        // Re-check the current authenticated lead book for EVERY replay. An old lead number or
        // another workspace's queue never leaks through a retry. Ineligible rows stay on-device.
        calls.clear();
        try {
            JSONArray eligible = PendingCallRules.eligible(outbox, numbers);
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
        } catch (JSONException invalid) { return state(context, "error"); }
        int logged = 0;
        String device = deviceId(context);
        for (int start = 0; start < calls.size(); start += BATCH) {
            JSONArray batch = new JSONArray(calls.subList(start, Math.min(calls.size(), start + BATCH)));
            JSONObject body = new JSONObject();
            try {
                body.put("device_id", device).put("calls", batch);
                if (backfill) body.put("backfill", true);
            } catch (JSONException error) { return state(context, "error"); }
            if (!isOn(context) || !scope.equals(prefs.getString("workspace_identity", ""))) return state(context, "signed_out");
            Response sent = request("POST", base + "/v1/lead-desk/phone-log", base, cookies, body.toString(), scope);
            if (sent.code != 200 || sent.body == null) return state(context, failure(sent.code));
            try {
                if (!isOn(context) || !scope.equals(prefs.getString("workspace_identity", ""))) return state(context, "signed_out");
                JSONObject answer = new JSONObject(sent.body);
                if (!PendingCallRules.complete(answer, batch.length())) return state(context, "error");
                logged += answer.getInt("logged");
                // Save recording references before retiring rows, so process death cannot lose them.
                List<JSONObject> waiting = new ArrayList<>();
                for (JSONObject call : CallLogRules.waitingCalls(answer.optJSONArray("calls"), sentRows)) {
                    if (now - call.optLong("startedMs") <= CallLogRules.QUEUE_KEEP_MS) waiting.add(call);
                }
                synchronized (SCOPE_LOCK) {
                    if (!isOn(context) || !scope.equals(prefs.getString("workspace_identity", ""))) return state(context, "signed_out");
                    RecordingQueue.add(context, waiting);
                    outbox = PendingCallRules.acknowledge(outbox, batch, answer);
                    if (!checkpoint(context, scope, prefs.edit().putString(outboxKey, outbox.toString()))) return state(context, "error");
                }
            } catch (JSONException invalid) {
                return state(context, "error");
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
            .putString(STATE, "ok");
        // The first read reached its end (or the history did): it never runs again.
        if (until > 0 && (newest >= until || rows < MAX_ROWS)) done.remove(BACKFILL_UNTIL).putBoolean(BACKFILLED, true);
        if (!deep && rows < MAX_ROWS && newest > floor) {
            // OEMs may insert a row late with an older date. Re-read the recent window next
            // time; the server's stable log id makes replay safe. Pagination uses date AND id.
            done.putLong(DEEP_AT, Math.max(floor, newest - 15 * 60_000L)).putLong(DEEP_ID, -1);
        }
        if (deep) {
            if (rows < MAX_ROWS || CallLogRules.afterCursor(lastRow, lastRowId, since, sinceId))
                done.remove(DEEP_AT).remove(DEEP_ID).putLong(DEEP_DONE, now);
            else done.putLong(DEEP_AT, lastRow).putLong(DEEP_ID, lastRowId);
        } else if (deepAt >= 0 && !CallLogRules.afterCursor(since, sinceId, deepAt, deepId)) {
            done.remove(DEEP_AT).remove(DEEP_ID).putLong(DEEP_DONE, now);
        }
        if (!checkpoint(context, scope, done)) return state(context, "error");
        return logged;
    }

    /**
     * Logging is paused for the seller's sign-in or app version (B02): one notice when it starts, so a seller who
     * calls from the dialer and never opens the app still learns why calls stopped reaching leads. Said again only
     * after logging worked in between (the state changed). Nothing about any call or number is in it.
     */
    private static void tellBlocked(Context context, String why) {
        if (why.equals(prefs(context).getString(STATE, ""))) return;
        String[] words = CallLogRules.blockedNotice(why);
        if (words == null) return;
        android.app.NotificationManager manager = context.getSystemService(android.app.NotificationManager.class);
        if (manager == null) return;
        if (Build.VERSION.SDK_INT >= 26) manager.createNotificationChannel(new android.app.NotificationChannel(
            "capture_attention", "Call uploads that need you", android.app.NotificationManager.IMPORTANCE_DEFAULT));
        android.content.Intent open = new android.content.Intent(context, MainActivity.class)
            .putExtra(LeadAlerts.EXTRA_OPEN, words[2]).addFlags(android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP);
        androidx.core.app.NotificationCompat.Builder notice = new androidx.core.app.NotificationCompat.Builder(context, "capture_attention")
            .setSmallIcon(R.drawable.ic_stat_sx).setContentTitle(words[0]).setContentText(words[1])
            .setStyle(new androidx.core.app.NotificationCompat.BigTextStyle().bigText(words[1])).setAutoCancel(true)
            .setContentIntent(android.app.PendingIntent.getActivity(context, BLOCKED_NOTICE_ID, open,
                android.app.PendingIntent.FLAG_UPDATE_CURRENT | android.app.PendingIntent.FLAG_IMMUTABLE));
        try { manager.notify(BLOCKED_NOTICE_ID, notice.build()); } catch (SecurityException notAllowed) { /* Notices off: the app's banner says it. */ }
    }

    /** Outside AutoCapture's attention ids (7500 + reasons). */
    private static final int BLOCKED_NOTICE_ID = 7480;

    private static String failure(int code) {
        return CallLogRules.bookFailure(code);
    }

    private static int state(Context context, String state) {
        prefs(context).edit().putString(STATE, state).apply();
        return 0;
    }

    private static final class Response {

        final int code;
        final String body;

        Response(int code, String body) {
            this.code = code;
            this.body = body;
        }
    }

    /** A JSON request on the seller's session (the web view's cookies), as the page would send it. */
    private static Response request(String method, String address, String origin, String cookies, String body) {
        return request(method, address, origin, cookies, body, null);
    }
    private static Response request(String method, String address, String origin, String cookies, String body, String identity) {
        HttpURLConnection connection = null;
        try {
            connection = (HttpURLConnection) new URL(address).openConnection();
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
                    out.write(body.getBytes(StandardCharsets.UTF_8));
                }
            }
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
