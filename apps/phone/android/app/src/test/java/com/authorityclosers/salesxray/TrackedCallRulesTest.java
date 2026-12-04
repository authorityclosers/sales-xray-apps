package com.authorityclosers.salesxray;

import static org.junit.Assert.*;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

public class TrackedCallRulesTest {
    private JSONObject pin(String id, String scope) throws Exception {
        return new JSONObject().put("appCallId", id).put("identity", scope)
            .put("leadId", "fictional-lead").put("startedMs", 1000).put("endedMs", 3000);
    }
    @Test public void severalCallsSurviveReopenAndOnlyExactHandledCallLeavesQuestionQueue() throws Exception {
        JSONObject first = pin("first", "workspace:person"), second = pin("second", "workspace:person");
        JSONArray stored = new JSONArray().put(first).put(second).put(pin("other", "other:person"));
        JSONArray reopened = new JSONArray(stored.toString());
        assertEquals(2, TrackedCallRules.pending(reopened, "workspace:person").length());
        reopened.getJSONObject(0).put("handled", true);
        JSONArray pending = TrackedCallRules.pending(new JSONArray(reopened.toString()), "workspace:person");
        assertEquals(1, pending.length());
        assertEquals("second", pending.getJSONObject(0).getString("appCallId"));
        assertEquals(0, TrackedCallRules.pending(reopened, "").length());
        assertEquals(0, TrackedCallRules.pending(reopened, "workspace:new-person").length());
    }
    @Test public void lateSettlementCannotUndoRepAnswerOrMeasuredLog() throws Exception {
        JSONObject old = pin("first", "workspace:person").put("handled", true)
            .put("ack", "receipt").put("confirmation", "call_log").put("durationSeconds", 42)
            .put("ringSeconds", 9).put("rawType", 2);
        JSONObject next = pin("first", "workspace:person").put("confirmation", "not_confirmed");
        JSONObject merged = TrackedCallRules.merge(old, next);
        assertTrue(merged.getBoolean("handled"));
        assertEquals("receipt", merged.getString("ack"));
        assertEquals("call_log", merged.getString("confirmation"));
        assertEquals(42, merged.getInt("durationSeconds"));
        assertEquals(9, merged.getInt("ringSeconds"));
    }
    @Test public void receiptMustNameExactCallAndAccountForWholeRequest() throws Exception {
        JSONObject ack = new JSONObject().put("logged", 0).put("already", 1).put("skipped", 0)
            .put("timed", new JSONArray().put("123"));
        assertTrue(TrackedCallRules.acknowledged(ack, "123"));
        assertFalse(TrackedCallRules.acknowledged(ack, "12"));
        assertFalse(TrackedCallRules.acknowledged(ack, "23"));
        ack.put("already", 0);
        assertFalse(TrackedCallRules.acknowledged(ack, "123"));
        assertFalse(TrackedCallRules.acknowledged(new JSONObject(), "123"));
    }

    private JSONObject dial(String id, long start) throws Exception {
        return pin(id, "workspace:person").put("number", "+15550102020").put("startedMs", start).put("endedMs", start + 39_000);
    }
    @Test public void dialerRow245CannotReuseAppPinAlreadyResolvedBy244() throws Exception {
        long start = 1_800_000_000_000L;
        JSONObject app = dial("app-095736", start);
        JSONArray rows = new JSONArray().put(app);
        assertEquals("app-095736", TrackedCallRules.match(rows, "workspace:person", "+15550102020", start, "244").getString("appCallId"));
        rows.put(0, TrackedCallRules.measured(app, "244", 2, 0));
        // Exact Redmi sequence: same lead, separate system-dialer call 87 s later.
        assertNull(TrackedCallRules.match(rows, "workspace:person", "+15550102020", start + 87_000, "245"));
        assertFalse(TrackedCallRules.covers(rows, "workspace:person", "+15550102020", start + 87_000, "245"));
        assertTrue(TrackedCallRules.nearPin(rows, "workspace:person", "+15550102020", start + 87_000));
        assertEquals("244", TrackedCallRules.match(rows, "workspace:person", "+15550102020", start, "244").getString("logId"));
    }
    @Test public void matchingRequiresDialTimeAndCannotUseAStartAfterObservedEnd() throws Exception {
        long start = 1_800_000_000_000L;
        JSONObject app = dial("app", start).put("endObserved", true);
        assertTrue(TrackedCallRules.eligible(app, "workspace:person", "+15550102020", start + 2_000, "244"));
        assertFalse(TrackedCallRules.eligible(app, "workspace:person", "+15550102020", start + 87_000, "245"));
        app.put("endObserved", false);
        assertFalse(TrackedCallRules.eligible(app, "workspace:person", "+15550102020", start + 121_000, "245"));
        assertFalse(TrackedCallRules.eligible(app, "workspace:person", "+15550102020", start - 16_000, "245"));
        assertFalse(TrackedCallRules.eligible(app, "other:person", "+15550102020", start, "244"));
    }
    @Test public void distinctCallsCanBindDistinctPinsWhileAnExactReplayWinsOverANewCandidate() throws Exception {
        long start = 1_800_000_000_000L;
        JSONObject first = TrackedCallRules.measured(dial("first", start), "244", 2, 0);
        JSONObject second = dial("second", start + 87_000);
        JSONArray rows = new JSONArray().put(first).put(second);
        assertEquals("second", TrackedCallRules.match(rows, "workspace:person", "+15550102020", start + 87_000, "245").getString("appCallId"));
        rows.put(dial("overlap", start));
        assertEquals("first", TrackedCallRules.match(rows, "workspace:person", "+15550102020", start, "244").getString("appCallId"));
    }
    @Test public void ambiguousUnboundPinsStayUnconfirmedAndCannotSwallowUnrelatedRows() throws Exception {
        long start = 1_800_000_000_000L;
        JSONArray rows = new JSONArray().put(dial("first", start)).put(dial("second", start + 1000));
        assertNull(TrackedCallRules.match(rows, "workspace:person", "+15550102020", start + 2000, "244"));
        assertTrue(TrackedCallRules.covers(rows, "workspace:person", "+15550102020", start + 2000, "244"));
        assertFalse(TrackedCallRules.covers(rows, "workspace:person", "+15550102020", start + 180_000, "245"));
    }
    @Test public void workerReadingKeepsObservedRingButNeverInfersItFromTimeAway() throws Exception {
        long start = 1_800_000_000_000L;
        JSONObject observed = TrackedCallRules.measured(dial("first", start).put("endObserved", true), "244", 2, 0);
        assertEquals(39, observed.getLong("ringSeconds"));
        JSONObject recovered = TrackedCallRules.measured(dial("second", start).put("endedMs", start + 3_600_000), "245", 2, 0);
        assertTrue(recovered.isNull("ringSeconds"));
        JSONObject ended = dial("first", start).put("endObserved", true);
        JSONObject oldWorker = new JSONObject(ended.toString()).put("endObserved", false).put("endedMs", start + 3_600_000);
        JSONObject keptEnd = TrackedCallRules.merge(ended, oldWorker);
        assertEquals(39, TrackedCallRules.measured(keptEnd, "244", 2, 0).getLong("ringSeconds"));
        JSONObject stale = new JSONObject(observed.toString()).put("ringSeconds", JSONObject.NULL);
        assertEquals(39, TrackedCallRules.merge(observed, stale).getLong("ringSeconds"));
    }
    @Test public void aLateDifferentProviderReadingCannotReplaceTheFirstBinding() throws Exception {
        JSONObject first = TrackedCallRules.measured(dial("first", 1_800_000_000_000L).put("endObserved", true), "244", 2, 0);
        JSONObject second = new JSONObject(first.toString()).put("logId", "245").put("durationSeconds", 99).put("connected", true).put("ringSeconds", 0);
        JSONObject result = TrackedCallRules.merge(first, second);
        assertEquals("244", result.getString("logId"));
        assertEquals(0, result.getLong("durationSeconds"));
        assertFalse(result.getBoolean("connected"));
        assertEquals(39, result.getLong("ringSeconds"));
    }
}
