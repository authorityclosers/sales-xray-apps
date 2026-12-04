package com.authorityclosers.salesxray;

import static org.junit.Assert.*;
import org.json.*;
import org.junit.Test;

public class RecordingVerificationRulesTest {
    final long start = 1_800_000_000_000L;
    JSONObject test() throws Exception { return new JSONObject().put("requestedAt", start).put("dialer", "com.oplus.dialer").put("access", "folder-a"); }
    JSONObject file() throws Exception { return new JSONObject().put("source", "tree:synthetic").put("addedMs", start + 30_000).put("durationMs", 10_000); }
    @Test public void tenSecondCallAndItsNewFileProveDetection() throws Exception {
        assertTrue(RecordingVerificationRules.proves(test(), start + 10_000, 10, file(), start + 60_000));
    }
    @Test public void oldFilesAndPreexistingCallsNeverPass() throws Exception {
        assertFalse(RecordingVerificationRules.proves(test(), start - 1, 10, file(), start + 60_000));
        assertFalse(RecordingVerificationRules.proves(test(), start + 10_000, 10, file().put("addedMs", start - 1), start + 60_000));
    }
    @Test public void ringingUnknownAndShortCallsCannotProveRecording() throws Exception {
        for (int seconds : new int[] { -1, 0, 9, 14401 })
            assertFalse(RecordingVerificationRules.proves(test(), start + 10_000, seconds, file(), start + 60_000));
        assertFalse(RecordingVerificationRules.proves(test(), start + 10_000, 10, file().put("durationMs", 0), start + 60_000));
        assertFalse(RecordingVerificationRules.proves(test(), start + 10_000, 10, null, start + 60_000));
    }
    @Test public void lengthMustFitWithinFifteenPercent() throws Exception {
        for (int duration : new int[] { 8500, 11500 }) assertTrue(RecordingVerificationRules.proves(test(), start + 10_000, 10, file().put("durationMs", duration), start + 60_000));
        for (int duration : new int[] { 8499, 11501 }) assertFalse(RecordingVerificationRules.proves(test(), start + 10_000, 10, file().put("durationMs", duration), start + 60_000));
    }
    @Test public void directAppRecorderAndFutureFilesAreNotDialerProof() throws Exception {
        assertFalse(RecordingVerificationRules.proves(test(), start + 10_000, 10, file().put("source", "app:test.wav"), start + 60_000));
        assertFalse(RecordingVerificationRules.proves(test(), start + 10_000, 10, file().put("inApp", true), start + 60_000));
        assertFalse(RecordingVerificationRules.proves(test(), start + 10_000, 10, file().put("addedMs", start + 60_001), start + 60_000));
    }
    @Test public void expiredOrBackwardsClockAndOngoingCallsNeedAnotherTest() throws Exception {
        assertFalse(RecordingVerificationRules.proves(test(), start + 10_000, 10, file(), start - 1));
        assertFalse(RecordingVerificationRules.proves(test(), start + 10_000, 10, file(), start + RecordingVerificationRules.WINDOW_MS + 1));
        assertFalse(RecordingVerificationRules.proves(test(), start + 59_000, 10, file(), start + 60_000));
    }
    @Test public void changingDialerOrFolderInvalidatesProof() throws Exception {
        assertTrue(RecordingVerificationRules.current(test(), "com.oplus.dialer", "folder-a"));
        assertFalse(RecordingVerificationRules.current(test(), "com.truecaller", "folder-a"));
        assertFalse(RecordingVerificationRules.current(test(), "com.oplus.dialer", "folder-b"));
        assertFalse(RecordingVerificationRules.current(test(), "", "folder-a"));
    }
}
