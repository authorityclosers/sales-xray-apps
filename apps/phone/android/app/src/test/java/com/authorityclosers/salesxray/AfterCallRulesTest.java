package com.authorityclosers.salesxray;

import static org.junit.Assert.*;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

public class AfterCallRulesTest {
    private static final long NOW = 1_765_400_000_000L;
    private static final String ME = "workspace:person";

    private JSONObject state(String talk) throws Exception {
        return new JSONObject().put("talk", talk).put("stage", "follow_up").put("note", "Send the brochure");
    }

    private JSONObject row(String key, long savedAt, String talk) throws Exception {
        return AfterCallRules.row(ME, key, "fictional-lead", "call-1", NOW - 60_000, savedAt, state(talk));
    }

    @Test public void aKeptAnswerComesBackAfterAKillForTheSamePersonOnly() throws Exception {
        JSONArray rows = AfterCallRules.keep(new JSONArray(), row("lead:call-1", NOW, "talked"), NOW);
        // What a restarted process reads back from the preferences text.
        JSONArray reopened = new JSONArray(rows.toString());
        JSONArray mine = AfterCallRules.read(reopened, ME, NOW + 5_000);
        assertEquals(1, mine.length());
        assertEquals("talked", mine.getJSONObject(0).getJSONObject("state").getString("talk"));
        assertEquals("call-1", mine.getJSONObject(0).getString("appCallId"));
        assertEquals(0, AfterCallRules.read(reopened, "workspace:someone-else", NOW).length());
        assertEquals(0, AfterCallRules.read(reopened, "", NOW).length());
    }

    @Test public void aLaterPickReplacesAndALateOlderWriteNeverUndoesIt() throws Exception {
        JSONArray rows = AfterCallRules.keep(new JSONArray(), row("lead:call-1", NOW, "talked"), NOW);
        rows = AfterCallRules.keep(rows, row("lead:call-1", NOW + 2_000, "missed"), NOW + 2_000);
        assertEquals(1, rows.length());
        rows = AfterCallRules.keep(rows, row("lead:call-1", NOW + 1_000, "talked"), NOW + 3_000);
        assertEquals(1, rows.length());
        assertEquals("missed", rows.getJSONObject(0).getJSONObject("state").getString("talk"));
        // The same write twice is harmless.
        rows = AfterCallRules.keep(rows, row("lead:call-1", NOW + 2_000, "missed"), NOW + 3_000);
        assertEquals(1, rows.length());
    }

    @Test public void savingOrForgettingTheCallClearsItsRowOnlyAndTwiceIsFine() throws Exception {
        JSONArray rows = AfterCallRules.keep(new JSONArray(), row("lead:call-1", NOW, "talked"), NOW);
        rows = AfterCallRules.keep(rows, AfterCallRules.row(ME, "lead-2:call-2", "lead-2", "call-2", NOW, NOW, state("talked")), NOW);
        rows = AfterCallRules.done(rows, ME, "lead:call-1");
        rows = AfterCallRules.done(rows, ME, "lead:call-1");
        assertEquals(1, rows.length());
        assertEquals("lead-2:call-2", rows.getJSONObject(0).getString("key"));
        // The native pin handled (forgetCall) clears by app call id; another person's row stays.
        rows = AfterCallRules.keep(rows, AfterCallRules.row("other:person", "lead-2:call-2", "lead-2", "call-2", NOW, NOW, state("talked")), NOW);
        rows = AfterCallRules.doneForCall(rows, ME, "call-2");
        assertEquals(1, rows.length());
        assertEquals("other:person", rows.getJSONObject(0).getString("identity"));
        assertSame(rows, AfterCallRules.doneForCall(rows, ME, ""));
    }

    @Test public void oldRowsExpireAndTheListStaysSmall() throws Exception {
        JSONArray rows = AfterCallRules.keep(new JSONArray(), row("old", NOW - AfterCallRules.KEEP_MS - 1, "talked"), NOW);
        assertEquals(0, AfterCallRules.read(rows, ME, NOW).length());
        rows = new JSONArray();
        for (int i = 0; i < AfterCallRules.MAX_ROWS + 5; i++)
            rows = AfterCallRules.keep(rows, row("lead:" + i, NOW + i, "talked"), NOW + i);
        assertEquals(AfterCallRules.MAX_ROWS, rows.length());
        JSONArray mine = AfterCallRules.read(rows, ME, NOW + 100);
        assertEquals("lead:" + (AfterCallRules.MAX_ROWS + 4), mine.getJSONObject(0).getString("key"));
        assertEquals("lead:5", mine.getJSONObject(mine.length() - 1).getString("key"));
    }

    @Test public void incompleteOrOversizedRowsAreRefused() throws Exception {
        assertNull(AfterCallRules.row("", "k", "lead", null, 0, NOW, state("talked")));
        assertNull(AfterCallRules.row(ME, "", "lead", null, 0, NOW, state("talked")));
        assertNull(AfterCallRules.row(ME, "k", "", null, 0, NOW, state("talked")));
        assertNull(AfterCallRules.row(ME, "k", "lead", null, 0, 0, state("talked")));
        assertNull(AfterCallRules.row(ME, "k", "lead", null, 0, NOW, null));
        StringBuilder long_ = new StringBuilder();
        for (int i = 0; i < AfterCallRules.MAX_STATE_CHARS; i++) long_.append('x');
        assertNull(AfterCallRules.row(ME, "k", "lead", null, 0, NOW, new JSONObject().put("note", long_.toString())));
        JSONObject manual = AfterCallRules.row(ME, "lead:log", "lead", null, 0, NOW, state("talked"));
        assertFalse(manual.has("appCallId"));
        assertFalse(manual.has("startedMs"));
    }
}
