package com.authorityclosers.salesxray;

import static org.junit.Assert.*;
import android.app.Instrumentation;
import android.app.Activity;
import android.content.ContentValues;
import android.net.Uri;
import android.provider.MediaStore;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.job.JobInfo;
import android.app.job.JobScheduler;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.SystemClock;
import android.view.ContextThemeWrapper;
import android.view.InputDevice;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.View;
import android.webkit.CookieManager;
import android.webkit.WebView;
import android.widget.Button;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import androidx.webkit.WebViewCompat;
import java.io.File;
import java.io.FileOutputStream;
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
    private static final String PREVIOUS = "https://salesxray.authorityclosers.com";
    private static final String NOTICE = "Some items from the old version can't be sent or opened in this version.";
    private static final String SCOPE = "fixture:member";
    private static final String LEAD = "11111111-1111-4111-8111-111111111111";
    private static final String CALL_ID = "22222222-2222-4222-8222-222222222222";
    private static final String QUESTION = "document.querySelectorAll('section[data-after-call]').length";
    private final Instrumentation test = InstrumentationRegistry.getInstrumentation();
    private final Context app = test.getTargetContext();
    private SharedPreferences prefs(String name) { return app.getSharedPreferences(name, 0); }
    private WebView web;
    private MainActivity activity;

    private String js(String script) throws Exception {
        ArrayBlockingQueue<String> result = new ArrayBlockingQueue<>(1);
        test.runOnMainSync(() -> web.evaluateJavascript(script, result::offer));
        String value = result.poll(8, TimeUnit.SECONDS);
        assertNotNull("WebView reply", value);
        return value;
    }

    private void waitFor(String condition) throws Exception {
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

    private boolean queuedLegacy() {
        return "154-queued".equals(InstrumentationRegistry.getArguments().getString("fixture"));
    }

    private void seedFiles() throws Exception {
        for (String path : new String[]{"shared/fixture.m4a", "shared/done.m4a", "live-web/bundles/fixture/index.html", "keep.txt"}) {
            File file = new File(app.getFilesDir(), path);
            File parent = file.getParentFile();
            assertTrue(parent.isDirectory() || parent.mkdirs());
            try (FileOutputStream out = new FileOutputStream(file)) {
                out.write(new byte[]{1, 2, 3});
            }
            assertEquals(3, file.length());
        }
        for (String name : new String[]{"fixture.m4a","done.m4a"}) {
            File file = new File(app.getFilesDir(), "shared/" + name);
            JSONObject job = new JSONObject().put("source", android.net.Uri.fromFile(file).toString())
                .put("identity", SCOPE).put("stamp", 1700000000000L).put("shared", true)
                .put("number", "unused").put("state", name.equals("done.m4a") ? "received" : "waiting");
            assertTrue(prefs("sx_auto_capture").edit().putString("job:" + name, job.toString()).commit());
        }
    }

    private void verifyFiles() throws Exception {
        assertEquals(3, new File(app.getFilesDir(), "shared/fixture.m4a").length());
        assertFalse(new File(app.getFilesDir(), "shared/done.m4a").exists());
        JSONArray files = new JSONArray(prefs("sx_local_copies").getString("items", ""));
        assertEquals(1, files.length());
        JSONObject row = files.getJSONObject(0);
        assertEquals(3, row.length());
        assertEquals("fixture.m4a", row.getString("name"));
        assertEquals(SCOPE, row.getString("identity"));
        assertEquals(1700000000000L, row.getLong("at"));
        assertFalse("Downloaded pages", new File(app.getFilesDir(), "live-web").exists());
        assertEquals(3, new File(app.getFilesDir(), "keep.txt").length());
    }

    @Test public void seed() throws Exception {
        boolean older = version().equals("1.0.154");
        assertTrue(older || version().equals("1.0.218"));
        test.runOnMainSync(() -> {
            web = new WebView(app);
            web.getSettings().setJavaScriptEnabled(true);
            web.getSettings().setDomStorageEnabled(true);
            web.loadDataWithBaseURL((older ? PREVIOUS : SITE) + "/", "<body id=seed>", "text/html", "UTF-8", null);
        });
        waitFor("document.getElementById('seed')");
        assertEquals("true", js("location.origin===" + JSONObject.quote(older ? PREVIOUS : SITE)));
        String writer = older && !queuedLegacy() ? "other:fixture" : "member:fixture";
        js("localStorage.setItem('sx.last-access', JSON.stringify({at:Date.now(),choices:{person_id:'member',selected_tenant_id:'fixture',workspaces:[{tenant_id:'fixture',kind:'organisation'}]}}));"
            + "localStorage.setItem('sx.recordingLine.today','old');"
            + "localStorage.setItem('sx-draft:lead','unfinished');localStorage.setItem('sx.chats.out:one','pending');"
            + "const lead='" + LEAD + "', path='/v1/lead-desk/leads/'+lead, id='" + CALL_ID + "';"
            + "const base={identity:'" + writer + "',lead,method:'POST',at:Date.now(),attempts:1,status:0,"
            + "nextAt:Date.now()+600000,state:'waiting'};"
            + "const note='33333333-3333-4333-8333-333333333333';"
            + "const rev=" + (older ? 5 : 6) + ",follow='44444444-4444-4444-8444-444444444444';"
            + "const writes=[{...base,id:'auto',url:'/v1/lead-desk/phone-log',body:'old'},"
            + "{...base,id:'broken',url:path+'/calls/phone',body:'old'},"
            + "{...base,id,url:path+'/calls/phone',label:'A logged call',body:JSON.stringify({command_id:id,duration_seconds:47})},"
            + "{...base,id:note,url:path+'/notes',label:'A note',body:JSON.stringify({command_id:note,note:'edit',expected_revision:rev})},"
            + "{...base,id:follow,url:path+'/follow-up',label:'A follow-up',body:JSON.stringify({command_id:follow,expected_revision:rev,at:new Date(Date.now()+86400000).toISOString()})}];"
            + "localStorage.setItem('sx-writes:v1',JSON.stringify(writes));"
            // Model the exact split after the first change was sent, independently of disk flush timing.
            + "for(const r of writes.slice(3))r.body=JSON.stringify({...JSON.parse(r.body),expected_revision:11-rev});"
            + "const db=indexedDB.open('sx-writes',1); db.onupgradeneeded=()=>db.result.createObjectStore('queue');"
            + "db.onsuccess=()=>{const tx=db.result.transaction('queue','readwrite');tx.objectStore('queue').put(writes,'list');"
            + "tx.oncomplete=()=>{db.result.close();window.seeded=true}}");
        waitFor("window.seeded");
        js("const outbox=indexedDB.open('sx-outbox',1);"
            + "outbox.onupgradeneeded=()=>outbox.result.createObjectStore('items',{keyPath:'id'});"
            + "outbox.onsuccess=()=>{const tx=outbox.result.transaction('items','readwrite');"
            + "tx.objectStore('items').put({kind:'bug',at:Date.now(),id:'other',body:{screenshot:'image-A',voice:'audio-A'}});"
            + "tx.oncomplete=()=>{outbox.result.close();window.outboxSeeded=true}}");
        waitFor("window.outboxSeeded");
        if (older) {
            // A current session may already exist at the new address. Never copy login state out of an old page.
            test.runOnMainSync(() -> web.loadDataWithBaseURL(SITE + "/", "<body id=current>", "text/html", "UTF-8", null));
            waitFor("document.getElementById('current')");
            assertEquals("true", js("!localStorage.getItem('sx-writes:v1')"));
            js("localStorage.setItem('sx.last-access', JSON.stringify({at:Date.now(),choices:{person_id:'member',selected_tenant_id:'fixture',workspaces:[{tenant_id:'fixture',kind:'organisation'}]}}))");
        }
        CookieManager cookies = CookieManager.getInstance();
        cookies.setCookie(SITE + "/", "sx_fixture=present; Max-Age=3600; Path=/; Secure; HttpOnly");
        cookies.flush();
        assertTrue(prefs("sx_call_log").edit().putBoolean("on", true).putLong("consent_from_v1", 1)
            .putString("workspace_identity", SCOPE).putString("person", "member")
            .putString("pending_rows_v1:" + SCOPE, "[{}]").commit());
        for (String name : new String[]{"sx_recording_queue","sx_auto_capture","sx_recording_folders",
                "sx_recordings","sx_outcomes","sx_permission_asks","sx_capture_health"})
            assertTrue(prefs(name).edit().putBoolean("on", true).putString("job:waiting", "old").commit());
        assertTrue(prefs("sx_telemetry").edit().putString("capture_scan", "old").putBoolean("enabled", true).commit());
        JSONObject pin = new JSONObject().put("leadId", LEAD).put("startedMs", System.currentTimeMillis() - 60000)
            .put("durationSeconds", 47).put("endedMs", System.currentTimeMillis()).put("ringSeconds", 11)
            .put("connected", true).put("recording", "suggestion").put("logId", "old").put("number", "unused");
        if (!older) {
            pin.put("identity", SCOPE).put("appCallId", CALL_ID);
            JSONObject done = new JSONObject(pin.toString()).put("appCallId", "answered").put("handled", true);
            long old = System.currentTimeMillis() - 40L * 86_400_000;
            JSONObject missed = new JSONObject(pin.toString()).put("appCallId", "missed")
                .put("startedMs", old).put("endedMs", old + 60000).put("connected", false).put("durationSeconds", 0);
            assertTrue(prefs("sx_tracked_calls_v1").edit().putString("calls",
                new JSONArray().put(missed).put(pin).put(done).toString()).commit());
        }
        assertTrue(prefs("sx_calls").edit().putString("last", pin.toString()).commit());
        JobScheduler scheduler = app.getSystemService(JobScheduler.class);
        ComponentName service = new ComponentName(app, "androidx.work.impl.background.systemjob.SystemJobService");
        app.getPackageManager().setComponentEnabledSetting(service, 1, android.content.pm.PackageManager.DONT_KILL_APP);
        assertEquals(JobScheduler.RESULT_SUCCESS, scheduler.schedule(new JobInfo.Builder(716, service)
            .setMinimumLatency(3600000).build()));
        assertNotNull(scheduler.getPendingJob(716));
        // localStorage has no flush API. Give the old WebView time to write,
        // then verify from another process before replacing the package.
        waitFor("location.origin===" + JSONObject.quote(SITE)
            + " && JSON.parse(localStorage['sx.last-access']).choices.selected_tenant_id==='fixture'");
        SystemClock.sleep(6000);
        NotificationManager notices = app.getSystemService(NotificationManager.class);
        notices.createNotificationChannel(new NotificationChannel("call_outcomes", "Outcomes", NotificationManager.IMPORTANCE_LOW));
        notices.notify(7480, new Notification.Builder(app, "call_outcomes")
            .setSmallIcon(android.R.drawable.ic_dialog_info).setContentTitle("Outcome").build());
        assertNotNull(notices.getNotificationChannel("call_outcomes"));
        seedFiles();
    }

    @Test public void verifySeed() throws Exception {
        boolean older = version().equals("1.0.154");
        assertTrue(older || version().equals("1.0.218"));
        test.runOnMainSync(() -> {
            web = new WebView(app);
            web.getSettings().setJavaScriptEnabled(true);
            web.getSettings().setDomStorageEnabled(true);
            web.loadDataWithBaseURL(SITE + "/", "<body id=stored>", "text/html", "UTF-8", null);
        });
        waitFor("document.getElementById('stored')");
        assertEquals("true", js("location.origin===" + JSONObject.quote(SITE)
            + " && JSON.parse(localStorage['sx.last-access']).choices.selected_tenant_id==='fixture'"));
        if (older) {
            assertEquals("true", js("!localStorage['sx-writes:v1']"));
            test.runOnMainSync(() -> web.loadDataWithBaseURL(PREVIOUS + "/", "<body id=source>", "text/html", "UTF-8", null));
            waitFor("document.getElementById('source')");
        }
        assertEquals("true", js("location.origin===" + JSONObject.quote(older ? PREVIOUS : SITE)
            + " && JSON.parse(localStorage['sx-writes:v1']).length===5 && localStorage['sx-draft:lead']==='unfinished'"
            + " && JSON.parse(JSON.parse(localStorage['sx-writes:v1'])[3].body).expected_revision===" + (older ? 5 : 6)));
    }

    private Intent open() {
        return new Intent(app, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
    }

    void launch() throws Exception {
        activity = (MainActivity) test.startActivitySync(open());
        test.runOnMainSync(() -> web = activity.getBridge().getWebView());
        waitFor("location.pathname==='/dashboard/' && typeof window.SXPhone?.callLogHealth==='function'");
    }

    private android.graphics.Bitmap screenshot() {
        // UiAutomation may return null while the display changes surfaces.
        // Keep the same page open and require a real frame within ten seconds.
        android.app.UiAutomation ui = test.getUiAutomation();
        long deadline = SystemClock.uptimeMillis() + 10000;
        android.graphics.Bitmap frame = ui.takeScreenshot();
        while (frame == null && SystemClock.uptimeMillis() < deadline) {
            SystemClock.sleep(250);
            frame = ui.takeScreenshot();
        }
        assertNotNull("No display frame from the emulator", frame);
        return frame;
    }

    @Test public void offlineStart() throws Exception {
        launch();
        waitFor("document.body.innerText.includes('Check your internet connection')");
        waitFor("document.hasFocus() && document.fonts.status==='loaded'");
        SystemClock.sleep(1200);
        assertTrue(MainActivity.inFront);
        // The accessibility root can be absent momentarily when Android changes night mode.
        android.app.UiAutomation ui = test.getUiAutomation();
        long deadline = SystemClock.uptimeMillis() + 10000;
        String owner = null;
        while (SystemClock.uptimeMillis() < deadline) {
            android.view.accessibility.AccessibilityNodeInfo root = ui.getRootInActiveWindow();
            if (root != null) {
                owner = String.valueOf(root.getPackageName());
                if (app.getPackageName().equals(owner)) break;
            }
            SystemClock.sleep(150);
        }
        assertEquals("Foreground window before offline capture", app.getPackageName(), owner);
        assertTrue(MainActivity.inFront);
        assertEquals("true", js("document.hasFocus()"));
        android.graphics.Bitmap frame = screenshot();
        assertTrue(MainActivity.inFront);
        assertEquals("true", js("document.hasFocus()"));
        File dir = app.getExternalFilesDir(null);
        try (java.io.FileOutputStream stream = new java.io.FileOutputStream(new File(dir, "offline.png"))) {
            assertTrue(frame.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, stream));
        } finally {
            frame.recycle();
        }
        try (java.io.PrintWriter focus = new java.io.PrintWriter(new File(dir, "focus.txt"))) {
            focus.println(activity.getComponentName().flattenToString());
            focus.println("Android dark=" + NightMode.dark(activity));
            focus.println("WebView dark=" + js("matchMedia('(prefers-color-scheme: dark)').matches"));
        }
    }

    @Test public void nativeActions() {
        test.runOnMainSync(() -> {
            for (boolean dark : new boolean[]{false, true}) {
                Configuration config = new Configuration(app.getResources().getConfiguration());
                config.uiMode = (config.uiMode & ~Configuration.UI_MODE_NIGHT_MASK)
                    | (dark ? Configuration.UI_MODE_NIGHT_YES : Configuration.UI_MODE_NIGHT_NO);
                config.fontScale = 1.3f;
                Context theme = new ContextThemeWrapper(app.createConfigurationContext(config), R.style.AppTheme_NoActionBar);
                View page = LayoutInflater.from(theme).inflate(R.layout.dialer_webview_update, null);
                float dp = theme.getResources().getDisplayMetrics().density;
                page.measure(View.MeasureSpec.makeMeasureSpec(Math.round(360 * dp), View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
                for (int id : new int[]{R.id.webview_store, R.id.webview_retry}) {
                    Button button = page.findViewById(id);
                    assertTrue(button.getMeasuredHeight() >= Math.round(54 * dp));
                    assertEquals(button.getText().toString(), button.getLayout().getText().toString());
                    assertEquals(dark ? 0xff0b0c0e : 0xffffffff, button.getCurrentTextColor());
                    assertNull(button.getBackgroundTintList());
                    RippleDrawable ripple = (RippleDrawable) button.getBackground();
                    GradientDrawable fill = (GradientDrawable) ripple.getDrawable(0);
                    assertEquals(16 * dp, fill.getCornerRadius(), 1f);
                    assertEquals(GradientDrawable.Orientation.TL_BR, fill.getOrientation());
                    assertArrayEquals(dark ? new int[]{0xff2dd4bf, 0xff22d3ee} : new int[]{0xff097870, 0xff0e7490},
                        fill.getColors());
                }
            }
        });
    }

    @Test public void offlineNavigation() throws Exception {
        launch();
        waitFor("document.body.innerText.includes('Check your internet connection')");
        js("Promise.all(['/v1/bug-reports','/v1/lead-desk/phone-log','/v1/lead-desk/%70hone-log/?a=1'].flatMap(url=>['GET','POST'].map(method=>fetch(url,{method}).then(r=>r.status))))"
            + ".then(status=>window.reportStatus=status.join())");
        waitFor("window.reportStatus==='403,403,403,403,403,403'");
        // Failed API calls and blocked links must leave the embedded page usable.
        js("location.assign('/growth/')");
        SystemClock.sleep(500);
        assertEquals("true", js("location.pathname==='/dashboard/' && typeof SXPhone.callLogHealth==='function'"));
        java.util.concurrent.atomic.AtomicBoolean raw = new java.util.concurrent.atomic.AtomicBoolean();
        android.app.UiAutomation ui = test.getUiAutomation();
        ui.setOnAccessibilityEventListener(event -> {
            String text = event.getText() + " " + event.getContentDescription();
            if (text.contains("Webpage not available") || text.contains("net::ERR_")) raw.set(true);
        });
        try {
            // Sign-in completion is a network document, even with an embedded shell.
            test.runOnMainSync(() -> {
                assertTrue(web.isShown());
                web.getSettings().setBlockNetworkLoads(true);
                web.loadUrl(SITE + "/auth/complete?auth_result=failed");
            });
            android.view.View[] retry = new android.view.View[1];
            for (int i = 0; i < 100 && retry[0] == null; i++) {
                SystemClock.sleep(100);
                test.runOnMainSync(() -> retry[0] = activity.findViewById(R.id.webview_retry));
            }
            assertNotNull("Native retry after a failed navigation", retry[0]);
            test.waitForIdleSync();
            Instrumentation.ActivityMonitor monitor = test.addMonitor(MainActivity.class.getName(), null, false);
            test.runOnMainSync(() -> {
                assertFalse(web.isShown());
                assertFalse(web.isAttachedToWindow());
                android.widget.TextView message = activity.findViewById(R.id.webview_message);
                assertTrue(message.isShown() && message.getText().toString().contains("Check your internet connection"));
                assertTrue(retry[0].isShown() && retry[0].performClick());
            });
            MainActivity again = (MainActivity) test.waitForMonitorWithTimeout(monitor, 15000);
            assertNotNull(again);
            assertNotSame(activity, again);
            test.runOnMainSync(() -> web = again.getBridge().getWebView());
            waitFor("location.pathname==='/dashboard/' && document.body.innerText.includes('Check your internet connection')");
            assertFalse("System error text", raw.get());
        } finally {
            ui.setOnAccessibilityEventListener(null);
        }
    }

    @Test public void rendererLoss() throws Exception {
        launch();
        for (boolean signIn : new boolean[]{true, false}) {
            WebView previous = web;
            String oldPage = js("SXPhone.page");
            test.runOnMainSync(() -> {
                if (signIn) {
                    // Exercise the popup independently, even when both views share a renderer.
                    WebView.WebViewTransport transport = web.new WebViewTransport();
                    android.os.Message result = new android.os.Handler(android.os.Looper.getMainLooper())
                        .obtainMessage(0, transport);
                    assertTrue(web.getWebChromeClient().onCreateWindow(web, false, true, result));
                    WebView popup = transport.getWebView();
                    assertTrue(popup.isAttachedToWindow());
                    assertTrue(popup.getWebViewClient().onRenderProcessGone(popup, null));
                    assertNull(popup.getParent());
                } else {
                    android.webkit.WebViewRenderProcess renderer = web.getWebViewRenderProcess();
                    assertNotNull(renderer);
                    assertTrue(renderer.terminate());
                }
            });
            android.view.View[] retry = new android.view.View[1];
            for (int i = 0; i < 100 && retry[0] == null; i++) {
                SystemClock.sleep(100);
                test.runOnMainSync(() -> retry[0] = activity.findViewById(R.id.webview_retry));
            }
            assertNotNull("Native retry after renderer loss", retry[0]);
            Instrumentation.ActivityMonitor monitor = test.addMonitor(MainActivity.class.getName(), null, false);
            test.runOnMainSync(() -> {
                assertFalse(previous.isAttachedToWindow());
                if (!signIn) assertNull(activity.getBridge());
                android.widget.TextView message = activity.findViewById(R.id.webview_message);
                assertTrue(message.isShown() && message.getText().toString().contains("This page closed"));
                assertTrue(retry[0].isShown() && retry[0].performClick());
            });
            MainActivity again = (MainActivity) test.waitForMonitorWithTimeout(monitor, 15000);
            assertNotNull(again);
            assertNotSame(activity, again);
            activity = again;
            test.runOnMainSync(() -> web = activity.getBridge().getWebView());
            assertNotSame(previous, web);
            waitFor("location.pathname==='/dashboard/' && typeof window.SXPhone?.callLogHealth==='function'");
            assertNotEquals(oldPage, js("SXPhone.page"));
            js("SXPhone.addEventListener('message',e=>{const r=JSON.parse(e.data);"
                + "if(r.id==='retry-status')window.retryStatus=r});"
                + "SXPhone.postMessage(JSON.stringify({id:'retry-status',method:'status'}))");
            waitFor("window.retryStatus?.ok && retryStatus.result.platform==='android'"
                + " && document.body.innerText.includes('Check your internet connection')");
        }
    }

    private void awaitNative() {
        for (int i = 0; i < 200 && !prefs("sx_lead_dials").getBoolean("clean", false); i++) SystemClock.sleep(25);
        assertTrue(prefs("sx_lead_dials").getBoolean("clean", false));
    }

    // Hold an actual old-origin transaction until 9 s, 11 s or indefinitely.
    // Inspect the source from a second document, without a phone channel.
    private void delayed(int release) throws Exception {
        awaitNative();
        test.runOnMainSync(() -> {
            web = new WebView(app);
            web.getSettings().setJavaScriptEnabled(true);
            web.getSettings().setDomStorageEnabled(true);
            web.loadDataWithBaseURL(PREVIOUS + "/", "<body id=seed>", "text/html", "UTF-8", null);
        });
        waitFor("document.getElementById('seed')");
        js("localStorage.setItem('sx-writes:v1',JSON.stringify([{id:'a',identity:'other:team',method:'POST',"
            + "state:'waiting',at:1,nextAt:2,url:'/v1/lead-desk/leads/test/notes',body:JSON.stringify({command_id:'a'})}]));"
            // Queue a version change ahead of the read, holding the first connection open.
            + "const first=indexedDB.open('sx-writes',1);first.onupgradeneeded=()=>first.result.createObjectStore('queue');"
            + "first.onsuccess=()=>{window.hold=first.result;const next=indexedDB.open('sx-writes',2);"
            + "next.onblocked=()=>window.seeded=true;next.onsuccess=()=>next.result.close()}");
        waitFor("window.seeded");
        WebView held = web;
        long deadline = ((DialerApplication) app.getApplicationContext()).deadline();
        long target = deadline - 10000 + release;
        if (release > 0) new android.os.Handler(android.os.Looper.getMainLooper()).postAtTime(
            () -> held.evaluateJavascript("window.hold.close()", null), target);
        launch();
        assertEquals("true", js("!window.SXUpgrade && typeof window.SXPhone.callLogHealth==='function'"));
        if (release > 10000) SystemClock.sleep(Math.max(0, target + 400 - SystemClock.uptimeMillis()));
        assertEquals(release == 9000, prefs("sx_local_copies").contains("previousOrigin"));
        assertEquals(release == 9000, "true".equals(js("localStorage['sx-company-writes:v1']?.includes('other:team')")));
        WebView home = web;
        web = held;
        assertEquals("true", js("localStorage['sx-writes:v1'].includes('other:team')"));
        test.runOnMainSync(() -> { held.destroy(); web = home; });
        resume();
        waitFor("location.pathname==='/dashboard/' && !window.SXUpgrade");
        test.runOnMainSync(() -> assertNull(activity.findViewById(R.id.webview_retry)));
        if (release == 0) {
            confirmedMember("member");
            test.runOnMainSync(() -> web.reload());
            String title = "Some older work has not come over yet.";
            for (int i = 0; i < 80 && LocalChoiceTest.find(test, title) == null; i++) SystemClock.sleep(150);
            assertNotNull(LocalChoiceTest.find(test, title));
            LocalChoiceTest.press(test, "OK");
            test.waitForIdleSync();
            assertFalse(((DialerApplication) app.getApplicationContext()).takeNotice());
        }
    }

    @Test public void emptyUpdate() throws Exception {
        awaitNative();
        launch();
        DialerApplication application = (DialerApplication) app.getApplicationContext();
        assertTrue(prefs("sx_local_copies").contains("previousOrigin"));
        // Exclude time spent starting instrumentation and constructing the Activity.
        long elapsed = application.nativeMillis() + activity.preparationMillis;
        try (java.io.PrintWriter out = new java.io.PrintWriter(new File(app.getExternalFilesDir(null), "empty.txt"))) {
            out.println("native=" + application.nativeMillis() + " web=" + activity.preparationMillis + " total=" + elapsed);
        }
        assertTrue("Empty update took " + elapsed + " ms", elapsed < 1000);
    }

    @Test public void stalledCleanup() throws Exception { delayed(0); }
    @Test public void lateCleanup() throws Exception { delayed(11000); }
    @Test public void withinDeadline() throws Exception { delayed(9000); }

    @Test public void incompatibleMirror() throws Exception {
        test.runOnMainSync(() -> {
            web = new WebView(app);
            web.getSettings().setJavaScriptEnabled(true);
            web.getSettings().setDomStorageEnabled(true);
            web.loadDataWithBaseURL(SITE + "/", "<body id=seed>", "text/html", "UTF-8", null);
        });
        waitFor("document.getElementById('seed')");
        js("const newer=indexedDB.open('sx-writes',2);newer.onupgradeneeded=()=>newer.result.createObjectStore('queue').put([{url:'/phone-log'}],'list');"
            + "newer.onsuccess=()=>{newer.result.close();window.seeded=true}");
        waitFor("window.seeded");
        test.runOnMainSync(() -> web.destroy());
        launch();
        waitFor("!localStorage['sx.dialer.mirror-off'] && !localStorage['sx-company-writes:v1'] && !window.SXUpgrade");
        js("const probe=indexedDB.open('sx-writes',1);probe.onerror=()=>window.denied=probe.error.name");
        waitFor("window.denied==='VersionError'");
    }

    @Test public void failedCleanup() throws Exception {
        // Three real cold starts fail on the same damaged source. The fourth skips it.
        test.runOnMainSync(() -> {
            web = new WebView(app);
            web.getSettings().setJavaScriptEnabled(true);
            web.getSettings().setDomStorageEnabled(true);
            web.loadDataWithBaseURL(PREVIOUS + "/", "<body id=seed>", "text/html", "UTF-8", null);
        });
        waitFor("document.getElementById('seed')");
        js("localStorage.setItem('sx-writes:v1','[')");
        WebView held = web;
        int previous = prefs("sx_preparation").getInt("failures", 0);
        long last = prefs("sx_preparation").getLong("last", 0);
        launch();
        assertEquals(Math.min(3, previous + 1), prefs("sx_preparation").getInt("failures", 0));
        if (previous >= 3) assertEquals(last, prefs("sx_preparation").getLong("last", 0));
        WebView home = web;
        web = held;
        assertEquals("true", js("localStorage['sx-writes:v1']==='['"));
        test.runOnMainSync(() -> { held.destroy(); web = home; });
        confirmedMember("member");
        test.runOnMainSync(() -> web.loadUrl(SITE + "/leads/?lead=" + LEAD));
        waitFor("location.pathname.startsWith('/leads') && window.writes && typeof window.SXPhone?.callLogHealth==='function'");
    }

    private void inspectEarlier(boolean tracked, boolean retired) throws Exception {
        WebView current = web;
        if (!tracked) {
            test.runOnMainSync(() -> {
                web = new WebView(activity);
                web.getSettings().setJavaScriptEnabled(true);
                web.getSettings().setDomStorageEnabled(true);
                web.loadDataWithBaseURL(PREVIOUS + "/", "<body id=original>", "text/html", "UTF-8", null);
            });
            waitFor("document.getElementById('original')");
        }
        assertEquals("true", js("localStorage['sx-draft:lead']==='unfinished' && localStorage['sx.chats.out:one']==='pending'"));
        if (retired) {
            waitFor("!localStorage['sx-writes:v1'] && !localStorage['sx.recordingLine.today']");
            js("window.probe=()=>indexedDB.databases().then(list=>{if(list.some(d=>['sx-writes','sx-outbox'].includes(d.name)))"
                + "setTimeout(probe,100);else window.retired=true});probe()");
            waitFor("window.retired");
        } else {
            assertEquals("true", js("localStorage['sx-writes:v1'].includes('duration_seconds')"));
            js("indexedDB.databases().then(list=>window.hasOutbox=list.some(d=>d.name==='sx-outbox'));"
                + "const db=indexedDB.open('sx-writes',1);db.onsuccess=()=>{const r=db.result.transaction('queue')"
                + ".objectStore('queue').get('list');r.onsuccess=()=>{window.originalRows=r.result;db.result.close()}}");
            waitFor("window.hasOutbox && window.originalRows?.length===5"
                + " && originalRows.slice(3).every(r=>JSON.parse(r.body).expected_revision===" + (tracked ? 5 : 6) + ") && originalRows.some(r=>r.body.includes('duration_seconds'))");
        }
        if (!tracked) test.runOnMainSync(() -> {web.destroy();web=current;});
    }

    @Test public void verifyRetired() throws Exception {
        launch();
        boolean tracked = "218".equals(InstrumentationRegistry.getArguments().getString("fixture"));
        inspectEarlier(tracked, true);
        boolean sent = tracked || queuedLegacy();
        assertEquals(!sent, "true".equals(js("!!localStorage['sx-company-writes:v1']")));
        js("const db=indexedDB.open('sx-company-writes',1);db.onsuccess=()=>{const q=db.result.transaction('queue').objectStore('queue');"
            + "const ids=q.get('imported'),rows=q.get('list');rows.onsuccess=()=>{window.receipts=ids.result;window.remaining=rows.result;db.result.close()}}");
        waitFor("window.receipts?.length===3 && window.remaining?.length===" + (sent ? 0 : 3));
    }

    @Test public void verifyUpdate() throws Exception {
        assertEquals("1.0.219", version());
        // Application has started, but no Activity or WebView of the candidate has opened yet.
        awaitNative();
        try {
            app.getPackageManager().getServiceInfo(new ComponentName(app,
                "androidx.work.impl.background.systemjob.SystemJobService"), 0);
            fail("The old job cannot bind after updating");
        } catch (android.content.pm.PackageManager.NameNotFoundException absent) {
            assertNull(app.getPackageManager().resolveService(new Intent().setComponent(new ComponentName(app,
                "androidx.work.impl.background.systemjob.SystemJobService")), 0));
        }
        assertTrue(prefs("sx_lead_dials").getBoolean("clean", false));
        NotificationManager notices = app.getSystemService(NotificationManager.class);
        assertNull(notices.getNotificationChannel("call_outcomes"));
        for (android.service.notification.StatusBarNotification notice : notices.getActiveNotifications())
            assertNotEquals(7480, notice.getId());
        verifyFiles();
        for (String name : new String[]{"sx_call_log","sx_calls","sx_tracked_calls_v1","sx_recording_queue",
                "sx_auto_capture","sx_recording_folders","sx_recordings","sx_outcomes","sx_permission_asks","sx_capture_health"})
            assertTrue(name, prefs(name).getAll().isEmpty());
        assertTrue(prefs("sx_telemetry").getAll().isEmpty());
        assertNull(app.getSystemService(JobScheduler.class).getPendingJob(716));
        assertFalse(new File(app.getNoBackupFilesDir(), "androidx.work.workdb").exists());
        JSONArray rows = new JSONArray(prefs("sx_lead_dials").getString("rows", ""));
        boolean tracked = "218".equals(InstrumentationRegistry.getArguments().getString("fixture"));
        assertEquals(tracked ? 1 : 0, rows.length());
        if (tracked) {
            JSONObject row = rows.getJSONObject(0);
            assertEquals(4, row.length());
            assertEquals(SCOPE, row.getString("identity"));
            assertEquals(LEAD, row.getString("leadId"));
            assertTrue(row.getLong("startedMs") > 0);
            assertEquals(CALL_ID, row.getString("appCallId"));
        }
        String cookie = CookieManager.getInstance().getCookie(SITE + "/");
        assertTrue("session persisted", cookie != null && cookie.contains("sx_fixture=present"));
        launch();
        waitFor("navigator.userAgent.includes('SalesXrayApp/1.0.219 SalesXrayCompany/1')");
        assertTrue(prefs("sx_local_copies").contains("previousOrigin"));
        assertEquals(7L, prefs("sx_local_copies").getLong("notice", 0));
        assertEquals("true", js("!window.SXUpgrade && !localStorage['sx-company:member:fixture:draft:lead']"));
        // Choose on the first dashboard, before opening the test-only
        // inspection WebView or replacing the seller's document.
        waitFor("document.body.innerText.includes('Check your internet connection')");
        String theme = queuedLegacy() ? "dark" : "light";
        js("localStorage.setItem('sales-xray:theme','" + theme + "');"
            + "window.dispatchEvent(new Event('sales-xray:theme-change'))");
        assertTheme(theme);
        inspectEarlier(tracked, false);
        waitFor("SXPhone.callLogHealth().state==='unsupported'");
        waitFor("JSON.parse(localStorage.getItem('sx.last-access')).choices.selected_tenant_id==='fixture'");
        waitFor("!localStorage.getItem('sx-company-recordingLine.today') && !localStorage.getItem('sx-company-writes:v1').includes('old')");
        // Both probes run in the same JavaScript global on the later origin.
        // Restrict the database handle to this read and confirm the read started.
        assertEquals("true", js("(()=>{const db=indexedDB.open('sx-company-writes',1);"
            + "db.onsuccess=()=>{const r=db.result.transaction('queue').objectStore('queue').get('list');"
            + "r.onsuccess=()=>{window.mirror=r.result;db.result.close()}};return true})()"));
        js("window.intact=rows=>rows?.length===3 && rows[0].id==='" + CALL_ID + "'"
            + " && rows[0].url.endsWith('/calls/phone') && JSON.parse(rows[0].body).command_id===rows[0].id"
            + " && !('duration_seconds' in JSON.parse(rows[0].body)) && rows[1].url.endsWith('/notes')"
            + " && JSON.parse(rows[1].body).note==='edit' && rows[2].url.endsWith('/follow-up')"
            + " && rows.slice(1).every(r=>JSON.parse(r.body).expected_revision===6)");
        waitFor("intact(JSON.parse(localStorage.getItem('sx-company-writes:v1')))");
        waitFor("intact(window.mirror)");
        assertEquals("true", js("intact(JSON.parse(localStorage.getItem('sx-company-writes:v1'))) && intact(window.mirror)"));
        assertFalse(prefs("sx_lead_dials").contains("legacy"));
        if (!tracked) assertEquals("[]", prefs("sx_lead_dials").getString("rows", ""));
        String oldPage = new JSONArray(js("[SXPhone.page]")).getString(0);
        test.runOnMainSync(() -> web.reload());
        waitFor("window.SXPhone?.page && SXPhone.page!==" + JSONObject.quote(oldPage)
            + " && typeof SXPhone.callLogHealth==='function'");
        js("window.replies={};SXPhone.addEventListener('message',e=>{let r=JSON.parse(e.data);replies[r.id]=r});"
            + "for(const method of ['status','callLogHealth','callLogSetup','pickRecordingsFolder','autoCaptureSetup','list','openConnect','review','nativeSignIn','pendingCalls'])"
            + "SXPhone.postMessage(JSON.stringify({id:method,method,args:{identity:'fixture:member',on:true}}))");
        waitFor("replies.pendingCalls?.result.length===" + (tracked ? 1 : 0)
            + " && replies.pendingCalls.result.every(c=>c.confirmation==='lead_start' && c.durationSeconds===null)"
            + " && replies.callLogHealth.result.state==='unsupported'"
            + " && replies.status.result.callAccess && !replies.status.result.autoCapture"
            + " && !replies.status.result.inAppReview && replies.status.result.nativeSignIn.join() === 'google'"
            + " && ['callLogSetup','pickRecordingsFolder','autoCaptureSetup','list','openConnect','review','nativeSignIn'].every(k=>replies[k].ok===false)");
        js(PhoneBridge.delivery(SITE, oldPage, "{\"id\":\"stale\"}"));
        assertEquals("true", js("!replies.stale"));
        assertNull(LocalChoiceTest.find(test, "1 recording may not have been sent"));
        assertTheme(theme);
        confirmedMember("member");
        test.runOnMainSync(() -> web.loadUrl(SITE + "/settings/"));
        if (!tracked) {
            waitFor("location.pathname.startsWith('/settings') && document.body.innerText.includes('Help and contact')");
            if (queuedLegacy()) waitFor("sessionStorage.savedNote==='edit'");
            assertEquals("0", js(QUESTION));
        } else {
            waitFor("location.pathname.startsWith('/leads') && " + QUESTION + "===1");
        }
        assertEquals("true", js("!document.querySelector('#company-login') && !checks.some(p=>p.startsWith('/v1/auth/'))"));
        js("window.dispatchEvent(new Event('online'));window.dispatchEvent(new CustomEvent('sales-xray:report-problem'))");
        SystemClock.sleep(500);
        assertEquals("true", js("!checks.some(p=>p.includes('bug-reports')||p.includes('feedback'))"));
        if (tracked) {
            assertNull(LocalChoiceTest.find(test, NOTICE));
            assertNull(LocalChoiceTest.find(test, "1 recording may not have been sent"));
        } else {
            localPrompt(queuedLegacy());
        }
        if (!tracked && !queuedLegacy()) {
            assertEquals("true", js("!sessionStorage.callRequests && !sessionStorage.savedNote && !sessionStorage.revisions"));
            return;
        }
        waitFor("sessionStorage.savedNote==='edit' && sessionStorage.callCount==='1' && !localStorage.getItem('sx-company-writes:v1')");
        assertEquals("true", js("sessionStorage.revisions==='notes:6,follow-up:7,'"));
        if (tracked) {
            // The queued write already went. The pending question must reuse its command.
            js("document.querySelector('[data-sx-feature=wrap_up_no_answer]').click()");
            waitFor(QUESTION + "===0 && window.savedFollowUp");
            localPrompt(false);
        }
        assertEquals("true", js("sessionStorage.callCount==='1' && JSON.parse(sessionStorage.callRequests).length>="
            + (tracked ? 2 : 1) + " && JSON.parse(sessionStorage.callRequests).every(c=>c.command_id==='"
            + CALL_ID + "' && !('duration_seconds' in c))"));
    }

    private void assertTheme(String theme) throws Exception {
        boolean dark = theme.equals("dark");
        waitFor("document.documentElement.dataset.theme==='" + theme + "'"
            + " && document.documentElement.style.colorScheme==='" + theme + "'");
        for (int i = 0; i < 100 && !theme.equals(NightMode.saved(activity)); i++) SystemClock.sleep(50);
        assertEquals(theme, NightMode.saved(activity));
        assertEquals(dark, NightMode.dark(activity));
        waitFor("matchMedia('(prefers-color-scheme: dark)').matches===" + dark);
    }

    private void localPrompt(boolean dark) throws Exception {
        for (int i = 0; i < 80 && LocalChoiceTest.find(test, NOTICE) == null; i++) SystemClock.sleep(150);
        assertNotNull(LocalChoiceTest.find(test, NOTICE));
        assertNotNull(LocalChoiceTest.find(test, "unsent problem reports or feedback, unfinished notes, unsent chat messages."));
        assertNull(LocalChoiceTest.find(test, "Save"));
        assertNull(LocalChoiceTest.find(test, "Delete"));
        LocalChoiceTest.press(test, "OK");
        for (int i = 0; i < 80 && LocalChoiceTest.find(test, "1 recording may not have been sent") == null; i++)
            SystemClock.sleep(150);
        assertNotNull(LocalChoiceTest.find(test, "1 recording may not have been sent"));
        SystemClock.sleep(500);
        assertEquals(dark, NightMode.dark(activity));
        assertEquals("true", js("document.documentElement.dataset.theme==='" + (dark ? "dark" : "light")
            + "' && matchMedia('(prefers-color-scheme: dark)').matches===" + dark));
        android.graphics.Bitmap frame = screenshot();
        assertNotNull(LocalChoiceTest.find(test, "1 recording may not have been sent"));
        try (FileOutputStream stream = new FileOutputStream(new File(app.getExternalFilesDir(null), "choice.png"))) {
            assertEquals(720, frame.getWidth());
            assertTrue(frame.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, stream));
        } finally {
            frame.recycle();
        }
        LocalChoiceTest.press(test, "Later");
        test.waitForIdleSync();
        assertTrue(prefs("sx_local_copies").getLong("later:member", 0) > System.currentTimeMillis());
        verifyFiles();
    }

    @Test public void choices() throws Exception {
        awaitNative();
        LocalChoiceTest fixture = new LocalChoiceTest();
        assertTrue(prefs("sx_local_copies").edit().clear().commit());
        File first = fixture.seed("first", "team:member", "waiting");
        File other = fixture.seed("second", "team:b", "held");
        File locked = fixture.seed("unassigned", null, null);
        for (String seller : new String[]{"member", "b"}) {
            JSONObject job = new JSONObject().put("source", "media:sample").put("identity", "team:" + seller)
                .put("state", "waiting");
            assertTrue(prefs("sx_auto_capture").edit().putString("job:folder-" + seller, job.toString()).commit());
        }
        new LocalCopies(app).prepare(app);
        launch();
        androidx.webkit.ScriptHandler session = confirmedMember("member");
        test.runOnMainSync(() -> web.loadUrl(SITE + "/settings/"));
        waitFor("location.pathname.startsWith('/settings') && document.body.innerText.includes('Help and contact')");
        String lockedTitle = "1 recording from the old version stays locked in this app";
        for (int i = 0; i < 80 && LocalChoiceTest.find(test, lockedTitle) == null; i++) SystemClock.sleep(150);
        assertNotNull(LocalChoiceTest.find(test, lockedTitle));
        assertNull(LocalChoiceTest.find(test, "Save"));
        assertNull(LocalChoiceTest.find(test, "Delete"));
        LocalChoiceTest.press(test, "OK");
        LocalChoiceTest.press(test, "OK");
        LocalChoiceTest.press(test, "Delete");
        LocalChoiceTest.press(test, "Cancel");
        assertTrue(first.exists());
        IntentFilter create = new IntentFilter(Intent.ACTION_CREATE_DOCUMENT);
        create.addCategory(Intent.CATEGORY_OPENABLE);
        create.addDataType("audio/*");
        Instrumentation.ActivityMonitor cancel = test.addMonitor(create,
            new Instrumentation.ActivityResult(Activity.RESULT_CANCELED, null), true);
        LocalChoiceTest.press(test, "Save");
        assertTrue(test.checkMonitorHit(cancel, 1));
        test.waitForIdleSync();
        assertTrue(first.exists());
        ContentValues values = new ContentValues();
        values.put(MediaStore.MediaColumns.DISPLAY_NAME, "sample.m4a");
        values.put(MediaStore.MediaColumns.MIME_TYPE, "audio/mp4");
        Uri output = app.getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values);
        assertNotNull(output);
        try {
            Instrumentation.ActivityMonitor save = test.addMonitor(create,
                new Instrumentation.ActivityResult(Activity.RESULT_OK, new Intent().setData(output)), true);
            LocalChoiceTest.press(test, "Save");
            assertTrue(test.checkMonitorHit(save, 1));
            for (int i = 0; i < 80 && first.exists(); i++) SystemClock.sleep(100);
            assertFalse(first.exists());
            try (InputStream in = app.getContentResolver().openInputStream(output)) {
                for (int b : new int[]{1,2,3,-1}) assertEquals(b, in.read());
            }
        } finally {
            app.getContentResolver().delete(output, null, null);
        }
        assertTrue(other.exists());
        // Switch the confirmed test session. Only the second copy remains.
        test.runOnMainSync(session::remove);
        confirmedMember("b");
        test.runOnMainSync(() -> web.loadUrl(SITE + "/dashboard/"));
        for (int i = 0; i < 80 && LocalChoiceTest.find(test, "1 more recording may not have been uploaded") == null; i++)
            SystemClock.sleep(150);
        assertNotNull(LocalChoiceTest.find(test, "1 more recording may not have been uploaded"));
        assertNull(LocalChoiceTest.find(test, lockedTitle));
        LocalChoiceTest.press(test, "OK");
        LocalChoiceTest.press(test, "Delete");
        LocalChoiceTest.press(test, "Delete permanently");
        test.waitForIdleSync();
        assertFalse(other.exists());
        assertTrue(locked.exists());
    }

    private androidx.webkit.ScriptHandler confirmedMember(String member) throws Exception {
        String script;
        try (InputStream file = test.getContext().getAssets().open("company.js")) {
            script = new Scanner(file, "UTF-8").useDelimiter("\\A").next().replace("MEMBER", member);
        }
        java.util.concurrent.atomic.AtomicReference<androidx.webkit.ScriptHandler> session = new java.util.concurrent.atomic.AtomicReference<>();
        test.runOnMainSync(() -> session.set(WebViewCompat.addDocumentStartJavaScript(web, script, Collections.singleton(SITE))));
        return session.get();
    }

    private void lead(String member) throws Exception {
        launch();
        confirmedMember(member);
        test.runOnMainSync(() -> {
            web.loadUrl(SITE + "/leads/?lead=" + LEAD);
        });
        waitFor("location.pathname.startsWith('/leads') && window.writes && typeof window.SXPhone?.callLogHealth==='function'");
    }

    @Test public void accountClosure() throws Exception {
        launch();
        confirmedMember("member");
        test.runOnMainSync(() -> web.loadUrl(SITE + "/settings/"));
        waitFor("document.querySelector('[data-sx-feature=account_delete_delete_account]')");
        js("document.querySelector('[data-sx-feature=account_delete_delete_account]').click()");
        waitFor("document.querySelector('[data-sx-feature=account_delete_typed]')");
        // Seed both company scopes and a seller whose id shares a prefix.
        JSONArray starts = new JSONArray();
        for (String scope : new String[]{SCOPE, "second:member", "fixture:member2"})
            starts.put(new JSONObject().put("identity", scope).put("leadId", LEAD).put("appCallId", scope)
                .put("startedMs", System.currentTimeMillis()));
        assertTrue(prefs("sx_lead_dials").edit().putString("rows", starts.toString()).commit());
        JSONArray copies = new JSONArray();
        File folder = new File(app.getFilesDir(), "shared");
        assertTrue(folder.isDirectory() || folder.mkdir());
        for (String id : new String[]{"member","member2"}) {
            assertTrue(new File(folder, id).createNewFile());
            copies.put(new JSONObject().put("name", id).put("identity", "fixture:" + id).put("at", 1000));
        }
        assertTrue(prefs("sx_local_copies").edit().putString("items", copies.toString())
            .putLong("later:member", Long.MAX_VALUE).commit());
        js("const rows=['member:fixture','member:second','member2:fixture'].map(identity=>({id:identity,identity,body:'note'}));"
            + "localStorage.setItem('sx-company:member:fixture:draft:sample','draft');localStorage.setItem('sx-company:member:second:recents','recent');"
            + "localStorage.setItem('sx-company-writes:v1',JSON.stringify(rows));"
            + "const db=indexedDB.open('sx-company-writes',1);db.onupgradeneeded=()=>db.result.createObjectStore('queue');db.onsuccess=()=>{const tx=db.result.transaction('queue','readwrite');"
            + "tx.objectStore('queue').put(rows,'list');tx.oncomplete=()=>{db.result.close();window.seeded=true}};"
            + "const field=document.querySelector('[data-sx-feature=account_delete_typed]');"
            + "Object.getOwnPropertyDescriptor(HTMLInputElement.prototype,'value').set.call(field,'DELETE');"
            + "field.dispatchEvent(new Event('input',{bubbles:true}))");
        LeadAlerts.saveToken(app, "fixture");
        String submit = "document.querySelector('[data-sx-feature=account_delete_delete_my_account]')";
        waitFor("window.seeded && !" + submit + ".disabled");
        js(submit + ".click()");
        waitFor("window.deleteAttempts===1 && !" + submit + ".disabled");
        assertTrue(new File(folder, "member").exists());
        assertNotNull(LeadAlerts.token(app));
        assertEquals("true", js("localStorage['sx-company:member:fixture:draft:sample']==='draft' && localStorage['sx-company:member:second:recents']==='recent'"));
        assertEquals(starts.toString(), prefs("sx_lead_dials").getString("rows", ""));
        assertEquals("3", js("JSON.parse(localStorage.getItem('sx-company-writes:v1')).length"));
        Instrumentation.ActivityMonitor monitor = test.addMonitor(MainActivity.class.getName(), null, false);
        js("window.acceptDeletion=true;" + submit + ".click()");
        MainActivity again = (MainActivity) test.waitForMonitorWithTimeout(monitor, 15000);
        assertNotNull(again);
        test.runOnMainSync(() -> web = again.getBridge().getWebView());
        waitFor("location.pathname.startsWith('/account-closed') && document.querySelector('[data-sx-feature=company_deletion_sign_in]')");
        assertFalse(prefs("sx_lead_dials").contains("closedPerson"));
        assertFalse(new File(folder, "member").exists());
        assertNull(LeadAlerts.token(app));
        assertTrue(LeadAlertService.signedOut(app));
        assertEquals("true", js("!localStorage['sx-company:member:fixture:draft:sample'] && !localStorage['sx-company:member:second:recents']"
            + " && !localStorage['sx-company-close:member']"));
        assertTrue(new File(folder, "member2").exists());
        assertEquals(1, new JSONArray(prefs("sx_local_copies").getString("items", "")).length());
        JSONArray kept = new JSONArray(prefs("sx_lead_dials").getString("rows", ""));
        assertEquals(1, kept.length());
        assertEquals("fixture:member2", kept.getJSONObject(0).getString("identity"));
        js("const db=indexedDB.open('sx-company-writes',1);db.onsuccess=()=>{const r=db.result.transaction('queue')"
            + ".objectStore('queue').get('list');r.onsuccess=()=>{window.mirror=r.result;db.result.close()}}");
        waitFor("window.mirror && [mirror,JSON.parse(localStorage.getItem('sx-company-writes:v1'))]"
            + ".every(rows=>rows.length===1 && rows[0].identity==='member2:fixture')");
    }

    @Test public void routes() throws Exception {
        launch();
        confirmedMember("member");
        test.runOnMainSync(() -> web.loadUrl(SITE + "/settings/"));
        waitFor("document.body.innerText.includes('Usage analytics and crash reporting are off')");
        assertEquals("true", js("Array.from(document.links).some(a=>a.pathname==='/organisation/invites'||a.pathname==='/organisation/invites/')"
            + " && document.body.innerText.includes('Delete account') && !document.querySelector('input[type=file]')"));
        assertEquals("false", js("/Report a problem|Private|Your team|Apps & devices|App updates|Coaching|Reports/.test(document.body.innerText)"
            + " || checks.some(p=>/bug-reports|telemetry|diagnostics|capture-|uploads/.test(p))"));
        for (String path : new String[]{"/growth/", "/settings/team", "/apps", "/review", "/chats", "/settings/plan", "/leads#report=" + LEAD,
                "/analysis/new", "/ask-dipak", "/analysis/calls?view=reports"}) {
            test.runOnMainSync(() -> activity.startActivity(open().putExtra("sx_open", path)));
            js("location.assign(" + JSONObject.quote(path) + ")");
            SystemClock.sleep(250);
            assertEquals("true", js("['/settings','/settings/'].includes(location.pathname) && document.body.innerText.includes('Delete account')"));
        }
        test.runOnMainSync(() -> activity.startActivity(open().setAction(Intent.ACTION_VIEW)
            .setData(android.net.Uri.parse(SITE + "/organisation/invites?invite_id=" + LEAD))));
        waitFor("location.pathname.startsWith('/organisation/invites') && document.body.innerText.includes('Join Example')");
        assertEquals("0", js("writes.length"));
        test.runOnMainSync(() -> activity.startActivity(open().putExtra("sx_open", "/leads#lead=" + LEAD + "&call=1")));
        waitFor("location.search==='?lead=" + LEAD + "' && !location.hash && document.querySelector('[aria-label=\"Call Sample\"]')");
        assertTrue(MainActivity.inFront);
        assertEquals("[]", prefs("sx_lead_dials").getString("rows", ""));
        test.runOnMainSync(() -> activity.startActivity(open().putExtra("sx_open", "/leads?due=late")));
        waitFor("location.pathname.replace(/[/]$/, '')==='/leads' && !location.search && !location.hash");
        assertEquals("0", js("writes.length"));
    }

    private void dial() throws Exception {
        waitFor("document.querySelector('[aria-label=\"Call Sample\"]')");
        assertEquals("false", js("/Ask Dipak|Upload recording|WhatsApp|Coaching|Chat media/i.test(document.body.innerText)"
            + " || !!document.querySelector('input[type=file]')"));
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

    private void question() throws Exception {
        waitFor(QUESTION + "===1 && document.body.innerText.includes('How did it go?')"
            + " && !document.body.innerText.includes('Time away from the app')");
        JSONObject trip = new JSONArray(prefs("sx_lead_dials").getString("rows", "")).getJSONObject(0);
        assertTrue(trip.getBoolean("returned"));
        assertEquals(5, trip.length());
        for (String key : new String[]{"tick", "boot", "endedMs", "durationSeconds", "ringSeconds"})
            assertFalse(key, trip.has(key));
        assertEquals("0", js("writes.length"));
        assertEquals("false", js("/logged automatically|talked for|recordings folder|call logging|set up call|logged, with their recording/i.test(document.body.innerText)"));
        assertEquals("true", js("document.documentElement.scrollWidth<=innerWidth+1"));
    }

    private void resume() {
        test.runOnMainSync(() -> activity.startActivity(open()));
    }

    @Test public void backFromManualEntry() throws Exception {
        lead("member");
        // WebView can skip history entries added before the first user gesture.
        // Hit the visible button as the seller does, including the screen offset.
        String button = "document.querySelector('[data-sx-feature=lead_log_call]')";
        waitFor(button + "?.getClientRects().length");
        js(button + ".scrollIntoView({block:'center',behavior:'instant'})");
        SystemClock.sleep(500);
        String center = "(()=>{const b=" + button + ",r=b.getBoundingClientRect();"
            + "const x=r.left+r.width/2,y=r.top+r.height/2;"
            + "return b.contains(document.elementFromPoint(x,y))?[x,y,innerWidth]:null})()";
        waitFor(center);
        JSONArray point = new JSONArray(js(center));
        int[] origin = new int[2];
        test.runOnMainSync(() -> web.getLocationOnScreen(origin));
        double scale = web.getWidth() / point.getDouble(2);
        long down = SystemClock.uptimeMillis();
        for (int action : new int[]{MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP}) {
            MotionEvent event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action,
                (float)(origin[0] + scale * point.getDouble(0)), (float)(origin[1] + scale * point.getDouble(1)), 0);
            event.setSource(InputDevice.SOURCE_TOUCHSCREEN);
            try { assertTrue(test.getUiAutomation().injectInputEvent(event, true)); }
            finally { event.recycle(); }
            SystemClock.sleep(80);
        }
        waitFor(QUESTION + "===1 && history.state?.sxOverlayDepth >= 2");
        assertEquals("0", js("writes.length"));
        assertTrue(test.getUiAutomation().performGlobalAction(
            android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK));
        waitFor(QUESTION + "===0 && document.querySelector('[aria-label=\"Call Sample\"]')");
        assertEquals("0", js("writes.length"));
    }

    @Test public void answer() throws Exception {
        lead("member");
        dial();
        resume();
        question();
        js("window.__sxPhone.onNative('resume')");
        SystemClock.sleep(800);
        question();
        js("document.querySelector('[data-sx-feature=wrap_up_talked]').click()");
        waitFor("document.querySelector('[data-sx-feature=wrap_up_back_step]')");
        assertEquals("false", js("/time away|talked for/i.test(document.body.innerText)"));
        js("document.querySelector('[data-sx-feature=wrap_up_back_step]').click()");
        question();
        js("document.querySelector('[data-sx-feature=wrap_up_no_answer]').click()");
        waitFor("writes.length===2 && Date.parse(window.savedFollowUp)>Date.now()");
        assertEquals("true", js("writes[0].path.endsWith('/calls/phone') && !('duration_seconds' in writes[0].body)"
            + " && Object.keys(writes[0].body).join() === 'command_id' && writes[1].path.endsWith('/dispose') && writes[1].body.connected===false"));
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
        JSONObject start = new JSONArray(prefs("sx_lead_dials").getString("rows", "")).getJSONObject(0);
        assertEquals(4, start.length());
        assertEquals(SCOPE, start.getString("identity"));
        assertEquals(LEAD, start.getString("leadId"));
        assertTrue(start.getLong("startedMs") > 0);
        assertFalse(start.getString("appCallId").isEmpty());
    }

    private static final String EDITOR = "document.getElementById('lead-note-" + LEAD + "')";
    // The compact lead has a text button and the wide lead an icon button.
    private static final String OPEN_NOTE = "Array.from(document.querySelectorAll('button')).find(b=>"
        + "b.getClientRects().length && !b.disabled && (b.getAttribute('aria-label')||b.innerText).trim()==='Add a note')";

    private void openNote() throws Exception {
        test.runOnMainSync(() -> web.loadUrl(SITE + "/leads/?lead=" + LEAD));
        waitFor(OPEN_NOTE);
        js(OPEN_NOTE + ".click()");
        waitFor(EDITOR);
    }

    private void changeSeller(String next, String hidden, boolean button) throws Exception {
        if (button) {
            test.runOnMainSync(() -> web.loadUrl(SITE + "/settings/"));
            String signOut = "Array.from(document.querySelectorAll('button')).find(b=>b.innerText.trim()==='Sign out')";
            waitFor(signOut);
            js("window.previousDocument=true;" + signOut + ".click()");
        } else {
            js("window.previousDocument=true;sessionStorage.testSeller='out';"
                + "for(let n=0;n<3;n++)void fetch('/v1/me/workspaces')");
        }
        signInSeller(next, hidden);
    }

    private void signInSeller(String next, String hidden) throws Exception {
        waitFor("!window.previousDocument && document.getElementById('company-login')");
        assertEquals("false", js("document.body.textContent.includes('" + hidden + "')"));
        String submit = "document.querySelector('[data-sx-feature=company_sign_in]')";
        waitFor(submit + " && !" + submit + ".disabled");
        js("document.getElementById('company-login').value='" + next + "';"
            + "document.getElementById('company-password').value=crypto.randomUUID();" + submit + ".click()");
        waitFor("sessionStorage.testSeller==='" + next + "' && location.pathname.startsWith('/dashboard')"
            + " && document.querySelector('nav[aria-label=Main]')");
    }

    private void checkReviewNote(String marker) throws Exception {
        waitFor("document.querySelector('[data-notice-stack]') && document.body.textContent.includes(\"wasn't saved\")");
        js("document.querySelector('[data-sx-feature=shell_notice_center_open]')?.click()");
        // On the dashboard the same notice may be docked above the bottom bar.
        waitFor("Array.from(document.querySelectorAll('[role=alert]')).some(card=>"
            + "card.innerText.includes(\"wasn't saved\") && card.innerText.includes('" + marker + "'))");
    }

    @Test public void sellerSessions() throws Exception {
        launch();
        confirmedMember("member");
        for (String first : new String[]{"member", "other"}) {
            String next = first.equals("member") ? "other" : "member";
            String marker = "review-" + first;
            String draft = "draft-" + first;
            // Load an ordinary waiting change. Its replay receives a conflict.
            test.runOnMainSync(() -> web.loadUrl(SITE + "/settings/"));
            waitFor("document.body.innerText.includes('Usage analytics and crash reporting are off')");
            js("sessionStorage.testSeller='" + first + "';(() => {const id=crypto.randomUUID();"
                + "localStorage.setItem('sx-company-writes:v1',JSON.stringify([{id,identity:'" + first + ":fixture',"
                + "label:'A note',at:Date.now(),attempts:0,nextAt:0,state:'waiting',status:null,method:'POST',"
                + "lead:'" + LEAD + "',url:'/v1/lead-desk/leads/" + LEAD + "/notes',"
                + "body:JSON.stringify({command_id:id,note:'" + marker + "'})}]))})()");
            openNote();
            js("(() => {const el=" + EDITOR + ";Object.getOwnPropertyDescriptor(HTMLTextAreaElement.prototype,'value')"
                + ".set.call(el,'" + draft + "');el.dispatchEvent(new Event('input',{bubbles:true}))})()");
            waitFor("localStorage['sx-company:" + first + ":fixture:draft:note:" + LEAD + "']==='" + draft + "'");
            waitFor("JSON.parse(localStorage['sx-company-writes:v1']).some(r=>r.state==='check'"
                + " && r.identity==='" + first + ":fixture' && JSON.parse(r.body).note==='" + marker + "')");
            changeSeller(next, marker, first.equals("other"));
            assertEquals("false", js("document.body.textContent.includes('" + marker + "')"));
            openNote();
            assertEquals("false", js(EDITOR + ".value==='" + draft + "' || document.body.textContent.includes('" + marker + "')"));
            changeSeller(first, marker, false);
            checkReviewNote(marker);
            openNote();
            assertEquals("true", js(EDITOR + ".value==='" + draft + "'"));
        }

        // A full web store must not leave a persistent session for the next window.
        test.runOnMainSync(() -> web.loadUrl(SITE + "/settings/"));
        String leave = "Array.from(document.querySelectorAll('button')).find(b=>b.innerText.trim()==='Sign out')";
        waitFor(leave);
        CookieManager cookies = CookieManager.getInstance();
        String name = "__Host-ac_session=";
        cookies.setCookie(SITE + "/", name + java.util.UUID.randomUUID() + "; Max-Age=3600; Path=/; Secure; HttpOnly");
        cookies.flush();
        assertTrue("fixture session present", String.valueOf(cookies.getCookie(SITE + "/")).contains(name));
        js("sessionStorage.testOffline='1';window.previousDocument=true;"
            + "const originalSet=Storage.prototype.setItem;Storage.prototype.setItem=function(k,v){"
            + "if(k==='sx.pending-logout')throw Error('full');return originalSet.call(this,k,v)};"
            + leave + ".click()");
        waitFor("!window.previousDocument && location.pathname.startsWith('/login')"
            + " && document.body.innerText.includes('Signed out on this device')");
        assertFalse("session retired", String.valueOf(cookies.getCookie(SITE + "/")).contains(name));
        assertEquals("true", js("JSON.parse(localStorage['sx-company-writes:v1']).some(r=>r.identity==='other:fixture'"
            + " && JSON.parse(r.body).note==='review-other')"));
        js("window.previousDocument=true;delete sessionStorage.testOffline;window.dispatchEvent(new Event('online'))");
        signInSeller("member", "review-other");
        openNote();
        assertEquals("false", js(EDITOR + ".value==='draft-other' || document.body.textContent.includes('review-other')"));
        changeSeller("other", "review-other", false);
        checkReviewNote("review-other");
        openNote();
        assertEquals("true", js(EDITOR + ".value==='draft-other'"));
    }

    // The script stops the process after this marker, at once or ten seconds later.
    @Test public void offlineSignOut() throws Exception {
        launch();
        js("sessionStorage.testSeller='member'");
        confirmedMember("member");
        openNote();
        js("(() => {const el=" + EDITOR + ";Object.getOwnPropertyDescriptor(HTMLTextAreaElement.prototype,'value')"
            + ".set.call(el,'draft-member');el.dispatchEvent(new Event('input',{bubbles:true}))})()");
        waitFor("localStorage['sx-company:member:fixture:draft:note:" + LEAD + "']==='draft-member'"
            + " && document.body.innerText.includes('Sample')");
        // The earlier pages must be on disk. Only the sign-out itself is recent.
        SystemClock.sleep(6000);
        test.runOnMainSync(() -> web.loadUrl(SITE + "/settings/"));
        String leave = "Array.from(document.querySelectorAll('button')).find(b=>b.innerText.trim()==='Sign out')";
        waitFor(leave);
        CookieManager cookies = CookieManager.getInstance();
        cookies.setCookie(SITE + "/", "__Host-ac_session=" + java.util.UUID.randomUUID() + "; Max-Age=3600; Path=/; Secure; HttpOnly");
        cookies.flush();
        assertTrue("fixture session present", String.valueOf(cookies.getCookie(SITE + "/")).contains("__Host-ac_session="));
        js("sessionStorage.testOffline='1';window.previousDocument=true;" + leave + ".click()");
        waitFor("!window.previousDocument && location.pathname.startsWith('/login')"
            + " && document.body.innerText.includes('Signed out on this device')");
        android.util.Log.i("DialerSignOut", InstrumentationRegistry.getArguments().getString("fixture"));
        SystemClock.sleep(60000);
        fail("The process was not stopped");
    }

    @Test public void signedOutStart() throws Exception {
        String shown = "[document.body.innerText,...Array.from(document.querySelectorAll('input,textarea'),e=>e.value)]"
            + ".some(text=>/Sample|Example|Seller|member/.test(text))";
        // Like the server, this session is valid only while the phone still has its cookie.
        boolean kept = String.valueOf(CookieManager.getInstance().getCookie(SITE + "/")).contains("__Host-ac_session=");
        launch();
        waitFor("document.getElementById('company-login')"
            + " || /Check your internet connection|Signed out on this device/.test(document.body.innerText)");
        assertEquals("false", js(shown));
        js("sessionStorage.testSeller='" + (kept ? "member" : "out") + "'");
        confirmedMember("member");
        test.runOnMainSync(() -> web.loadUrl(SITE + "/dashboard/"));
        waitFor("document.getElementById('company-login')");
        assertFalse("session retired", kept);
        assertEquals("false", js(shown));
        signInSeller("other", "draft-member");
        openNote();
        assertEquals("false", js(EDITOR + ".value.includes('draft-member')"));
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
        android.util.Log.i("DialerJourney", "single untimed question");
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
}
