package com.authorityclosers.salesxray;
import static org.junit.Assert.*;
import org.junit.Test;
import org.json.*;
import java.util.HashMap;
import java.util.Map;
import java.util.TimeZone;

public class CaptureRulesTest {
    final TimeZone zone = TimeZone.getTimeZone("UTC");
    final long stamp = 1793275200000L; // 2026-10-29 12:00 UTC
    JSONObject book() throws Exception {
        return new JSONObject().put("organisation_workspace", true).put("tenant_id", "fictional-workspace")
            .put("person_id", "fictional-seller").put("numbers", new JSONArray().put("+12025550123"));
    }
    // Redmi 13, 25 Nov 2026: "Uploads in 60 seconds", still waiting 33 minutes later. The upload job starts at once
    // and waits the Undo minute out itself; only a far-off due time (an old held call's) goes back to WorkManager.
    @Test public void theUndoMinuteIsWaitedOutInTheUploadJob() {
        long now = stamp;
        assertTrue(CaptureRules.waitInJob(now + CaptureRules.UNDO_MS, now));
        assertTrue(CaptureRules.waitInJob(now + CaptureRules.UNDO_MS + CaptureRules.UNDO_SLACK_MS, now));
        assertTrue(CaptureRules.waitInJob(now + 1, now));
        assertFalse(CaptureRules.waitInJob(now, now));
        assertFalse(CaptureRules.waitInJob(now - 1, now));
        assertFalse(CaptureRules.waitInJob(now + 3_600_000, now));
    }
    // A dialler that closes or tags its file after the match no longer parks the call for ever (REVIEW).
    @Test public void aRecordingFinishedAfterItsMatchStillGoes() {
        long saved = stamp, now = stamp + 120_000;
        assertEquals(CaptureRules.SOURCE_SAME, CaptureRules.sourceChange(1000, saved, 1000, saved, now));
        assertEquals(CaptureRules.SOURCE_FINISHED, CaptureRules.sourceChange(1000, saved, 1400, saved + 2000, now));
        assertEquals(CaptureRules.SOURCE_FINISHED, CaptureRules.sourceChange(1000, saved, 900, saved + 1000, now));
        assertEquals(CaptureRules.SOURCE_FINISHED, CaptureRules.sourceChange(1000, saved, 1000, saved + 1000, now));
        // Written to within the last SETTLE_MS: wait, then look again.
        assertEquals(CaptureRules.SOURCE_SETTLING, CaptureRules.sourceChange(1000, saved, 1400, now - 1000, now));
        // Emptied, or older than the file that was matched: another file, held for the seller as before.
        assertEquals(CaptureRules.SOURCE_CHANGED, CaptureRules.sourceChange(1000, saved, 0, saved + 2000, now));
        assertEquals(CaptureRules.SOURCE_CHANGED, CaptureRules.sourceChange(1000, saved, 1000, saved - 1000, now));
    }
    // A held call's own notice stops promising an upload in 60 seconds and says what it waits for.
    @Test public void aHeldCallsNoticeSaysWhy() {
        String[] words = CaptureRules.heldNotice(CaptureRules.PROFILE, "Asha Fixture", false);
        assertEquals("Call with Asha Fixture not uploaded yet", words[0]);
        assertTrue(words[1], words[1].contains("Complete your profile"));
        assertEquals("Call with Asha Fixture not uploaded yet", CaptureRules.heldNotice(CaptureRules.REVIEW, "Asha Fixture", false)[0]);
        assertNull(CaptureRules.heldNotice(CaptureRules.OFF, "Asha Fixture", true));
    }
    @Test public void oemPatternsRequireNumberAndClock() throws Exception {
        for (String name : new String[] {
            "Call recording 12025550123_261029120000.mp3", // MIUI compact
            "Call recording 12025550123_261029_120000.m4a", // Samsung
            "12025550123_20261029120000.amr", // Oxygen
            "Call_12025550123_2026-10-29_12-00-00.m4a", // realme/OPlus
        }) {
            assertEquals(name, stamp, RecordingMatch.read(name, zone).stampMs);
            assertEquals(name, "+12025550123", CaptureRules.number(name, stamp + 20000, stamp + 120000, stamp - 1, zone, book()));
        }
    }
    @Test public void personalUnknownAndNameOnlyCallsNeverMatch() throws Exception {
        for (String name : new String[] {"12025550124_261029120000.mp3", "Alex Example_261029120000.mp3", "12025550123.mp3", "12025550123_12025550124_261029120000.mp3"})
            assertNull(CaptureRules.number(name, stamp + 20000, stamp + 120000, stamp - 1, zone, book()));
        assertNull(CaptureRules.number("12025550123_261029120000.mp3", stamp + 20000, stamp + 120000, stamp + 1, zone, book()));
    }
    @Test public void invalidDatesAndStillWritingFilesAreIgnored() throws Exception {
        assertEquals(0, RecordingMatch.read("12025550123_260230120000.mp3", zone).stampMs);
        assertNull(CaptureRules.number("12025550123_261029120000.mp3", stamp + 20000, stamp + 30000, stamp - 1, zone, book()));
    }
    @Test public void aRecordingStillForFifteenSecondsIsTakenRightAfterTheCall() throws Exception {
        // Fast upload, 18 Nov 2026: 15 s still after the call ends, not a whole minute.
        String name = "12025550123_261029120000.mp3";
        long saved = stamp + 20000;
        assertNull(CaptureRules.number(name, saved, saved + CaptureRules.SETTLE_MS - 1, stamp - 1, zone, book()));
        assertEquals("+12025550123", CaptureRules.number(name, saved, saved + CaptureRules.SETTLE_MS, stamp - 1, zone, book()));
        assertTrue(CaptureRules.SETTLE_MS < CaptureRules.UNDO_MS);
    }
    @Test public void duringACallOnlyAFullMinuteStillCounts() {
        long saved = stamp;
        assertTrue(CaptureRules.settled(saved, saved + CaptureRules.SETTLE_MS, false));
        assertFalse(CaptureRules.settled(saved, saved + CaptureRules.SETTLE_MS, true));
        assertTrue(CaptureRules.settled(saved, saved + CaptureRules.UNDO_MS, true));
        assertFalse(CaptureRules.settled(saved, saved + 1000, false));
    }
    @Test public void phoneAndVoipCallModesAreCalls() {
        // AudioManager: NORMAL 0, RINGTONE 1, IN_CALL 2, IN_COMMUNICATION 3, CALL_SCREENING 4.
        assertFalse(CaptureRules.inCall(0));
        assertFalse(CaptureRules.inCall(1));
        assertTrue(CaptureRules.inCall(2));
        assertTrue(CaptureRules.inCall(3));
        assertTrue(CaptureRules.inCall(4));
    }
    @Test public void consentFailsClosed() throws Exception {
        String hash = String.join("", java.util.Collections.nCopies(64, "a"));
        assertFalse(CaptureRules.consent(null, hash));
        JSONObject on = new JSONObject().put("state", "on").put("can_start", true).put("terms_sha256", hash);
        assertTrue(CaptureRules.consent(on, hash));
        assertFalse(CaptureRules.consent(on, hash.replace('a', 'b')));
        assertFalse(CaptureRules.consent(on.put("can_start", false), hash));
        assertFalse(CaptureRules.consent(on.put("can_start", true).put("state", "off"), hash));
    }
    @Test public void retryUsesSameIdentityAndWorkspaceChangeUsesAnother() {
        assertEquals(CaptureRules.id("workspace:seller", "12025550123", stamp), CaptureRules.id("workspace:seller", "12025550123", stamp));
        assertNotEquals(CaptureRules.id("workspace:seller", "12025550123", stamp), CaptureRules.id("other:seller", "12025550123", stamp));
    }
    // A recording shared from the Phone app (ShareIn) carries the call history's number, held to the same rule.
    @Test public void aSharedCallsNumberIsExactlyOneLead() throws Exception {
        JSONArray numbers = book().getJSONArray("numbers");
        assertEquals("+12025550123", CaptureRules.leadNumber("+1 202-555-0123", numbers));
        assertEquals("+12025550123", CaptureRules.leadNumber("0012025550123", numbers));
        assertNull(CaptureRules.leadNumber("5550123", numbers));
        assertNull(CaptureRules.leadNumber("+12025550124", numbers));
        assertNull(CaptureRules.leadNumber(null, numbers));
        assertNull(CaptureRules.leadNumber("+12025550123", null));
        // Two leads with the same number: neither.
        assertNull(CaptureRules.leadNumber("+12025550123", new JSONArray().put("+12025550123").put("0012025550123")));
    }
    // Phone QA, 3 Nov 2026: the lead held Jio care's toll-free line as +91 1800…, which never connects,
    // and the call history and the recording's name hold it without +91. Fictional digits.
    @Test public void indianTollFreeNumbersMatchTheirPlus91SpellingAndDialWithoutIt() {
        assertTrue(CaptureRules.samePhone("18001230000", "+9118001230000"));
        assertTrue(CaptureRules.samePhone("+9118001230000", "18001230000"));
        assertTrue(CaptureRules.samePhone("1860123000", "+911860123000"));
        assertFalse(CaptureRules.samePhone("18001230000", "+9118001230001"));
        assertFalse(CaptureRules.samePhone("18001230000", "+118001230000"));
        assertEquals("18001230000", CaptureRules.dialable("+91 1800 123 0000"));
        assertEquals("+919800012345", CaptureRules.dialable("+919800012345"));
        assertEquals("18001230000", CaptureRules.dialable("18001230000"));
        assertEquals("", CaptureRules.dialable(null));
    }
    @Test public void internationalNumbersNeverMatchBySuffixAlone() {
        assertFalse(CaptureRules.samePhone("442025550123", "+12025550123"));
        assertTrue(CaptureRules.samePhone("0012025550123", "+12025550123"));
        assertFalse(CaptureRules.samePhone("2025550123", "+12025550123"));
    }
    @Test public void corporateProofIsRequired() throws Exception {
        assertEquals("", CaptureRules.identity(new JSONObject().put("person_id", "fictional-seller")));
        assertFalse(CaptureRules.identity(book()).isEmpty());
    }
    // Real-call test on the Redmi 13, 30 Oct 2026: each refusal below lost a call silently.
    static final String PROFILE_WORDS = "Complete your Sales Xray contact profile to continue.";
    static final String ALLOWANCE_WORDS = "Your current free call allowance has been used.";
    @Test public void profileRefusalHoldsInsteadOfTurningUploadsOff() {
        assertEquals(CaptureRules.PROFILE, CaptureRules.refusal(403, PROFILE_WORDS, false, null));
        assertEquals(CaptureRules.PROFILE, CaptureRules.refusal(403, PROFILE_WORDS, null, null));
        assertEquals(CaptureRules.PROFILE, CaptureRules.refusal(403, "", false, null));
        // Finished the profile in between: go again at once.
        assertEquals(CaptureRules.RETRY, CaptureRules.refusal(403, PROFILE_WORDS, true, null));
        assertEquals(CaptureRules.ACCESS, CaptureRules.refusal(403, "Choose a workspace you belong to.", true, null));
        assertFalse(CaptureRules.stops(CaptureRules.PROFILE));
        assertFalse(CaptureRules.stops(CaptureRules.ACCESS));
        assertTrue(CaptureRules.recoverable(CaptureRules.PROFILE));
    }
    @Test public void allowanceRefusalHoldsAndRetriesOnceMinutesExist() {
        assertEquals(CaptureRules.ALLOWANCE, CaptureRules.refusal(409, ALLOWANCE_WORDS, null, false));
        assertEquals(CaptureRules.ALLOWANCE, CaptureRules.refusal(409, ALLOWANCE_WORDS, null, null));
        assertEquals(CaptureRules.ALLOWANCE, CaptureRules.refusal(409, "", null, false));
        assertEquals(CaptureRules.RETRY, CaptureRules.refusal(409, ALLOWANCE_WORDS, null, true));
        assertFalse(CaptureRules.stops(CaptureRules.ALLOWANCE));
        long now = stamp;
        assertFalse(CaptureRules.release(CaptureRules.ALLOWANCE, true, null, false, now - 1, now));
        assertFalse(CaptureRules.release(CaptureRules.ALLOWANCE, true, null, null, now - 1, now));
        assertTrue(CaptureRules.release(CaptureRules.ALLOWANCE, true, null, true, now - 1, now));
        assertTrue(CaptureRules.release(CaptureRules.PROFILE, true, true, null, now - 1, now));
        assertFalse(CaptureRules.release(CaptureRules.PROFILE, true, false, null, now - 1, now));
    }
    @Test public void minutesLeftReadsTheAllowance() throws Exception {
        assertNull(CaptureRules.minutesLeft(null));
        assertNull(CaptureRules.minutesLeft(new JSONObject()));
        assertTrue(CaptureRules.minutesLeft(new JSONObject().put("available_seconds", 60)));
        assertFalse(CaptureRules.minutesLeft(new JSONObject().put("available_seconds", 0)));
        assertTrue(CaptureRules.minutesLeft(new JSONObject().put("available_seconds", 0).put("unlimited", true)));
    }
    @Test public void onlyConsentAndNoticesTurnUploadsOff() {
        assertEquals(CaptureRules.SIGNED_OUT, CaptureRules.refusal(401, "", null, null));
        // The server's standing-consent refusal holds the call (TERMS); the next scan reads the consent and only an
        // "off" there turns uploads off.
        assertEquals(CaptureRules.TERMS, CaptureRules.refusal(409, "Automatic analysis isn't on for you here. Tap Analyse this call.", null, true));
        assertEquals(CaptureRules.WORKSPACE, CaptureRules.refusal(409, "This call belongs to another workspace or seller.", null, true));
        for (int code : new int[] {500, 502, 503, 429, 408}) assertEquals(CaptureRules.RETRY, CaptureRules.refusal(code, "", null, null));
        assertEquals(CaptureRules.REVIEW, CaptureRules.refusal(422, "Choose an audio or video file up to 100 MB.", null, null));
        assertEquals(CaptureRules.REVIEW, CaptureRules.refusal(409, "The file changed.", null, true));
        for (String reason : CaptureRules.PRIORITY)
            assertEquals(reason, reason.equals(CaptureRules.CONSENT) || reason.equals(CaptureRules.NOTICES), CaptureRules.stops(reason));
        assertFalse(CaptureRules.recoverable(CaptureRules.REVIEW));
        assertFalse(CaptureRules.recoverable(CaptureRules.EXPIRED));
        // Never into another workspace; access refusals at most hourly.
        assertFalse(CaptureRules.release(CaptureRules.SIGNED_OUT, false, null, null, 0, stamp));
        assertTrue(CaptureRules.release(CaptureRules.SIGNED_OUT, true, null, null, stamp, stamp));
        assertFalse(CaptureRules.release(CaptureRules.ACCESS, true, null, null, stamp - 60_000, stamp));
        assertTrue(CaptureRules.release(CaptureRules.ACCESS, true, null, null, stamp - CaptureRules.ACCESS_RETRY_MS, stamp));
        assertFalse(CaptureRules.release(CaptureRules.REVIEW, true, true, true, 0, stamp));
    }
    @Test public void turningOnAgainOffersTheOffPeriodButNeverBeforeIt() {
        long now = stamp;
        assertEquals(now, CaptureRules.resumeSince(now - 3_600_000, now, false));
        assertEquals(now - 3_600_000, CaptureRules.resumeSince(now - 3_600_000, now, true));
        // Never more than the 3-day upload window, never without a recorded turn-off.
        assertEquals(now - CaptureRules.KEEP_MS, CaptureRules.resumeSince(now - 10 * CaptureRules.KEEP_MS, now, true));
        assertEquals(now, CaptureRules.resumeSince(0, now, true));
        assertEquals(now, CaptureRules.resumeSince(now + 5, now, true));
    }
    @Test public void healthNamesTheMostUrgentReason() {
        Map<String, Integer> held = new HashMap<>();
        long now = stamp;
        assertEquals("ok", CaptureRules.health(true, null, null, held, 0, now));
        assertEquals(CaptureRules.OFF, CaptureRules.health(false, null, null, held, 0, now));
        assertEquals(CaptureRules.CONSENT, CaptureRules.health(false, CaptureRules.CONSENT, null, held, 0, now));
        assertEquals(CaptureRules.SIGNED_OUT, CaptureRules.health(false, CaptureRules.SIGNED_OUT, null, held, 0, now));
        held.put(CaptureRules.ALLOWANCE, 2);
        assertEquals(CaptureRules.ALLOWANCE, CaptureRules.health(true, null, null, held, 0, now));
        held.put(CaptureRules.PROFILE, 1);
        assertEquals(CaptureRules.PROFILE, CaptureRules.health(true, null, null, held, 0, now));
        assertEquals(CaptureRules.SIGNED_OUT, CaptureRules.health(true, null, CaptureRules.SIGNED_OUT, held, 0, now));
        held.clear();
        assertEquals(CaptureRules.NETWORK, CaptureRules.health(true, null, null, held, now - 60_000, now));
        assertEquals("ok", CaptureRules.health(true, null, null, held, now - CaptureRules.NETWORK_FRESH_MS, now));
        held.put(CaptureRules.OFF, 3);
        assertEquals("ok", CaptureRules.health(true, null, null, held, 0, now));
    }
    @Test public void noticesSayWhyAndOpenTheFix() {
        assertEquals("/settings/profile", CaptureRules.attention(CaptureRules.PROFILE, 1, false)[2]);
        assertTrue(CaptureRules.attention(CaptureRules.PROFILE, 1, false)[1].startsWith("1 lead call waits"));
        assertTrue(CaptureRules.attention(CaptureRules.ALLOWANCE, 3, false)[1].contains("3 lead calls wait"));
        assertTrue(CaptureRules.attention(CaptureRules.ALLOWANCE, 3, false)[1].contains("by themselves"));
        assertEquals("/settings/privacy#calls-setup", CaptureRules.attention(CaptureRules.NETWORK, 1, false)[2]);
        assertTrue(CaptureRules.attention(CaptureRules.SIGNED_OUT, 0, true)[1].contains("turn uploads on"));
        assertTrue(CaptureRules.attention(CaptureRules.SIGNED_OUT, 2, false)[1].contains("by themselves"));
        for (String reason : CaptureRules.PRIORITY) {
            String[] words = CaptureRules.attention(reason, 1, false);
            assertTrue(reason, words[2].startsWith("/leads") || words[2].startsWith("/settings"));
            assertFalse(reason, words[0].isEmpty() || words[1].isEmpty());
        }
        assertTrue(CaptureRules.notifyAgain(0, 0, 1, stamp));
        assertFalse(CaptureRules.notifyAgain(stamp - 60_000, 1, 1, stamp));
        assertTrue(CaptureRules.notifyAgain(stamp - 60_000, 1, 2, stamp));
        assertTrue(CaptureRules.notifyAgain(stamp - CaptureRules.RENOTIFY_MS, 1, 1, stamp));
    }
    @Test public void uploadsUseAnyNetworkUnlessTheSellerPicksWifiOnly() {
        // Owner, bug 120 (3 Nov 2026): any network by default; Settings keeps Wi-Fi only.
        assertFalse(CaptureRules.WIFI_ONLY_DEFAULT);
    }
    @Test public void refusedRecordingsSayTheServersOwnReason() {
        assertEquals(CaptureRules.REFUSED_HOURS, CaptureRules.refused(409, "This call is outside work hours."));
        assertEquals(CaptureRules.REFUSED_EARLY, CaptureRules.refused(409, "This call was made before this lead was added."));
        assertEquals(CaptureRules.REFUSED_OTHER, CaptureRules.refused(409, "This number must match exactly one of your leads."));
        assertEquals(CaptureRules.REFUSED_OTHER, CaptureRules.refused(422, "This recording's number or time cannot be matched."));
        assertEquals(CaptureRules.REFUSED_OTHER, CaptureRules.refused(404, ""));
        // A later scan may take these: never remembered.
        assertNull(CaptureRules.refused(409, "This call belongs to another workspace or seller."));
        assertNull(CaptureRules.refused(500, "This call is outside work hours."));
        String[] hours = CaptureRules.refusedNotice(CaptureRules.REFUSED_HOURS, "+12025550123");
        assertEquals("Call with +12025550123 not uploaded", hours[0]);
        // The lead's name when the server gave it (Mac, 26 Nov 2026 01:45: the notice showed the number).
        assertEquals("Call with Rohan Test not uploaded", CaptureRules.refusedNotice(CaptureRules.REFUSED_HOURS, "Rohan Test")[0]);
        assertEquals("Call with a lead not uploaded", CaptureRules.refusedNotice(CaptureRules.REFUSED_HOURS, "")[0]);
        assertEquals("Recorded outside work hours.", hours[1]);
        assertEquals("Made before this lead was added.", CaptureRules.refusedNotice(CaptureRules.REFUSED_EARLY, "+12025550123")[1]);
        // Outside hours: one tap asks again. Before the lead: no tap that would be refused again; Calls offers it.
        assertEquals("Upload anyway", hours[2]);
        assertNull(CaptureRules.refusedNotice(CaptureRules.REFUSED_EARLY, "+12025550123")[2]);
        assertEquals("/analysis/calls", CaptureRules.refusedNotice(CaptureRules.REFUSED_EARLY, "+12025550123")[3]);
        assertTrue(MainActivity.opensInApp(CaptureRules.refusedNotice(CaptureRules.REFUSED_EARLY, "+12025550123")[3]));
        assertTrue(MainActivity.opensInApp(hours[3]));
        // One reason is never shown for another, and the rest stay silent.
        assertNull(CaptureRules.refusedNotice(CaptureRules.REFUSED_OTHER, "+12025550123"));
    }
    @Test public void uploadNoticesOpenTheirLead() {
        String lead = "00000000-0000-4000-8000-000000000001";
        assertEquals("/leads#lead=" + lead, CaptureRules.leadPath(lead));
        assertEquals("/leads", CaptureRules.leadPath(null));
        assertEquals("/leads", CaptureRules.leadPath(""));
        assertEquals("/leads", CaptureRules.leadPath(lead + "&call=1"));
    }
    @Test public void blockedBackgroundNetworkIsToldFromOffline() {
        assertEquals(CaptureRules.NET_OK, CaptureRules.netState(true, false, true));
        assertEquals(CaptureRules.NET_BLOCKED, CaptureRules.netState(true, true, false));
        assertEquals(CaptureRules.NET_BLOCKED, CaptureRules.netState(true, false, false));
        assertEquals(CaptureRules.NET_OFFLINE, CaptureRules.netState(false, false, false));
    }

    // SX-AUTOUPLOAD, production 16 Nov 2026: new upload terms (another AI provider) made every phone's standing
    // consent read as changed, and each phone turned its uploads off. New terms now hold calls and ask again.
    @Test public void newTermsHoldCallsAndOnlyTurningOffStopsUploads() throws Exception {
        String hash = "a".repeat(64), other = "b".repeat(64);
        JSONObject on = new JSONObject().put("state", "on").put("can_start", true).put("terms_sha256", hash);
        assertNull(CaptureRules.consentGap(on, hash));
        assertEquals(CaptureRules.TERMS, CaptureRules.consentGap(on, other));
        assertEquals(CaptureRules.TERMS, CaptureRules.consentGap(new JSONObject().put("state", "ask").put("can_start", false), hash));
        assertEquals(CaptureRules.TERMS, CaptureRules.consentGap(null, hash));
        assertEquals(CaptureRules.TERMS, CaptureRules.consentGap(on, ""));
        assertEquals(CaptureRules.CONSENT, CaptureRules.consentGap(new JSONObject().put("state", "off").put("can_start", false), hash));
        // AI level Off: the consent is on, but nothing can start.
        assertEquals(CaptureRules.CONSENT, CaptureRules.consentGap(new JSONObject().put("state", "on").put("can_start", false).put("terms_sha256", hash), hash));
        assertFalse(CaptureRules.stops(CaptureRules.TERMS));
        assertTrue(CaptureRules.stops(CaptureRules.CONSENT));
        assertTrue(CaptureRules.recoverable(CaptureRules.TERMS));
        assertTrue(CaptureRules.release(CaptureRules.TERMS, true, null, null, stamp, stamp + 1000));
        assertEquals(CaptureRules.TERMS, CaptureRules.health(true, null, CaptureRules.TERMS, new HashMap<>(), 0, stamp));
        String[] words = CaptureRules.attention(CaptureRules.TERMS, 2, false);
        assertTrue(words[1].startsWith("2 lead calls wait"));
        assertTrue(words[1].contains("by themselves"));
        assertEquals("/settings/privacy#automatic-call-uploads", words[2]);
        assertEquals(CaptureRules.CONSENT, CaptureScanRules.holdReason(CaptureRules.TERMS));
    }
    @Test public void wifiOnlyFallsBackToMobileAfterTwelveHours() {
        long queued = 1_800_000_000_000L;
        assertTrue(CaptureRules.waitingForWifi(true, false, queued, queued));
        assertTrue(CaptureRules.waitingForWifi(true, false, queued, queued + CaptureRules.WIFI_CAP_MS - 1));
        assertFalse(CaptureRules.waitingForWifi(true, false, queued, queued + CaptureRules.WIFI_CAP_MS));
        assertFalse(CaptureRules.waitingForWifi(true, false, queued, queued + CaptureRules.WIFI_CAP_MS + 1));
        assertFalse(CaptureRules.waitingForWifi(true, true, queued, queued));
        assertFalse(CaptureRules.waitingForWifi(false, false, queued, queued));
        assertTrue(CaptureRules.waitingForWifi(true, false, queued, queued - 1));
        assertTrue(CaptureRules.waitingForWifi(true, false, 0, queued));
    }

    @Test public void oldJobWifiAgeIsAnchoredAtOriginalUndoStart() throws Exception {
        JSONObject old = new JSONObject().put("due", 1_800_000_060_000L);
        assertEquals(1_800_000_000_000L, CaptureRules.queuedAt(old));
        old.put("queuedAt", 1_800_000_001_000L).put("due", 1_900_000_000_000L);
        assertEquals(1_800_000_001_000L, CaptureRules.queuedAt(old));
    }

    /** G3: the call-end look takes a recording still for a few seconds; never less, never during a call. */
    @Test public void callEndLookWaitsOnlyAFewSecondsButNeverDuringACall() {
        long saved = 1_800_000_000_000L;
        assertTrue(CaptureRules.CALL_END_SETTLE_MS < CaptureRules.SETTLE_MS);
        assertTrue(CaptureRules.settled(saved, saved + CaptureRules.CALL_END_SETTLE_MS, false, CaptureRules.CALL_END_SETTLE_MS));
        assertFalse(CaptureRules.settled(saved, saved + CaptureRules.CALL_END_SETTLE_MS - 1, false, CaptureRules.CALL_END_SETTLE_MS));
        // In a call the full Undo minute still applies, whatever was asked.
        assertFalse(CaptureRules.settled(saved, saved + CaptureRules.CALL_END_SETTLE_MS, true, CaptureRules.CALL_END_SETTLE_MS));
        // Requests are bounded: never below the call-end quiet time, never above the usual one.
        assertEquals(CaptureRules.CALL_END_SETTLE_MS, CaptureRules.settleFor(0));
        assertEquals(CaptureRules.SETTLE_MS, CaptureRules.settleFor(10 * CaptureRules.SETTLE_MS));
        assertEquals(CaptureRules.SETTLE_MS, CaptureRules.settleFor(CaptureRules.SETTLE_MS));
        // The old three-argument form keeps SETTLE_MS.
        assertFalse(CaptureRules.settled(saved, saved + CaptureRules.CALL_END_SETTLE_MS, false));
        // A call-history row needs its end the same quiet time before the call-end look takes it.
        long started = saved - 60_000L;
        assertTrue(CaptureCallRules.candidate(started, 55, 0, started + 55_000L + CaptureRules.CALL_END_SETTLE_MS, CaptureRules.settleFor(CaptureRules.CALL_END_SETTLE_MS)));
        assertFalse(CaptureCallRules.candidate(started, 55, 0, started + 55_000L + CaptureRules.CALL_END_SETTLE_MS - 1, CaptureRules.settleFor(CaptureRules.CALL_END_SETTLE_MS)));
    }
}
