package com.authorityclosers.salesxray;

import static org.junit.Assert.*;
import java.util.Collections;
import java.util.List;
import java.util.TimeZone;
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
    @Test public void onePlusWifiProviderRowConfirmsAndFindsTheAppCallsRecording() throws Exception {
        long date = 1_797_171_510_136L;
        long tap = date + 12_000; // Inside the pin's 15-second skew, outside the previous SQL lower bound.
        JSONObject app = dial("wifi", tap).put("number", "0 80000 00123")
            .put("endedMs", date + 63_000).put("endObserved", true);
        // Actual provider metadata from Play 1.0.183. Dial offset, phone and file are fixture values.
        JSONObject row = new JSONObject().put("type", 100).put("duration", 58).put("date", date)
            .put("features", 8).put("subscription_component_name", "com.android.phone/...TelephonyConnectionService");
        String providerNumber = "+91 80000 00123";
        String scope = app.getString("identity");
        long started = row.getLong("date");
        int type = row.getInt("type");
        String rowId = "41";
        assertTrue(TrackedCallRules.eligible(app, scope, providerNumber, started, rowId));
        assertSame(app, TrackedCallRules.match(new JSONArray().put(app), scope, providerNumber, started, rowId));

        JSONObject unconfirmed = app.put("confirmation", "not_confirmed");
        JSONObject initial = TrackedCallRules.measured(unconfirmed, rowId, started, type, 0);
        assertFalse(initial.getBoolean("connected"));
        assertTrue(TrackedCallRules.eligible(initial, scope, providerNumber, started, rowId));
        JSONObject measured = TrackedCallRules.measured(initial, rowId, started, type, row.getLong("duration"));
        assertEquals("call_log", measured.getString("confirmation"));
        assertTrue(measured.getBoolean("connected"));
        assertEquals("answered", measured.getString("result"));
        assertEquals(58, measured.getLong("durationSeconds"));
        assertEquals(100, measured.getInt("rawType"));
        assertEquals(5, measured.getLong("ringSeconds"));
        assertEquals(58, TrackedCallRules.merge(measured, initial).getLong("durationSeconds"));

        CallRecordingPick.Call wanted = CallRecordingPick.forTrackedCall(measured);
        assertEquals(started, wanted.startedMs);
        assertEquals(CallRecordingPick.key("fictional-lead", tap), wanted.key);
        JSONObject recording = new JSONObject().put("source", "tree:oneplus-call")
            .put("name", "call_20261213194830.m4a").put("addedMs", started + 1_000)
            .put("durationMs", 55_000);
        List<JSONObject> files = Collections.singletonList(recording);
        TimeZone zone = TimeZone.getTimeZone("Asia/Kolkata");
        assertNull(CallRecordingPick.pick(files, CallRecordingPick.forTrackedCall(unconfirmed), "", null, zone).recording);
        assertSame(recording, CallRecordingPick.pick(files, wanted, "", null, zone).recording);
    }
    @Test public void onePlusIncomingIsRecordableButCannotMeasureAnOutgoingPin() throws Exception {
        assertEquals("incoming", CallLogRules.direction(CallLogRules.normalType(101, 58, false)));
        assertTrue(CallLogRules.wantsRecording("incoming", 58));
        assertFalse(TrackedCallRules.measuresDial(101, 58));
        assertTrue(TrackedCallRules.measuresDial(2, 58));
        assertTrue(TrackedCallRules.measuresDial(150, 58));
        assertFalse(TrackedCallRules.measuresDial(150, 0));
        JSONObject unknown = TrackedCallRules.measured(pin("odd", "workspace:person"), "42", 1500, 150, 0);
        assertEquals("not_confirmed", unknown.getString("confirmation"));
        assertEquals(150, unknown.getInt("rawType"));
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
        rows.put(0, TrackedCallRules.measured(app, "244", start, 2, 0));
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
        JSONObject first = TrackedCallRules.measured(dial("first", start), "244", start, 2, 0);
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
        JSONObject observed = TrackedCallRules.measured(dial("first", start).put("endObserved", true), "244", start, 2, 0);
        assertEquals(39, observed.getLong("ringSeconds"));
        JSONObject recovered = TrackedCallRules.measured(dial("second", start).put("endedMs", start + 3_600_000), "245", start, 2, 0);
        assertTrue(recovered.isNull("ringSeconds"));
        JSONObject ended = dial("first", start).put("endObserved", true);
        JSONObject oldWorker = new JSONObject(ended.toString()).put("endObserved", false).put("endedMs", start + 3_600_000);
        JSONObject keptEnd = TrackedCallRules.merge(ended, oldWorker);
        assertEquals(39, TrackedCallRules.measured(keptEnd, "244", start, 2, 0).getLong("ringSeconds"));
        JSONObject stale = new JSONObject(observed.toString()).put("ringSeconds", JSONObject.NULL);
        assertEquals(39, TrackedCallRules.merge(observed, stale).getLong("ringSeconds"));
    }
    @Test public void aLateDifferentProviderReadingCannotReplaceTheFirstBinding() throws Exception {
        long start = 1_800_000_000_000L;
        JSONObject first = TrackedCallRules.measured(dial("first", start).put("endObserved", true), "244", start, 2, 0);
        JSONObject second = new JSONObject(first.toString()).put("logId", "245").put("durationSeconds", 99).put("connected", true).put("ringSeconds", 0);
        JSONObject result = TrackedCallRules.merge(first, second);
        assertEquals("244", result.getString("logId"));
        assertEquals(0, result.getLong("durationSeconds"));
        assertFalse(result.getBoolean("connected"));
        assertEquals(39, result.getLong("ringSeconds"));
    }
    @Test public void apk214PredialPauseIsNotRingingAndIntentTimeStaysAvailableForMatching() throws Exception {
        long tap = CallLogRules.startedMs("2026-12-04T14:55:56Z"); // 20:25:56 IST
        long dial = tap + 21_000;
        JSONObject pin = dial("apk214", tap).put("endedMs", tap + 46_000).put("endObserved", true);
        JSONObject result = TrackedCallRules.measured(pin, "254", dial, 2, 0);
        assertEquals(25, result.getLong("ringSeconds"));
        assertEquals(tap, result.getLong("startedMs"));
        assertEquals(dial, result.getLong("logStartedMs"));
        assertFalse(result.getBoolean("connected"));
        // APK 213: 29 s pre-dial pause, then 38 s ringing, not 66+ seconds.
        pin = dial("apk213", tap).put("endedMs", tap + 67_000).put("endObserved", true);
        assertEquals(38, TrackedCallRules.measured(pin, "253", tap + 29_000, 2, 0).getLong("ringSeconds"));
    }
    @Test public void providerStartSubtractsTalkAndRequiresObservedEndEvenOnReplay() throws Exception {
        long tap = 1_800_000_000_000L;
        JSONObject pin = dial("answered", tap).put("endedMs", tap + 66_000).put("endObserved", true);
        assertEquals(5, TrackedCallRules.measured(pin, "254", tap + 21_000, 2, 40).getLong("ringSeconds"));
        pin.put("endObserved", false).put("endedMs", tap + 3_600_000);
        assertTrue(TrackedCallRules.measured(pin, "254", tap + 21_000, 2, 40).isNull("ringSeconds"));
        pin.put("endObserved", true).put("endedMs", tap + 20_000);
        assertTrue(TrackedCallRules.measured(pin, "254", tap + 21_000, 2, 0).isNull("ringSeconds"));
    }
    @Test public void staleSnapshotCannotRestorePredialRingOrUndoProviderTime() throws Exception {
        long tap = 1_800_000_000_000L;
        JSONObject pin = dial("apk214", tap).put("endedMs", tap + 46_000).put("endObserved", true);
        JSONObject legacy = new JSONObject(pin.toString()).put("logId", "254").put("logStartedMs", tap + 21_000)
            .put("confirmation", "call_log").put("durationSeconds", 0).put("ringSeconds", 46);
        JSONObject result = TrackedCallRules.measured(legacy, "254", tap + 21_000, 2, 0);
        assertEquals(25, result.getLong("ringSeconds"));
        assertEquals(25, TrackedCallRules.merge(result, legacy).getLong("ringSeconds"));
        // Worker may read before the live callback persists its observed end.
        JSONObject worker = new JSONObject(result.toString()).put("endObserved", false).put("endedMs", tap + 3_600_000);
        assertEquals(25, TrackedCallRules.merge(result, worker).getLong("ringSeconds"));
    }

}
