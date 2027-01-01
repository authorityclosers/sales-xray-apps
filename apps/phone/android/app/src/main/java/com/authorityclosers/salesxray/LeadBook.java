package com.authorityclosers.salesxray;

import java.util.HashMap;
import java.util.Map;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** A number is eligible only from the server's effective assignment time. */
final class LeadBook {
    final Map<String, String> numbers = new HashMap<>();
    final Map<String, Long> since = new HashMap<>();

    LeadBook(JSONObject book) throws JSONException {
        JSONArray list = book.getJSONArray("numbers");
        JSONObject limits = book.optJSONObject("since");
        for (int i = 0; i < list.length(); i++) {
            JSONObject item = list.optJSONObject(i);
            String number = item == null ? list.optString(i) : item.optString("number");
            String key = CaptureRules.canonicalPhone(number);
            if (key.isEmpty()) continue;
            Object value = item != null ? item.opt("since") : limits == null ? null : limits.opt(number);
            if (!BuildConfig.DIRECT && (!(value instanceof Integer || value instanceof Long)
                    || ((Number) value).longValue() <= 0)) continue;
            long start = BuildConfig.DIRECT ? 0 : ((Number) value).longValue();
            since.put(key, Math.max(start, since.getOrDefault(key, 0L)));
            numbers.putIfAbsent(key, number);
        }
    }

    String match(String raw, long date) {
        String key = CaptureRules.canonicalPhone(raw);
        if (date < since.getOrDefault(key, Long.MAX_VALUE)) return null;
        return PendingCallRules.match(numbers, raw);
    }

    JSONArray eligible(JSONArray rows) throws JSONException {
        if (BuildConfig.DIRECT) return rows;
        JSONArray valid = new JSONArray();
        for (int i = 0; i < rows.length(); i++) {
            JSONObject row = rows.getJSONObject(i);
            if (match(row.optString("number"), CallLogRules.startedMs(row.optString("started_at"))) != null)
                valid.put(row);
        }
        return valid;
    }
}
