package com.authorityclosers.salesxray;

import static org.junit.Assert.*;
import org.junit.Test;

public class CaptureHealthRulesTest {
    private CaptureHealthRules.Input ready() {
        CaptureHealthRules.Input i = new CaptureHealthRules.Input();
        i.on = true; i.callAccess = true; i.canRead = true; i.kind = "folder";
        return i;
    }
    private org.json.JSONObject row(long start, String outcome, boolean incoming) throws Exception {
        org.json.JSONObject row = new org.json.JSONObject().put("start", start).put("outcome", outcome);
        return incoming ? row.put("incoming", true) : row;
    }
    @Test public void callsWithoutARecordingAreCountedMadeAndTaken() throws Exception {
        long now = 1795597200000L, day = 86_400_000L;
        org.json.JSONObject calls = new org.json.JSONObject()
            .put("a", row(now - day, "missing", true)).put("b", row(now - 2 * day, "missing", true)).put("c", row(now - 3 * day, "missing", false))
            // Found, not clear, and older than a week: not counted.
            .put("d", row(now - day, "found", true)).put("e", row(now - day, "ambiguous", true)).put("f", row(now - 8 * day, "missing", true));
        org.json.JSONObject count = CaptureHealthRules.unrecorded(calls, now);
        assertEquals(3, count.getInt("calls")); assertEquals(2, count.getInt("incoming")); assertEquals(7, count.getInt("days"));
        assertEquals(0, CaptureHealthRules.unrecorded(null, now).getInt("calls"));
    }
    @Test public void waitingAndRecordedAreBothReadyWithoutClaimingAnUpload() {
        CaptureHealthRules.Input i = ready();
        assertEquals("waiting_first_call", CaptureHealthRules.state(i).cause);
        i.foundAt = 123;
        assertEquals("recording_found", CaptureHealthRules.state(i).cause);
        assertEquals("ready", CaptureHealthRules.state(i).state);
    }
    @Test public void thirdMissNamesObservedRecorderOffAndHealsWhenFilesReturn() {
        CaptureHealthRules.Input i = ready(); i.recording = "off"; i.misses = 2;
        assertEquals("recorder_off", CaptureHealthRules.state(i).cause);
        assertFalse(CaptureHealthRules.nudge(CaptureHealthRules.state(i), 2, "", 0, 1_000_000));
        i.misses = 3;
        assertEquals("not_recording", CaptureHealthRules.state(i).state);
        assertEquals("recorder_off", CaptureHealthRules.state(i).cause);
        assertEquals("recorder", CaptureHealthRules.state(i).fix);
        i.misses = 0; i.recording = "on";
        assertEquals("ready", CaptureHealthRules.state(i).state);
    }
    @Test public void unknownRecorderSettingNeverClaimsTheRecorderIsOff() {
        CaptureHealthRules.Input i = ready(); i.misses = 3;
        assertEquals("no_recordings", CaptureHealthRules.state(i).cause);
        i.wrongFolder = true;
        assertEquals("wrong_folder", CaptureHealthRules.state(i).cause);
        assertEquals("folder", CaptureHealthRules.state(i).fix);
    }
    @Test public void revokedFolderAndCallPermissionHaveDifferentRepairActions() {
        CaptureHealthRules.Input i = ready(); i.folderLost = true; i.callAccess = false;
        assertEquals("permission_lost", CaptureHealthRules.state(i).state);
        assertEquals("folder_access_lost", CaptureHealthRules.state(i).cause);
        assertEquals("folder", CaptureHealthRules.state(i).fix);
        i.folderLost = false;
        assertEquals("call_permission_lost", CaptureHealthRules.state(i).cause);
        assertEquals("appSettings", CaptureHealthRules.state(i).fix);
        i.callAccess = true; i.canRead = false;
        assertEquals("needs_folder", CaptureHealthRules.state(i).state);
    }
    @Test public void privateDialerOffersSwitchOrShareAndOtherDialersHaveTheirOwnState() {
        CaptureHealthRules.Input i = ready(); i.kind = "private";
        assertEquals("google_share", CaptureHealthRules.state(i).state);
        i.alternative = true;
        assertEquals("switch_dialer", CaptureHealthRules.state(i).state);
        i.kind = "unknown"; i.dialer = "com.truecaller";
        assertEquals("third_party_dialer", CaptureHealthRules.state(i).state);
        i.dialer = "com.oplus.dialer"; i.dialerChanged = true;
        assertEquals("dialer_changed", CaptureHealthRules.state(i).cause);
    }
    @Test public void noRecorderAndOffSilenceNudgesAndKeepManualAttach() {
        CaptureHealthRules.Input i = ready(); i.noRecorder = true; i.misses = 5;
        CaptureHealthRules.State state = CaptureHealthRules.state(i);
        assertEquals("no_recorder", state.state); assertEquals("manual", state.fix);
        assertFalse(CaptureHealthRules.nudge(state, 5, "", 0, 1_000_000));
        i.on = false; state = CaptureHealthRules.state(i);
        assertEquals("off", state.state);
        assertFalse(CaptureHealthRules.nudge(state, 5, "", 0, 1_000_000));
    }
    @Test public void onlySettledAnsweredCallsAfterConsentAreCounted() {
        long now = 1_800_000_000_000L;
        assertTrue(CaptureHealthRules.eligible(now - 200_000, 20, now - 300_000, now));
        assertFalse(CaptureHealthRules.eligible(now - 200_000, 0, now - 300_000, now));
        assertFalse(CaptureHealthRules.eligible(now - 200_000, 20, now - 200_000, now));
        assertFalse(CaptureHealthRules.eligible(now - 100_000, 20, now - 300_000, now));
        assertFalse(CaptureHealthRules.eligible(now + 10_000, 20, now - 300_000, now));
        assertFalse(CaptureHealthRules.eligible(now - 200_000, Long.MAX_VALUE, now - 300_000, now));
    }
    @Test public void nudgeIsThrottledPerCauseAndSurvivesClockRollback() {
        CaptureHealthRules.Input i = ready(); i.misses = 3;
        CaptureHealthRules.State state = CaptureHealthRules.state(i);
        long now = 1_800_000_000_000L;
        assertTrue(CaptureHealthRules.nudge(state, 3, "", 0, now));
        assertFalse(CaptureHealthRules.nudge(state, 2, "", 0, now));
        assertFalse(CaptureHealthRules.nudge(state, 3, state.cause, now - 1000, now));
        assertTrue(CaptureHealthRules.nudge(state, 3, state.cause, now - CaptureHealthRules.NUDGE_MS, now));
        assertTrue(CaptureHealthRules.nudge(state, 3, state.cause, now + 1000, now));
        assertTrue(CaptureHealthRules.nudge(state, 3, "recorder_off", now - 1000, now));
    }
}
