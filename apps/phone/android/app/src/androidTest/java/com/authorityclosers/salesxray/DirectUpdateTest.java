package com.authorityclosers.salesxray;

import static org.junit.Assert.*;

import android.app.Instrumentation;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.SystemClock;
import android.webkit.CookieManager;
import android.webkit.WebView;
import androidx.test.platform.app.InstrumentationRegistry;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.TimeUnit;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

/** Seed and verify run in separate processes across an in-place Direct update. */
public class DirectUpdateTest {
    private final Instrumentation test = InstrumentationRegistry.getInstrumentation();
    private final Context app = test.getTargetContext();
    private final boolean on = Boolean.parseBoolean(InstrumentationRegistry.getArguments().getString("enabled"));
    private final String site = LeadAlerts.serverUrl(app);
    private WebView web;

    private SharedPreferences prefs(String name) { return app.getSharedPreferences(name, 0); }

    private String js(String script) throws Exception {
        ArrayBlockingQueue<String> results = new ArrayBlockingQueue<>(1);
        test.runOnMainSync(() -> web.evaluateJavascript(script, results::offer));
        String value = results.poll(10, TimeUnit.SECONDS);
        assertNotNull(value);
        return value;
    }

    private void await(String condition) throws Exception {
        for (int i = 0; i < 100; i++) {
            if ("true".equals(js("Boolean(" + condition + ")"))) return;
            SystemClock.sleep(100);
        }
        fail(condition);
    }

    private void page() throws Exception {
        assertEquals("https://salesxray.authorityclosers.com", site);
        test.runOnMainSync(() -> {
            web = new WebView(app);
            web.getSettings().setBlockNetworkLoads(true);
            web.getSettings().setJavaScriptEnabled(true);
            web.getSettings().setDomStorageEnabled(true);
            web.loadDataWithBaseURL(site + "/", "<div id='fixture'></div>", "text/html", "UTF-8", null);
        });
        await("document.getElementById('fixture')");
        js("window.req=indexedDB.open('sx-outbox',1);req.onupgradeneeded=()=>req.result.createObjectStore('items',{keyPath:'id'});"
            + "req.onsuccess=()=>window.db=req.result");
        await("window.db");
    }

    @Test public void seed() throws Exception {
        assertEquals("0.3.92", app.getPackageManager().getPackageInfo(app.getPackageName(), 0).versionName);
        page();
        CookieManager cookies = CookieManager.getInstance();
        cookies.setCookie(site, "sx_fixture=present; Secure; HttpOnly; Path=/; Max-Age=3600");
        cookies.flush();
        js("localStorage.setItem('fixture','waiting');let tx=db.transaction('items','readwrite');"
            + "tx.objectStore('items').put({id:'pending',kind:'feedback',at:Date.now(),"
            + "body:{file:new File(['fixture bytes'],'fixture.wav',{type:'audio/wav'})}});"
            + "tx.oncomplete=()=>window.saved=true");
        await("window.saved");
        long start = System.currentTimeMillis() - 60000;
        assertTrue(prefs("sx_call_log").edit().clear().putBoolean("on", on).putString("device", "device-" + on)
            .putString("sim", "work").putLong("since", 1234).commit());
        JSONObject offer = new JSONObject().put("eventId", "waiting").put("leadId", "first").put("startedMs", start)
            .put("key", "6581234567").put("seconds", 15).put("direction", "incoming")
            .put("recording", new JSONObject().put("source", "file:/fixture.wav"));
        assertTrue(prefs("sx_recording_queue").edit().clear().putString("queue", new JSONArray().put(offer).toString())
            .putString("used", "file:/used.wav").commit());
        JSONObject dial = new JSONObject().put("leadId", "second").put("number", "+6581234567")
            .put("startedMs", start).put("endedMs", start + 15000).put("final", true).put("result", "no_answer");
        assertTrue(prefs("sx_calls").edit().putString("last", dial.toString()).commit());
        SystemClock.sleep(2000);
    }

    @Test public void verify() throws Exception {
        assertTrue(app.getPackageManager().getPackageInfo(app.getPackageName(), 0).getLongVersionCode() > 1092);
        page();
        String session = CookieManager.getInstance().getCookie(site);
        assertTrue(session != null && session.contains("sx_fixture=present"));
        await("localStorage.getItem('fixture')==='waiting'");
        js("db.transaction('items').objectStore('items').get('pending').onsuccess=async e=>{"
            + "let f=e.target.result.body.file;window.intact=f.name==='fixture.wav' && (await f.text())==='fixture bytes'}");
        await("window.intact");
        assertTrue(prefs("sx_call_log").contains("on"));
        assertEquals(on, CallLogSync.isOn(app));
        assertEquals("device-" + on, CallLogSync.deviceId(app));
        assertEquals("work", prefs("sx_call_log").getString("sim", ""));
        assertEquals(1234, prefs("sx_call_log").getLong("since", 0));
        JSONArray items = RecordingQueue.pending(app).getJSONArray("items");
        assertEquals(1, items.length());
        assertEquals("waiting", items.getJSONObject(0).getString("eventId"));
        assertTrue(items.getJSONObject(0).isNull("recording"));
        assertFalse(items.getJSONObject(0).getBoolean("looking"));
        SharedPreferences queue = prefs("sx_recording_queue");
        assertEquals("file:/used.wav", queue.getString("used", ""));
        assertEquals("file:/fixture.wav", new JSONArray(queue.getString("queue", "")).getJSONObject(0)
            .getJSONObject("recording").getString("source"));
        JSONObject dial = new JSONObject(prefs("sx_calls").getString("last", ""));
        assertEquals("second", dial.getString("leadId"));
        assertEquals("+6581234567", dial.getString("number"));
        assertEquals("no_answer", dial.getString("result"));
    }
}
