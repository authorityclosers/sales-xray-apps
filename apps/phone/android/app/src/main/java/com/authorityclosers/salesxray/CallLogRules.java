package com.authorityclosers.salesxray;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TimeZone;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * The plain rules of call logging (UX study item 5), kept free of Android so
 * they are tested on their own (org.json is a plain library in the tests):
 * which call-history rows are work calls with a lead, which were already
 * placed from the app, and which unknown numbers to offer "Save as lead?".
 */
final class CallLogRules {

    // android.provider.CallLog.Calls types.
    static final int INCOMING = 1;
    static final int OUTGOING = 2;
    static final int MISSED = 3;
    static final int REJECTED = 5;
    static final int BLOCKED = 6;
    /** Highest standard type (7 = answered on another device); anything above is an OEM's own code. */
    static final int LAST_STANDARD = 7;
    /** OnePlus/ColorOS writes Wi-Fi calls with its own types (Play session, 12 Dec 2026, OnePlus). */
    static final int ONEPLUS_WIFI_OUTGOING = 100;
    static final int ONEPLUS_WIFI_INCOMING = 101;

    /** A call placed from the app is the call-history row dialled within this window of it. */
    static final long IN_APP_BEFORE_MS = 15_000;
    static final long IN_APP_AFTER_MS = 120_000;
    /**
     * What logging's state says when the server did not answer a request with its data: "signed_out" (no session),
     * "refused" (the server does not take this app or this workspace: update the app, or open the company workspace),
     * "offline", or "error" (tried again). Logging stays on through all of them and goes on by itself.
     */
    static String failure(int code) {
        if (code == 401) return "signed_out";
        if (code == 403 || code == 404 || code == 410 || code == 426) return "refused";
        if (code <= 0) return "offline";
        return "error";
    }

    static final long IN_APP_KEEP_MS = 24L * 60 * 60 * 1000;
    /** An in-app call's row goes again until Sales Xray says it timed its dial, this long at most. */
    static final long IN_APP_RESEND_MS = 4L * 60 * 60 * 1000;

    private CallLogRules() {}

    /** Date alone is not a cursor: OEMs can write several rows in the same millisecond. */
    static boolean afterCursor(long date, long id, long cursorDate, long cursorId) {
        return date > cursorDate || (date == cursorDate && id > cursorId);
    }

    /** Only a live observed end can estimate ringing; reopening after reboot cannot. */
    static Long ringSeconds(long start, long end, long talk, boolean observedEnd) {
        if (!observedEnd || start <= 0 || end < start || talk < 0) return null;
        return Math.max(0, (end - start) / 1000 - talk);
    }

    static long startedMs(String iso) {
        if (iso == null) return 0;
        for (String pattern : new String[] { "yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", "yyyy-MM-dd'T'HH:mm:ss'Z'" }) {
            SimpleDateFormat format = new SimpleDateFormat(pattern, Locale.ROOT);
            format.setTimeZone(TimeZone.getTimeZone("UTC"));
            format.setLenient(false);
            java.text.ParsePosition at = new java.text.ParsePosition(0);
            Date date = format.parse(iso, at);
            if (date != null && at.getIndex() == iso.length()) return date.getTime();
        }
        return 0;
    }

    /**
     * A call-history type as one of Android's own. OnePlus/ColorOS writes Wi-Fi
     * calls as 100 (outgoing) and 101 (incoming) instead of 2 and 1 (Play
     * session, 12 Dec 2026, OnePlus: an app-placed Wi-Fi call showed "Not
     * confirmed"). Any other OEM type above 7 that has talk time is a completed
     * call, but its direction is not written anywhere: a call placed from the
     * app is ours, so it is outgoing; in the general history sync it could as
     * well be an incoming call, and a guess would send a wrong direction, so it
     * stays unknown there (as before). An app-placed call is still confirmed
     * through its pin (TrackedCallRules.measured). An unknown type with no talk
     * time is left as it is: nothing says it was a call at all. Standard types
     * (including 4 voicemail and 7 answered elsewhere) never change.
     */
    static int normalType(int type, long durationSeconds, boolean placedFromApp) {
        if (type == ONEPLUS_WIFI_OUTGOING) return OUTGOING;
        if (type == ONEPLUS_WIFI_INCOMING) return INCOMING;
        if (type > LAST_STANDARD && durationSeconds > 0 && placedFromApp) return OUTGOING;
        return type;
    }

    /** The way the call went, or null for rows that are not a call with someone (voicemail). */
    static String direction(int type) {
        switch (type) {
            case OUTGOING:
                return "outgoing";
            case INCOMING:
                return "incoming";
            case MISSED:
                return "missed";
            case REJECTED:
                return "rejected";
            case BLOCKED:
                return "blocked";
            default:
                return null;
        }
    }

    /**
     * Why a call placed from the app never connected (UX study item 6): the
     * after-call sheet pre-fills it. No SIM, no service or airplane mode is "no
     * network"; a declined or blocked row is "they cut the call"; a call that
     * rang its full time is "no answer"; anything else the seller answers.
     */
    static String missedResult(int type, boolean offline, boolean rangOut) {
        if (offline) return "no_network";
        if (type == REJECTED || type == BLOCKED) return "rejected";
        return rangOut ? "no_answer" : "unknown";
    }

    /**
     * The phone's family for the setup steps (UX study item 7), from Android's
     * maker and brand: Redmi and POCO are Xiaomi, iQOO is vivo.
     */
    static String family(String manufacturer, String brand) {
        String name = ((manufacturer == null ? "" : manufacturer) + " " + (brand == null ? "" : brand)).toLowerCase(Locale.ROOT);
        if (name.contains("xiaomi") || name.contains("redmi") || name.contains("poco")) return "xiaomi";
        if (name.contains("samsung")) return "samsung";
        if (name.contains("vivo") || name.contains("iqoo")) return "vivo";
        if (name.contains("realme")) return "realme";
        if (name.contains("oppo")) return "oppo";
        if (name.contains("oneplus")) return "oneplus";
        if (name.contains("huawei") || name.contains("honor")) return "huawei";
        return "other";
    }

    /** Brands that stop apps in the background unless "Autostart" is allowed for them. */
    static boolean hasAutostart(String family) {
        switch (family) {
            case "xiaomi":
            case "vivo":
            case "oppo":
            case "realme":
            case "oneplus":
            case "huawei":
                return true;
            default:
                return false;
        }
    }

    /** India time is UTC+5:30 all year. */
    private static final long IST_OFFSET_MS = (5 * 60 + 30) * 60_000L;

    /**
     * True when the call started inside the team's work hours (India time; days
     * 0 Monday to 6 Sunday, minutes from midnight). No days means no work
     * hours are set: every call counts. Outside them a call stays on the phone.
     */
    static boolean inWorkHours(long dateMs, int[] days, int startMinute, int endMinute) {
        if (days == null || days.length == 0) return true;
        long local = dateMs + IST_OFFSET_MS;
        long day = Math.floorDiv(local, 86_400_000L);
        int weekday = (int) Math.floorMod(day + 3, 7L); // 1 Jan 1970 was a Thursday
        int minute = (int) (Math.floorMod(local, 86_400_000L) / 60_000L);
        boolean workDay = false;
        for (int value : days) if (value == weekday) workDay = true;
        return workDay && minute >= startMinute && minute < endMinute;
    }

    /** "09:30" as minutes from midnight, or -1. */
    static int minutes(String clock) {
        if (clock == null || !clock.matches("\\d{2}:\\d{2}")) return -1;
        return Integer.parseInt(clock.substring(0, 2)) * 60 + Integer.parseInt(clock.substring(3));
    }

    /**
     * Worth asking "Save as lead?": a real phone number (not a short service
     * code), a call that connected or that they made and nobody took, and not
     * a number the seller marked "Not a lead".
     */
    static boolean worthSaving(String key, String direction, long seconds, String ignored) {
        if (key == null || key.length() < 8 || isIgnored(ignored, key)) return false;
        if ("missed".equals(direction)) return true;
        return ("outgoing".equals(direction) || "incoming".equals(direction)) && seconds > 0;
    }

    static boolean isIgnored(String ignored, String key) {
        return ignored != null && ("\n" + ignored + "\n").contains("\n" + key + "\n");
    }

    /** Adds a number to "Not a lead", keeping the newest {@code max}. */
    static String addIgnored(String ignored, String key, int max) {
        if (isIgnored(ignored, key)) return ignored;
        String all = ignored == null || ignored.isEmpty() ? key : ignored + "\n" + key;
        String[] lines = all.split("\n");
        int from = Math.max(0, lines.length - max);
        StringBuilder kept = new StringBuilder();
        for (int i = from; i < lines.length; i++) kept.append(i > from ? "\n" : "").append(lines[i]);
        return kept.toString();
    }

    /**
     * The unknown work numbers, newest first: adds this call (when {@code key}
     * is given) to its number, with a count of calls, drops numbers last seen
     * longer ago than {@code keepMs}, and keeps the newest {@code max}.
     */
    static JSONArray keepUnknown(
        JSONArray list,
        String number,
        String key,
        long dateMs,
        String direction,
        long seconds,
        long now,
        long keepMs,
        int max
    ) {
        List<JSONObject> items = new ArrayList<>();
        boolean merged = key == null;
        for (int i = 0; list != null && i < list.length(); i++) {
            JSONObject item = list.optJSONObject(i);
            if (item == null || now - item.optLong("lastMs") > keepMs) continue;
            if (!merged && key.equals(item.optString("key"))) {
                merged = true;
                try {
                    item.put("count", item.optInt("count", 1) + 1);
                    if (dateMs >= item.optLong("lastMs")) {
                        item.put("lastMs", dateMs).put("direction", direction).put("seconds", seconds).put("number", number);
                    }
                } catch (JSONException ignored) {
                    // Keys and values here are always valid.
                }
            }
            items.add(item);
        }
        if (!merged && now - dateMs <= keepMs) {
            try {
                items.add(
                    new JSONObject()
                        .put("number", number)
                        .put("key", key)
                        .put("lastMs", dateMs)
                        .put("direction", direction)
                        .put("seconds", seconds)
                        .put("count", 1)
                );
            } catch (JSONException ignored) {
                // Keys and values here are always valid.
            }
        }
        items.sort((a, b) -> Long.compare(b.optLong("lastMs"), a.optLong("lastMs")));
        JSONArray kept = new JSONArray();
        for (int i = 0; i < Math.min(max, items.size()); i++) kept.put(items.get(i));
        return kept;
    }

    static JSONArray dropUnknown(JSONArray list, String key) {
        JSONArray kept = new JSONArray();
        for (int i = 0; list != null && i < list.length(); i++) {
            JSONObject item = list.optJSONObject(i);
            if (item != null && !item.optString("key").equals(key)) kept.put(item);
        }
        return kept;
    }

    static String digits(String raw) {
        return raw == null ? "" : raw.replaceAll("\\D", "");
    }

    /** The last ten digits: +91, 0 and 91 prefixes don't matter. */
    static String key(String raw) {
        String digits = digits(raw);
        return digits.length() <= 10 ? digits : digits.substring(digits.length() - 10);
    }

    /**
     * True when the row is on the work SIM. An empty work SIM means every SIM; a
     * row that names no SIM is kept (it can only be a lead's number anyway).
     */
    static boolean onWorkSim(String account, String sim, String alt) {
        if (sim == null || sim.isEmpty() || account == null || account.isEmpty()) return true;
        return account.equals(sim) || (alt != null && !alt.isEmpty() && account.equals(alt));
    }

    /** One remembered in-app call, as a line: "<key>,<started ms>". */
    static String inAppLine(String number, long startedMs) {
        return key(number) + "," + startedMs;
    }

    /** Keeps the remembered in-app calls of the last day, newest 50, plus the new one. */
    static String keepInApp(String stored, String line, long now) {
        StringBuilder kept = new StringBuilder();
        String[] lines = stored == null || stored.isEmpty() ? new String[0] : stored.split("\n");
        for (int i = Math.max(0, lines.length - 49); i < lines.length; i++) {
            long started = startedOf(lines[i]);
            if (started <= 0 || now - started > IN_APP_KEEP_MS) continue;
            kept.append(lines[i]).append('\n');
        }
        return kept.append(line).toString();
    }

    /**
     * The in-app calls' rows to send again (orchestrator, 3 Nov 2026): each times its
     * Call-button dial on Sales Xray, which may log the dial only when the seller comes back
     * to the app. Those it says it timed ({@code timed}, log ids) and those older than
     * {@link #IN_APP_RESEND_MS} are dropped; each log id once, the newest row kept.
     */
    static JSONArray keepPending(JSONArray pending, List<JSONObject> added, JSONArray timed, long now) {
        Set<String> done = new HashSet<>();
        for (int i = 0; timed != null && i < timed.length(); i++) done.add(timed.optString(i));
        Map<String, JSONObject> kept = new LinkedHashMap<>();
        List<JSONObject> all = new ArrayList<>();
        for (int i = 0; pending != null && i < pending.length(); i++) {
            JSONObject item = pending.optJSONObject(i);
            if (item != null) all.add(item);
        }
        if (added != null) all.addAll(added);
        for (JSONObject item : all) {
            String id = item.optString("log_id");
            if (id.isEmpty() || done.contains(id)) continue;
            if (now - item.optLong("startedMs") > IN_APP_RESEND_MS) continue;
            kept.put(id, item);
        }
        JSONArray next = new JSONArray();
        for (JSONObject item : kept.values()) next.put(item);
        return next;
    }

    /** The row as Sales Xray takes it: without the phone's own note of when it started. */
    static JSONObject sendable(JSONObject pending) {
        JSONObject row = new JSONObject();
        try {
            for (String name : new String[] { "log_id", "number", "started_at", "duration_seconds", "direction" }) {
                if (pending.has(name)) row.put(name, pending.get(name));
            }
            row.put("in_app", true);
        } catch (JSONException ignored) {
            // Keys and values here are always valid.
        }
        return row;
    }

    /** True when this outgoing row is a call the seller placed from a lead in the app. */
    static boolean placedInApp(String stored, String key, long dateMs) {
        if (stored == null || key.isEmpty()) return false;
        for (String line : stored.split("\n")) {
            int comma = line.indexOf(',');
            if (comma <= 0 || !line.substring(0, comma).equals(key)) continue;
            long started = startedOf(line);
            if (dateMs >= started - IN_APP_BEFORE_MS && dateMs <= started + IN_APP_AFTER_MS) return true;
        }
        return false;
    }

    private static long startedOf(String line) {
        int comma = line.indexOf(',');
        if (comma <= 0) return -1;
        try {
            return Long.parseLong(line.substring(comma + 1).trim());
        } catch (NumberFormatException error) {
            return -1;
        }
    }

    /** A logged call looks for its recording this long after it ended, then shows none. */
    static final long LOOK_MS = 6L * 60 * 60 * 1000;
    /** Lead calls waiting to be analysed stay this long, newest {@link #QUEUE_MAX}. */
    static final long QUEUE_KEEP_MS = CaptureRules.KEEP_MS;
    static final int QUEUE_MAX = 40;

    /** A call whose recording is worth finding: someone talked. */
    static boolean wantsRecording(String direction, long seconds) {
        return seconds > 0 && ("outgoing".equals(direction) || "incoming".equals(direction));
    }

    /**
     * The connected calls Sales Xray put on a lead, from its answer to the phone
     * log ({log_id, lead_id, event_id} per call; older servers send none), with
     * what the phone sent for each row ({@code rows} by log id).
     */
    static List<JSONObject> waitingCalls(JSONArray answered, Map<String, JSONObject> rows) {
        List<JSONObject> waiting = new ArrayList<>();
        for (int i = 0; answered != null && i < answered.length(); i++) {
            JSONObject ref = answered.optJSONObject(i);
            if (ref == null) continue;
            JSONObject row = rows.get(ref.optString("log_id"));
            String event = ref.optString("event_id");
            String lead = ref.optString("lead_id");
            if (row == null || event.isEmpty() || lead.isEmpty()) continue;
            if (!wantsRecording(row.optString("direction"), row.optLong("seconds"))) continue;
            try {
                waiting.add(
                    new JSONObject()
                        .put("eventId", event)
                        .put("leadId", lead)
                        .put("logId", ref.optString("log_id"))
                        .put("key", row.optString("key"))
                        .put("startedMs", row.optLong("startedMs"))
                        .put("seconds", row.optLong("seconds"))
                        .put("direction", row.optString("direction"))
                );
            } catch (JSONException ignored) {
                // Keys and values here are always valid.
            }
        }
        return waiting;
    }

    /** Adds a logged lead call to the calls waiting for their recording (once per call event). */
    static JSONArray enqueue(JSONArray queue, JSONObject entry, long now) {
        String event = entry.optString("eventId");
        JSONArray next = new JSONArray();
        boolean known = false;
        for (int i = 0; queue != null && i < queue.length(); i++) {
            JSONObject item = queue.optJSONObject(i);
            if (item == null) continue;
            if (item.optString("eventId").equals(event)) known = true;
            next.put(item);
        }
        if (!known && !event.isEmpty()) next.put(entry);
        return keepQueue(next, now);
    }

    /** Newest first; calls older than {@link #QUEUE_KEEP_MS} are dropped. */
    static JSONArray keepQueue(JSONArray queue, long now) {
        List<JSONObject> items = new ArrayList<>();
        for (int i = 0; queue != null && i < queue.length(); i++) {
            JSONObject item = queue.optJSONObject(i);
            if (item != null && now - item.optLong("startedMs") <= QUEUE_KEEP_MS) items.add(item);
        }
        items.sort((a, b) -> Long.compare(b.optLong("startedMs"), a.optLong("startedMs")));
        JSONArray kept = new JSONArray();
        for (int i = 0; i < Math.min(QUEUE_MAX, items.size()); i++) kept.put(items.get(i));
        return kept;
    }

    static JSONArray dropQueued(JSONArray queue, String eventId) {
        JSONArray kept = new JSONArray();
        for (int i = 0; queue != null && i < queue.length(); i++) {
            JSONObject item = queue.optJSONObject(i);
            if (item != null && !item.optString("eventId").equals(eventId)) kept.put(item);
        }
        return kept;
    }

    /** Still worth looking for this call's recording. */
    static boolean stillLooking(JSONObject entry, long now) {
        if (entry.optJSONObject("recording") != null) return false;
        long ended = entry.optLong("startedMs") + entry.optLong("seconds") * 1000L;
        return now - ended < LOOK_MS;
    }

    /** A newline list keeping the newest {@code max} lines (recordings already used for a call). */
    static String remember(String lines, String line, int max) {
        return addIgnored(lines, line, max);
    }

    static boolean remembered(String lines, String line) {
        return isIgnored(lines, line);
    }

    /** "Sync now" may read the call history again at most this many days back. */
    static final int LOOK_BACK_DAYS = 365;
    /** The whole call history is read again at most this often, by itself (owner, 20 Nov 2026). */
    static final long DEEP_EVERY_MS = 24L * 60 * 60 * 1000;

    /**
     * Where a call-history look back starts. Normally a read starts right after
     * the last one ({@code since}). With {@code days} (1 to {@link #LOOK_BACK_DAYS})
     * it starts that far back instead, so lead calls read before their number was
     * a lead's, or before a failed send, go again (Sales Xray skips any it has);
     * but never before {@code floor}, when this logging started (calls made while
     * it was off are never sent). Sales Xray keeps every row however old (owner,
     * 20 Nov 2026: "every call, everything needs to be there"; no 7-day cap). A
     * look back never moves the next read's start: that stays after the newest row read.
     */
    static long lookBackFrom(long since, long floor, long now, int days) {
        if (days <= 0) return since;
        long back = Math.min(days, LOOK_BACK_DAYS) * 24L * 60 * 60 * 1000;
        return Math.min(since, Math.max(now - back, floor));
    }

    /**
     * Whether the daily read of the whole call history starts now: none running,
     * and none finished in the last day (or the clock went back).
     */
    static boolean deepDue(boolean running, long doneMs, long now) {
        if (running) return false;
        return doneMs <= 0 || now < doneMs || now - doneMs >= DEEP_EVERY_MS;
    }

    /**
     * After one read of a look back that started at {@code from}: where the next
     * read goes on from, or -1 when it is done (fewer rows than a read takes, or it
     * reached the last read's start). It goes on 1 ms before the last row read, so
     * rows sharing that millisecond are read again (Sales Xray skips any it has).
     */
    static long deepNext(long from, int rows, int maxRows, long lastRowMs, long since) {
        if (rows < maxRows || lastRowMs >= since) return -1;
        return Math.max(from + 1, lastRowMs - 1);
    }

    /** ISO 8601 in UTC, as Sales Xray reads times. */
    static String iso(long ms) {
        SimpleDateFormat format = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US);
        format.setTimeZone(TimeZone.getTimeZone("UTC"));
        return format.format(new Date(ms));
    }
}
