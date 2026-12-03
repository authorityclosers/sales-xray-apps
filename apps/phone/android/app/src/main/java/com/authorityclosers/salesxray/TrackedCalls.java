package com.authorityclosers.salesxray;

import android.Manifest;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.provider.CallLog;
import android.telephony.TelephonyManager;
import androidx.core.content.ContextCompat;
import androidx.work.*;
import java.util.concurrent.TimeUnit;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** Every native pin survives process death. Server receipt and rep answer are separate facts. */
final class TrackedCalls {
    private static final String PREFS = "sx_tracked_calls_v1";
    private static final Object LOCK = new Object();
    private TrackedCalls() {}
    private static SharedPreferences prefs(Context c) { return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE); }
    private static JSONArray read(Context c) throws JSONException { return new JSONArray(prefs(c).getString("calls", "[]")); }

    static void save(Context c, JSONObject call) {
        if (call.optString("appCallId").isEmpty() || call.optString("identity").isEmpty()) return;
        synchronized (LOCK) {
            try {
                JSONArray rows = read(c);
                JSONObject copy = new JSONObject(call.toString());
                for (int i = 0; i < rows.length(); i++) {
                    JSONObject old = rows.getJSONObject(i);
                    if (!old.optString("appCallId").equals(call.optString("appCallId"))) continue;
                    copy = TrackedCallRules.merge(old, call);
                    rows.put(i, copy);
                    commit(c, rows);
                    return;
                }
                rows.put(copy);
                commit(c, rows);
            } catch (JSONException corrupt) { throw new IllegalStateException("tracked_calls_unreadable", corrupt); }
        }
    }
    private static void commit(Context c, JSONArray rows) {
        if (!prefs(c).edit().putString("calls", rows.toString()).commit()) throw new IllegalStateException("tracked_calls_not_saved");
    }
    static JSONArray pending(Context c, String scope) {
        synchronized (LOCK) {
            try {
                return TrackedCallRules.pending(read(c), scope);
            } catch (JSONException corrupt) { throw new IllegalStateException("tracked_calls_unreadable", corrupt); }
        }
    }
    static void handled(Context c, String scope, String id) {
        synchronized (LOCK) {
            try {
                JSONArray rows = read(c);
                for (int i = 0; i < rows.length(); i++) {
                    JSONObject row = rows.getJSONObject(i);
                    if (scope.equals(row.optString("identity")) && id.equals(row.optString("appCallId"))) row.put("handled", true);
                }
                commit(c, rows);
            } catch (JSONException corrupt) { throw new IllegalStateException("tracked_calls_unreadable", corrupt); }
        }
    }
    static void arm(Context c) {
        Constraints online = new Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build();
        WorkManager.getInstance(c).enqueueUniquePeriodicWork("sx-tracked-calls", ExistingPeriodicWorkPolicy.KEEP,
            new PeriodicWorkRequest.Builder(CallLogWorker.class, 15, TimeUnit.MINUTES).setConstraints(online).build());
        WorkManager.getInstance(c).enqueueUniqueWork("sx-tracked-calls-soon", ExistingWorkPolicy.REPLACE,
            new OneTimeWorkRequest.Builder(CallLogWorker.class).setInitialDelay(1, TimeUnit.MINUTES).setConstraints(online).build());
    }
    /** One pin fits this row, otherwise no guess. Called only after local lead-book matching. */
    static JSONObject match(Context c, String scope, String number, long date) {
        synchronized (LOCK) {
            try {
                JSONObject found = null;
                JSONArray rows = read(c);
                for (int i = 0; i < rows.length(); i++) {
                    JSONObject row = rows.getJSONObject(i);
                    if (!scope.equals(row.optString("identity")) || !CaptureRules.samePhone(number, row.optString("number"))) continue;
                    long start = row.optLong("startedMs");
                    if (date < start - CallLogRules.IN_APP_BEFORE_MS || date > start + CallLogRules.IN_APP_AFTER_MS) continue;
                    if (found != null) return null;
                    found = row;
                }
                return found;
            } catch (JSONException corrupt) { throw new IllegalStateException("tracked_calls_unreadable", corrupt); }
        }
    }
    static boolean covers(Context c, String scope, String number, long date) {
        synchronized (LOCK) {
            try {
                JSONArray rows = read(c);
                for (int i = 0; i < rows.length(); i++) {
                    JSONObject row = rows.getJSONObject(i);
                    long start = row.optLong("startedMs");
                    if (scope.equals(row.optString("identity")) && CaptureRules.samePhone(number, row.optString("number"))
                        && date >= start - CallLogRules.IN_APP_BEFORE_MS && date <= start + CallLogRules.IN_APP_AFTER_MS) return true;
                }
                return false;
            } catch (JSONException corrupt) { throw new IllegalStateException("tracked_calls_unreadable", corrupt); }
        }
    }
    static void decorate(JSONObject payload, JSONObject pin) throws JSONException {
        payload.put("app_call_id", pin.getString("appCallId")).put("lead_id", pin.getString("leadId"))
            .put("started_at", CallLogRules.iso(pin.getLong("startedMs"))).put("in_app", true)
            .put("confirmation", pin.optString("confirmation", "not_confirmed"));
        for (String[] key : new String[][] {{"ringSeconds", "ring_seconds"}, {"rawType", "raw_type"}})
            if (pin.has(key[0])) payload.put(key[1], pin.get(key[0]));
    }
    private static boolean busy(Context c) {
        try {
            TelephonyManager manager = (TelephonyManager)c.getSystemService(Context.TELEPHONY_SERVICE);
            return manager != null && manager.getCallState() != TelephonyManager.CALL_STATE_IDLE;
        } catch (RuntimeException unknown) { return true; }
    }
    /** Recover without a live Activity. The authenticated lead book is checked on-device for every retry. */
    static void sync(Context c) throws Exception {
        JSONArray rows;
        synchronized (LOCK) { rows = read(c); }
        if (rows.length() == 0) return;
        CaptureApi api = new CaptureApi(c);
        JSONObject book = api.book();
        String scope = CaptureRules.identity(book);
        if (scope.isEmpty()) return;
        JSONArray numbers = book.optJSONArray("numbers");
        for (int i = 0; i < rows.length(); i++) {
            JSONObject pin = rows.getJSONObject(i);
            if (!scope.equals(pin.optString("identity"))) continue;
            boolean lead = false;
            for (int n = 0; numbers != null && n < numbers.length(); n++)
                if (CaptureRules.samePhone(pin.optString("number"), numbers.optString(n))) lead = true;
            if (!lead) continue;
            if (pin.isNull("endedMs") && (busy(c) || System.currentTimeMillis() - pin.optLong("startedMs") < 30_000)) continue;
            recover(c, pin);
            if (pin.isNull("endedMs")) pin.put("endedMs", System.currentTimeMillis()).put("final", true);
            if (!pin.has("confirmation")) pin.put("confirmation", "not_confirmed");
            save(c, pin);
            JSONObject payload = new JSONObject().put("log_id", pin.optString("logId", "app-" + pin.getString("appCallId")))
                .put("number", pin.getString("number")).put("duration_seconds", Math.max(0, pin.optLong("durationSeconds")))
                .put("direction", "outgoing");
            decorate(payload, pin);
            String receipt = payload.toString();
            if (receipt.equals(pin.optString("ack"))) continue;
            JSONObject answer = api.json("POST", "/v1/lead-desk/phone-log", new JSONObject()
                .put("device_id", CallLogSync.deviceId(c)).put("calls", new JSONArray().put(payload)), null, false);
            // Reassigned/stale lead: retain this pin and let subsequent eligible calls proceed.
            if (PendingCallRules.complete(answer, 1) && answer.optInt("skipped") == 1) continue;
            if (!TrackedCallRules.acknowledgedPin(answer, pin.getString("appCallId")))
                throw new IllegalStateException("tracked_call_not_acknowledged");
            synchronized (LOCK) {
                JSONArray current = read(c);
                for (int n = 0; n < current.length(); n++) {
                    JSONObject row = current.getJSONObject(n);
                    if (pin.getString("appCallId").equals(row.optString("appCallId"))) row.put("ack", receipt);
                }
                commit(c, current);
            }
        }
        PhoneBridge.signalActive("calls");
    }
    private static void recover(Context c, JSONObject pin) throws JSONException {
        if (ContextCompat.checkSelfPermission(c, Manifest.permission.READ_CALL_LOG) != PackageManager.PERMISSION_GRANTED) return;
        long start = pin.optLong("startedMs");
        try (Cursor cursor = c.getContentResolver().query(CallLog.Calls.CONTENT_URI,
            new String[] {CallLog.Calls.NUMBER, CallLog.Calls.TYPE, CallLog.Calls.DURATION, CallLog.Calls._ID},
            CallLog.Calls.DATE + " >= ? AND " + CallLog.Calls.DATE + " <= ?",
            new String[] {String.valueOf(start - 10_000), String.valueOf(start + CallLogRules.IN_APP_AFTER_MS)}, CallLog.Calls.DATE + " ASC")) {
            JSONObject found = null;
            while (cursor != null && cursor.moveToNext()) {
                if (!CaptureRules.samePhone(pin.optString("number"), cursor.getString(0))) continue;
                int type = cursor.getInt(1);
                if (type == CallLog.Calls.INCOMING_TYPE || type == CallLog.Calls.MISSED_TYPE) continue;
                if (found != null) return; // Two plausible rows: keep Not confirmed.
                found = new JSONObject().put("type", type).put("seconds", cursor.getLong(2)).put("id", cursor.getString(3));
            }
            if (found == null) return;
            int type = found.getInt("type");
            boolean known = type == CallLog.Calls.OUTGOING_TYPE || type == CallLog.Calls.REJECTED_TYPE || type == CallLog.Calls.BLOCKED_TYPE;
            long seconds = known ? Math.max(0, Math.min(14400, found.getLong("seconds"))) : 0;
            boolean connected = type == CallLog.Calls.OUTGOING_TYPE && seconds > 0;
            pin.put("logId", found.getString("id")).put("rawType", type).put("durationSeconds", seconds)
                .put("confirmation", known ? "call_log" : "not_confirmed").put("connected", known ? connected : JSONObject.NULL)
                .put("result", known ? connected ? "answered" : "no_answer" : "unknown");
            if (pin.isNull("endedMs")) pin.put("endedMs", System.currentTimeMillis()).put("final", true);
        } catch (RuntimeException unavailable) { /* Retry on the next Worker pass. */ }
    }
}
