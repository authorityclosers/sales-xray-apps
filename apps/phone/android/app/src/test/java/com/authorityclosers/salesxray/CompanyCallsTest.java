package com.authorityclosers.salesxray;

import static org.junit.Assert.*;
import java.util.Collections;
import java.util.Map;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

public class CompanyCallsTest {
    @Test public void onlyAConfirmedSingleLineNeedsNoChoice() throws Exception {
        JSONArray lines = new JSONArray().put(new JSONObject().put("id", "first").put("account", "a"));
        WorkSim single = new WorkSim(1, lines, "");
        assertEquals("single", single.mode);
        assertTrue(single.accepts("a"));
        assertFalse(single.accepts("b"));
        for (int slots : new int[]{0, 2}) {
            WorkSim unknown = new WorkSim(slots, lines, "");
            assertEquals("ask", unknown.mode);
            assertFalse(unknown.accepts(null));
            assertFalse(unknown.accepts("a"));
        }
        lines.put(new JSONObject().put("id", "second").put("account", "b"));
        assertEquals("ask", new WorkSim(1, lines, "missing").mode);
        WorkSim chosen = new WorkSim(2, lines, "second");
        assertEquals("chosen", chosen.mode);
        assertTrue(chosen.accepts("b"));
        assertFalse(chosen.accepts("a"));
        assertFalse(chosen.accepts(""));
    }

    @Test public void stateAndHeartbeatStayInsideTheContract() throws Exception {
        assertEquals("unsupported", CallLogHealth.state(false, false, false, ""));
        assertEquals("off", CallLogHealth.state(true, false, false, ""));
        assertEquals("paused_permission", CallLogHealth.state(true, true, false, "ok"));
        assertEquals("paused_signed_out", CallLogHealth.state(true, true, true, "signed_out"));
        assertEquals("paused_other_company", CallLogHealth.state(true, true, true, "other_company"));
        for (String reason : new String[]{"offline", "server", "battery", "restarted", "updated", "choose_sim"}) {
            assertEquals("on", CallLogHealth.state(true, true, true, reason));
            assertFalse(CallLogHealth.message(reason).isEmpty());
        }
        JSONObject health = new JSONObject().put("v", 1).put("state", "on").put("lastCheckedAt", JSONObject.NULL)
            .put("waiting", 3).put("sims", new JSONArray().put("private")).put("lastLoggedAt", 3);
        JSONObject body = CallLogHealth.heartbeat(health, "1.2.3");
        assertEquals(4, body.length());
        assertEquals("on", body.getString("state"));
        assertTrue(body.isNull("lastCheckedAt"));
        assertEquals(3, body.getInt("waiting"));
        assertEquals("1.2.3", body.getString("appVersion"));
    }

    @Test public void strangerSuffixCollisionAndOldCallsNeverReachTheWire() throws Exception {
        String digits = "5".repeat(10);
        String lead = "+91" + digits;
        Map<String, String> book = Collections.singletonMap(digits, lead);
        assertNull(PendingCallRules.match(book, "+44" + digits));
        assertNull(PendingCallRules.match(book, "sip:" + digits));
        assertNull(PendingCallRules.match(book, null));
        assertEquals(lead, PendingCallRules.match(book, digits));
        JSONArray rows = new JSONArray();
        for (int n = 0; n < 3; n++) rows.put(new JSONObject().put("number", n == 2 ? "+44" + digits : digits)
            .put("started_at", CallLogRules.iso(1000 + n)).put("log_id", "row" + n)
            .put("account", "local").put("note", "local"));
        JSONArray wire = PendingCallRules.eligible(rows, book, 1001);
        assertEquals(1, wire.length());
        assertEquals("row1", wire.getJSONObject(0).getString("log_id"));
        assertEquals(lead, wire.getJSONObject(0).getString("number"));
        assertEquals(3, wire.getJSONObject(0).length());
        assertEquals(0, PendingCallRules.eligible(rows, Collections.emptyMap(), 1001).length());
    }

    @Test public void replayChecksTheCurrentLineAndStripsLocalMetadata() throws Exception {
        JSONArray lines = new JSONArray().put(new JSONObject().put("id", "selected").put("account", "work"));
        WorkSim line = new WorkSim(2, lines, "selected");
        String lead = "6".repeat(10);
        Map<String, String> book = Collections.singletonMap(lead, lead);
        JSONArray rows = new JSONArray();
        for (String id : new String[]{"work", "other", ""}) {
            rows.put(new JSONObject().put("number", lead).put("localAccount", id).put("started_at", CallLogRules.iso(2)));
        }
        JSONArray wire = PendingCallRules.eligible(rows, book, 1, line);
        assertEquals(1, wire.length());
        assertFalse(wire.getJSONObject(0).has("localAccount"));
    }

    @Test public void internationalPrefixesRemainDistinctOnReadAndReplay() throws Exception {
        String digits = "65" + "8".repeat(8);
        String local = "+91" + digits;
        Map<String, String> book = new java.util.HashMap<>();
        book.put(CaptureRules.canonicalPhone(local), local);
        for (String raw : new String[]{"+" + digits, "00" + digits}) {
            assertFalse(CaptureRules.samePhone(local, raw));
            assertNull(PendingCallRules.match(book, raw));
            assertEquals(0, PendingCallRules.eligible(new JSONArray().put(new JSONObject().put("number", raw)), book).length());
        }
        String other = "+1" + digits;
        book.put(CaptureRules.canonicalPhone(other), other);
        assertEquals(local, PendingCallRules.match(book, digits));
        assertEquals(other, PendingCallRules.match(book, other));
    }

    @Test public void dialResultsRequireTheSameVerifiedSellerAndPage() {
        assertTrue(PhoneBridge.sameSeller("team:a", "team:a", 1, 1));
        assertFalse(PhoneBridge.sameSeller("team:a", "team:b", 1, 1));
        assertFalse(PhoneBridge.sameSeller("team:a", "", 1, 1));
        assertFalse(PhoneBridge.sameSeller("team:a", "team:a", 1, 2));
    }

    @Test public void localBookExpiresOnEitherClock() {
        long day = 86_400_000;
        assertTrue(LeadIndex.valid(100, day, 100, day));
        assertFalse(LeadIndex.valid(100, day + 100, 100, 101));
        assertFalse(LeadIndex.valid(100, 101, 100, day + 100));
        assertFalse(LeadIndex.valid(100, 99, 100, 101));
        assertFalse(LeadIndex.valid(100_000_000, 103_600_000, 36_000_000, 1_800_000));
    }

    @Test public void mixedAcknowledgementKeepsAnUnresolvedLead() throws Exception {
        JSONArray batch = new JSONArray();
        for (String id : new String[]{"a", "b"}) batch.put(new JSONObject().put("log_id", id).put("started_at", "now"));
        JSONObject answer = new JSONObject().put("logged", 1).put("already", 0).put("skipped", 1)
            .put("calls", new JSONArray().put(new JSONObject().put("log_id", "b").put("event_id", "accepted")));
        JSONArray remaining = PendingCallRules.acknowledge(batch, batch, answer);
        assertEquals(1, remaining.length());
        assertEquals("a", remaining.getJSONObject(0).getString("log_id"));
    }

    @Test public void disclosureNamesOnlyTheSelectedCompany() throws Exception {
        JSONObject row = new JSONObject().put("tenant_id", "team").put("name", "Team")
            .put("kind", "organisation").put("sales_xray_enabled", true);
        JSONObject directory = new JSONObject().put("selected_tenant_id", "team").put("workspaces", new JSONArray().put(row));
        assertEquals("Team", CompanyConsent.company(directory, "team"));
        assertEquals("", CompanyConsent.company(directory, "second"));
        directory.put("selected_tenant_id", "second");
        assertEquals("", CompanyConsent.company(directory, "team"));
        directory.put("selected_tenant_id", "team");
        row.put("sales_xray_enabled", false);
        assertEquals("", CompanyConsent.company(directory, "team"));
    }

    @Test public void aReminderNeedsTheSellersMeasuredCallInThisWindow() throws Exception {
        JSONObject pin = new JSONObject().put("identity", "team:a").put("appCallId", "attempt").put("startedMs", 50);
        assertFalse(AfterCall.eligible(pin, "team:a", 10, 70));
        pin.put("logStartedMs", 55).put("logId", "row").put("confirmation", "call_log");
        assertTrue(AfterCall.eligible(pin, "team:a", 10, 70));
        assertFalse(AfterCall.eligible(pin, "team:b", 10, 70));
        assertFalse(AfterCall.eligible(pin, "team:a", 60, 70));
        pin.put("handled", true);
        assertFalse(AfterCall.eligible(pin, "team:a", 10, 70));
    }

    @Test public void deliveredRemindersAreSavedOnlyAfterPosting() {
        int[] saved = {0};
        assertFalse(AfterCall.notifyOnce(() -> false, () -> saved[0]++));
        assertEquals(0, saved[0]);
        assertTrue(AfterCall.notifyOnce(() -> true, () -> saved[0]++));
        assertEquals(1, saved[0]);
    }

    @Test public void reminderStorageCanRetry() {
        assertFalse(AfterCall.notifyOnce(() -> true, () -> { throw new IllegalStateException(); }));
        assertTrue(AfterCall.notifyOnce(() -> true, () -> {}));
    }

    @Test public void onlyTheRunningHistoryJobCanFinishAndRearm() {
        Object job = new Object();
        assertTrue(AfterCallJob.canFinish(job, job, false));
        assertFalse(AfterCallJob.canFinish(null, job, false));
        assertFalse(AfterCallJob.canFinish(job, job, true));
        assertFalse(AfterCallJob.canFinish(new Object(), job, false));
    }
}
