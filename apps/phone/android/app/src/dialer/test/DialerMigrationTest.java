package com.authorityclosers.salesxray;

import static org.junit.Assert.*;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

public class DialerMigrationTest {
    private static final long NOW = 1_800_000_000_000L;
    private static final long LIMIT = NOW - 30 * 60_000L;

    @Test public void threeFailuresLimitTheNextAttemptToOncePerDay() {
        for (int count = 0; count < 3; count++) assertTrue(DialerApplication.due(count, NOW, NOW));
        assertFalse(DialerApplication.due(3, NOW, NOW + 86_399_999));
        assertTrue(DialerApplication.due(3, NOW, NOW + 86_400_000));
        assertFalse(DialerApplication.due(4, NOW, NOW));
        assertTrue(DialerApplication.due(4, NOW, NOW - 1));
    }

    @Test public void newCallsMadeWhileDeferredStayAlongsideTheOriginalStarts() throws Exception {
        JSONObject current = LeadDials.start("team:a", "new", "second", NOW);
        JSONArray earlier = new JSONArray().put(LeadDials.start("team:a", "lead", "first", NOW - 1))
            .put(LeadDials.start("team:b", "lead", "closed", NOW)).put(current);
        JSONArray merged = DialerApplication.combine(new JSONArray().put(current).toString(), earlier, "b");
        assertEquals(2, merged.length());
        assertEquals("second", merged.getJSONObject(0).getString("appCallId"));
        assertEquals("first", merged.getJSONObject(1).getString("appCallId"));
        assertEquals(merged.toString(), DialerApplication.combine(merged.toString(), earlier, "b").toString());
    }

    private JSONObject start(long time) throws Exception {
        return new JSONObject().put("leadId", "lead").put("startedMs", time);
    }

    private boolean kept(JSONObject row) throws Exception {
        JSONArray rows = new JSONArray();
        DialerApplication.retain(rows, row, NOW);
        if (rows.length() == 0) return false;
        assertEquals(1, rows.length());
        assertEquals(4, rows.getJSONObject(0).length());
        assertEquals(row.getLong("startedMs"), rows.getJSONObject(0).getLong("startedMs"));
        return true;
    }

    @Test public void missedCallsExpireThirtyMinutesAfterEnding() throws Exception {
        JSONObject missed = start(LIMIT - 60_000).put("identity", "company:seller").put("appCallId", "id").put("connected", false);
        assertFalse(kept(missed));
        assertFalse(kept(missed.put("endedMs", JSONObject.NULL)));
        assertFalse(kept(missed.put("endedMs", LIMIT - 1)));
        assertTrue(kept(missed.put("endedMs", LIMIT)));
        assertTrue(kept(missed.put("endedMs", NOW)));
    }

    @Test public void measuredZeroAlsoMeansMissedButUnknownAndConnectedStartsSurvive() throws Exception {
        JSONObject tracked = start(LIMIT - 1).put("identity", "company:seller").put("appCallId", "id");
        assertTrue(kept(tracked));
        assertTrue(kept(tracked.put("connected", true)));
        assertTrue(kept(tracked.put("connected", JSONObject.NULL).put("durationSeconds", 0)));
        assertFalse(kept(tracked.put("confirmation", "call_log")));
        assertFalse(kept(tracked.put("durationSeconds", 12).put("handled", true)));
    }

    @Test public void onlyTheRecordedOwnerAndCommandAreRetained() throws Exception {
        assertFalse(kept(start(NOW - 40L * 86_400_000)));
        assertFalse(kept(start(LIMIT - 1).put("connected", true)));
        assertFalse(kept(start(LIMIT)));
        assertFalse(kept(start(NOW - 60_000)));
        assertFalse(kept(start(NOW).put("appCallId", "id")));
        JSONObject row = start(NOW).put("identity", "company:original");
        assertFalse(kept(row));
        assertFalse(kept(row.put("appCallId", JSONObject.NULL)));
        JSONArray rows = new JSONArray();
        DialerApplication.retain(rows, row.put("appCallId", "id"), NOW);
        assertEquals("company:original", rows.getJSONObject(0).getString("identity"));
        assertEquals("id", rows.getJSONObject(0).getString("appCallId"));
    }
}
