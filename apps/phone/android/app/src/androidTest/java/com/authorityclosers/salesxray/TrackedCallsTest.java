package com.authorityclosers.salesxray;

import static org.junit.Assert.*;
import android.Manifest;
import android.content.Context;
import androidx.test.core.app.ApplicationProvider;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

@RunWith(AndroidJUnit4.class)
public class TrackedCallsTest {
    private Context context;
    private final String scope = "fictional-workspace:fictional-person";
    private final String number = "+15550102020";
    private final long start = 1_800_000_000_000L;
    @Before public void isolatedPins() {
        context = ApplicationProvider.getApplicationContext();
        context.getSharedPreferences("sx_tracked_calls_v1", 0).edit().putString("calls", "[]").commit();
    }
    private JSONObject dial(String id) throws Exception {
        return new JSONObject().put("appCallId", id).put("identity", scope).put("number", number)
            .put("leadId", "fictional-lead").put("startedMs", start).put("endedMs", start + 39_000);
    }
    @Test public void resolvedAppCallAndSeparateDialerCallHaveSeparateProviderOwnership() throws Exception {
        TrackedCalls.save(context, dial("first"));
        JSONObject first = TrackedCalls.observe(context, scope, number, start, "244", 2, 0);
        assertEquals("244", first.getString("logId"));
        assertNull(TrackedCalls.observe(context, scope, number, start + 87_000, "245", 2, 0));
        assertFalse(TrackedCalls.covers(context, scope, number, start + 87_000, "245"));
        assertTrue(TrackedCalls.nearPin(context, scope, number, start + 87_000));
    }
    @Test public void bindingPersistsAcrossReloadAndSameRowReplayIsIdempotent() throws Exception {
        TrackedCalls.save(context, dial("first"));
        TrackedCalls.observe(context, scope, number, start, "244", 2, 0);
        JSONArray stored = new JSONArray(context.getSharedPreferences("sx_tracked_calls_v1", 0).getString("calls", "[]"));
        assertEquals("244", stored.getJSONObject(0).getString("logId"));
        assertEquals(start, stored.getJSONObject(0).getLong("logStartedMs"));
        JSONObject payload = new JSONObject();
        TrackedCalls.decorate(payload, stored.getJSONObject(0));
        assertEquals(CallLogRules.iso(start), payload.getString("started_at"));
        assertEquals("244", TrackedCalls.observe(context, scope, number, start, "244", 2, 0).getString("logId"));
        assertEquals(1, TrackedCalls.pending(context, scope).length());
    }
    @Test public void observedRingSurvivesStaleSnapshotButUnobservedRecoveryStaysUnknown() throws Exception {
        TrackedCalls.save(context, dial("first").put("endObserved", true));
        JSONObject measured = TrackedCalls.observe(context, scope, number, start, "244", 2, 0);
        assertEquals(39, measured.getLong("ringSeconds"));
        TrackedCalls.save(context, new JSONObject(measured.toString()).put("ringSeconds", JSONObject.NULL));
        assertEquals(39, TrackedCalls.pending(context, scope).getJSONObject(0).getLong("ringSeconds"));
        TrackedCalls.save(context, dial("second").put("startedMs", start + 200_000).put("endedMs", start + 3_600_000));
        assertTrue(TrackedCalls.observe(context, scope, number, start + 200_000, "245", 2, 0).isNull("ringSeconds"));
    }
    @Test public void ambiguousPinsAndWrongAccountCannotClaimAProviderRow() throws Exception {
        TrackedCalls.save(context, dial("first"));
        TrackedCalls.save(context, dial("second"));
        assertNull(TrackedCalls.observe(context, scope, number, start, "244", 2, 0));
        assertTrue(TrackedCalls.covers(context, scope, number, start, "244"));
        assertNull(TrackedCalls.observe(context, "other:person", number, start, "244", 2, 0));
        assertEquals(2, TrackedCalls.pending(context, scope).length());
    }
    @Test public void apk214PredialPauseIsExcludedFromDurableRingAndUploadStart() throws Exception {
        JSONObject pin = dial("apk214").put("endedMs", start + 46_000).put("endObserved", true);
        TrackedCalls.save(context, pin);
        TrackedCalls.observe(context, scope, number, start + 21_000, "254", 2, 0);
        JSONObject stored = TrackedCalls.pending(context, scope).getJSONObject(0);
        JSONObject payload = new JSONObject();
        TrackedCalls.decorate(payload, stored);
        assertEquals(25, payload.getLong("ring_seconds"));
        assertEquals(CallLogRules.iso(start + 21_000), payload.getString("started_at"));
        assertEquals(start, stored.getLong("startedMs"));
        TrackedCalls.save(context, pin); // Late Activity save cannot erase bound provider evidence.
        stored = TrackedCalls.pending(context, scope).getJSONObject(0);
        assertEquals(25, stored.getLong("ringSeconds"));
        assertEquals(start + 21_000, stored.getLong("logStartedMs"));
    }

    @Test public void historyPermissionIsReportedSeparatelyFromSimAccess() throws Exception {
        assertFalse(CallLogSync.status(context).getBoolean("historyAccess"));
        InstrumentationRegistry.getInstrumentation().getUiAutomation()
            .grantRuntimePermission(context.getPackageName(), Manifest.permission.READ_CALL_LOG);
        JSONObject status = CallLogSync.status(context);
        assertTrue(status.getBoolean("historyAccess"));
        assertFalse(status.getBoolean("access"));
    }
}
