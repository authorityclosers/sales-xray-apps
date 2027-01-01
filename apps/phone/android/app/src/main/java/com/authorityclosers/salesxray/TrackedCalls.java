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

    // Only user-entered dial information and follow-up state outlive automatic logging.
    static JSONObject manual(JSONObject row) {
        JSONObject clean = new JSONObject();
        try {
            for (String key : new String[]{"appCallId", "identity", "leadId", "number", "name", "startedMs",
                    "endedMs", "final", "handled", "asked"})
                if (row.has(key)) clean.put(key, row.get(key));
        } catch (JSONException invalid) { throw new IllegalStateException(invalid); }
        return clean;
    }

    static boolean retireMeasurements(Context c) {
        synchronized (LOCK) {
            JSONArray clean = new JSONArray();
            try {
                JSONArray rows = read(c);
                for (int i = 0; i < rows.length(); i++) clean.put(manual(rows.getJSONObject(i)));
            } catch (JSONException malformed) { clean = new JSONArray(); }
            boolean saved = prefs(c).edit().putString("calls", clean.toString()).commit();
            return c.getSharedPreferences(CallTracker.PREFS, Context.MODE_PRIVATE).edit().remove("last").commit() && saved;
        }
    }

    static void saveActive(Context c, JSONObject call) {
        synchronized (LOCK) {
            if (!BuildConfig.DIRECT) call = manual(call);
            save(c, call);
            if (!c.getSharedPreferences(CallTracker.PREFS, Context.MODE_PRIVATE).edit().putString("last", call.toString()).commit())
                throw new IllegalStateException("active_call_not_saved");
        }
    }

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
                JSONArray result = TrackedCallRules.pending(read(c), scope);
                if (BuildConfig.DIRECT || CallLogSync.isOn(c)) return result;
                JSONArray clean = new JSONArray();
                for (int i = 0; i < result.length(); i++) clean.put(manual(result.getJSONObject(i)));
                return clean;
            } catch (JSONException corrupt) { throw new IllegalStateException("tracked_calls_unreadable", corrupt); }
        }
    }
    static JSONObject find(Context c, String scope, String appCallId) {
        if (scope.isEmpty() || appCallId.isEmpty()) return null;
        synchronized (LOCK) {
            try {
                JSONArray rows = read(c);
                for (int i = 0; i < rows.length(); i++) {
                    JSONObject row = rows.getJSONObject(i);
                    if (scope.equals(row.optString("identity")) && appCallId.equals(row.optString("appCallId"))) return row;
                }
                return null;
            } catch (JSONException corrupt) { throw new IllegalStateException("tracked_calls_unreadable", corrupt); }
        }
    }

    static JSONArray all(Context c) {
        synchronized (LOCK) {
            try { return read(c); }
            catch (JSONException corrupt) { throw new IllegalStateException("tracked_calls_unreadable", corrupt); }
        }
    }

    /** Marks this call as asked about by a notification (AfterCall): true once, and only while it has no answer. */
    static boolean asked(Context c, String scope, String id) {
        synchronized (LOCK) {
            try {
                JSONArray rows = read(c);
                for (int i = 0; i < rows.length(); i++) {
                    JSONObject row = rows.getJSONObject(i);
                    if (!scope.equals(row.optString("identity")) || !id.equals(row.optString("appCallId"))) continue;
                    if (row.optBoolean("handled") || row.optBoolean("asked")) return false;
                    row.put("asked", true);
                    if (row.isNull("endedMs")) row.put("endedMs", System.currentTimeMillis()).put("final", true);
                    commit(c, rows);
                    return true;
                }
                return false;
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
    /** Send the settled pin even if the dial-time worker ran before the provider wrote its row. */
    static void afterCall(Context c, String appCallId) {
        Constraints online = new Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build();
        WorkManager.getInstance(c).enqueueUniqueWork("sx-tracked-call-ended:" + appCallId, ExistingWorkPolicy.KEEP,
            new OneTimeWorkRequest.Builder(CallLogWorker.class).setConstraints(online).build());
    }

    /** One eligible pin fits this provider row; persist its binding before scanning another row. */
    static JSONObject observe(Context c, String scope, String number, long date, String logId, int type, long seconds) {
        if (!TrackedCallRules.measuresDial(type, seconds)) return null;
        synchronized (LOCK) {
            try {
                JSONArray rows = read(c);
                JSONObject pin = TrackedCallRules.match(rows, scope, number, date, logId);
                if (pin == null) return null;
                for (int i = 0; i < rows.length(); i++) {
                    JSONObject other = rows.getJSONObject(i);
                    if (scope.equals(other.optString("identity")) && logId.equals(other.optString("logId"))
                        && !pin.optString("appCallId").equals(other.optString("appCallId"))) return null;
                }
                JSONObject measured = TrackedCallRules.measured(pin, logId, date, type, seconds);
                for (int i = 0; i < rows.length(); i++)
                    if (pin.optString("appCallId").equals(rows.getJSONObject(i).optString("appCallId"))) rows.put(i, measured);
                commit(c, rows);
                return measured;
            } catch (JSONException corrupt) { throw new IllegalStateException("tracked_calls_unreadable", corrupt); }
        }
    }
    /** Capture only pins confirmed against this exact provider row, including during a background scan. */
    static JSONObject capturePin(Context c, String scope, CaptureCallRules.Call call) throws JSONException {
        if (CallLogRules.normalType(call.rawType, call.seconds, false) != CallLogRules.OUTGOING) return null;
        JSONObject pin;
        synchronized (LOCK) {
            pin = TrackedCallRules.match(read(c), scope, call.number, call.startedMs, call.logId);
        }
        if (pin == null) return null;
        if (!call.logId.equals(pin.optString("logId"))) pin = readHistory(c, pin);
        return pin != null && call.logId.equals(pin.optString("logId"))
            && call.startedMs == pin.optLong("logStartedMs") && pin.optBoolean("connected") ? pin : null;
    }

    /** Register the confirmed pin before the recording lookup can fall back to creating a call. */
    static boolean syncCapturePin(Context c, CaptureApi api, JSONObject pin) throws Exception {
        JSONObject answer = send(c, api, payload(pin));
        return TrackedCallRules.acknowledgedPin(answer, pin.getString("appCallId"));
    }

    static boolean covers(Context c, String scope, String number, long date, String logId) {
        synchronized (LOCK) {
            try { return TrackedCallRules.covers(read(c), scope, number, date, logId); }
            catch (JSONException corrupt) { throw new IllegalStateException("tracked_calls_unreadable", corrupt); }
        }
    }
    static boolean nearPin(Context c, String scope, String number, long date) {
        synchronized (LOCK) {
            try { return TrackedCallRules.nearPin(read(c), scope, number, date); }
            catch (JSONException corrupt) { throw new IllegalStateException("tracked_calls_unreadable", corrupt); }
        }
    }
    static void decorate(JSONObject payload, JSONObject pin) throws JSONException {
        payload.put("app_call_id", pin.getString("appCallId")).put("lead_id", pin.getString("leadId"))
            .put("started_at", CallLogRules.iso(pin.optLong("logStartedMs", pin.getLong("startedMs")))).put("in_app", true)
            .put("confirmation", pin.optString("confirmation", "not_confirmed"));
        for (String[] key : new String[][] {{"ringSeconds", "ring_seconds"}, {"rawType", "raw_type"}})
            if (pin.has(key[0])) payload.put(key[1], pin.get(key[0]));
    }
    private static JSONObject payload(JSONObject pin) throws JSONException {
        JSONObject payload = new JSONObject().put("log_id", pin.optString("logId", "app-" + pin.getString("appCallId")))
            .put("number", pin.getString("number")).put("duration_seconds", Math.max(0, pin.optLong("durationSeconds")))
            .put("direction", "outgoing");
        decorate(payload, pin);
        return payload;
    }

    private static JSONObject send(Context c, CaptureApi api, JSONObject payload) throws Exception {
        return api.json("POST", "/v1/lead-desk/phone-log", new JSONObject()
            .put("device_id", CallLogSync.deviceId(c)).put("calls", new JSONArray().put(payload)), null, false);
    }

    private static boolean busy(Context c) {
        try {
            TelephonyManager manager = (TelephonyManager)c.getSystemService(Context.TELEPHONY_SERVICE);
            return manager != null && manager.getCallState() != TelephonyManager.CALL_STATE_IDLE;
        } catch (RuntimeException unknown) { return true; }
    }
    /** Recover without a live Activity. The authenticated lead book is checked on-device for every retry. */
    static void sync(Context c) throws Exception {
        if (!BuildConfig.DIRECT) return;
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
            JSONObject measured = readHistory(c, pin);
            if (measured != null) pin = measured;
            if (pin.isNull("endedMs")) pin.put("endedMs", System.currentTimeMillis()).put("final", true);
            if (!pin.has("confirmation")) pin.put("confirmation", "not_confirmed");
            save(c, pin);
            JSONObject payload = payload(pin);
            String receipt = payload.toString();
            if (receipt.equals(pin.optString("ack"))) continue;
            JSONObject answer = send(c, api, payload);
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
    /** The Activity and the worker use the same provider window and ownership rules. */
    static JSONObject readHistory(Context c, JSONObject pin) throws JSONException {
        // Company history is read only by CallLogSync after the book, consent and line checks.
        if (!BuildConfig.DIRECT) return null;
        if (ContextCompat.checkSelfPermission(c, Manifest.permission.READ_CALL_LOG) != PackageManager.PERMISSION_GRANTED) return null;
        String scope = pin.optString("identity");
        String appId = pin.optString("appCallId");
        if (scope.isEmpty() || appId.isEmpty()) return null;
        long start = pin.optLong("startedMs");
        String number = null;
        String logId = null;
        long date = 0;
        int type = 0;
        long seconds = 0;
        try (Cursor cursor = c.getContentResolver().query(CallLog.Calls.CONTENT_URI,
            new String[] {CallLog.Calls.NUMBER, CallLog.Calls.TYPE, CallLog.Calls.DURATION, CallLog.Calls._ID, CallLog.Calls.DATE},
            CallLog.Calls.DATE + " >= ? AND " + CallLog.Calls.DATE + " <= ?",
            new String[] {String.valueOf(start - CallLogRules.IN_APP_BEFORE_MS), String.valueOf(start + CallLogRules.IN_APP_AFTER_MS)},
            CallLog.Calls.DATE + " ASC")) {
            while (cursor != null && cursor.moveToNext()) {
                String candidateNumber = cursor.getString(0);
                String candidateId = cursor.getString(3);
                long candidateDate = cursor.getLong(4);
                int candidateType = cursor.getInt(1);
                long candidateSeconds = cursor.getLong(2);
                if (!TrackedCallRules.measuresDial(candidateType, candidateSeconds)) continue;
                if (!TrackedCallRules.eligible(pin, scope, candidateNumber, candidateDate, candidateId)) continue;
                if (logId != null) return null; // Two plausible rows: keep Not confirmed.
                number = candidateNumber;
                logId = candidateId;
                date = candidateDate;
                type = candidateType;
                seconds = candidateSeconds;
            }
        } catch (RuntimeException unavailable) {
            return null;
        }
        if (logId == null) return null;
        JSONObject measured = observe(c, scope, number, date, logId, type, seconds);
        return measured != null && appId.equals(measured.optString("appCallId")) ? measured : null;
    }
}
