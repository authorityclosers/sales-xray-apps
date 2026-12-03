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
}
