package com.authorityclosers.salesxray;

import android.content.Context;
import android.os.SystemClock;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * "How did the call go?" for a call placed from a lead when Android closed the app during it: the page that asks is
 * gone, so a notification asks, once per call. AfterCallJob looks when the call history changes; CallLogWorker looks
 * again a little later. While the app is still running, its own after-call steps ask first (CallTracker).
 */
final class AfterCall {
    /** How long a running app gets to ask by itself. */
    private static final int APP_FIRST_S = 20;

    private AfterCall() {}

    /** {@code historyChanged}: the call history changed since the last look. Blocking: not on the main thread. */
    static void look(Context c, boolean historyChanged) {
        for (int i = 0; i < APP_FIRST_S && CallTracker.following != null && !MainActivity.inFront; i++) SystemClock.sleep(1_000);
        long now = System.currentTimeMillis();
        boolean inCall = CaptureTrigger.inCall(c);
        if (inCall || MainActivity.inFront) return;
        boolean history = CallLogSync.hasHistoryAccess(c);
        if (history) {
            JSONArray pins = TrackedCalls.all(c);
            for (int i = 0; i < pins.length(); i++) {
                JSONObject pin = pins.optJSONObject(i);
                if (!AfterCallRules.waits(pin, now) || "call_log".equals(pin.optString("confirmation"))) continue;
                // Finds this call's own row and keeps what it says on the pin.
                try { TrackedCalls.readHistory(c, pin); } catch (JSONException unreadable) { AutoCapture.log("after-call", "history unreadable"); }
            }
        }
        JSONObject pin = AfterCallRules.next(TrackedCalls.all(c), now, false, false, historyChanged && !history);
        if (pin == null) return;
        try {
            // The app finds an ended call waiting for its answer when it opens.
            if (pin.isNull("endedMs")) pin.put("endedMs", now).put("final", true);
            if (!pin.has("confirmation")) pin.put("confirmation", "not_confirmed");
        } catch (JSONException impossible) { return; }
        TrackedCalls.save(c, pin);
        ask(c, pin);
    }

    /** Asks once per call; never for a call that already has its answer. Calls of older pages have no pin and are asked. */
    static void ask(Context c, JSONObject call) {
        boolean pinned = !call.optString("identity").isEmpty() && !call.optString("appCallId").isEmpty();
        if (pinned && !TrackedCalls.asked(c, call.optString("appCallId"))) return;
        AfterCallNotice.show(c, BuildConfig.DIRECT ? call.optString("name") : "");
    }

    /** The page shows a sign-in screen: nobody's call is asked about here; the app still asks its own person later. */
    static void signedOut(Context c) {
        TrackedCalls.askedAll(c);
        AfterCallNotice.clear(c);
        AfterCallJob.arm(c);
    }
}
