package com.authorityclosers.salesxray;

import static org.junit.Assert.*;
import java.util.HashMap;
import java.util.Map;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.junit.Test;

public class PendingCallRulesTest {
    private JSONObject row(String id, String start, boolean own) throws Exception {
        return new JSONObject().put("log_id", id).put("started_at", start)
            .put("number", "+915555000001").put("duration_seconds", 10)
            .put("direction", "outgoing").put("in_app", own);
    }

    private JSONObject ack(int logged, int already, int skipped) throws Exception {
        return new JSONObject().put("logged", logged).put("already", already).put("skipped", skipped);
    }

    @Test public void processDeathBeforeAcknowledgementReplaysSameStableIdentity() throws Exception {
        JSONObject call = row("77", "2026-12-03T12:00:00.000Z", false);
        JSONArray saved = PendingCallRules.merge(new JSONArray(), new JSONArray().put(call));
        JSONArray reopened = new JSONArray(saved.toString());
        assertEquals(1, PendingCallRules.merge(reopened, new JSONArray().put(call)).length());
        assertEquals(0, PendingCallRules.acknowledge(reopened, reopened, ack(0, 1, 0)).length());
    }

    @Test public void acknowledgementOfFirstBatchDoesNotRetireFailedSecondBatch() throws Exception {
        JSONArray first = new JSONArray().put(row("1", "a", false));
        JSONArray second = new JSONArray().put(row("2", "b", false));
        JSONArray saved = PendingCallRules.merge(first, second);
        JSONArray reopened = new JSONArray(PendingCallRules.acknowledge(saved, first, ack(1, 0, 0)).toString());
        assertEquals(1, reopened.length());
        assertEquals("2", reopened.getJSONObject(0).getString("log_id"));
    }

    @Test public void malformedOrPartialSuccessCannotRetireAnyRows() throws Exception {
        for (JSONObject response : new JSONObject[] { new JSONObject(), new JSONObject().put("logged", 1),
            ack(0, 0, 0), ack(-1, 2, 0), ack(2, 0, 0), ack(1, 0, 0).put("skipped", "0"),
            ack(1, 0, 0).put("logged", 0.5) }) {
            assertFalse(PendingCallRules.complete(response, 1));
            JSONArray saved = new JSONArray().put(row("1", "a", false));
            try {
                PendingCallRules.acknowledge(saved, saved, response);
                fail("must retain the row on an invalid success body");
            } catch (JSONException expected) { assertEquals(1, saved.length()); }
        }
    }

    @Test public void appDialSurvivesLongOfflineGapUntilItsDialIsTimed() throws Exception {
        JSONArray saved = new JSONArray().put(row("1", "2026-01-01T00:00:00Z", true));
        assertEquals(1, PendingCallRules.acknowledge(saved, saved, ack(0, 0, 1)).length());
        assertEquals(0, PendingCallRules.acknowledge(saved, saved,
            ack(0, 1, 0).put("timed", new JSONArray().put("1"))).length());
    }

    @Test public void reusedProviderIdIsADifferentCallWhenStartChanges() throws Exception {
        JSONArray saved = new JSONArray().put(row("1", "a", false));
        JSONArray next = new JSONArray().put(row("1", "b", false));
        JSONArray merged = PendingCallRules.merge(saved, next);
        assertEquals(2, merged.length());
        assertEquals("b", PendingCallRules.acknowledge(merged, saved, ack(1, 0, 0))
            .getJSONObject(0).getString("started_at"));
    }

    @Test public void lateOemDurationReplacesOnlyTheUnacknowledgedSnapshot() throws Exception {
        JSONObject call = row("1", "a", false);
        JSONArray saved = new JSONArray().put(call);
        JSONArray updated = PendingCallRules.merge(saved, new JSONArray().put(
            new JSONObject(call.toString()).put("duration_seconds", 73)));
        assertEquals(1, updated.length());
        assertEquals(73, updated.getJSONObject(0).getInt("duration_seconds"));
        assertEquals(10, saved.getJSONObject(0).getInt("duration_seconds"));
    }

    @Test public void appDialAssociationSurvivesExpiryOfTheRecentDialMarker() throws Exception {
        JSONArray saved = new JSONArray().put(row("1", "a", true));
        JSONArray reread = new JSONArray().put(row("1", "a", false));
        JSONArray merged = PendingCallRules.merge(saved, reread);
        assertTrue(merged.getJSONObject(0).getBoolean("in_app"));
        assertEquals(1, PendingCallRules.acknowledge(merged, merged, ack(0, 0, 1)).length());
    }

    @Test public void personalOrNoLongerVisibleNumbersNeverLeaveThePhoneOnReplay() throws Exception {
        JSONArray saved = new JSONArray().put(row("1", "a", false)).put(
            row("2", "b", false).put("number", "+915555000002"));
        Map<String, String> book = new HashMap<>();
        book.put("5555000001", "+915555000001");
        assertEquals(1, PendingCallRules.eligible(saved, book).length());
        assertEquals("1", PendingCallRules.eligible(saved, book).getJSONObject(0).getString("log_id"));
        assertEquals(0, PendingCallRules.eligible(saved, new HashMap<>()).length());
        assertEquals(2, saved.length());
    }

    @Test(expected = JSONException.class) public void corruptStoredRowStopsRatherThanLosingTheQueue() throws Exception {
        PendingCallRules.merge(new JSONArray().put(new JSONObject().put("log_id", "1")), new JSONArray());
    }
    @Test public void reusedProviderIdsCannotAcknowledgeAnUnacceptedNativePin() throws Exception {
        JSONObject first = row("77", "a", true).put("app_call_id", "accepted-pin");
        JSONObject second = row("77", "b", true).put("app_call_id", "retained-pin");
        JSONArray saved = new JSONArray().put(first).put(second);
        JSONObject response = ack(1, 0, 1).put("timed", new JSONArray().put("77"))
            .put("tracked_ids", new JSONArray().put("accepted-pin"));
        JSONArray kept = PendingCallRules.acknowledge(saved, saved, response);
        assertEquals(1, kept.length());
        assertEquals("retained-pin", kept.getJSONObject(0).getString("app_call_id"));
        assertTrue(TrackedCallRules.acknowledgedPin(ack(1, 0, 0)
            .put("tracked_ids", new JSONArray().put("accepted-pin")), "accepted-pin"));
        assertFalse(TrackedCallRules.acknowledgedPin(ack(1, 0, 0)
            .put("timed", new JSONArray().put("77")), "accepted-pin"));
    }

}
