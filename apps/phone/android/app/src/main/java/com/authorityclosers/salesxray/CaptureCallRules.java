package com.authorityclosers.salesxray;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TimeZone;
import org.json.JSONObject;

/**
 * Automatic uploads for recordings named after a contact, or with no number in their name (SX-AUTOUPLOAD, owner,
 * 25 Nov 2026: "auto upload is not working for any of the people who are using it"). The scan took a recording only
 * when a lead's number was in its file name, so a lead saved in the phone's contacts (Samsung, OnePlus, Vivo and
 * Google save "Rohan Deshmukh_241125_143000.m4a") never uploaded. Now a lead call in the call history (the lead's
 * number, a connected call) takes the one recording whose own clock fits it, by RecordingMatch's strict rules:
 * a file named after another number never matches; a contact-named one only when the time in its name and the time
 * it was saved both fit; a plain one only when its length is known, it was saved as the call ended, and no other
 * plain file fits. A short call's recording may be a few seconds longer or shorter than its talk time: it is taken
 * when no file fits exactly, its name holds the lead's number or the call's time, and no other call in the phone's
 * history could be its own. A recording goes to one call at most. Pure, so it is tested on the JVM.
 */
final class CaptureCallRules {

    /** A connected call with a lead, from the call history: the lead's number as the book holds it. */
    static final class Call {
        final String number;
        final long startedMs;
        final long seconds;
        final String logId;
        final int rawType;

        Call(String number, long startedMs, long seconds) {
            this(number, startedMs, seconds, "", 0);
        }

        Call(String number, long startedMs, long seconds, String logId, int rawType) {
            this.number = number;
            this.startedMs = startedMs;
            this.seconds = seconds;
            this.logId = logId;
            this.rawType = rawType;
        }
    }

    /** Two calls with one lead this close together are one call to the server (it reuses a call within 90 s). */
    static final long SAME_CALL_MS = 120_000L;
    static final long MAX_SECONDS = 14_400L;

    private CaptureCallRules() {}

    /** The lead number's last ten digits, as RecordingMatch compares them. */
    static String key(String number) {
        String digits = number == null ? "" : number.replaceAll("[^0-9]", "");
        return digits.length() > 10 ? digits.substring(digits.length() - 10) : digits;
    }

    /**
     * A call-history row worth a recording: connected (talk time), at most four hours, started inside the upload
     * window ({@code from}, after uploads were turned on) and ended at least {@code settleMs} ago.
     */
    static boolean candidate(long startedMs, long seconds, long from, long now, long settleMs) {
        if (seconds <= 0 || seconds > MAX_SECONDS || startedMs < from || startedMs > now) return false;
        return now - (startedMs + seconds * 1000L) >= settleMs;
    }

    /** Accept OEM rows with talk time and exclude standard non-conversation entries. */
    static boolean answered(int rawType, long seconds) {
        int type = CallLogRules.normalType(rawType, seconds, false);
        return seconds > 0 && (type == CallLogRules.OUTGOING || type == CallLogRules.INCOMING
            || type > CallLogRules.LAST_STANDARD);
    }

    /** A job already made for this call (by the file's name, or an earlier scan): the same lead, the same start. */
    static boolean covered(List<JSONObject> jobs, String number, long startedMs) {
        for (JSONObject job : jobs) {
            if (!number.equals(job.optString("number"))) continue;
            if ("call_log".equals(job.optString("matched"))) {
                if (job.optLong("stamp") == startedMs) return true;
            } else if (Math.abs(job.optLong("stamp") - startedMs) <= SAME_CALL_MS) return true;
        }
        return false;
    }

    /** What the phone's recordings say about one call. */
    private static final class Pick {

        /** The call's own recording, or null. */
        final JSONObject item;
        /** Several files could be this call's, or its one file could be another call's: the seller picks. */
        final boolean unsure;

        Pick(JSONObject item, boolean unsure) {
            this.item = item;
            this.unsure = unsure;
        }
    }

    /**
     * The files that fit this call exactly; when there are none, the ones a few seconds off that fit no other call
     * exactly. One file, plausible for this call only, is its recording. {@code others} are the phone's calls with
     * numbers that are not leads: they are only compared here, so a recording that could be one of theirs is left to
     * the seller.
     */
    private static Pick pick(Call call, List<Call> calls, List<Call> others, List<JSONObject> items, Set<String> used, TimeZone zone) {
        boolean near = false;
        List<JSONObject> files = RecordingMatch.fitting(items, call.number, call.startedMs, call.seconds, used, zone, false);
        if (files.isEmpty()) {
            near = true;
            files = RecordingMatch.fitting(items, call.number, call.startedMs, call.seconds, used, zone, true);
            files.removeIf(item -> fits(item, calls, zone, false) + fits(item, others, zone, false) > 0);
        }
        if (files.isEmpty()) return new Pick(null, false);
        if (files.size() > 1) return new Pick(null, true);
        JSONObject only = files.get(0);
        // A name with neither a number nor a time says nothing about whose call it is: a few seconds off, the seller picks.
        if (near && RecordingMatch.nearFit(only, call.number, call.startedMs, call.seconds, zone) == RecordingMatch.PLAIN) return new Pick(null, true);
        int compatible = fits(only, calls, zone, near) + fits(only, others, zone, near);
        return compatible == 1 ? new Pick(only, false) : new Pick(null, compatible > 1);
    }

    /** A file saved then could be the recording of one of these calls; the others need not even be opened. */
    static boolean savedNear(long savedMs, List<Call> calls) {
        for (Call call : calls) if (RecordingMatch.savedNear(savedMs, call.startedMs, call.seconds)) return true;
        return false;
    }

    /** How many of these calls the file could be. */
    private static int fits(JSONObject item, List<Call> calls, TimeZone zone, boolean near) {
        int fits = 0;
        for (Call call : calls) {
            int fit = near ? RecordingMatch.nearFit(item, call.number, call.startedMs, call.seconds, zone)
                : RecordingMatch.fit(item, call.number, call.startedMs, call.seconds, zone);
            if (fit != RecordingMatch.NONE) fits++;
        }
        return fits;
    }

    /** Both multiple files for one call and one file for multiple calls require a manual pick. */
    static boolean ambiguous(Call call, List<Call> calls, List<JSONObject> items, Set<String> used, TimeZone zone) {
        return ambiguous(call, calls, Collections.emptyList(), items, used, zone);
    }

    static boolean ambiguous(Call call, List<Call> calls, List<Call> others, List<JSONObject> items, Set<String> used, TimeZone zone) {
        return pick(call, calls, others, items, used, zone).unsure;
    }

    /**
     * Each call's recording among {@code items} ({name, addedMs, durationMs, source}), newest call first. Items in
     * {@code used} belong to other calls and are never taken; each one taken here joins {@code used}. A plain match
     * (no number or time in the file's name) needs the file's length.
     */
    static Map<Call, JSONObject> match(List<Call> calls, List<JSONObject> items, Set<String> used, TimeZone zone) {
        return match(calls, Collections.emptyList(), items, used, zone);
    }

    static Map<Call, JSONObject> match(List<Call> calls, List<Call> others, List<JSONObject> items, Set<String> used, TimeZone zone) {
        List<Call> newest = new ArrayList<>(calls);
        Collections.sort(newest, (a, b) -> Long.compare(b.startedMs, a.startedMs));
        Map<Call, JSONObject> found = new LinkedHashMap<>();
        for (Call call : newest) {
            if (key(call.number).length() < 10) continue;
            JSONObject own = pick(call, newest, others, items, used, zone).item;
            if (own != null) found.put(call, own);
        }
        for (JSONObject item : found.values()) used.add(item.optString("source"));
        return found;
    }
}
