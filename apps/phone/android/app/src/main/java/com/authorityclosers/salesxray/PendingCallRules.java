package com.authorityclosers.salesxray;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.HashSet;
import java.util.Set;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** Durable call-log outbox rules. No expiry: only a server acknowledgement retires a row. */
final class PendingCallRules {
    private PendingCallRules() {}

    static String key(JSONObject row) {
        return row.optString("log_id") + ":" + row.optString("started_at");
    }

    static JSONArray merge(JSONArray saved, JSONArray read) throws JSONException {
        Map<String, JSONObject> rows = new LinkedHashMap<>();
        for (JSONArray source : new JSONArray[] { saved, read }) {
            for (int i = 0; source != null && i < source.length(); i++) {
                JSONObject row = source.getJSONObject(i);
                if (row.optString("log_id").isEmpty() || row.optString("started_at").isEmpty())
                    throw new JSONException("invalid_pending_call");
                JSONObject copy = new JSONObject(row.toString());
                JSONObject previous = rows.get(key(row));
                // The recent marker may expire before an offline app dial has been timed.
                if (previous != null && previous.optBoolean("in_app")) copy.put("in_app", true);
                rows.put(key(row), copy);
            }
        }
        return new JSONArray(rows.values());
    }

    /** A 200 with missing/truncated JSON is not an acknowledgement. */
    static boolean complete(JSONObject answer, int count) {
        long total = 0;
        for (String name : new String[] { "logged", "already", "skipped" }) {
            Object value = answer.opt(name);
            if (!(value instanceof Number)) return false;
            long n = ((Number) value).longValue();
            if (n < 0 || n > count || ((Number) value).doubleValue() != n) return false;
            total += n;
        }
        return total == count;
    }

    /** A fresh authenticated book is required for every retry, even for an old queued row. */
    static JSONArray eligible(JSONArray saved, Map<String, String> numbers) throws JSONException {
        return eligible(saved, numbers, 0);
    }

    static String match(Map<String, String> numbers, String raw) {
        String canonical = CaptureRules.canonicalPhone(raw);
        if (canonical.isEmpty()) return null;
        String number = numbers.get(canonical);
        // Older callers use a national lookup key. Equality still requires the entire number.
        if (number == null) number = numbers.get(CallLogRules.key(raw));
        return number != null && CaptureRules.samePhone(number, raw) ? number : null;
    }

    static JSONArray eligible(JSONArray saved, Map<String, String> numbers, long floor) throws JSONException {
        return eligible(saved, numbers, floor, null);
    }

    static JSONArray eligible(JSONArray saved, Map<String, String> numbers, long floor, WorkSim line) throws JSONException {
        JSONArray selected = new JSONArray();
        for (int i = 0; i < saved.length(); i++) {
            JSONObject row = saved.getJSONObject(i);
            if (floor > 0 && CallLogRules.startedMs(row.optString("started_at")) < floor) continue;
            // Older outboxes have no line evidence. A multi-line selection needs a fresh provider match.
            if (line != null && !line.accepts(row.optString("localAccount"))) continue;
            String number = match(numbers, row.optString("number"));
            if (number == null) continue;
            JSONObject wire = new JSONObject().put("number", number);
            for (String field : new String[] {"log_id", "started_at", "duration_seconds", "direction", "confirmation",
                "raw_type", "in_app", "app_call_id", "lead_id", "ring_seconds"})
                if (row.has(field)) wire.put(field, row.get(field));
            selected.put(wire);
        }
        return selected;
    }

    /** App dials wait until the server says it timed the dial, even across weeks offline. */
    static JSONArray acknowledge(JSONArray saved, JSONArray sent, JSONObject answer) throws JSONException {
        if (!complete(answer, sent.length())) throw new JSONException("incomplete_call_ack");
        Set<String> timed = new HashSet<>();
        JSONArray ids = answer.optJSONArray("timed");
        for (int i = 0; ids != null && i < ids.length(); i++) timed.add(ids.getString(i));
        Set<String> pins = new HashSet<>();
        JSONArray accepted = answer.optJSONArray("tracked_ids");
        for (int i = 0; accepted != null && i < accepted.length(); i++) pins.add(accepted.getString(i));
        Set<String> acceptedRows = new HashSet<>();
        JSONArray refs = answer.optJSONArray("calls");
        for (int i = 0; refs != null && i < refs.length(); i++) {
            JSONObject ref = refs.optJSONObject(i);
            if (ref != null && !ref.optString("event_id").isEmpty()) acceptedRows.add(ref.optString("log_id"));
        }
        Set<String> done = new HashSet<>();
        for (int i = 0; i < sent.length(); i++) {
            JSONObject row = sent.getJSONObject(i);
            String pin = row.optString("app_call_id");
            String logId = row.getString("log_id");
            boolean acknowledged = !pin.isEmpty() ? pins.contains(pin)
                : row.optBoolean("in_app") ? timed.contains(logId)
                : answer.getInt("skipped") == 0 || acceptedRows.contains(logId) || timed.contains(logId);
            if (acknowledged) done.add(key(row));
        }
        JSONArray kept = new JSONArray();
        for (int i = 0; i < saved.length(); i++) {
            JSONObject row = saved.getJSONObject(i);
            if (!done.contains(key(row))) kept.put(row);
        }
        return kept;
    }
}
