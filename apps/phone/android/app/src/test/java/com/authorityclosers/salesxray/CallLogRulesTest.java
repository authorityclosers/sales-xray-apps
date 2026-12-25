package com.authorityclosers.salesxray;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.util.Arrays;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

/** UX study item 5: which call-history rows are work calls with a lead. */
public class CallLogRulesTest {

    @Test public void cursorWalksMoreThanOnePageWithIdenticalTimestamps() {
        long date = 1_800_000_000_000L;
        long lastId = -1;
        int taken = 0;
        for (int page = 0; page < 3; page++) {
            int rows = 0;
            for (long id = 1; id <= 1201 && rows < 600; id++) {
                if (!CallLogRules.afterCursor(date, id, date, lastId)) continue;
                lastId = id;
                rows++;
                taken++;
            }
        }
        assertEquals(1201, taken);
        assertFalse(CallLogRules.afterCursor(date, lastId, date, lastId));
        assertFalse(CallLogRules.afterCursor(date - 1, 9999, date, lastId));
        assertTrue(CallLogRules.afterCursor(date + 1, 1, date, lastId));
    }

    @Test public void replayRestoresCallTimeOnAndroid24WithoutJavaTime() {
        long time = 1_800_000_000_123L;
        assertEquals(time, CallLogRules.startedMs(CallLogRules.iso(time)));
        assertEquals(0, CallLogRules.startedMs("invalid"));
        assertEquals(0, CallLogRules.startedMs(null));
    }

    @Test public void ringingEstimateNeverUsesTimeSpentWaitingForReopenOrReboot() {
        long start = 1_800_000_000_000L;
        assertEquals(Long.valueOf(13), CallLogRules.ringSeconds(start, start + 85_000, 72, true));
        assertEquals(Long.valueOf(20), CallLogRules.ringSeconds(start, start + 20_000, 0, true));
        assertNull(CallLogRules.ringSeconds(start, start + 86_400_000, 72, false));
        assertNull(CallLogRules.ringSeconds(start, start - 1, 72, true));
        assertEquals(Long.valueOf(0), CallLogRules.ringSeconds(start, start + 2000, 3, true));
    }

    @Test
    public void everyKindOfCallWithSomeoneHasADirection() {
        assertEquals("incoming", CallLogRules.direction(1));
        assertEquals("outgoing", CallLogRules.direction(2));
        assertEquals("missed", CallLogRules.direction(3));
        assertEquals("rejected", CallLogRules.direction(5));
        assertEquals("blocked", CallLogRules.direction(6));
        // Voicemail and calls answered on another device are not calls with the lead.
        assertNull(CallLogRules.direction(4));
        assertNull(CallLogRules.direction(7));
    }

    @Test
    public void onePlusWifiCallTypesReadAsAndroidOwn() {
        // Play session, 12 Dec 2026, OnePlus: Wi-Fi calls are written as 100 and 101.
        assertEquals(CallLogRules.OUTGOING, CallLogRules.normalType(100, 30, true));
        assertEquals(CallLogRules.OUTGOING, CallLogRules.normalType(100, 0, false));
        assertEquals(CallLogRules.INCOMING, CallLogRules.normalType(101, 30, false));
        assertEquals(CallLogRules.INCOMING, CallLogRules.normalType(101, 0, true));
        assertEquals("outgoing", CallLogRules.direction(CallLogRules.normalType(100, 30, false)));
        assertEquals("incoming", CallLogRules.direction(CallLogRules.normalType(101, 30, false)));
    }

    @Test
    public void unknownOemTypeWithTalkTimeIsOutgoingOnlyWhenPlacedFromTheApp() {
        assertEquals(CallLogRules.OUTGOING, CallLogRules.normalType(150, 30, true));
        // The history sync can't tell which way it went: left unmapped, as before.
        assertEquals(150, CallLogRules.normalType(150, 30, false));
        assertNull(CallLogRules.direction(CallLogRules.normalType(150, 30, false)));
        // No talk time: nothing says it was a call.
        assertEquals(150, CallLogRules.normalType(150, 0, true));
        assertEquals(150, CallLogRules.normalType(150, 0, false));
    }

    @Test
    public void standardCallTypesNeverChange() {
        for (int type = 1; type <= 7; type++) {
            for (boolean app : new boolean[] { true, false }) {
                assertEquals(type, CallLogRules.normalType(type, 30, app));
                assertEquals(type, CallLogRules.normalType(type, 0, app));
            }
        }
        // Voicemail and calls answered on another device stay without a direction.
        assertNull(CallLogRules.direction(CallLogRules.normalType(4, 30, true)));
        assertNull(CallLogRules.direction(CallLogRules.normalType(7, 30, true)));
    }

    @Test
    public void numbersMatchOnTheirLastTenDigits() {
        assertEquals("9876543210", CallLogRules.key("+91 98765 43210"));
        assertEquals("9876543210", CallLogRules.key("098765-43210"));
        assertEquals("9876543210", CallLogRules.key("919876543210"));
        assertEquals("12345", CallLogRules.key("12345"));
        assertEquals("", CallLogRules.key(null));
    }

    @Test
    public void onlyTheWorkSimCounts() {
        assertTrue(CallLogRules.onWorkSim("8991-2", "", ""));
        assertTrue(CallLogRules.onWorkSim("8991-2", "8991-2", "3"));
        assertTrue(CallLogRules.onWorkSim("3", "8991-2", "3"));
        assertFalse(CallLogRules.onWorkSim("8991-1", "8991-2", "3"));
        assertFalse(CallLogRules.onWorkSim("1", "8991-2", ""));
        // A row that names no SIM is kept: it is a lead's number either way.
        assertTrue(CallLogRules.onWorkSim("", "8991-2", "3"));
        assertTrue(CallLogRules.onWorkSim(null, "8991-2", "3"));
    }

    @Test
    public void aCallPlacedFromTheAppIsNotLoggedTwice() {
        long now = 1_760_000_000_000L;
        String stored = CallLogRules.keepInApp("", CallLogRules.inAppLine("+91 98765 43210", now), now);
        assertTrue(CallLogRules.placedInApp(stored, "9876543210", now + 3_000));
        assertTrue(CallLogRules.placedInApp(stored, "9876543210", now - 10_000));
        // A later call to the same lead from the dialer is its own call.
        assertFalse(CallLogRules.placedInApp(stored, "9876543210", now + 10 * 60_000));
        assertFalse(CallLogRules.placedInApp(stored, "9123456789", now));
        assertFalse(CallLogRules.placedInApp(null, "9876543210", now));
    }

    @Test
    public void anInAppCallsRowGoesAgainUntilItTimedItsDial() throws Exception {
        // Orchestrator, 3 Nov 2026: the row times the app's own dial, which the page logs only
        // when the seller comes back, so it goes again until Sales Xray says it timed it.
        long now = 1_760_000_000_000L;
        JSONObject first = new JSONObject()
            .put("log_id", "701").put("number", "+919876543210").put("started_at", "x")
            .put("duration_seconds", 95).put("direction", "outgoing").put("in_app", true)
            .put("startedMs", now - 60_000);
        JSONObject second = new JSONObject(first.toString())
            .put("log_id", "702").put("startedMs", now - 30_000);
        JSONObject old = new JSONObject(first.toString())
            .put("log_id", "690").put("startedMs", now - CallLogRules.IN_APP_RESEND_MS - 1);
        JSONArray kept = CallLogRules.keepPending(
            new JSONArray().put(old).put(first),
            Arrays.asList(first, second),
            new JSONArray().put("701"),
            now
        );
        // 701 timed its dial, 690 is too old: only 702 goes again, once.
        assertEquals(1, kept.length());
        assertEquals("702", kept.getJSONObject(0).getString("log_id"));
        // Sent as Sales Xray takes it: the phone's own note of when it started stays here.
        JSONObject sent = CallLogRules.sendable(kept.getJSONObject(0));
        assertTrue(sent.getBoolean("in_app"));
        assertFalse(sent.has("startedMs"));
        assertEquals(95, sent.getInt("duration_seconds"));
    }

    @Test
    public void rememberedCallsLastADayAndStaySmall() {
        long now = 1_760_000_000_000L;
        String stored = "";
        for (int i = 0; i < 80; i++) stored = CallLogRules.keepInApp(stored, CallLogRules.inAppLine("98765432" + (10 + i), now + i), now + i);
        assertEquals(50, stored.split("\n").length);
        String later = CallLogRules.keepInApp(stored, CallLogRules.inAppLine("9123456789", now + 25L * 3600_000), now + 25L * 3600_000);
        assertEquals(1, later.split("\n").length);
        assertTrue(CallLogRules.keepInApp("junk\n,5", "9876543210,1", now).endsWith("9876543210,1"));
    }

    @Test
    public void aCallThatNeverConnectedSaysWhy() {
        // No SIM, no service or airplane mode wins over everything else.
        assertEquals("no_network", CallLogRules.missedResult(2, true, true));
        assertEquals("no_network", CallLogRules.missedResult(5, true, false));
        // Declined or blocked: "Cut the call".
        assertEquals("rejected", CallLogRules.missedResult(5, false, false));
        assertEquals("rejected", CallLogRules.missedResult(6, false, true));
        assertEquals("no_answer", CallLogRules.missedResult(2, false, true));
        assertEquals("unknown", CallLogRules.missedResult(2, false, false));
    }

    @Test
    public void phonesAreGroupedForTheSetupSteps() {
        assertEquals("xiaomi", CallLogRules.family("Xiaomi", "Redmi"));
        assertEquals("xiaomi", CallLogRules.family("Xiaomi", "POCO"));
        assertEquals("samsung", CallLogRules.family("samsung", "samsung"));
        assertEquals("vivo", CallLogRules.family("vivo", "iQOO"));
        assertEquals("realme", CallLogRules.family("realme", "realme"));
        assertEquals("oppo", CallLogRules.family("OPPO", "OPPO"));
        assertEquals("other", CallLogRules.family("Google", "google"));
        assertEquals("other", CallLogRules.family(null, null));
        assertTrue(CallLogRules.hasAutostart("xiaomi"));
        assertTrue(CallLogRules.hasAutostart("vivo"));
        assertFalse(CallLogRules.hasAutostart("samsung"));
        assertFalse(CallLogRules.hasAutostart("other"));
    }

    @Test
    public void callsOutsideWorkHoursStayOnThePhone() {
        int[] monToSat = { 0, 1, 2, 3, 4, 5 };
        int start = CallLogRules.minutes("09:30");
        int end = CallLogRules.minutes("19:00");
        assertEquals(570, start);
        assertEquals(-1, CallLogRules.minutes("9:30"));
        // Monday 19 Oct 2026, 09:30 India time is 04:00 UTC.
        long mondayOpen = 1_792_382_400_000L;
        assertTrue(CallLogRules.inWorkHours(mondayOpen, monToSat, start, end));
        assertFalse(CallLogRules.inWorkHours(mondayOpen - 60_000, monToSat, start, end));
        assertTrue(CallLogRules.inWorkHours(mondayOpen + (9 * 60 + 29) * 60_000L, monToSat, start, end));
        assertFalse(CallLogRules.inWorkHours(mondayOpen + (9 * 60 + 30) * 60_000L, monToSat, start, end));
        // Sunday 18 Oct at the same hour is not a work day.
        assertFalse(CallLogRules.inWorkHours(mondayOpen - 86_400_000L, monToSat, start, end));
        // No work hours set: every call counts.
        assertTrue(CallLogRules.inWorkHours(mondayOpen - 86_400_000L, new int[0], start, end));
        assertTrue(CallLogRules.inWorkHours(mondayOpen - 86_400_000L, null, start, end));
    }

    @Test
    public void unknownWorkNumbersStayOnThePhoneToOfferSaveAsLead() throws Exception {
        long now = 1_792_382_400_000L;
        long day = 86_400_000L;
        assertTrue(CallLogRules.worthSaving("9123456789", "outgoing", 40, ""));
        assertTrue(CallLogRules.worthSaving("9123456789", "missed", 0, ""));
        assertFalse(CallLogRules.worthSaving("9123456789", "outgoing", 0, ""));
        assertFalse(CallLogRules.worthSaving("121", "incoming", 60, ""));
        assertFalse(CallLogRules.worthSaving("9123456789", "rejected", 0, ""));
        String ignored = CallLogRules.addIgnored("", "9123456789", 200);
        assertFalse(CallLogRules.worthSaving("9123456789", "incoming", 60, ignored));
        assertEquals(ignored, CallLogRules.addIgnored(ignored, "9123456789", 200));
        assertEquals("2\n3", CallLogRules.addIgnored("1\n2", "3", 2));

        JSONArray list = CallLogRules.keepUnknown(new JSONArray(), "+91 91234 56789", "9123456789", now - 3_600_000, "outgoing", 40, now, 7 * day, 30);
        list = CallLogRules.keepUnknown(list, "09123456789", "9123456789", now - 60_000, "missed", 0, now, 7 * day, 30);
        list = CallLogRules.keepUnknown(list, "9988776655", "9988776655", now - 8 * day, "incoming", 30, now, 7 * day, 30);
        assertEquals(1, list.length());
        assertEquals(2, list.getJSONObject(0).getInt("count"));
        assertEquals("missed", list.getJSONObject(0).getString("direction"));
        list = CallLogRules.keepUnknown(list, "9988776655", "9988776655", now - 2 * day, "incoming", 30, now, 7 * day, 30);
        assertEquals("9123456789", list.getJSONObject(0).getString("key"));
        assertEquals(2, list.length());
        // A week later both are gone.
        assertEquals(0, CallLogRules.keepUnknown(list, null, null, 0, null, 0, now + 7 * day, 7 * day, 30).length());
        assertEquals(1, CallLogRules.dropUnknown(list, "9123456789").length());
    }

    @Test
    public void timesGoOutInUtc() {
        assertEquals("2025-10-09T08:53:20.000Z", CallLogRules.iso(1_760_000_000_000L));
    }

    @Test
    public void syncNowLooksBackOnlyWhileLoggingWasOnAndAsFarAsAsked() {
        long day = 24L * 60 * 60 * 1000;
        long now = 1_800_000_000_000L;
        long since = now - 600_000;
        long floor = now - 30 * day;
        // No days: right after the last read, as every sync.
        assertEquals(since, CallLogRules.lookBackFrom(since, floor, now, 0));
        assertEquals(since, CallLogRules.lookBackFrom(since, floor, now, -3));
        assertEquals(now - 3 * day, CallLogRules.lookBackFrom(since, floor, now, 3));
        // Sales Xray keeps every row (owner, 20 Nov 2026): 14 asked is 14 days, up to the floor.
        assertEquals(now - 14 * day, CallLogRules.lookBackFrom(since, floor, now, 14));
        assertEquals(floor, CallLogRules.lookBackFrom(since, floor, now, 400));
        // A floor at 0 (the whole history): at most LOOK_BACK_DAYS asked.
        assertEquals(now - 365 * day, CallLogRules.lookBackFrom(since, 0, now, 400));
        assertEquals(now - 200 * day, CallLogRules.lookBackFrom(since, 0, now, 200));
        // Logging was turned on two days ago: calls before that are never read.
        assertEquals(now - 2 * day, CallLogRules.lookBackFrom(since, now - 2 * day, now, 14));
        // A look back never starts after the last read.
        assertEquals(since, CallLogRules.lookBackFrom(since, now, now, 14));
        long behind = now - 20 * day;
        assertEquals(behind, CallLogRules.lookBackFrom(behind, floor, now, 14));
    }

    @Test
    public void theWholeCallHistoryIsReadAgainOnceADayInReadsThatGoOn() {
        long day = 24L * 60 * 60 * 1000;
        long now = 1_800_000_000_000L;
        // Never done, or done a day ago: due. Done an hour ago, or one running: not due.
        assertTrue(CallLogRules.deepDue(false, 0, now));
        assertTrue(CallLogRules.deepDue(false, now - day, now));
        assertFalse(CallLogRules.deepDue(false, now - day / 24, now));
        assertFalse(CallLogRules.deepDue(true, 0, now));
        assertTrue(CallLogRules.deepDue(false, now + day, now));
        long since = now - 600_000;
        // A read with fewer rows than it takes is the end of the history.
        assertEquals(-1, CallLogRules.deepNext(0, 120, 600, now - 30 * day, since));
        // A full read goes on just before its last row.
        long last = now - 90 * day;
        assertEquals(last - 1, CallLogRules.deepNext(0, 600, 600, last, since));
        // A full read that reached the last read's start is done.
        assertEquals(-1, CallLogRules.deepNext(0, 600, 600, since, since));
        // Never stuck: it always moves past where it started.
        assertEquals(last + 1, CallLogRules.deepNext(last, 600, 600, last, since));
    }

    @Test
    public void aRefusalIsToldFromASignOutAndAPoorConnection() {
        assertEquals("signed_out", CallLogRules.failure(401));
        for (int code : new int[] { 403, 404, 410, 426 }) assertEquals("refused", CallLogRules.failure(code));
        for (int code : new int[] { 0, -1 }) assertEquals("offline", CallLogRules.failure(code));
        for (int code : new int[] { 409, 422, 429, 500, 503 }) assertEquals("error", CallLogRules.failure(code));
    }

}
