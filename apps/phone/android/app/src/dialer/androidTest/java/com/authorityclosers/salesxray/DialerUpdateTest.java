package com.authorityclosers.salesxray;

import static org.junit.Assert.*;
import android.app.Instrumentation;
import android.app.job.JobInfo;
import android.app.job.JobScheduler;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.os.SystemClock;
import android.webkit.CookieManager;
import android.webkit.WebView;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import androidx.webkit.WebViewCompat;
import java.io.File;
import java.io.InputStream;
import java.util.Collections;
import java.util.Scanner;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.TimeUnit;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;

@RunWith(AndroidJUnit4.class)
public class DialerUpdateTest {
    private static final String SITE = "https://app.salesxray.in";
    private static final String SCOPE = "fixture:member";
    static final String PRIOR_LEAD = "33333333-3333-4333-8333-333333333333";
    private static final String LEAD = "11111111-1111-4111-8111-111111111111";
    private static final String QUESTION = "document.querySelectorAll('section[data-after-call]').length";
    private final Instrumentation test = InstrumentationRegistry.getInstrumentation();
    private final Context app = test.getTargetContext();
    SharedPreferences prefs(String name) { return app.getSharedPreferences(name, 0); }
    WebView web;
    private MainActivity activity;

    String js(String script) throws Exception {
        ArrayBlockingQueue<String> result = new ArrayBlockingQueue<>(1);
        test.runOnMainSync(() -> web.evaluateJavascript(script, result::offer));
        String value = result.poll(8, TimeUnit.SECONDS);
        assertNotNull("WebView reply", value);
        return value;
    }

    void waitFor(String condition) throws Exception {
        for (int i = 0; i < 125; i++) {
            if ("true".equals(js("Boolean(" + condition + ")"))) return;
            SystemClock.sleep(200);
        }
        fail("WebView condition: " + condition + " state " + js("[location.pathname,document.readyState,"
            + "document.querySelectorAll('button').length,document.body?.innerText.slice(0,200).replace(/[0-9]/g,'_')]"));
    }

    private String version() throws Exception {
        return app.getPackageManager().getPackageInfo(app.getPackageName(), 0).versionName;
    }

    @Test public void seed() throws Exception {
        boolean older = version().equals("1.0.154");
        assertTrue(older || version().equals("1.0.218"));
        test.runOnMainSync(() -> {
            web = new WebView(app);
            web.getSettings().setJavaScriptEnabled(true);
            web.getSettings().setDomStorageEnabled(true);
            web.loadDataWithBaseURL(SITE + "/", "<body id=seed>", "text/html", "UTF-8", null);
        });
        waitFor("document.getElementById('seed')");
        js("localStorage.setItem('sx.last-access', JSON.stringify({at:Date.now(),choices:{person_id:'member',selected_tenant_id:'fixture',workspaces:[{tenant_id:'fixture',kind:'organisation'}]}}));"
            + "localStorage.setItem('sx.recordingLine.today','old');"
            + "const base={identity:'fixture:member',method:'POST',at:Date.now(),nextAt:Date.now()+600000,state:'waiting'};"
            + "const writes=[{...base,id:'auto',url:'/v1/lead-desk/leads/sample/calls/phone',body:'old'},"
            + "{...base,id:'note',url:'/notes',body:'edit'}];"
            + "localStorage.setItem('sx-writes:v1',JSON.stringify(writes));"
            + "const db=indexedDB.open('sx-writes',1); db.onupgradeneeded=()=>db.result.createObjectStore('queue');"
            + "db.onsuccess=()=>{const tx=db.result.transaction('queue','readwrite');tx.objectStore('queue').put(writes,'list');"
            + "tx.oncomplete=()=>{db.result.close();window.seeded=true}}");
        waitFor("window.seeded");
        CookieManager cookies = CookieManager.getInstance();
        cookies.setCookie(SITE + "/", "sx_fixture=present; Max-Age=3600; Path=/; Secure; HttpOnly");
        cookies.flush();
        assertTrue(prefs("sx_call_log").edit().putBoolean("on", true).putLong("consent_from_v1", 1)
            .putString("workspace_identity", SCOPE).putString("person", "member")
            .putString("pending_rows_v1:" + SCOPE, "[{}]").commit());
        for (String name : new String[]{"sx_recording_queue","sx_auto_capture","sx_recording_folders",
                "sx_recordings","sx_outcomes","sx_permission_asks","sx_capture_health"})
            assertTrue(prefs(name).edit().putBoolean("on", true).putString("job:waiting", "old").commit());
        JSONObject pin = new JSONObject().put("leadId", PRIOR_LEAD).put("startedMs", System.currentTimeMillis() - 60000)
            .put("durationSeconds", 47).put("endedMs", System.currentTimeMillis()).put("ringSeconds", 11)
            .put("connected", true).put("recording", "suggestion").put("logId", "old").put("number", "unused");
        if (!older) {
            pin.put("identity", SCOPE).put("appCallId", "waiting");
            JSONObject done = new JSONObject(pin.toString()).put("appCallId", "answered").put("handled", true);
            assertTrue(prefs("sx_tracked_calls_v1").edit().putString("calls",
                new JSONArray().put(pin).put(done).toString()).commit());
        }
        assertTrue(prefs("sx_calls").edit().putString("last", pin.toString()).commit());
        JobScheduler scheduler = app.getSystemService(JobScheduler.class);
        ComponentName service = new ComponentName(app, "androidx.work.impl.background.systemjob.SystemJobService");
        app.getPackageManager().setComponentEnabledSetting(service, 1, android.content.pm.PackageManager.DONT_KILL_APP);
        assertEquals(JobScheduler.RESULT_SUCCESS, scheduler.schedule(new JobInfo.Builder(716, service)
            .setMinimumLatency(3600000).build()));
        assertNotNull(scheduler.getPendingJob(716));
        SystemClock.sleep(1600);
    }

    private Intent open() {
        return new Intent(app, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
    }

    void launch() throws Exception {
        activity = (MainActivity) test.startActivitySync(open());
        test.runOnMainSync(() -> web = activity.getBridge().getWebView());
        waitFor("location.pathname==='/dashboard/' && typeof window.SXPhone?.callLogHealth==='function'");
    }

    @Test public void verifyUpdate() throws Exception {
        assertEquals("1.0.219", version());
        // Application has started, but no Activity or WebView of the candidate has opened yet.
        assertTrue(prefs("sx_lead_dials").getBoolean("clean", false));
        for (String name : new String[]{"sx_call_log","sx_calls","sx_tracked_calls_v1","sx_recording_queue",
                "sx_auto_capture","sx_recording_folders","sx_recordings","sx_outcomes","sx_permission_asks","sx_capture_health"})
            assertTrue(name, prefs(name).getAll().isEmpty());
        assertNull(app.getSystemService(JobScheduler.class).getPendingJob(716));
        assertFalse(new File(app.getNoBackupFilesDir(), "androidx.work.workdb").exists());
        JSONArray rows = new JSONArray(prefs("sx_lead_dials").getString("rows", ""));
        assertEquals(1, rows.length());
        JSONObject row = rows.getJSONObject(0);
        assertEquals(4, row.length());
        assertEquals(SCOPE, row.getString("identity"));
        assertEquals(PRIOR_LEAD, row.getString("leadId"));
        assertTrue(row.getLong("startedMs") > 0);
        assertFalse(row.getString("appCallId").isEmpty());
        String cookie = CookieManager.getInstance().getCookie(SITE + "/");
        assertTrue("session persisted", cookie != null && cookie.contains("sx_fixture=present"));
        launch();
        waitFor("navigator.userAgent.includes('SalesXrayApp/1.0.219 SalesXrayCompany/1')");
        waitFor("SXPhone.callLogHealth().state==='unsupported'");
        waitFor("JSON.parse(localStorage.getItem('sx.last-access')).choices.selected_tenant_id==='fixture'");
        waitFor("!localStorage.getItem('sx.recordingLine.today') && !localStorage.getItem('sx-writes:v1').includes('old')");
        js("const db=indexedDB.open('sx-writes',1);db.onsuccess=()=>{const r=db.result.transaction('queue')"
            + ".objectStore('queue').get('list');r.onsuccess=()=>window.mirror=r.result}");
        waitFor("window.mirror?.length===1 && mirror[0].body==='edit'");
        js("window.replies={};SXPhone.addEventListener('message',e=>{let r=JSON.parse(e.data);replies[r.id]=r});"
            + "for(const method of ['status','callLogHealth','callLogSetup','pickRecordingsFolder','autoCaptureSetup','list','pendingCalls'])"
            + "SXPhone.postMessage(JSON.stringify({id:method,method,args:{identity:'fixture:member',on:true}}))");
        waitFor("replies.pendingCalls?.result.length===1 && replies.pendingCalls.result[0].confirmation==='lead_start'"
            + " && replies.pendingCalls.result[0].durationSeconds===null && replies.callLogHealth.result.state==='unsupported'"
            + " && replies.status.result.callAccess && !replies.status.result.autoCapture"
            + " && ['callLogSetup','pickRecordingsFolder','autoCaptureSetup','list'].every(k=>replies[k].ok===false)");
    }

    private void lead(String member) throws Exception {
        launch();
        String script;
        try (InputStream file = test.getContext().getAssets().open("company.js")) {
            script = new Scanner(file, "UTF-8").useDelimiter("\\A").next().replace("MEMBER", member);
        }
        test.runOnMainSync(() -> {
            WebViewCompat.addDocumentStartJavaScript(web, script, Collections.singleton(SITE));
            web.loadUrl(SITE + "/leads/?lead=" + LEAD);
        });
        waitFor("location.pathname.startsWith('/leads') && window.writes && typeof window.SXPhone?.callLogHealth==='function'");
    }

    private void dial() throws Exception {
        waitFor("document.querySelector('[aria-label=\"Call Sample\"]')");
        IntentFilter filter = new IntentFilter(Intent.ACTION_DIAL);
        filter.addDataScheme("tel");
        Instrumentation.ActivityMonitor monitor = test.addMonitor(filter, null, false);
        js("document.querySelector('[aria-label=\"Call Sample\"]').click()");
        for (int i = 0; i < 100 && MainActivity.inFront; i++) SystemClock.sleep(100);
        assertFalse("dialer opened", MainActivity.inFront);
        assertEquals(1, monitor.getHits());
        test.removeMonitor(monitor);
        SystemClock.sleep(1800);
    }

    void question() throws Exception {
        waitFor(QUESTION + "===1 && document.body.innerText.includes('How did it go?')"
            + " && /Time away from the app: [0-9]+:[0-9]{2}/.test(document.body.innerText)");
        assertEquals("0", js("writes.length"));
        assertEquals("false", js("/logged automatically|talked for|recordings folder|call logging|set up call|logged, with their recording/i.test(document.body.innerText)"));
        assertEquals("true", js("document.documentElement.scrollWidth<=innerWidth+1"));
    }

    private void resume() {
        test.runOnMainSync(() -> activity.startActivity(open()));
    }

    @Test public void answer() throws Exception {
        lead("member");
        dial();
        resume();
        question();
        js("window.__sxPhone.onNative('resume')");
        SystemClock.sleep(800);
        question();
        js("document.querySelector('[data-sx-feature=wrap_up_no_answer]').click()");
        waitFor("writes.length===2 && Date.parse(window.savedFollowUp)>Date.now()");
        assertEquals("true", js("writes[0].path.endsWith('/calls/phone') && !('duration_seconds' in writes[0].body)"
            + " && !!writes[0].body.tracked_started_at && writes[1].path.endsWith('/dispose') && writes[1].body.connected===false"));
        waitFor(QUESTION + "===0");
        js("window.__sxPhone.onNative('resume')");
        SystemClock.sleep(800);
        assertEquals("0", js(QUESTION));
        assertEquals("2", js("writes.length"));
        assertEquals("[]", prefs("sx_lead_dials").getString("rows", ""));
    }

    @Test public void leaveInDialer() throws Exception {
        lead("member");
        dial();
        assertTrue(prefs("sx_lead_dials").getString("rows", "").contains("tick"));
    }

    @Test public void differentSeller() throws Exception {
        lead("other");
        waitFor("document.querySelector('[aria-label=\"Call Sample\"]')");
        SystemClock.sleep(1000);
        assertEquals("0", js(QUESTION));
        assertEquals("0", js("writes.length"));
        assertEquals(1, new JSONArray(prefs("sx_lead_dials").getString("rows", "")).length());
    }

    @Test public void cancelAfterRestart() throws Exception {
        android.util.Log.i("DialerJourney", "restart");
        lead("member");
        android.util.Log.i("DialerJourney", "lead loaded");
        question();
        android.util.Log.i("DialerJourney", "single timed question");
        waitFor("document.querySelector('[data-sx-feature=wrap_up_didnt_call]')");
        js("document.querySelector('[data-sx-feature=wrap_up_didnt_call]').click()");
        waitFor(QUESTION + "===0");
        android.util.Log.i("DialerJourney", "cancelled");
        js("window.__sxPhone.onNative('resume')");
        SystemClock.sleep(800);
        assertEquals("0", js(QUESTION));
        assertEquals("0", js("writes.length"));
        assertEquals("[]", prefs("sx_lead_dials").getString("rows", ""));
    }

    String fixture(String name) throws Exception {
        try (InputStream file = test.getContext().getAssets().open(name)) {
            return new Scanner(file, "UTF-8").useDelimiter("\\A").next();
        }
    }

    void page(String route) {
        test.runOnMainSync(() -> web.loadUrl(SITE + route));
    }

    private void click(String feature) throws Exception {
        String node = "document.querySelector('[data-sx-feature=" + feature + "]')";
        waitFor(node + "?.getClientRects().length && !" + node + ".disabled");
        js(node + ".click()");
    }

    private void picture(String name, String ready) throws Exception {
        android.util.Log.i("DialerPictures", "Waiting for " + name);
        if (ready != null) {
            waitFor(ready);
            js("window.frameReady=false;document.fonts.ready.then(()=>requestAnimationFrame(()=>"
                + "requestAnimationFrame(()=>window.frameReady=true)))");
            waitFor("window.frameReady");
            SystemClock.sleep(1500);
            waitFor(ready);
            assertTrue(MainActivity.inFront);
        } else {
            String dialer = app.getSystemService(android.telecom.TelecomManager.class).getDefaultDialerPackage();
            assertNotNull(dialer);
            boolean focused = false;
            for (int i = 0; i < 60; i++) {
                android.view.accessibility.AccessibilityNodeInfo root = test.getUiAutomation().getRootInActiveWindow();
                if (root != null && dialer.equals(root.getPackageName())) {
                    focused = true;
                    break;
                }
                SystemClock.sleep(200);
            }
            assertTrue("System dialer focused", focused);
            SystemClock.sleep(1800);
        }
        android.graphics.Bitmap frame = test.getUiAutomation().takeScreenshot();
        assertNotNull(name, frame);
        File dir = new File(app.getExternalFilesDir(null), "real-screens");
        assertTrue(dir.isDirectory() || dir.mkdirs());
        File png = new File(dir, name + ".png");
        try (java.io.FileOutputStream stream = new java.io.FileOutputStream(png)) {
            assertTrue(frame.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, stream));
        } finally {
            frame.recycle();
        }
        android.util.Log.i("DialerPictures", name + " bytes=" + png.length());
        assertTrue(name, png.length() >= 30 * 1024);
        android.graphics.Bitmap saved = android.graphics.BitmapFactory.decodeFile(png.getPath());
        try {
            assertEquals(1080, saved.getWidth());
            assertEquals(2400, saved.getHeight());
            int first = saved.getPixel(0, 0);
            int[] row = new int[1080];
            for (int y = 0; y < 2400; y++) {
                saved.getPixels(row, 0, row.length, 0, y, row.length, 1);
                for (int pixel : row) if (pixel != first) return;
            }
            fail("Single colour: " + name);
        } finally {
            saved.recycle();
        }
    }

    @Test public void pictures() throws Exception {
        assertEquals(34, android.os.Build.VERSION.SDK_INT);
        assertEquals("en", java.util.Locale.getDefault().getLanguage());
        launch();
        String script = fixture("company.js").replace("MEMBER", "member") + "\n" + fixture("pictures.js");
        test.runOnMainSync(() -> WebViewCompat.addDocumentStartJavaScript(web, script, Collections.singleton(SITE)));
        page("/dashboard/");
        picture("01-sign-in", "window.writes && document.getElementById('company-login')"
            + " && !matchMedia('(prefers-color-scheme: dark)').matches");
        js("document.getElementById('company-login').value='seller';"
            + "document.getElementById('company-password').value=crypto.randomUUID()");
        click("company_sign_in");
        picture("02-company-login", "document.getElementById('own-password') && document.body.innerText.includes('Choose your own password')");
        js("document.getElementById('own-password').value=crypto.randomUUID()");
        click("company_sign_in");
        picture("03-calls", "document.querySelectorAll('article time').length===2 && document.body.innerText.includes('Saved to leads')");
        page("/leads/");
        picture("04-leads", "location.pathname.startsWith('/leads') && document.body.innerText.includes('Amber Kite')");
        page("/leads/?lead=" + LEAD);
        String call = "document.querySelector('[aria-label=\"Call Amber Kite\"]')";
        picture("05-lead", call + "?.getClientRects().length && window.SXPhone");
        IntentFilter filter = new IntentFilter(Intent.ACTION_DIAL);
        filter.addDataScheme("tel");
        Instrumentation.ActivityMonitor monitor = test.addMonitor(filter, null, false);
        js(call + ".click()");
        for (int i = 0; i < 100 && MainActivity.inFront; i++) SystemClock.sleep(100);
        assertFalse(MainActivity.inFront);
        assertEquals(1, monitor.getHits());
        test.removeMonitor(monitor);
        picture("06-dialer", null);
        resume();
        question();
        picture("07-outcome", QUESTION + "===1 && document.body.innerText.includes('How did it go?')");
        click("wrap_up_talked");
        click("wrap_up_next_call-back");
        picture("08-next-step", "document.querySelector('[data-sx-feature=wrap_up_next_call-back][aria-pressed=true]')");
        js("Array.from(document.querySelectorAll('[data-after-call] button')).find(b=>b.innerText.trim()==='Save').click()");
        waitFor("writes.length===2 && writes[0].path.endsWith('/calls/phone') && writes[1].path.endsWith('/dispose')"
            + " && writes[1].body.connected && writes[1].body.stage==='follow_up' && Date.parse(writes[1].body.follow_up_at)>Date.now()");
        click("wrap_up_back");
        picture("09-saved-lead", QUESTION + "===0 && " + call + "?.getClientRects().length"
            + " && !document.querySelector('[data-sx-feature=wrap_up_back]') && /follow.up/i.test(document.body.innerText)");
        page("/settings/");
        picture("10-settings", "location.pathname.startsWith('/settings') && document.body.innerText.includes('log the call by hand')");
    }
}
