package com.authorityclosers.salesxray;

import static org.junit.Assert.*;
import android.content.Context;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import java.util.*;
import org.json.*;
import org.junit.*;
import org.junit.runner.RunWith;

/** Synthetic lead-call evidence and mocked API only. No real call, file or server traffic. */
@RunWith(AndroidJUnit4.class)
public class CaptureHealthTest {
    Context c;
    long now;
    static final String SCOPE = "00000000-0000-4000-8000-000000000002:00000000-0000-4000-8000-000000000003";
    @Before public void setup() {
        c = InstrumentationRegistry.getInstrumentation().getTargetContext(); now = System.currentTimeMillis();
        CaptureHealth.prefs(c).edit().clear().commit();
        c.getSharedPreferences("sx_recording_folders", Context.MODE_PRIVATE).edit().clear().commit();
        AutoCapture.prefs(c).edit().clear().putBoolean("on", true).putString("identity", SCOPE).putLong("since", now - 1_000_000).commit();
    }
    @After public void cleanup() {
        CaptureHealth.prefs(c).edit().clear().commit(); AutoCapture.prefs(c).edit().clear().commit();
        c.getSharedPreferences("sx_recording_folders", Context.MODE_PRIVATE).edit().clear().commit();
    }
    JSONObject recorder() throws Exception { return new JSONObject().put("kind", "folder").put("recording", "on"); }
    JSONObject health() throws Exception { return CaptureHealth.snapshot(c, SCOPE, recorder()); }
    void call(String id, long offset, String outcome) throws Exception { CaptureHealth.record(c, SCOPE, id, now - offset, 20, outcome, now); }

    @Test public void replayAndReverseOrderCountEachSettledCallOnceOnDisk() throws Exception {
        call("c", 300_000, "missing"); call("a", 500_000, "missing"); call("b", 400_000, "missing");
        call("a", 500_000, "missing"); call("c", 300_000, "missing");
        assertEquals(3, health().getInt("consecutiveMisses"));
        assertEquals(3, CaptureHealth.load(c, SCOPE).getJSONObject("calls").length());
        assertEquals(3, new JSONObject(CaptureHealth.load(c, SCOPE).toString()).getJSONObject("calls").length());
    }
    @Test public void lateFoundRecordingCorrectsTheStreakAndCannotBeDowngraded() throws Exception {
        call("a", 500_000, "missing"); call("b", 400_000, "missing"); call("c", 300_000, "missing");
        call("b", 400_000, "found");
        assertEquals(1, health().getInt("consecutiveMisses"));
        call("b", 400_000, "missing");
        assertEquals(1, health().getInt("consecutiveMisses"));
        assertEquals(now - 400_000, health().getLong("lastFoundAt"));
    }
    @Test public void ambiguityBreaksTheMissSequenceWithoutClaimingARecording() throws Exception {
        call("a", 500_000, "missing"); call("b", 400_000, "ambiguous"); call("c", 300_000, "missing");
        assertEquals(1, health().getInt("consecutiveMisses")); assertTrue(health().isNull("lastFoundAt"));
    }
    @Test public void answeredConsentAndAccountBoundariesAreEnforced() throws Exception {
        CaptureHealth.record(c, SCOPE, "ring", now - 300_000, 0, "missing", now);
        CaptureHealth.record(c, SCOPE, "early", now - 100_000, 20, "missing", now);
        CaptureHealth.record(c, SCOPE, "before", now - 2_000_000, 20, "missing", now);
        CaptureHealth.record(c, "other", "foreign", now - 300_000, 20, "missing", now);
        AutoCapture.prefs(c).edit().putBoolean("on", false).commit(); call("off", 300_000, "missing");
        assertEquals(0, health().getInt("consecutiveMisses"));
        assertFalse(CaptureHealth.snapshot(c, "other", recorder()).getBoolean("available"));
        assertEquals("{}", CaptureHealth.load(c, "other").toString());
    }
    @Test public void declinedUploadsStillCountAsRecordingsFoundWithoutRetainingTheNumber() throws Exception {
        CaptureCallRules.Call lead = new CaptureCallRules.Call("+12025550123", now - 300_000, 20);
        String id = CaptureRules.id(SCOPE, lead.number, lead.startedMs);
        JSONObject job = new JSONObject().put("id", id).put("identity", SCOPE).put("source", "synthetic-file")
            .put("state", "cancelled").put("number", lead.number).put("stamp", lead.startedMs);
        AutoCapture.prefs(c).edit().putString("job:" + id, job.toString()).commit();
        CaptureHealth.observe(c, SCOPE, Collections.singletonList(lead), Collections.emptyMap(), Collections.emptySet(), now);
        assertEquals(0, health().getInt("consecutiveMisses")); assertFalse(health().isNull("lastFoundAt"));
        String ledger = CaptureHealth.load(c, SCOPE).toString();
        assertFalse(ledger.contains(lead.number)); assertFalse(ledger.contains("synthetic-file"));
    }
    @Test public void anEmptyFileScanStillCountsMissesAndCurrentMatchesHealThem() throws Exception {
        CaptureCallRules.Call lead = new CaptureCallRules.Call("+12025550123", now - 300_000, 20);
        CaptureHealth.observe(c, SCOPE, Collections.singletonList(lead), Collections.emptyMap(), Collections.emptySet(), now);
        assertEquals(1, health().getInt("consecutiveMisses"));
        Map<CaptureCallRules.Call, JSONObject> matches = new HashMap<>(); matches.put(lead, new JSONObject());
        CaptureHealth.observe(c, SCOPE, Collections.singletonList(lead), matches, Collections.emptySet(), now);
        assertEquals(0, health().getInt("consecutiveMisses"));
    }
    @Test public void savedButRevokedGrantIsDistinctFromNeverPickingAFolder() {
        assertFalse(RecordingFolder.accessLost(c));
        c.getSharedPreferences("sx_recording_folders", Context.MODE_PRIVATE).edit().putStringSet("trees", Collections.singleton("content://com.android.externalstorage.documents/tree/primary%3ARecordings")).commit();
        assertTrue(RecordingFolder.accessLost(c));
    }
    @Test public void olderEvidenceIsArchivedAndAFoundRecordingCannotBeLostOnReplay() throws Exception {
        AutoCapture.prefs(c).edit().putLong("since", 0).commit();
        long old = now - CaptureHealthRules.KEEP_MS - 200_000;
        CaptureHealth.record(c, SCOPE, "old", old, 20, "found", now);
        assertEquals(0, CaptureHealth.load(c, SCOPE).getJSONObject("calls").length());
        String archiveKey = "archive:" + CaptureRules.id(SCOPE, "capture-health", 0) + ":old";
        assertEquals("found", new JSONObject(CaptureHealth.prefs(c).getString(archiveKey, "{}")).getString("outcome"));
        CaptureHealth.record(c, SCOPE, "old", old, 20, "missing", now);
        assertEquals("found", new JSONObject(CaptureHealth.prefs(c).getString(archiveKey, "{}")).getString("outcome"));
    }
    @Test public void noRecorderChoiceIsScopedAndCanBeReversed() throws Exception {
        CaptureHealth.markNoRecorder(c, "other", true); assertEquals("{}", CaptureHealth.load(c, "other").toString());
        CaptureHealth.markNoRecorder(c, SCOPE, true);
        String dialer = RecorderProfile.defaultDialer(c);
        assertTrue(CaptureHealth.noRecorder(c, SCOPE, dialer));
        assertFalse(CaptureHealth.noRecorder(c, SCOPE, "a-new-dialer"));
        CaptureHealth.markNoRecorder(c, SCOPE, false);
        assertFalse(CaptureHealth.noRecorder(c, SCOPE, dialer));
    }
    @Test public void authenticatedHealthBindingWorksBeforeUploadsAndDoesNotBorrowOtherEvidence() throws Exception {
        call("old", 300_000, "missing");
        String next = SCOPE.split(":")[0] + ":00000000-0000-4000-8000-000000000004";
        JSONObject book = new JSONObject().put("organisation_workspace", true).put("tenant_id", next.split(":")[0]).put("person_id", next.split(":")[1]);
        CaptureHealth.bind(c, book);
        assertEquals(next, CaptureHealth.identity(c));
        JSONObject fresh = CaptureHealth.snapshot(c, next, recorder());
        assertTrue(fresh.getBoolean("available")); assertEquals(0, fresh.getInt("consecutiveMisses"));
        assertFalse(CaptureHealth.snapshot(c, SCOPE, recorder()).getBoolean("available"));
        CaptureHealth.bind(c, new JSONObject()); assertEquals(next, CaptureHealth.identity(c));
        CaptureHealth.record(c, SCOPE, "stale", now - 400_000, 20, "missing", now);
        assertEquals(1, CaptureHealth.load(c, SCOPE).getJSONObject("calls").length());
    }
    static class FakeApi extends CaptureApi {
        String scope = SCOPE; int reports; JSONObject body; boolean fail;
        FakeApi(Context c) throws Exception { super(c); }
        @Override JSONObject book() throws Exception {
            return new JSONObject().put("organisation_workspace", true).put("tenant_id", scope.split(":")[0]).put("person_id", scope.split(":")[1]);
        }
        @Override JSONObject json(String method, String path, JSONObject body, String key, boolean standing) throws Exception {
            assertEquals("POST", method); assertEquals("/v1/sales-xray/call-ai/capture-setup/state", path);
            assertEquals(SCOPE, identity); assertFalse(standing); reports++; this.body = body;
            if (fail) throw new Failure(404);
            return new JSONObject().put("recorded", true);
        }
    }
    @Test public void reportRefusesChangedAccountAndProjectsOnlyCoarseState() throws Exception {
        FakeApi api = new FakeApi(c); api.scope = SCOPE.split(":")[0] + ":00000000-0000-4000-8000-000000000004";
        CaptureHealth.report(c, api); assertEquals(0, api.reports);
        api.scope = SCOPE; CaptureHealth.report(c, api); assertEquals(1, api.reports);
        Set<String> keys = new HashSet<>(); api.body.keys().forEachRemaining(keys::add);
        assertEquals(new HashSet<>(Arrays.asList("device", "state", "cause", "consecutive_misses")), keys);
        assertFalse(api.body.toString().contains("+12025550123"));
    }
    @Test public void missingPairedEndpointIsARetryableFailureAndNotASentReceipt() throws Exception {
        FakeApi api = new FakeApi(c); api.fail = true;
        try { CaptureHealth.report(c, api); fail("a refused report must propagate"); }
        catch (CaptureApi.Failure expected) { assertEquals(404, expected.code); }
        api.fail = false; CaptureHealth.report(c, api); assertEquals(2, api.reports);
    }
}
