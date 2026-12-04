package com.authorityclosers.salesxray;

import org.json.JSONObject;

/** Setup proof is a new, measured call and its unique dialer recording, never an old file or a tick. */
final class RecordingVerificationRules {
    static final long WINDOW_MS = 60 * 60 * 1000L;
    private RecordingVerificationRules() {}

    static boolean current(JSONObject test, String dialer, String access) {
        return !dialer.isEmpty() && dialer.equals(test.optString("dialer")) && access.equals(test.optString("access"));
    }
    static boolean waiting(JSONObject test, long now) {
        long start = test.optLong("requestedAt");
        return start > 0 && now >= start && now - start <= WINDOW_MS;
    }
    static boolean proves(JSONObject test, long callStart, long seconds, JSONObject file, long now) {
        if (!waiting(test, now) || callStart < test.optLong("requestedAt") || seconds < 10 || seconds > 4 * 60 * 60
            || callStart > now || now - callStart < seconds * 1000L || file == null) return false;
        String source = file.optString("source");
        long length = file.optLong("durationMs");
        return !source.isEmpty() && !source.startsWith("app:") && !file.optBoolean("inApp")
            && file.optLong("addedMs") >= test.optLong("requestedAt") && file.optLong("addedMs") <= now
            && length > 0 && Math.abs(length - seconds * 1000L) <= seconds * 1000L * 0.15;
    }
}
