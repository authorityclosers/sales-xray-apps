package com.authorityclosers.salesxray;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * The after-call answer as the seller left it (AfterCallRules), on this phone only: a private preferences file,
 * written with commit() so it is on disk before the page hears back. Ids, times and the seller's own picks and
 * note; never a phone number or a recording. Cleared by a save, a skip, the native pin's forgetCall, or age.
 */
final class AfterCallStore {
    private static final String PREFS = "sx_after_call_v1";
    private static final String ROWS = "rows";
    private static final String TAG = "SxAfterCall";
    private static final Object LOCK = new Object();
    private AfterCallStore() {}

    private static SharedPreferences prefs(Context c) { return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE); }

    private static JSONArray rows(Context c) {
        try {
            return new JSONArray(prefs(c).getString(ROWS, "[]"));
        } catch (JSONException corrupt) {
            // A half-written file can only lose a draft, never block a call: start again empty.
            Log.w(TAG, "after-call rows unreadable; starting empty");
            return new JSONArray();
        }
    }

    private static boolean commit(Context c, JSONArray rows) {
        return prefs(c).edit().putString(ROWS, rows.toString()).commit();
    }

    /** True once the row is on disk. */
    static boolean keep(Context c, JSONObject row) {
        if (row == null) return false;
        synchronized (LOCK) {
            try {
                return commit(c, AfterCallRules.keep(rows(c), row, System.currentTimeMillis()));
            } catch (JSONException bad) {
                return false;
            }
        }
    }

    static JSONArray read(Context c, String identity) {
        synchronized (LOCK) {
            try {
                return AfterCallRules.read(rows(c), identity, System.currentTimeMillis());
            } catch (JSONException bad) {
                return new JSONArray();
            }
        }
    }

    static boolean done(Context c, String identity, String key) {
        synchronized (LOCK) {
            return commit(c, AfterCallRules.done(rows(c), identity, key));
        }
    }

    static void doneForCall(Context c, String identity, String appCallId) {
        if (appCallId == null || appCallId.isEmpty()) return;
        synchronized (LOCK) {
            commit(c, AfterCallRules.doneForCall(rows(c), identity, appCallId));
        }
    }
}
