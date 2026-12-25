package com.authorityclosers.salesxray;

import static org.junit.Assert.*;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

public class AfterCallRulesTest {
    private static final long NOW = 1_797_900_000_000L;

    private static JSONObject pin(String id, long ago) throws Exception {
        return new JSONObject().put("appCallId", id).put("identity", "workspace:person").put("leadId", "fictional-lead")
            .put("name", "Rohan Test").put("startedMs", NOW - ago).put("endedMs", JSONObject.NULL);
    }

    @Test public void aCallMadeWhileTheAppWasClosedIsAskedAboutOnce() throws Exception {
        JSONObject call = pin("a", 180_000).put("confirmation", "call_log");
        JSONArray pins = new JSONArray().put(call);
        assertSame(call, AfterCallRules.next(pins, NOW, false, false, false));
        // Still talking, or the app is in front and asks by itself.
        assertNull(AfterCallRules.next(pins, NOW, true, false, true));
        assertNull(AfterCallRules.next(pins, NOW, false, true, true));
        call.put("asked", true);
        assertNull(AfterCallRules.next(pins, NOW, false, false, true));
        assertFalse(AfterCallRules.waits(pins, NOW));
    }

    @Test public void anAnsweredOrOldCallIsNotAskedAbout() throws Exception {
        assertNull(AfterCallRules.next(new JSONArray().put(pin("a", 60_000).put("confirmation", "call_log").put("handled", true)), NOW, false, false, true));
        assertNull(AfterCallRules.next(new JSONArray().put(pin("b", AfterCallRules.ASK_MS + 1).put("confirmation", "call_log")), NOW, false, false, true));
        assertTrue(AfterCallRules.waits(new JSONArray().put(pin("c", AfterCallRules.ASK_MS)), NOW));
        assertFalse(AfterCallRules.waits(new JSONArray(), NOW));
    }

    @Test public void aNumberOnlyOpenedInTheDialerIsNotACall() throws Exception {
        JSONArray pins = new JSONArray().put(pin("a", 180_000));
        assertNull(AfterCallRules.next(pins, NOW, false, false, false));
        // Without call history access, a change to the history after the dial is the sign that a call was made.
        assertNotNull(AfterCallRules.next(pins, NOW, false, false, true));
        assertNull(AfterCallRules.next(new JSONArray().put(pin("b", AfterCallRules.DIAL_MS - 1)), NOW, false, false, true));
        assertNotNull(AfterCallRules.next(new JSONArray().put(pin("c", 60_000).put("endObserved", true)), NOW, false, false, false));
    }

    @Test public void theNewestCallIsAskedAboutFirst() throws Exception {
        JSONObject older = pin("older", 900_000).put("confirmation", "call_log"), newer = pin("newer", 60_000).put("confirmation", "call_log");
        assertSame(newer, AfterCallRules.next(new JSONArray().put(newer).put(older), NOW, false, false, false));
        assertSame(newer, AfterCallRules.next(new JSONArray().put(older).put(newer), NOW, false, false, false));
    }

    @Test public void askedStaysWhenTheCallIsSavedAgain() throws Exception {
        JSONObject old = pin("a", 60_000).put("asked", true);
        assertTrue(TrackedCallRules.merge(old, pin("a", 60_000).put("endedMs", NOW)).getBoolean("asked"));
        assertFalse(TrackedCallRules.merge(pin("a", 60_000), pin("a", 60_000).put("endedMs", NOW)).has("asked"));
    }
}
