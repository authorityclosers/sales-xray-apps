package com.authorityclosers.salesxray;

import static org.junit.Assert.*;
import android.app.Instrumentation;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.SystemClock;
import android.webkit.CookieManager;
import android.webkit.WebView;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import androidx.work.OneTimeWorkRequest;
import androidx.work.WorkInfo;
import androidx.work.WorkManager;
import java.util.Collections;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.TimeUnit;
import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;

/** Run the two methods in separate processes, on either side of adb install -r. */
@RunWith(AndroidJUnit4.class)
public class DialerUpdateTest {
    private static final String SITE = "https://app.salesxray.in/";
    private static final String SCOPE = "fixture:member";
    private final Instrumentation test = InstrumentationRegistry.getInstrumentation();
    private final Context app = test.getTargetContext();
    private SharedPreferences prefs(String name) { return app.getSharedPreferences(name, 0); }
    private WebView web;

    private String js(String script) throws Exception {
        ArrayBlockingQueue<String> result = new ArrayBlockingQueue<>(1);
        test.runOnMainSync(() -> web.evaluateJavascript(script, result::offer));
        String value = result.poll(8, TimeUnit.SECONDS);
        assertNotNull("WebView reply", value);
        return value;
    }

    private void waitFor(String condition) throws Exception {
        for (int i = 0; i < 100; i++) {
            if ("true".equals(js("Boolean(" + condition + ")"))) return;
            SystemClock.sleep(150);
        }
        fail("WebView condition: " + condition);
    }

    private void fixture() throws Exception {
        test.runOnMainSync(() -> {
            web.stopLoading();
            web.loadDataWithBaseURL(SITE, "<button id='lead'>Call</button>", "text/html", "UTF-8", null);
        });
        waitFor("document.getElementById('lead')");
    }

    @Test public void seed() throws Exception {
        assertEquals("1.0.218", app.getPackageManager().getPackageInfo(app.getPackageName(), 0).versionName);
        test.runOnMainSync(() -> {
            web = new WebView(app);
            web.getSettings().setJavaScriptEnabled(true);
            web.getSettings().setDomStorageEnabled(true);
        });
        fixture();
        js("localStorage.setItem('sx.last-access', JSON.stringify({choices:{selected_tenant_id:'fixture'}}))");
        CookieManager cookies = CookieManager.getInstance();
        cookies.setCookie(SITE, "sx_fixture=present; Max-Age=3600; Path=/; Secure; HttpOnly");
        cookies.flush();
        assertTrue(prefs("sx_call_log").edit().putBoolean("on", true).putLong("consent_from_v1", 1)
            .putString("workspace_identity", SCOPE).putString("pending_rows_v1:" + SCOPE, "[{}]").commit());
        assertTrue(prefs("sx_auto_capture").edit().putBoolean("on", true).putString("identity", SCOPE)
            .putString("job:waiting", "{\"id\":\"waiting\",\"state\":\"waiting\"}").commit());
        assertTrue(prefs("sx_recording_folders").edit().putStringSet("trees", Collections.singleton("content://fixture/tree")).commit());
        assertTrue(prefs("sx_recordings").edit().putBoolean("watching", true).commit());
        JSONObject pin = new JSONObject().put("identity", SCOPE).put("appCallId", "waiting")
            .put("leadId", "prior").put("startedMs", 1).put("endedMs", 2).put("final", true);
        assertTrue(prefs("sx_tracked_calls_v1").edit().putString("calls", "[" + pin + "]").commit());
        SystemClock.sleep(1500);
    }

    @Test public void verifyUpdate() throws Exception {
        assertEquals("1.0.219", app.getPackageManager().getPackageInfo(app.getPackageName(), 0).versionName);
        for (int i = 0; i < 100 && prefs("sx_recording_folders").contains("trees"); i++) SystemClock.sleep(100);
        assertFalse(prefs("sx_recording_folders").contains("trees"));
        assertFalse(prefs("sx_call_log").contains("consent_from_v1"));
        assertFalse(prefs("sx_call_log").getBoolean("on", true));
        assertFalse(prefs("sx_auto_capture").getBoolean("on", true));
        assertFalse(prefs("sx_recordings").getBoolean("watching", true));
        assertEquals(SCOPE, prefs("sx_call_log").getString("workspace_identity", ""));
        assertEquals("[{}]", prefs("sx_call_log").getString("pending_rows_v1:" + SCOPE, ""));
        assertEquals(1, TrackedCalls.pending(app, SCOPE).length());
        assertEquals(0, TrackedCalls.pending(app, "other").length());
        assertFalse(RecordingFolder.supported());
        assertTrue(RecordingFolder.trees(app).isEmpty());

        // A job already dispatched before migration cannot start the upload worker.
        WorkManager work = WorkManager.getInstance(app);
        OneTimeWorkRequest request = new OneTimeWorkRequest.Builder(CaptureUploadWorker.class)
            .setInputData(new androidx.work.Data.Builder().putString("id", "waiting").build()).build();
        work.enqueue(request).getResult().get(10, TimeUnit.SECONDS);
        WorkInfo info = work.getWorkInfoById(request.getId()).get();
        for (int i = 0; i < 100 && !info.getState().isFinished(); i++) {
            SystemClock.sleep(100);
            info = work.getWorkInfoById(request.getId()).get();
        }
        assertEquals(WorkInfo.State.SUCCEEDED, info.getState());
        assertEquals("{\"id\":\"waiting\",\"state\":\"waiting\"}", prefs("sx_auto_capture").getString("job:waiting", ""));

        String session = CookieManager.getInstance().getCookie(SITE);
        assertTrue("session persisted", session != null && session.contains("sx_fixture=present"));
        Intent open = new Intent(app, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        MainActivity activity = (MainActivity) test.startActivitySync(open);
        test.runOnMainSync(() -> web = activity.getBridge().getWebView());
        fixture();
        waitFor("JSON.parse(localStorage.getItem('sx.last-access')).choices.selected_tenant_id === 'fixture'");
        waitFor("navigator.userAgent.includes('SalesXrayApp/1.0.219 SalesXrayCompany/1')");
        waitFor("typeof SXPhone.callLogHealth === 'function' && SXPhone.callLogHealth().state === 'unsupported'");
        js("window.responses={}; window.ended=[];"
            + "SXPhone.addEventListener('message',e=>{let r=JSON.parse(e.data);"
            + "if(r.event==='call')ended.push(r.call);else responses[r.id]=r});"
            + "window.ask=(method,args={})=>SXPhone.postMessage(JSON.stringify({id:method,method,args}));"
            + "for(const method of ['status','callLogHealth','callLogSetup','autoCaptureSetup','pickRecordingsFolder','autoCaptureRetry','setWatch','list'])ask(method,{on:true});");
        waitFor("Object.keys(responses).length >= 8");
        waitFor("responses.callLogHealth.result.state==='unsupported' && !responses.callLogSetup.result.supported"
            + " && !responses.autoCaptureSetup.result.supported && !responses.pickRecordingsFolder.ok"
            + " && !responses.autoCaptureRetry.ok && !responses.setWatch.ok && !responses.list.ok");
        waitFor("responses.status.result.callAccess && ['audio','watching','folderPickSupported','folderPicked','callLog','autoCapture','autoAttach']"
            + ".every(k=>responses.status.result[k]===false)");
        android.content.IntentFilter dial = new android.content.IntentFilter(Intent.ACTION_DIAL);
        dial.addDataScheme("tel");
        Instrumentation.ActivityMonitor monitor = test.addMonitor(dial, null, false);
        js("document.getElementById('lead').onclick=()=>ask('call',{identity:'fixture:active',leadId:'current',number:'0'.repeat(6)});"
            + "document.getElementById('lead').click()");
        for (int i = 0; i < 100 && MainActivity.inFront; i++) SystemClock.sleep(100);
        assertFalse("dialer opened", MainActivity.inFront);
        assertEquals(1, monitor.getHits());
        test.removeMonitor(monitor);
        SystemClock.sleep(1600);
        test.runOnMainSync(() -> activity.startActivity(open.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)));
        waitFor("responses.call.result.mode === 'dialer' && ended.length === 1");
        waitFor("ended[0].final && ended[0].confirmation==='dialer' && ended[0].endedMs-ended[0].startedMs>=1500"
            + " && ended[0].connected===null && ended[0].durationSeconds===null");
        js("ask('pendingCalls',{identity:'fixture:active'})");
        waitFor("responses.pendingCalls.result.length===1 && responses.pendingCalls.result[0].appCallId===ended[0].appCallId");
        js("ask('forgetCall',ended[0])");
        waitFor("responses.forgetCall.ok");
        assertEquals(0, TrackedCalls.pending(app, "fixture:active").length());
        assertEquals(1, TrackedCalls.pending(app, SCOPE).length());
        // A later resume must neither publish another call nor bring back the question.
        test.runOnMainSync(() -> {
            test.callActivityOnPause(activity);
            test.callActivityOnResume(activity);
        });
        test.waitForIdleSync();
        assertEquals("1", js("ended.length"));
        assertEquals(0, TrackedCalls.pending(app, "fixture:active").length());
    }
}
