package com.authorityclosers.salesxray;

import android.content.Context;
import org.json.JSONArray;
import org.json.JSONObject;

/** Uses only evidence already checked by the current seller's sync. No independent history read. */
final class AfterCall {
    private AfterCall() {}

    static boolean eligible(JSONObject pin, String scope, long floor, long now) {
        if (pin == null || scope.isEmpty() || !scope.equals(pin.optString("identity"))
                || pin.optString("appCallId").isEmpty() || pin.optBoolean("asked") || pin.optBoolean("handled")) return false;
        long start = pin.optLong("startedMs");
        long measured = pin.optLong("logStartedMs");
        return start >= floor && start <= now && now - start <= 6 * 60 * 60_000L
            && measured >= floor && measured <= now && !pin.optString("logId").isEmpty()
            && "call_log".equals(pin.optString("confirmation"));
    }

    interface Post { boolean show(); }

    static boolean notifyOnce(Post post, Runnable save) {
        try {
            if (!post.show()) return false;
            save.run();
            return true;
        } catch (RuntimeException unavailable) {
            // A failed save may retry with the same notification tag.
            return false;
        }
    }

    /** Called on the worker under the active scope lock after an authenticated check. */
    static void deliver(Context c, String scope, long floor) {
        if (floor <= 0 || MainActivity.inFront) return;
        try {
            JSONArray pins = TrackedCalls.all(c);
            for (int i = 0; i < pins.length(); i++) {
                JSONObject pin = pins.optJSONObject(i);
                if (!eligible(pin, scope, floor, System.currentTimeMillis())) continue;
                String id = pin.optString("appCallId");
                notifyOnce(() -> AfterCallNotice.post(c, "", id), () -> TrackedCalls.asked(c, scope, id));
            }
        } catch (RuntimeException unavailable) { /* The next check can retry. */ }
    }
}
