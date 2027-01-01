package com.authorityclosers.salesxray;

import static org.junit.Assert.*;

import android.content.Context;
import android.content.SharedPreferences;
import android.webkit.CookieManager;
import androidx.test.core.app.ApplicationProvider;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;

/** Same instrumentation APK exercises both installed versions. No real account or requests. */
@RunWith(AndroidJUnit4.class)
public class InstalledCompanyTest {
    private static final String SITE = "https://session.example.invalid/";
    private static final String SCOPE = "workspace:seller";
    private final Context c = ApplicationProvider.getApplicationContext();

    static void assertSession(Context context) {
        String session = CookieManager.getInstance().getCookie(SITE);
        assertTrue(session != null && session.contains("fixture=seller"));
        assertEquals(SCOPE, context.getSharedPreferences("sx_call_log", Context.MODE_PRIVATE)
            .getString("workspace_identity", ""));
    }

    @Test public void installedAccount() throws Exception {
        android.content.pm.PackageInfo app = c.getPackageManager().getPackageInfo(c.getPackageName(), 0);
        assertEquals(100218L, app.getLongVersionCode());
        assertEquals("1.0.218", app.versionName);
        assertTrue(CallLogSync.hasHistoryAccess(c));
        CookieManager cookies = CookieManager.getInstance();
        cookies.setCookie(SITE, "fixture=seller; Max-Age=1800; Path=/; Secure; HttpOnly");
        cookies.flush();
        CallLogSync.authorize(c, SCOPE);
        SharedPreferences p = c.getSharedPreferences("sx_call_log", Context.MODE_PRIVATE);
        long start = System.currentTimeMillis() - 60_000L;
        JSONObject row = new JSONObject().put("number", "5".repeat(10)).put("log_id", "earlier")
            .put("started_at", CallLogRules.iso(start)).put("duration_seconds", 20).put("direction", "incoming");
        assertTrue(p.edit().putBoolean("on", true).putLong("consent_from_v1", start).putLong("since", start)
            .putString("pending_rows_v1:" + SCOPE, new JSONArray().put(row).toString()).commit());
        JSONObject dial = new JSONObject().put("appCallId", "previous").put("identity", SCOPE)
            .put("leadId", "lead").put("startedMs", start).put("endedMs", start + 20000)
            .put("logId", "earlier").put("durationSeconds", 20).put("confirmation", "call_log")
            .put("ack", "previous").put("recording", new JSONObject().put("source", "fixture"));
        assertTrue(c.getSharedPreferences("sx_calls", Context.MODE_PRIVATE).edit().putString("last", dial.toString()).commit());
        JSONArray dials = new JSONArray().put(dial).put(new JSONObject(dial.toString()).put("identity", "workspace:other"));
        assertTrue(c.getSharedPreferences("sx_tracked_calls_v1", Context.MODE_PRIVATE).edit().putString("calls", dials.toString()).commit());
        assertTrue(p.edit().putString("pending_rows_v1:workspace:other", new JSONArray().put(row).toString()).commit());
        assertSession(c);
        assertTrue(CallLogSync.isOn(c));
        assertEquals(1, CallLogSync.status(c).getInt("pending"));
    }
}
