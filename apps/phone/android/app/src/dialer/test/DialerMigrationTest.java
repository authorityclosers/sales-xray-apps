package com.authorityclosers.salesxray;

import static org.junit.Assert.*;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

public class DialerMigrationTest {
    private static final long NOW = 1_800_000_000_000L;
    private static final long LIMIT = NOW - 30 * 60_000L;

    private JSONObject start(long time) throws Exception {
        return new JSONObject().put("leadId", "lead").put("startedMs", time);
    }

    private boolean kept(JSONObject row) throws Exception {
        JSONArray rows = new JSONArray();
        DialerApplication.retain(rows, row, "company:seller", row.optString("appCallId", "generated"), NOW);
        if (rows.length() == 0) return false;
        assertEquals(1, rows.length());
        assertEquals(4, rows.getJSONObject(0).length());
        assertEquals(row.getLong("startedMs"), rows.getJSONObject(0).getLong("startedMs"));
        return true;
    }

    @Test public void missedCallsExpireThirtyMinutesAfterEnding() throws Exception {
        JSONObject missed = start(LIMIT - 60_000).put("appCallId", "id").put("connected", false);
        assertFalse(kept(missed));
        assertFalse(kept(missed.put("endedMs", JSONObject.NULL)));
        assertFalse(kept(missed.put("endedMs", LIMIT - 1)));
        assertTrue(kept(missed.put("endedMs", LIMIT)));
        assertTrue(kept(missed.put("endedMs", NOW)));
    }

    @Test public void measuredZeroAlsoMeansMissedButUnknownAndConnectedStartsSurvive() throws Exception {
        JSONObject tracked = start(LIMIT - 1).put("appCallId", "id");
        assertTrue(kept(tracked));
        assertTrue(kept(tracked.put("connected", true)));
        assertTrue(kept(tracked.put("connected", JSONObject.NULL).put("durationSeconds", 0)));
        assertFalse(kept(tracked.put("confirmation", "call_log")));
        assertFalse(kept(tracked.put("durationSeconds", 12).put("handled", true)));
    }

    @Test public void legacyQueueMatchRequiresTheSameSellerCompanyAndLead() throws Exception {
        JSONObject legacy = LeadDials.start("company:seller", "lead", "generated", NOW);
        JSONArray writes = new JSONArray()
            .put(new JSONArray().put("seller:other").put("lead"))
            .put(new JSONArray().put("other:company").put("lead"))
            .put(new JSONArray().put("company:seller").put("lead"))
            .put(new JSONArray().put("seller:company").put("different"));
        assertFalse(DialerApplication.alreadyQueued(legacy, writes));
        writes.put(new JSONArray().put("seller:company").put("lead"));
        assertTrue(DialerApplication.alreadyQueued(legacy, writes));
    }

    @Test public void singleLegacyStartExpiresEvenWithoutAnOutcome() throws Exception {
        assertFalse(kept(start(NOW - 40L * 86_400_000)));
        assertFalse(kept(start(LIMIT - 1).put("connected", true)));
        assertTrue(kept(start(LIMIT)));
        assertTrue(kept(start(NOW - 60_000)));
    }
}
