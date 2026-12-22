package com.authorityclosers.salesxray;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** Android-free rules for multi-call replay, scope isolation and exact acknowledgement. */
final class TrackedCallRules {
    private TrackedCallRules() {}
    static JSONObject merge(JSONObject old, JSONObject next) throws JSONException {
        JSONObject copy = new JSONObject(next.toString());
        if (old == null) return copy;
        copy.put("handled", old.optBoolean("handled")).put("ack", old.optString("ack"));
        if (old.optBoolean("asked")) copy.put("asked", true);
        boolean otherLog = !old.optString("logId").isEmpty() && !copy.optString("logId").isEmpty()
            && !old.optString("logId").equals(copy.optString("logId"));
        boolean lostTalk = old.optBoolean("connected") && old.optLong("durationSeconds") > 0
            && copy.optLong("durationSeconds") <= 0;
        if (otherLog || lostTalk || ("call_log".equals(old.optString("confirmation")) && !"call_log".equals(copy.optString("confirmation"))))
            for (String key : new String[] {"confirmation", "durationSeconds", "connected", "result", "logId", "logStartedMs", "rawType", "ringSeconds"})
                if (old.has(key)) copy.put(key, old.get(key));
        if (old.optBoolean("endObserved") && old.optLong("endedMs") > 0)
            copy.put("endObserved", true).put("endedMs", old.getLong("endedMs"));
        if (!old.isNull("ringSeconds") && copy.isNull("ringSeconds")) copy.put("ringSeconds", old.get("ringSeconds"));
        // Intent time is only for pin correlation. A provider DATE and a live observed
        // end bound the estimate; reopening the app never supplies a missing end.
        if ("call_log".equals(copy.optString("confirmation")) && copy.optLong("logStartedMs") > 0) {
            Long ring = CallLogRules.ringSeconds(copy.optLong("logStartedMs"), copy.optLong("endedMs"),
                copy.optLong("durationSeconds"), copy.optBoolean("endObserved"));
            copy.put("ringSeconds", ring == null ? JSONObject.NULL : ring);
        }
        return copy;
    }
    /** Provider start must fit the dial, and a bound pin can only be replayed for its own row. */
    static boolean eligible(JSONObject pin, String scope, String number, long date, String logId) {
        if (scope == null || scope.isEmpty() || !scope.equals(pin.optString("identity"))
            || number == null || !CaptureRules.samePhone(number, pin.optString("number"))) return false;
        long start = pin.optLong("startedMs");
        if (start <= 0 || date < start - CallLogRules.IN_APP_BEFORE_MS || date > start + CallLogRules.IN_APP_AFTER_MS) return false;
        if (pin.optBoolean("endObserved") && pin.optLong("endedMs") > 0 && date > pin.optLong("endedMs") + 2_000) return false;
        String bound = pin.optString("logId");
        if (!bound.isEmpty()) return bound.equals(logId);
        return !"call_log".equals(pin.optString("confirmation"));
    }
    static JSONObject match(JSONArray rows, String scope, String number, long date, String logId) throws JSONException {
        JSONObject found = null, bound = null;
        boolean ambiguous = false;
        for (int i = 0; i < rows.length(); i++) {
            JSONObject pin = rows.getJSONObject(i);
            if (!eligible(pin, scope, number, date, logId)) continue;
            if (logId.equals(pin.optString("logId"))) {
                if (bound != null) return null;
                bound = pin;
            } else if (found == null) found = pin;
            else ambiguous = true;
        }
        return bound != null ? bound : ambiguous ? null : found;
    }

    static boolean covers(JSONArray rows, String scope, String number, long date, String logId) throws JSONException {
        for (int i = 0; i < rows.length(); i++) if (eligible(rows.getJSONObject(i), scope, number, date, logId)) return true;
        return false;
    }
    /** Old in-app hints cannot turn a different row beside a durable pin into another receipt for it. */
    static boolean nearPin(JSONArray rows, String scope, String number, long date) throws JSONException {
        for (int i = 0; i < rows.length(); i++) {
            JSONObject pin = rows.getJSONObject(i);
            long start = pin.optLong("startedMs");
            if (scope.equals(pin.optString("identity")) && CaptureRules.samePhone(number, pin.optString("number"))
                && start > 0 && date >= start - CallLogRules.IN_APP_BEFORE_MS && date <= start + CallLogRules.IN_APP_AFTER_MS) return true;
        }
        return false;
    }
    /** Only these provider rows can measure a call placed from the app. */
    static boolean measuresDial(int type, long seconds) {
        int kind = CallLogRules.normalType(type, seconds, true);
        return kind == CallLogRules.OUTGOING || kind == CallLogRules.REJECTED || kind == CallLogRules.BLOCKED;
    }

    static JSONObject measured(JSONObject pin, String logId, long logStartedMs, int type, long seconds) throws JSONException {
        JSONObject result = new JSONObject(pin.toString());
        // A pin is a call placed from the app: OEM types (OnePlus Wi-Fi 100) read as outgoing.
        // rawType below stays the provider's own value.
        int kind = CallLogRules.normalType(type, seconds, true);
        boolean known = measuresDial(type, seconds);
        long talk = known ? Math.max(0, Math.min(14400, seconds)) : 0;
        boolean connected = kind == CallLogRules.OUTGOING && talk > 0;
        result.put("logId", logId).put("logStartedMs", logStartedMs).put("rawType", type).put("durationSeconds", talk)
            .put("confirmation", known ? "call_log" : "not_confirmed")
            .put("connected", known ? connected : JSONObject.NULL)
            .put("result", known ? connected ? "answered" : "no_answer" : "unknown");
        return merge(pin, result);
    }
    static JSONArray pending(JSONArray rows, String scope) throws JSONException {
        JSONArray out = new JSONArray();
        if (scope == null || scope.isEmpty()) return out;
        for (int i = 0; i < rows.length(); i++) {
            JSONObject row = rows.getJSONObject(i);
            if (scope.equals(row.optString("identity")) && !row.optBoolean("handled") && !row.isNull("endedMs")) out.put(row);
        }
        return out;
    }
    static boolean acknowledgedPin(JSONObject answer, String appId) {
        if (!PendingCallRules.complete(answer, 1)) return false;
        JSONArray pins = answer.optJSONArray("tracked_ids");
        for (int i = 0; pins != null && i < pins.length(); i++)
            if (appId.equals(pins.optString(i))) return true;
        return false;
    }
    static boolean acknowledged(JSONObject answer, String logId) {
        if (!PendingCallRules.complete(answer, 1)) return false;
        JSONArray timed = answer.optJSONArray("timed");
        for (int i = 0; timed != null && i < timed.length(); i++)
            if (logId.equals(timed.optString(i))) return true;
        return false;
    }
}
