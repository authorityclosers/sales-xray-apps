package com.authorityclosers.salesxray;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TimeZone;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.json.JSONObject;

/**
 * Which of the phone's recordings belongs to a call from the call history
 * (owner, 22 Oct: a dialler call with a lead is logged with its recording).
 * Pure rules, so they are tested on the JVM.
 *
 * A wrong match would put someone's private call on a lead, so it is strict:
 * - a file named after another phone number never matches;
 * - a file named after the lead's number matches when its own clock (the
 *   time in its name, or else when it was saved) fits the call;
 * - a file named after a contact matches only when the time in its name and
 *   the time it was saved both fit;
 * - a file with neither matches only when it was saved as the call ended and
 *   no other file fits.
 * A recording already used for another call is never used again.
 *
 * Recorders start and stop a few seconds away from the call history's talk time, which is a
 * large part of a short call. When no file fits exactly, one within {@link #SLACK_MS} is looked
 * at next (near): a file named after the lead's number here, any other one only where the
 * phone's own call history shows no other call it could belong to (CaptureCallRules).
 */
final class RecordingMatch {

    /** The recording starts when the call is answered: up to this long after the call-history time. */
    static final long STAMP_BEFORE_MS = 30_000;
    static final long STAMP_AFTER_MS = 90_000;
    /** The file is saved when the call ends; slow phones take a while. */
    static final long SAVED_BEFORE_MS = 5_000;
    static final long SAVED_AFTER_MS = 180_000;
    /** A file with no number or time in its name: saved right as the call ended. */
    static final long PLAIN_BEFORE_MS = 20_000;
    static final long PLAIN_AFTER_MS = 60_000;

    /** When nothing fits exactly: how far a recording's length, or the minute in its name, may be from the call's. */
    static final long SLACK_MS = 8_000;

    static final int NONE = 0;
    static final int PLAIN = 1;
    static final int CONTACT = 2;
    static final int NUMBER = 3;

    // 20261022021815, 20261022_021815 or 2026-10-22 02-18-15 (MIUI, OnePlus, Vivo).
    private static final Pattern LONG_STAMP = Pattern.compile(
        "(?<!\\d)(20\\d\\d)[-_]?(0[1-9]|1[0-2])[-_]?(0[1-9]|[12]\\d|3[01])[-_ T]?([01]\\d|2[0-3])[-_.:]?([0-5]\\d)[-_.:]?([0-5]\\d)(?!\\d)"
    );
    // 241005_101530 (Samsung).
    private static final Pattern SHORT_STAMP = Pattern.compile(
        "(?<!\\d)(\\d\\d)(0[1-9]|1[0-2])(0[1-9]|[12]\\d|3[01])[-_]?([01]\\d|2[0-3])([0-5]\\d)([0-5]\\d)(?!\\d)"
    );
    // OnePlus/OPPO: the number and the minute the call started, without seconds.
    private static final Pattern NUMBER_MINUTE_STAMP = Pattern.compile(
        "^\\+?([0-9]{10,15})-(\\d\\d)(0[1-9]|1[0-2])(0[1-9]|[12]\\d|3[01])([01]\\d|2[0-3])([0-5]\\d)$"
    );
    private static final Pattern DIGITS = Pattern.compile("\\d+");

    private RecordingMatch() {}

    /** What a recording's file name says: the time in it (or 0) and the phone numbers in it. */
    static final class Name {

        final long stampMs;
        final List<String> numbers;
        final boolean startMinute;

        Name(long stampMs, List<String> numbers, boolean startMinute) {
            this.stampMs = stampMs;
            this.numbers = numbers;
            this.startMinute = startMinute;
        }

        boolean matchesStartMinute(long startedMs, String number) {
            return matchesStartMinute(startedMs, number, 0);
        }

        /** The call started in the name's minute, or at most {@code slackMs} outside it. */
        boolean matchesStartMinute(long startedMs, String number, long slackMs) {
            return startMinute && number != null && stampMs > 0 && startedMs >= stampMs - slackMs && startedMs - stampMs < 60_000 + slackMs
                && CaptureRules.samePhone(numbers.get(0), number);
        }
    }

    static Name read(String fileName, TimeZone zone) {
        String base = fileName == null ? "" : fileName.replaceFirst("\\.[A-Za-z0-9]{1,5}$", "");
        Matcher minute = NUMBER_MINUTE_STAMP.matcher(base);
        if (minute.matches()) {
            long stamp = clock(zone, 2000 + Integer.parseInt(minute.group(2)), minute, 3, 0);
            return new Name(stamp, java.util.Collections.singletonList(minute.group(1)), true);
        }

        long stamp = 0;
        Matcher found = LONG_STAMP.matcher(base);
        if (found.find()) {
            stamp = clock(zone, Integer.parseInt(found.group(1)), found);
            base = base.substring(0, found.start()) + " " + base.substring(found.end());
        } else {
            found = SHORT_STAMP.matcher(base);
            if (found.find()) {
                stamp = clock(zone, 2000 + Integer.parseInt(found.group(1)), found);
                base = base.substring(0, found.start()) + " " + base.substring(found.end());
            }
        }
        List<String> numbers = new ArrayList<>();
        Matcher digits = DIGITS.matcher(base);
        while (digits.find()) if (digits.group().length() >= 7) numbers.add(digits.group());
        return new Name(stamp, numbers, false);
    }

    private static long clock(TimeZone zone, int year, Matcher found) {
        return clock(zone, year, found, 2, Integer.parseInt(found.group(6)));
    }

    private static long clock(TimeZone zone, int year, Matcher found, int monthGroup, int seconds) {
        Calendar calendar = Calendar.getInstance(zone, Locale.ROOT);
        calendar.clear();
        calendar.setLenient(false);
        calendar.set(
            year,
            Integer.parseInt(found.group(monthGroup)) - 1,
            Integer.parseInt(found.group(monthGroup + 1)),
            Integer.parseInt(found.group(monthGroup + 2)),
            Integer.parseInt(found.group(monthGroup + 3)),
            seconds
        );
        try { return calendar.getTimeInMillis(); } catch (IllegalArgumentException invalid) { return 0; }
    }

    /** True when a number in a file name is this lead's (the last ten digits, or all of a shorter one). */
    static boolean sameNumber(String inName, String key) {
        if (inName == null || key == null || key.length() < 7) return false;
        int n = Math.min(10, Math.min(inName.length(), key.length()));
        if (n < 7) return false;
        return inName.substring(inName.length() - n).equals(key.substring(key.length() - n));
    }

    /**
     * How well one recording fits the call: NONE, PLAIN, CONTACT or NUMBER.
     * {@code key} is the lead's number or a legacy last-ten-digit key; times are in ms.
     */
    static int fit(JSONObject item, String key, long startedMs, long seconds, TimeZone zone) {
        return fit(item, key, startedMs, seconds, zone, false);
    }

    /** Whether a file saved then could be this call's recording at all; its name and length still decide. */
    static boolean savedNear(long savedMs, long startedMs, long seconds) {
        long endedMs = startedMs + Math.max(0, seconds) * 1000L;
        return savedMs >= Math.min(startedMs - SAVED_BEFORE_MS, endedMs - PLAIN_BEFORE_MS)
            && savedMs <= endedMs + Math.max(SAVED_AFTER_MS, PLAIN_AFTER_MS);
    }

    /** {@link #fit}, with the length and the name's minute up to {@link #SLACK_MS} off: only for a call no file fits exactly. */
    static int nearFit(JSONObject item, String key, long startedMs, long seconds, TimeZone zone) {
        return fit(item, key, startedMs, seconds, zone, true);
    }

    private static int fit(JSONObject item, String key, long startedMs, long seconds, TimeZone zone, boolean near) {
        if (item == null || !item.optBoolean("supported", true)) return NONE;
        long endedMs = startedMs + Math.max(0, seconds) * 1000L;
        long saved = item.optLong("addedMs");
        // Most files are of other calls: their saving time alone says so, before any name is read.
        if (!savedNear(saved, startedMs, seconds)) return NONE;
        // Unknown duration cannot prove a match; a short ring-only file must never pass.
        long audio = item.optLong("durationMs");
        if (!(near ? lengthNear(audio, seconds * 1000L) : lengthFits(audio, seconds * 1000L))) return NONE;
        Name name = read(item.optString("name"), zone);
        boolean savedFits = saved >= startedMs - SAVED_BEFORE_MS && saved <= endedMs + SAVED_AFTER_MS;
        if (name.startMinute) {
            return name.matchesStartMinute(startedMs, key, near ? SLACK_MS : 0) && savedFits ? NUMBER : NONE;
        }
        boolean stampFits = name.stampMs > 0 && name.stampMs >= startedMs - STAMP_BEFORE_MS && name.stampMs <= startedMs + STAMP_AFTER_MS;
        boolean ours = false;
        for (String number : name.numbers) {
            if (sameNumber(number, key)) ours = true;
            else if (number.length() >= 10) return NONE;
        }
        if (ours) {
            if (name.stampMs > 0) return stampFits && savedFits ? NUMBER : NONE;
            return savedFits ? NUMBER : NONE;
        }
        if (name.stampMs > 0) return stampFits && savedFits ? CONTACT : NONE;
        boolean plainFits = saved >= endedMs - PLAIN_BEFORE_MS && saved <= endedMs + PLAIN_AFTER_MS;
        return plainFits ? PLAIN : NONE;
    }

    /**
     * The recording of this call among {@code items}, or null. Ones in
     * {@code used} belong to other calls. Multiple fitting files need a manual pick;
     * filename rank, recency and nearest duration never resolve ambiguity.
     */
    static JSONObject best(List<JSONObject> items, String key, long startedMs, long seconds, Set<String> used, TimeZone zone) {
        List<JSONObject> matches = candidates(items, key, startedMs, seconds, used, zone);
        return matches.size() == 1 ? matches.get(0) : null;
    }

    static boolean lengthFits(long audioMs, long talkMs) {
        return audioMs > 0 && talkMs > 0 && Math.abs(audioMs - talkMs) <= talkMs * 0.15;
    }

    /** {@link #lengthFits}, or at most {@link #SLACK_MS} off with at least half of the call in the file. */
    static boolean lengthNear(long audioMs, long talkMs) {
        if (lengthFits(audioMs, talkMs)) return true;
        return audioMs > 0 && talkMs > 0 && audioMs * 2 >= talkMs && Math.abs(audioMs - talkMs) <= SLACK_MS;
    }

    /**
     * Every plausible file, so callers can say "pick one" instead of guessing by rank or recency: the ones that
     * fit exactly, else the ones named after the lead's number that are a few seconds off.
     */
    static List<JSONObject> candidates(List<JSONObject> items, String key, long startedMs, long seconds, Set<String> used, TimeZone zone) {
        List<JSONObject> exact = fitting(items, key, startedMs, seconds, used, zone, false);
        if (!exact.isEmpty()) return exact;
        List<JSONObject> near = fitting(items, key, startedMs, seconds, used, zone, true);
        near.removeIf(item -> nearFit(item, key, startedMs, seconds, zone) != NUMBER);
        return near;
    }

    /** The files not in {@code used} that fit the call, exactly or ({@code near}) a few seconds off, each source once. */
    static List<JSONObject> fitting(List<JSONObject> items, String key, long startedMs, long seconds, Set<String> used, TimeZone zone, boolean near) {
        List<JSONObject> matches = new ArrayList<>();
        Set<String> sources = new java.util.HashSet<>();
        for (JSONObject item : items) {
            if (item == null || (used != null && used.contains(item.optString("source")))) continue;
            if (fit(item, key, startedMs, seconds, zone, near) == NONE) continue;
            if (sources.add(item.optString("source"))) matches.add(item);
        }
        return matches;
    }
}
