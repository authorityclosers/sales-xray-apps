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
        if ("call_log".equals(old.optString("confirmation")) && !"call_log".equals(copy.optString("confirmation")))
            for (String key : new String[] {"confirmation", "durationSeconds", "connected", "result", "logId", "rawType", "ringSeconds"})
                if (old.has(key)) copy.put(key, old.get(key));
        return copy;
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
