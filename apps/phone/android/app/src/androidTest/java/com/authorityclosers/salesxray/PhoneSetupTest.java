package com.authorityclosers.salesxray;

import static org.junit.Assert.*;
import android.content.Context;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import org.json.*;
import org.junit.*;
import org.junit.runner.RunWith;

/** Local synthetic setup state only. No device call, permission prompt, upload or real server. */
@RunWith(AndroidJUnit4.class)
public class PhoneSetupTest {
    Context c;
    static final String SCOPE = "00000000-0000-4000-8000-000000000002:00000000-0000-4000-8000-000000000003";
    @Before public void setup() {
        c = InstrumentationRegistry.getInstrumentation().getTargetContext();
        c.getSharedPreferences(RecordingVerification.PREFS, 0).edit().clear().commit();
        c.getSharedPreferences("sx_setup", 0).edit().clear().commit();
        CaptureHealth.prefs(c).edit().clear().putString("activeIdentity", SCOPE).commit();
        AutoCapture.prefs(c).edit().clear().commit();
    }
    @After public void cleanup() {
        c.getSharedPreferences(RecordingVerification.PREFS, 0).edit().clear().commit();
        c.getSharedPreferences("sx_setup", 0).edit().clear().commit();
        CaptureHealth.prefs(c).edit().clear().commit(); AutoCapture.prefs(c).edit().clear().commit();
    }
    String key() { return CaptureRules.id(SCOPE, "setup-verify", 0); }
    JSONObject stored() throws Exception { return new JSONObject(c.getSharedPreferences(RecordingVerification.PREFS, 0).getString(key(), "{}")); }
    @Test public void beginningPersistsANewScopedTestWithoutEnablingCapture() throws Exception {
        JSONObject result = RecordingVerification.begin(c, SCOPE);
        assertTrue(result.getBoolean("available")); assertFalse(result.getBoolean("passed"));
        JSONObject stored = stored();
        assertTrue(stored.getLong("requestedAt") > 0); assertFalse(stored.getString("token").isEmpty());
        assertNotNull(stored.getJSONArray("baseline")); assertFalse(AutoCapture.prefs(c).getBoolean("on", false));
        assertEquals(0, AutoCapture.jobs(c).size());
    }
    @Test public void aNewTestHasANewTokenAndArchivesThePreviousAttempt() throws Exception {
        RecordingVerification.begin(c, SCOPE); JSONObject old = stored();
        RecordingVerification.begin(c, SCOPE);
        assertNotEquals(old.getString("token"), stored().getString("token"));
        assertEquals(old.toString(), c.getSharedPreferences(RecordingVerification.PREFS, 0).getString("archive:" + key() + ":" + old.getString("token"), ""));
    }
    @Test public void legacyTicksCannotClaimThatTestDetectionPassed() throws Exception {
        c.getSharedPreferences("sx_setup", 0).edit().putBoolean("test_call", true).commit();
        PhoneSetup.mark(c, "testCall", true);
        assertFalse(PhoneSetup.status(c).getJSONObject("checks").getBoolean("testCall"));
        assertEquals("not_started", RecordingVerification.status(c, SCOPE).getString("state"));
    }
    @Test public void anotherIdentityCannotBeginOrSeeThisTest() throws Exception {
        RecordingVerification.begin(c, SCOPE); String before = stored().toString();
        assertFalse(RecordingVerification.begin(c, "foreign").getBoolean("available"));
        assertFalse(RecordingVerification.status(c, "foreign").getBoolean("passed"));
        assertEquals(before, stored().toString());
    }
    @Test public void accountChangeMakesAnOutstandingTestUnavailable() throws Exception {
        RecordingVerification.begin(c, SCOPE);
        CaptureHealth.prefs(c).edit().putString("activeIdentity", "other").commit();
        JSONObject state = RecordingVerification.status(c, SCOPE);
        assertFalse(state.getBoolean("available")); assertFalse(state.getBoolean("passed"));
        assertFalse(state.has("latestFile"));
    }
    @Test public void aForeignOrEmptyBookCannotScanOrCreateAnUpload() throws Exception {
        RecordingVerification.begin(c, SCOPE);
        JSONObject result = RecordingVerification.detect(c, SCOPE, new JSONObject());
        assertFalse(result.getBoolean("available")); assertFalse(result.getBoolean("passed"));
        assertEquals(0, AutoCapture.jobs(c).size());
    }
    @Test public void unknownDurationAndStaleGenerationsCannotWriteProof() throws Exception {
        RecordingVerification.begin(c, SCOPE); JSONObject old = stored();
        RecordingVerification.begin(c, SCOPE);
        long start = stored().getLong("requestedAt");
        JSONObject file = new JSONObject().put("source", "tree:synthetic").put("addedMs", start + 10_000).put("durationMs", 10_000);
        assertFalse(RecordingVerification.complete(c, SCOPE, old, start, 10, file, start + 20_000));
        assertFalse(RecordingVerification.complete(c, SCOPE, stored(), start, -1, file, start + 20_000));
        assertFalse(stored().has("provedAt"));
    }
    @Test public void noRecorderChoiceRemainsScopedAndDoesNotCreateAnyUpload() throws Exception {
        CaptureHealth.markNoRecorder(c, SCOPE, true);
        assertTrue(CaptureHealth.noRecorder(c, SCOPE, RecorderProfile.defaultDialer(c)));
        assertFalse(CaptureHealth.noRecorder(c, "other", RecorderProfile.defaultDialer(c)));
        assertNull(RecordingReason.check(c, new JSONObject().put("connected", true)));
        AutoCapture.prefs(c).edit().putString("identity", SCOPE).putBoolean("on", false).commit();
        assertEquals("no_recorder", CaptureHealth.snapshot(c, SCOPE).getString("state"));
        assertEquals(0, AutoCapture.jobs(c).size());
        CaptureHealth.markNoRecorder(c, SCOPE, false);
        assertFalse(CaptureHealth.noRecorder(c, SCOPE, RecorderProfile.defaultDialer(c)));
    }
}
