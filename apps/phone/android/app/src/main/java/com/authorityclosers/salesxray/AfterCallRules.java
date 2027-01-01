package com.authorityclosers.salesxray;

import org.json.JSONArray;
import org.json.JSONObject;

/** When a notification asks "How did the call go?" because the app is not there to ask it (AfterCall). Android-free. */
final class AfterCallRules {
    private AfterCallRules() {}

    /** Asked only this long after the call was placed; later, the call waits in the app like every other. */
    static final long ASK_MS = 2L * 60 * 60 * 1000;
    /** Another call's row can reach the call history just after the dial: this call is not over yet. */
    static final long DIAL_MS = 5_000;

    /** A call placed from the app that was neither answered in the app nor asked about by a notification. */
    static boolean waits(JSONObject pin, long now) {
        long start = pin.optLong("startedMs");
        return !pin.optBoolean("handled") && !pin.optBoolean("asked") && start > 0 && now >= start && now - start <= ASK_MS;
    }

    static boolean waits(JSONArray pins, long now) {
        for (int i = 0; i < pins.length(); i++) if (waits(pins.optJSONObject(i), now)) return true;
        return false;
    }

    /**
     * This call was made and is over: the app saw it end, or the call history has it. Without call history access, any
     * change to the history after the dial says so ({@code changed}). A number only opened in the dialer proves nothing.
     */
    static boolean over(JSONObject pin, long now, boolean changed) {
        return pin.optBoolean("endObserved") || "call_log".equals(pin.optString("confirmation"))
            || (changed && now - pin.optLong("startedMs") >= DIAL_MS);
    }

    /** The newest call to ask about now; null during a call, and while the app is in front (it asks by itself). */
    static JSONObject next(JSONArray pins, long now, boolean inCall, boolean inFront, boolean changed) {
        if (inCall || inFront) return null;
        JSONObject newest = null;
        for (int i = 0; i < pins.length(); i++) {
            JSONObject pin = pins.optJSONObject(i);
            if (pin == null || !waits(pin, now) || !over(pin, now, changed)) continue;
            if (newest == null || pin.optLong("startedMs") > newest.optLong("startedMs")) newest = pin;
        }
        return newest;
    }
}
