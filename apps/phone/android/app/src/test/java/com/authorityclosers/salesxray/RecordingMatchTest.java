package com.authorityclosers.salesxray;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.TimeZone;
import org.json.JSONObject;
import org.junit.Test;

/** Which phone recording belongs to a logged lead call (owner, 22 Oct: dialler calls get their recording). */
public class RecordingMatchTest {

    private static final TimeZone IST = TimeZone.getTimeZone("Asia/Kolkata");
    /** 22 Oct 2026 02:18:12 IST, the Redmi 13's 13 s call to the owner's OnePlus. */
    private static final long CALL = 1_792_615_692_000L;
    private static final String LEAD = "9000000556";

    private static JSONObject item(String name, long addedMs) throws Exception {
        return new JSONObject().put("source", "file:/sdcard/MIUI/sound_recorder/call_rec/" + name).put("name", name).put("addedMs", addedMs).put("supported", true).put("durationMs", 13_000);
    }

    @Test
    public void readsMiuisNumberAndClockFromTheFileName() {
        RecordingMatch.Name name = RecordingMatch.read("QA Test(00919000000556)_20261022021815.mp3", IST);
        assertEquals(CALL + 3_000, name.stampMs);
        assertEquals(Collections.singletonList("00919000000556"), name.numbers);
        RecordingMatch.Name samsung = RecordingMatch.read("Call recording Ravi Sharma_261022_021815.m4a", IST);
        assertEquals(CALL + 3_000, samsung.stampMs);
        assertEquals(0, samsung.numbers.size());
        assertEquals(0, RecordingMatch.read("Ravi.amr", IST).stampMs);
    }

    @Test
    public void theRedmiRecordingMatchesItsCall() throws Exception {
        JSONObject miui = item("QA Test(00919000000556)_20261022021815.mp3", CALL + 21_000);
        assertEquals(RecordingMatch.NUMBER, RecordingMatch.fit(miui, LEAD, CALL, 13, IST));
        assertSame(miui, RecordingMatch.best(Arrays.asList(miui), LEAD, CALL, 13, new HashSet<>(), IST));
    }

    @Test
    public void anotherNumberNeverMatchesEvenAtTheRightTime() throws Exception {
        JSONObject other = item("(00919000000557)_20261022021815.mp3", CALL + 21_000);
        assertEquals(RecordingMatch.NONE, RecordingMatch.fit(other, LEAD, CALL, 13, IST));
    }

    @Test
    public void theLeadsNumberAtAnotherTimeIsAnotherCall() throws Exception {
        // The same lead, called again an hour later.
        JSONObject later = item("(00919000000556)_20261022031815.mp3", CALL + 3_621_000);
        assertEquals(RecordingMatch.NONE, RecordingMatch.fit(later, LEAD, CALL, 13, IST));
        // Named after the number, no clock in the name: the time it was saved decides.
        assertEquals(RecordingMatch.NUMBER, RecordingMatch.fit(item("+919000000556.amr", CALL + 30_000), LEAD, CALL, 13, IST));
        assertEquals(RecordingMatch.NONE, RecordingMatch.fit(item("+919000000556.amr", CALL + 900_000), LEAD, CALL, 13, IST));
    }

    @Test
    public void aContactNamedFileNeedsBothClocksToFit() throws Exception {
        assertEquals(RecordingMatch.CONTACT, RecordingMatch.fit(item("Call recording Ravi_261022_021815.m4a", CALL + 20_000), LEAD, CALL, 13, IST));
        // Saved much later than the call ended: not this call.
        assertEquals(RecordingMatch.NONE, RecordingMatch.fit(item("Call recording Ravi_261022_021815.m4a", CALL + 600_000), LEAD, CALL, 13, IST));
    }

    @Test
    public void aPlainFileMatchesOnlyWhenSavedAsTheCallEndedAndAlone() throws Exception {
        JSONObject plain = item("Recording 7.m4a", CALL + 20_000);
        assertEquals(RecordingMatch.PLAIN, RecordingMatch.fit(plain, LEAD, CALL, 13, IST));
        assertEquals(RecordingMatch.NONE, RecordingMatch.fit(item("Recording 7.m4a", CALL + 200_000), LEAD, CALL, 13, IST));
        // Two plain files both fit: too close to tell, so neither.
        List<JSONObject> two = Arrays.asList(plain, item("Recording 8.m4a", CALL + 40_000));
        assertNull(RecordingMatch.best(two, LEAD, CALL, 13, new HashSet<>(), IST));
    }

    @Test
    public void twoPlausibleFilesNeedAPickAndAUsedOneIsSkipped() throws Exception {
        JSONObject plain = item("Recording 7.m4a", CALL + 20_000);
        JSONObject miui = item("(00919000000556)_20261022021815.mp3", CALL + 25_000);
        assertNull(RecordingMatch.best(Arrays.asList(plain, miui), LEAD, CALL, 13, new HashSet<>(), IST));
        HashSet<String> used = new HashSet<>(Collections.singletonList(miui.getString("source")));
        assertSame(plain, RecordingMatch.best(Arrays.asList(plain, miui), LEAD, CALL, 13, used, IST));
    }

    @Test
    public void aKnownLengthFarFromTheTalkTimeIsAnotherCall() throws Exception {
        JSONObject longer = item("(00919000000556).mp3", CALL + 20_000).put("durationMs", 300_000);
        assertEquals(RecordingMatch.NONE, RecordingMatch.fit(longer, LEAD, CALL, 13, IST));
        assertEquals(RecordingMatch.NUMBER, RecordingMatch.fit(longer.put("durationMs", 14_000), LEAD, CALL, 13, IST));
    }

    @Test
    public void unsupportedFilesAreNotOffered() throws Exception {
        assertEquals(RecordingMatch.NONE, RecordingMatch.fit(item("(00919000000556).mp3", CALL + 20_000).put("supported", false), LEAD, CALL, 13, IST));
    }
    @Test public void lengthWithinFifteenPercentAcceptedOutsideRejectedIncludingRingOnly() throws Exception {
        JSONObject file = item("+919000000556.amr", CALL + 101_000);
        for (long length : new long[] {85_000, 100_000, 115_000}) {
            assertEquals(RecordingMatch.NUMBER, RecordingMatch.fit(file.put("durationMs", length), LEAD, CALL, 100, IST));
        }
        for (long length : new long[] {0, 3_000, 84_999, 115_001}) {
            assertEquals(RecordingMatch.NONE, RecordingMatch.fit(file.put("durationMs", length), LEAD, CALL, 100, IST));
        }
    }

    @Test public void twoNamedCandidatesRequirePickEvenWithDifferentCloseness() throws Exception {
        JSONObject first = item("+919000000556.amr", CALL + 101_000).put("durationMs", 100_000);
        JSONObject second = item("+919000000556.wav", CALL + 102_000).put("durationMs", 110_000);
        assertNull(RecordingMatch.best(Arrays.asList(first, second), LEAD, CALL, 100, new HashSet<>(), IST));
        assertEquals(2, RecordingMatch.candidates(Arrays.asList(first, second), LEAD, CALL, 100, new HashSet<>(), IST).size());
    }

    @Test public void aShortCallTakesItsRecordingAFewSecondsOffWhenNothingFitsExactly() throws Exception {
        // A 9 s call whose recorder ran 15 s: 15% of 9 s is 1.4 s, so it never matched.
        JSONObject file = item("(00919000000556)_20261022021815.mp3", CALL + 18_000).put("durationMs", 15_000);
        assertEquals(RecordingMatch.NONE, RecordingMatch.fit(file, LEAD, CALL, 9, IST));
        assertEquals(RecordingMatch.NUMBER, RecordingMatch.nearFit(file, LEAD, CALL, 9, IST));
        assertSame(file, RecordingMatch.best(Arrays.asList(file), LEAD, CALL, 9, new HashSet<>(), IST));
        // One that fits exactly is the call's, whatever else is close.
        JSONObject exact = item("+919000000556.amr", CALL + 12_000).put("durationMs", 9_000);
        assertSame(exact, RecordingMatch.best(Arrays.asList(file, exact), LEAD, CALL, 9, new HashSet<>(), IST));
        // Two that are both a few seconds off need a pick, and more than 8 seconds is another call.
        JSONObject twin = item("+919000000556.wav", CALL + 14_000).put("durationMs", 14_000);
        assertNull(RecordingMatch.best(Arrays.asList(file, twin), LEAD, CALL, 9, new HashSet<>(), IST));
        assertNull(RecordingMatch.best(Arrays.asList(file.put("durationMs", 17_001)), LEAD, CALL, 9, new HashSet<>(), IST));
    }

    @Test public void aFewSecondsOffNeedsTheLeadsNumberAndMostOfTheCall() throws Exception {
        JSONObject contact = item("Call recording Ravi_261022_021815.m4a", CALL + 18_000).put("durationMs", 15_000);
        assertNull(RecordingMatch.best(Arrays.asList(contact), LEAD, CALL, 9, new HashSet<>(), IST));
        JSONObject ring = item("+919000000556.amr", CALL + 12_000).put("durationMs", 4_000);
        assertNull(RecordingMatch.best(Arrays.asList(ring), LEAD, CALL, 9, new HashSet<>(), IST));
        // A long call's 15% stays as it was.
        JSONObject longer = item("+919000000556.amr", CALL + 101_000).put("durationMs", 115_001);
        assertNull(RecordingMatch.best(Arrays.asList(longer), LEAD, CALL, 100, new HashSet<>(), IST));
    }

    @Test public void theMinuteInTheNameMayBeAFewSecondsAwayFromTheCallsStart() throws Exception {
        // The call history says 02:18:02; the recorder's clock was still in 02:17, or already in 02:19 for a later one.
        long started = CALL - 10_000;
        JSONObject before = item("+919000000556-2610220217.mp3", started + 14_000);
        assertEquals(RecordingMatch.NONE, RecordingMatch.fit(before, "+919000000556", started, 13, IST));
        assertSame(before, RecordingMatch.best(Arrays.asList(before), "+919000000556", started, 13, new HashSet<>(), IST));
        long late = started + 54_000;
        JSONObject after = item("+919000000556-2610220219.mp3", late + 14_000);
        assertSame(after, RecordingMatch.best(Arrays.asList(after), "+919000000556", late, 13, new HashSet<>(), IST));
        // Ten seconds outside the minute is another call.
        assertNull(RecordingMatch.best(Arrays.asList(before), "+919000000556", started + 8_000, 13, new HashSet<>(), IST));
    }

}
