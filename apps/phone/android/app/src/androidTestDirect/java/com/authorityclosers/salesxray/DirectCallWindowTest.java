package com.authorityclosers.salesxray;

import static org.junit.Assert.*;

import android.content.Context;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.database.MatrixCursor;
import androidx.test.core.app.ApplicationProvider;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;

/** Runs after the existing Direct tests in a fresh emulator profile with call access. */
@RunWith(AndroidJUnit4.class)
public class DirectCallWindowTest {
    private static final String SCOPE = "company:seller";
    private static final String NUMBER = "6".repeat(10);
    private final Context context = ApplicationProvider.getApplicationContext();

    private final class Source extends CallLogSource {
        long from, start;
        int receipts;
        boolean interrupt, interrupted;
        Source(Context app, long time) { super(app); start = time; }

        @Override CallLogSync.Response book() {
            return new CallLogSync.Response(200, "{\"tenant_id\":\"company\",\"person_id\":\"seller\","
                + "\"organisation_workspace\":true,\"numbers\":[\"+91" + NUMBER + "\"]}");
        }
        @Override int ready() { return 1; }
        @Override Cursor lines(long floor) {
            MatrixCursor cursor = new MatrixCursor(new String[]{"account", "date"});
            cursor.addRow(new Object[]{"work", start});
            return cursor;
        }
        @Override Cursor history(String[] columns, long floor, long time, long id) {
            from = time;
            MatrixCursor rows = new MatrixCursor(columns) {
                @Override public String getString(int column) {
                    if (interrupt && !interrupted && column == 1) {
                        interrupted = true;
                        CallLogSync.setOn(context, false, "");
                    }
                    return super.getString(column);
                }
            };
            if (time <= start) {
                if (!interrupt) rows.addRow(new Object[]{1L, "+" + NUMBER, start, 15, 1, "work", null});
                rows.addRow(new Object[]{2L, NUMBER, start, 20, 2, "work", null});
            }
            return rows;
        }
        @Override CallLogSync.Response post(String path, String body, String scope) {
            assertEquals(SCOPE, scope);
            if (path.endsWith("phone-log")) {
                try {
                    JSONArray calls = new JSONObject(body).getJSONArray("calls");
                    assertEquals(1, calls.length());
                    assertEquals("2", calls.getJSONObject(0).getString("log_id"));
                    receipts++;
                } catch (Exception invalid) { throw new AssertionError(invalid); }
                return new CallLogSync.Response(200, "{\"logged\":1,\"already\":0,\"skipped\":0}");
            }
            return new CallLogSync.Response(200, "{}");
        }
    }

    @Test public void directMatchRepairSellerAndStop() throws Exception {
        assertTrue(BuildConfig.DIRECT);
        assertTrue(CallLogSync.hasHistoryAccess(context));
        CallLogSync.authorize(context, SCOPE);
        assertTrue(CallLogSync.setOn(context, true, ""));
        SharedPreferences p = CallLogSync.prefs(context);
        long start = p.getLong("consent_from_v1", 0);
        assertTrue(start > 0);
        Source f = new Source(context, start);
        CallLogSync.run(context, 0, f);
        assertEquals(1, f.receipts);
        assertFalse(p.contains(LeadIndex.KEY));
        long earlier = start - 3_600_000L;
        assertTrue(p.edit().putLong("since", start + 7_200_000L).putLong("deep_at", start + 6_300_000L)
            .putLong("deep_done", earlier).commit());
        CallLogSync.run(context, 0, f);
        assertEquals(earlier, p.getLong("deep_done", 0));
        assertEquals(start + 6_300_000L, f.from);
        assertTrue(p.edit().putLong("deep_done", earlier - 86_400_000L).commit());
        CallLogSync.run(context, 0, f);
        assertEquals(start, f.from);
        assertTrue(p.getLong("deep_done", 0) > earlier);

        assertTrue(PhoneBridge.sameSeller(SCOPE, SCOPE, 1, 1));
        assertFalse(PhoneBridge.sameSeller(SCOPE, "company:other", 1, 1));
        assertFalse(PhoneBridge.sameSeller(SCOPE, SCOPE, 1, 2));
        TrackedCalls.save(context, new JSONObject().put("identity", SCOPE).put("appCallId", "dial")
            .put("number", NUMBER).put("startedMs", start));
        f.interrupt = true;
        CallLogSync.run(context, 365, f);
        assertTrue(f.interrupted);
        assertFalse(CallLogSync.isOn(context));
        assertFalse(TrackedCalls.find(context, SCOPE, "dial").has("logId"));
        assertEquals(2, f.receipts);
        assertTrue(CallLogSync.setOn(context, true, ""));
        CallLogSync.signOut(context);
        CallLogSync.run(context, 0, f);
        assertFalse(CallLogSync.isOn(context));
    }
}
