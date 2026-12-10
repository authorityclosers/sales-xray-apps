package com.authorityclosers.salesxray;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * Android-free rules for the after-call answer kept on this phone (B03, 10 Dec 2026 sweep: Android killed the
 * app 69 times while sellers were on a call or half way through "How did it go?", and only 32% of call results
 * were finished). The page sends what the seller has picked so far; the phone commits it before it answers, so a
 * kill a moment later keeps it (the WebView writes its own storage to disk a few seconds late). The next launch
 * reads it back and the same question opens where the seller left it.
 *
 * One row per person-in-workspace ("identity") and call ("key": the lead and the call's app id or start).
 * Rows are small, few and short-lived: a later copy of the same call replaces an earlier one, never the other
 * way round (two writes can land out of order), and a saved or skipped answer removes its row.
 */
final class AfterCallRules {
    private AfterCallRules() {}

    /** A held answer older than this is no longer offered (the server's own Undo and the write queue cover saves). */
    static final long KEEP_MS = 3L * 24 * 60 * 60 * 1000;
    /** At most this many rows on the phone; the oldest go first. */
    static final int MAX_ROWS = 40;
    /** What the page sends per call (picks and a note), as JSON text. */
    static final int MAX_STATE_CHARS = 8_000;
    static final int MAX_KEY_CHARS = 200;

    /** A row from the page's words; null when something required is missing or too large. */
    static JSONObject row(String identity, String key, String leadId, String appCallId, long startedMs,
                          long savedAt, JSONObject state) throws JSONException {
        if (empty(identity) || empty(key) || empty(leadId) || state == null || savedAt <= 0) return null;
        if (identity.length() > MAX_KEY_CHARS || key.length() > MAX_KEY_CHARS || leadId.length() > MAX_KEY_CHARS) return null;
        if (appCallId != null && appCallId.length() > MAX_KEY_CHARS) return null;
        if (state.toString().length() > MAX_STATE_CHARS) return null;
        JSONObject row = new JSONObject().put("identity", identity).put("key", key).put("leadId", leadId)
            .put("savedAt", savedAt).put("state", new JSONObject(state.toString()));
        if (!empty(appCallId)) row.put("appCallId", appCallId);
        if (startedMs > 0) row.put("startedMs", startedMs);
        return row;
    }

    /**
     * The rows with this one kept: it replaces the same identity and key unless the kept copy is newer
     * (an older write arriving late never undoes a later pick). Expired rows go; beyond MAX_ROWS the oldest go.
     */
    static JSONArray keep(JSONArray rows, JSONObject row, long now) throws JSONException {
        JSONArray out = new JSONArray();
        boolean placed = false;
        for (int i = 0; i < rows.length(); i++) {
            JSONObject old = rows.optJSONObject(i);
            if (old == null || expired(old, now)) continue;
            if (same(old, row.optString("identity"), row.optString("key"))) {
                if (placed) continue;
                out.put(old.optLong("savedAt") > row.optLong("savedAt") ? old : row);
                placed = true;
            } else out.put(old);
        }
        if (!placed) out.put(row);
        while (out.length() > MAX_ROWS) out.remove(oldest(out));
        return out;
    }

    /** This person's held answers in this workspace, newest first; never another identity's. */
    static JSONArray read(JSONArray rows, String identity, long now) throws JSONException {
        JSONArray mine = new JSONArray();
        if (empty(identity)) return mine;
        for (int i = 0; i < rows.length(); i++) {
            JSONObject row = rows.optJSONObject(i);
            if (row != null && identity.equals(row.optString("identity")) && !expired(row, now)) mine.put(row);
        }
        // Newest first: a short insertion sort, the list is at most MAX_ROWS long.
        for (int i = 1; i < mine.length(); i++) {
            JSONObject current = mine.getJSONObject(i);
            int j = i - 1;
            while (j >= 0 && mine.getJSONObject(j).optLong("savedAt") < current.optLong("savedAt")) {
                mine.put(j + 1, mine.getJSONObject(j));
                j--;
            }
            mine.put(j + 1, current);
        }
        return mine;
    }

    /** The answer was saved or skipped: its row goes (any number of times; a missing row is fine). */
    static JSONArray done(JSONArray rows, String identity, String key) {
        JSONArray out = new JSONArray();
        for (int i = 0; i < rows.length(); i++) {
            JSONObject row = rows.optJSONObject(i);
            if (row != null && !same(row, identity, key)) out.put(row);
        }
        return out;
    }

    /** The native pin was handled (forgetCall): any row for that call goes too. */
    static JSONArray doneForCall(JSONArray rows, String identity, String appCallId) {
        if (empty(appCallId)) return rows;
        JSONArray out = new JSONArray();
        for (int i = 0; i < rows.length(); i++) {
            JSONObject row = rows.optJSONObject(i);
            if (row == null) continue;
            if (identity.equals(row.optString("identity")) && appCallId.equals(row.optString("appCallId"))) continue;
            out.put(row);
        }
        return out;
    }

    static boolean expired(JSONObject row, long now) {
        long saved = row.optLong("savedAt");
        // A clock set back a long way makes "saved in the future": kept until the clock passes it plus KEEP_MS.
        return saved <= 0 || now - saved > KEEP_MS;
    }

    private static boolean same(JSONObject row, String identity, String key) {
        return identity != null && key != null && identity.equals(row.optString("identity")) && key.equals(row.optString("key"));
    }

    private static int oldest(JSONArray rows) {
        int at = 0;
        for (int i = 1; i < rows.length(); i++)
            if (rows.optJSONObject(i).optLong("savedAt") < rows.optJSONObject(at).optLong("savedAt")) at = i;
        return at;
    }

    private static boolean empty(String value) { return value == null || value.isEmpty(); }
}
