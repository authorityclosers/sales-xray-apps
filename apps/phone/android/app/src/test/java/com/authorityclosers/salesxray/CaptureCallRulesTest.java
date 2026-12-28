package com.authorityclosers.salesxray;

import static org.junit.Assert.*;

import java.util.*;
import org.json.JSONObject;
import org.junit.Test;

/** Recordings named after a contact reach their lead call through the call history (SX-AUTOUPLOAD, 25 Nov 2026). */
public class CaptureCallRulesTest {
    final TimeZone zone = TimeZone.getTimeZone("Asia/Kolkata");
    // 2026-11-25 14:30:00 IST
    final long start = 1795597200000L;
    final String lead = "+919800000001";

    JSONObject item(String name, long savedMs, long durationMs, String source) throws Exception {
        return new JSONObject().put("name", name).put("addedMs", savedMs).put("durationMs", durationMs).put("source", source);
    }

    @Test public void contactNamedRecordingTakesItsLeadCall() throws Exception {
        CaptureCallRules.Call call = new CaptureCallRules.Call(lead, start, 240);
        // Samsung and OnePlus name a saved contact's recording after the contact, with the call's time.
        JSONObject file = item("Rohan Deshmukh_20261125_143002.m4a", start + 242_000, 239_000, "media:a");
        Map<CaptureCallRules.Call, JSONObject> found = CaptureCallRules.match(List.of(call), List.of(file), new HashSet<>(), zone);
        assertSame(file, found.get(call));
    }

    @Test public void anotherNumbersRecordingNeverMatches() throws Exception {
        CaptureCallRules.Call call = new CaptureCallRules.Call(lead, start, 240);
        JSONObject other = item("9800000002_20261125_143002.m4a", start + 242_000, 239_000, "media:b");
        assertTrue(CaptureCallRules.match(List.of(call), List.of(other), new HashSet<>(), zone).isEmpty());
    }

    @Test public void contactNamedAtAnotherTimeNeverMatches() throws Exception {
        CaptureCallRules.Call call = new CaptureCallRules.Call(lead, start, 240);
        JSONObject earlier = item("Rohan Deshmukh_20261125_120000.m4a", start - 2 * 3_600_000L + 240_000, 240_000, "media:c");
        assertTrue(CaptureCallRules.match(List.of(call), List.of(earlier), new HashSet<>(), zone).isEmpty());
    }

    @Test public void plainNameNeedsItsLengthAndOnlyOneFit() throws Exception {
        CaptureCallRules.Call call = new CaptureCallRules.Call(lead, start, 240);
        JSONObject unknownLength = item("Recording 7.m4a", start + 241_000, 0, "media:d");
        assertTrue(CaptureCallRules.match(List.of(call), List.of(unknownLength), new HashSet<>(), zone).isEmpty());
        JSONObject known = item("Recording 7.m4a", start + 241_000, 238_000, "media:d");
        assertSame(known, CaptureCallRules.match(List.of(call), List.of(known), new HashSet<>(), zone).get(call));
        JSONObject twin = item("Recording 8.m4a", start + 245_000, 238_000, "media:e");
        assertTrue(CaptureCallRules.match(List.of(call), List.of(known, twin), new HashSet<>(), zone).isEmpty());
        assertTrue(CaptureCallRules.ambiguous(call, List.of(call), List.of(known, twin), new HashSet<>(), zone));
        assertFalse(CaptureCallRules.ambiguous(call, List.of(call), List.of(known), new HashSet<>(), zone));
        assertFalse(CaptureCallRules.ambiguous(call, List.of(call), List.of(unknownLength), new HashSet<>(), zone));
    }

    @Test public void aRecordingGoesToOneCallAndUsedOnesAreSkipped() throws Exception {
        CaptureCallRules.Call first = new CaptureCallRules.Call(lead, start, 240);
        JSONObject file = item("Rohan Deshmukh_20261125_143002.m4a", start + 242_000, 239_000, "media:a");
        Set<String> used = new HashSet<>(Set.of("media:a"));
        assertTrue(CaptureCallRules.match(List.of(first), List.of(file), used, zone).isEmpty());
        Set<String> fresh = new HashSet<>();
        CaptureCallRules.match(List.of(first), List.of(file), fresh, zone);
        assertTrue(fresh.contains("media:a"));
    }

    @Test public void candidatesAreConnectedSettledCallsInsideTheWindow() {
        long now = start + 600_000;
        assertTrue(CaptureCallRules.candidate(start, 240, start - 1, now, 15_000));
        assertFalse(CaptureCallRules.candidate(start, 0, start - 1, now, 15_000)); // not connected
        assertFalse(CaptureCallRules.candidate(start, 240, start + 1, now, 15_000)); // before uploads were on
        assertFalse(CaptureCallRules.candidate(start, 240, start - 1, start + 245_000, 15_000)); // not settled
        assertFalse(CaptureCallRules.candidate(start, 20_000, start - 1, now + 30_000_000, 15_000)); // over 4 hours
    }

    @Test public void onePlusWifiCallsMatchMinuteNamesFromAllRecordingSources() throws Exception {
        String[] minutes = {"2043", "2026", "2021"};
        long[] starts = {1797174807000L, 1797173766000L, 1797173519000L};
        long[] seconds = {99, 35, 93};
        String[] sources = {"media:", "tree:", "file:"};

        List<CaptureCallRules.Call> calls = new ArrayList<>();
        List<JSONObject> items = new ArrayList<>();
        for (int i = 0; i < starts.length; i++) {
            String number = CaptureRules.leadNumber("0" + keyNumber(), new org.json.JSONArray().put(lead));
            assertEquals(lead, number);
            assertTrue(CaptureCallRules.answered(100, seconds[i]));
            assertTrue(CaptureCallRules.candidate(starts[i], seconds[i], starts[2] - 1, starts[0] + 240_000, 15_000));
            calls.add(new CaptureCallRules.Call(number, starts[i], seconds[i], Integer.toString(i), 100));
            items.add(item(lead + "-261213" + minutes[i] + ".mp3", starts[i] + seconds[i] * 1000,
                seconds[i] * 1000, sources[i] + i));
        }
        Set<String> used = new HashSet<>();
        Map<CaptureCallRules.Call, JSONObject> matched = CaptureCallRules.match(calls, items, used, zone);
        assertEquals(3, matched.size());
        for (int i = 0; i < calls.size(); i++) assertSame(items.get(i), matched.get(calls.get(i)));
        assertTrue(CaptureCallRules.match(calls, items, used, zone).isEmpty());
        assertTrue(CaptureCallRules.answered(101, 35));
        assertTrue(CaptureCallRules.answered(CallLogRules.OUTGOING, 35));
        assertFalse(CaptureCallRules.answered(100, 0));
        assertFalse(CaptureCallRules.answered(CallLogRules.MISSED, 35));
    }

    @Test public void onePlusMinuteDoesNotMatchAnAdjacentRedialOrAnotherCountry() throws Exception {
        long stamp = 1797174807000L;
        JSONObject file = item(lead + "-2612132043.mp3", stamp + 100_000, 99_000, "media:a");
        assertEquals(RecordingMatch.NUMBER, RecordingMatch.fit(file, keyNumber(), stamp, 99, zone));
        assertEquals(RecordingMatch.NONE, RecordingMatch.fit(file, "+44" + keyNumber(), stamp, 99, zone));
        assertEquals(RecordingMatch.NONE, RecordingMatch.fit(file, lead, stamp + 33_000, 99, zone));
        assertEquals(RecordingMatch.NONE, RecordingMatch.fit(file, lead, stamp, 10, zone));
        CaptureCallRules.Call a = new CaptureCallRules.Call(lead, stamp, 99);
        CaptureCallRules.Call b = new CaptureCallRules.Call(lead, stamp + 10_000, 99);
        assertTrue(CaptureCallRules.ambiguous(a, List.of(a, b), List.of(file), Set.of(), zone));
        assertTrue(CaptureCallRules.match(List.of(a, b), List.of(file), new HashSet<>(), zone).isEmpty());
    }

    private String keyNumber() { return lead.substring(3); }

    @Test public void aJobForTheSameCallCoversIt() throws Exception {
        List<JSONObject> jobs = List.of(new JSONObject().put("number", lead).put("stamp", start + 2_000));
        assertTrue(CaptureCallRules.covered(jobs, lead, start));
        assertFalse(CaptureCallRules.covered(jobs, lead, start + 10 * 60_000));
        assertFalse(CaptureCallRules.covered(jobs, "+919800000002", start));
        assertEquals("9800000001", CaptureCallRules.key(lead));
    }
    @Test public void differentLengthBackToBackCallsKeepTheirOwnFilesAndRejectRingOnly() throws Exception {
        CaptureCallRules.Call first = new CaptureCallRules.Call(lead, start, 60);
        CaptureCallRules.Call second = new CaptureCallRules.Call("+919800000002", start + 70_000, 120);
        JSONObject a = item("Recording 1.m4a", start + 61_000, 60_000, "media:a");
        JSONObject b = item("Recording 2.m4a", start + 191_000, 120_000, "media:b");
        JSONObject ring = item("Recording ring.m4a", start + 192_000, 3_000, "media:ring");
        Map<CaptureCallRules.Call, JSONObject> found = CaptureCallRules.match(List.of(first, second), List.of(a, ring, b), new HashSet<>(), zone);
        assertSame(a, found.get(first)); assertSame(b, found.get(second)); assertEquals(2, found.size());
    }

    @Test public void oneFilePlausibleForTwoCallsIsAmbiguousRegardlessOfOrder() throws Exception {
        CaptureCallRules.Call first = new CaptureCallRules.Call(lead, start, 60);
        CaptureCallRules.Call second = new CaptureCallRules.Call(lead, start + 10_000, 60);
        JSONObject file = item("9800000001.m4a", start + 71_000, 60_000, "media:a");
        assertTrue(CaptureCallRules.match(List.of(first, second), List.of(file), new HashSet<>(), zone).isEmpty());
        assertTrue(CaptureCallRules.match(List.of(second, first), List.of(file), new HashSet<>(), zone).isEmpty());
        assertTrue(CaptureCallRules.ambiguous(first, List.of(first, second), List.of(file), new HashSet<>(), zone));
        assertTrue(CaptureCallRules.ambiguous(second, List.of(second, first), List.of(file), new HashSet<>(), zone));
        assertFalse(CaptureCallRules.ambiguous(first, List.of(first, second), List.of(file), Set.of("media:a"), zone));
    }

    @Test public void aSecondShortCallToSameLeadIsNotCoveredByFirstCallLogJob() throws Exception {
        List<JSONObject> jobs = List.of(new JSONObject().put("number", lead).put("stamp", start).put("matched", "call_log"));
        assertTrue(CaptureCallRules.covered(jobs, lead, start));
        assertFalse(CaptureCallRules.covered(jobs, lead, start + 60_000));
    }

    @Test public void aShortCallsContactNamedRecordingAFewSecondsLongerIsTaken() throws Exception {
        CaptureCallRules.Call call = new CaptureCallRules.Call(lead, start, 10);
        JSONObject file = item("Rohan Deshmukh_20261125_143002.m4a", start + 17_000, 15_000, "media:a");
        assertSame(file, CaptureCallRules.match(List.of(call), List.of(), List.of(file), new HashSet<>(), zone).get(call));
        assertFalse(CaptureCallRules.ambiguous(call, List.of(call), List.of(), List.of(file), new HashSet<>(), zone));
        // No name and no time: only the seller can say whose it is.
        JSONObject plain = item("Recording 7.m4a", start + 17_000, 15_000, "media:b");
        assertTrue(CaptureCallRules.match(List.of(call), List.of(), List.of(plain), new HashSet<>(), zone).isEmpty());
        assertTrue(CaptureCallRules.ambiguous(call, List.of(call), List.of(), List.of(plain), new HashSet<>(), zone));
    }

    @Test public void aRecordingThatCouldBeAPersonalCallsIsNeverTaken() throws Exception {
        CaptureCallRules.Call call = new CaptureCallRules.Call(lead, start, 10);
        // Fifteen seconds after the lead call, a call with someone who is no lead; only its recording was saved.
        CaptureCallRules.Call personal = new CaptureCallRules.Call("+919800000077", start + 25_000, 14);
        JSONObject theirs = item("Asha_20261125_143026.m4a", start + 40_000, 14_000, "media:p");
        assertTrue(CaptureCallRules.match(List.of(call), List.of(personal), List.of(theirs), new HashSet<>(), zone).isEmpty());
        assertFalse(CaptureCallRules.ambiguous(call, List.of(call), List.of(personal), List.of(theirs), new HashSet<>(), zone));
        // One that fits both exactly is a manual pick, never a guess.
        CaptureCallRules.Call twin = new CaptureCallRules.Call("+919800000077", start + 20_000, 60);
        CaptureCallRules.Call minute = new CaptureCallRules.Call(lead, start, 60);
        JSONObject either = item("Asha_20261125_143010.m4a", start + 75_000, 60_000, "media:q");
        assertTrue(CaptureCallRules.match(List.of(minute), List.of(twin), List.of(either), new HashSet<>(), zone).isEmpty());
        assertTrue(CaptureCallRules.ambiguous(minute, List.of(minute), List.of(twin), List.of(either), new HashSet<>(), zone));
    }

    @Test public void onlyFilesSavedAroundAWaitingCallAreOpened() {
        CaptureCallRules.Call monday = new CaptureCallRules.Call(lead, start, 60);
        CaptureCallRules.Call friday = new CaptureCallRules.Call(lead, start + 4 * 86_400_000L, 300);
        List<CaptureCallRules.Call> waiting = List.of(friday, monday);
        assertTrue(CaptureCallRules.savedNear(start + 62_000, waiting));
        assertTrue(CaptureCallRules.savedNear(start + 4 * 86_400_000L + 300_000 + RecordingMatch.SAVED_AFTER_MS, waiting));
        // Between the two, on a day with no waiting call.
        assertFalse(CaptureCallRules.savedNear(start + 2 * 86_400_000L, waiting));
        assertFalse(CaptureCallRules.savedNear(start - 60_000, waiting));
        assertFalse(CaptureCallRules.savedNear(start + 62_000, List.of()));
    }

    @Test(timeout = 20_000) public void twoWeeksOfCallsAndFilesAreMatchedQuickly() throws Exception {
        List<CaptureCallRules.Call> calls = new ArrayList<>(), others = new ArrayList<>();
        List<JSONObject> items = new ArrayList<>();
        java.text.SimpleDateFormat stamp = new java.text.SimpleDateFormat("yyyyMMddHHmmss", java.util.Locale.ROOT);
        stamp.setTimeZone(zone);
        for (int i = 0; i < 1400; i++) {
            long at = start - i * 600_000L;
            int seconds = 60 + i % 200;
            String number = String.format(java.util.Locale.ROOT, "+9198%08d", i);
            (i % 2 == 0 ? calls : others).add(new CaptureCallRules.Call(number, at, seconds));
            items.add(item(number.substring(3) + "(" + number.substring(3) + ")_" + stamp.format(new java.util.Date(at + 1_000)) + ".mp3", at + seconds * 1000L + 2_000, seconds * 1000L, "media:" + i));
        }
        assertEquals(700, CaptureCallRules.match(calls, others, items, new HashSet<>(), zone).size());
    }

    @Test public void aRedialKeepsItsOwnRecording() throws Exception {
        // Two short calls with one lead, seconds apart: each file fits its own call exactly and is close to the other's.
        CaptureCallRules.Call first = new CaptureCallRules.Call(lead, start, 10);
        CaptureCallRules.Call second = new CaptureCallRules.Call(lead, start + 20_000, 13);
        JSONObject a = item("Rohan_20261125_143001.m4a", start + 12_000, 10_000, "media:a");
        JSONObject b = item("Rohan_20261125_143021.m4a", start + 34_000, 13_000, "media:b");
        Map<CaptureCallRules.Call, JSONObject> found = CaptureCallRules.match(List.of(first, second), List.of(), List.of(a, b), new HashSet<>(), zone);
        assertSame(a, found.get(first));
        assertSame(b, found.get(second));
        // Without the first one's file, the second's is still the second's.
        found = CaptureCallRules.match(List.of(first, second), List.of(), List.of(b), new HashSet<>(), zone);
        assertNull(found.get(first));
        assertSame(b, found.get(second));
    }

}
