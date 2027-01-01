package com.authorityclosers.salesxray;

import static org.junit.Assert.*;
import android.app.Instrumentation;
import android.app.UiAutomation;
import android.content.Context;
import android.graphics.Bitmap;
import android.os.SystemClock;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.MotionEvent;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import androidx.webkit.WebViewCompat;
import java.io.File;
import java.io.FileOutputStream;
import java.util.Collections;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.FileWriter;
import org.junit.Rule;
import org.junit.rules.TestWatcher;
import org.junit.runner.Description;
import org.junit.Test;
import org.junit.runner.RunWith;

@RunWith(AndroidJUnit4.class)
public class ScreenMatrixTest {
    private final Instrumentation runner = InstrumentationRegistry.getInstrumentation();
    private final UiAutomation ui = runner.getUiAutomation();
    private final Context app = runner.getTargetContext();
    private final DialerUpdateTest phone = new DialerUpdateTest();
    private final File dir = new File(app.getExternalFilesDir(null), "real-screens");
    private static final String CALL = "document.querySelector('[aria-label=\"Call Amber Kite\"]:not([data-sx-feature=leads_row_call])')";
    private static final String PROMPT = "document.querySelectorAll('section[data-after-call]').length";
    private static final String LOGIN = "document.getElementById('company-login')";
    private static final String LEAD = "/leads/?lead=11111111-1111-4111-8111-111111111111";

    private String last = "launch";

    @Rule public final TestWatcher evidence = new TestWatcher() {
        @Override protected void failed(Throwable failure, Description test) {
            try { capture("stopped-" + test.getMethodName() + "-" + last); }
            catch (Exception ignored) { android.util.Log.w("Frames", "No frame"); }
        }
    };

    private synchronized void append(String file, String text) {
        try (FileWriter out = new FileWriter(new File(dir, file), true)) {
            out.write(text + "\n");
        } catch (java.io.IOException error) { throw new IllegalStateException(error); }
    }

    private void start(boolean returning) throws Exception {
        assertTrue(dir.isDirectory() || dir.mkdirs());
        phone.launch();
        if (app.getPackageName().endsWith(".demo")) {
            phone.waitFor("window.offlineDemo");
            return;
        }
        String script = "window.androidDensity=" + app.getResources().getDisplayMetrics().density + ";\n"
            + phone.fixture("matrix.js") + "\n" + phone.fixture("company.js").replace("MEMBER", "member")
            + "\n" + phone.fixture("pictures.js") + (returning ? "\nsessionStorage.setItem('picture-session','active')" : "");
        runner.runOnMainSync(() -> {
            WebViewCompat.addWebMessageListener(phone.web, "frameLog", Collections.singleton("https://app.salesxray.in"),
                (view, message, origin, main, reply) -> {
                    if (main) append("web-errors.jsonl", message.getData());
                });
            append("configuration.txt", "api=" + android.os.Build.VERSION.SDK_INT
                + " font=" + app.getResources().getConfiguration().fontScale
                + " zoom=" + phone.web.getSettings().getTextZoom()
                + " dpi=" + app.getResources().getDisplayMetrics().densityDpi
                + " provider=" + android.webkit.WebView.getCurrentWebViewPackage().versionName);
        });
        runner.runOnMainSync(() -> WebViewCompat.addDocumentStartJavaScript(phone.web, script,
            Collections.singleton("https://app.salesxray.in")));
        phone.page(returning ? LEAD : "/dashboard/");
    }

    private void tap(String target) throws Exception {
        phone.waitFor("(" + target + ")?.getClientRects().length && !(" + target + ").disabled");
        phone.js("(" + target + ").scrollIntoView({block:'center',inline:'nearest',behavior:'instant'})");
        SystemClock.sleep(500);
        String hit = "(()=>{const el=" + target + ",r=el.getBoundingClientRect();"
            + "const x=r.left+r.width/2,y=r.top+r.height/2;"
            + "return el.contains(document.elementFromPoint(x,y))?[x,y,innerWidth]:null})()";
        phone.waitFor(hit);
        String point = phone.js(hit);
        assertNotEquals("Tap target " + target, "null", point);
        JSONArray pos = new JSONArray(point);
        int[] origin = new int[2];
        runner.runOnMainSync(() -> phone.web.getLocationOnScreen(origin));
        double scale = phone.web.getWidth() / pos.getDouble(2);
        long down = SystemClock.uptimeMillis();
        for (int action : new int[]{MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP}) {
            MotionEvent event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action,
                (float)(origin[0] + scale * pos.getDouble(0)), (float)(origin[1] + scale * pos.getDouble(1)), 0);
            event.setSource(InputDevice.SOURCE_TOUCHSCREEN);
            try { assertTrue(ui.injectInputEvent(event, true)); } finally { event.recycle(); }
            SystemClock.sleep(80);
        }
    }

    private void feature(String name) throws Exception {
        tap("Array.from(document.querySelectorAll('[data-sx-feature=" + name + "]')).find(b=>b.getClientRects().length)");
    }

    private void back() {
        for (int action : new int[]{KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP})
            assertTrue(ui.injectInputEvent(new KeyEvent(action, KeyEvent.KEYCODE_BACK), true));
        SystemClock.sleep(700);
    }

    private boolean dialer() {
        android.view.accessibility.AccessibilityNodeInfo root = ui.getRootInActiveWindow();
        String pkg = app.getSystemService(android.telecom.TelecomManager.class).getDefaultDialerPackage();
        return pkg != null && root != null && pkg.equals(root.getPackageName());
    }

    private void capture(String name) throws Exception {
        Bitmap frame = ui.takeScreenshot();
        assertNotNull(name, frame);
        try (FileOutputStream out = new FileOutputStream(new File(dir, name + ".png"))) {
            assertTrue(frame.compress(Bitmap.CompressFormat.PNG, 100, out));
        } finally { frame.recycle(); }
    }

    private void step(String name, String ready) throws Exception {
        last = name;
        if (ready != null) {
            phone.waitFor(ready);
            phone.js("window.frameReady=false;document.fonts.ready.then(()=>requestAnimationFrame(()=>"
                + "requestAnimationFrame(()=>window.frameReady=true)))");
            phone.waitFor("window.frameReady");
            SystemClock.sleep(900);
            phone.waitFor(ready);
            assertTrue(MainActivity.inFront);
        } else {
            for (int i = 0; !dialer() && i < 60; i++) SystemClock.sleep(200);
            assertTrue(dialer());
            SystemClock.sleep(1200);
        }
        capture(name);
        if (ready != null && !app.getPackageName().endsWith(".demo")) {
            String metrics = phone.js("window.inspectFrame()");
            append(name + ".json", new JSONObject(metrics).toString());
        }
        append("completed.txt", name);
    }

    private void roundTrip(String dial, String prompt) throws Exception {
        tap(CALL);
        step(dial, null);
        for (int i = 0; i < 4 && dialer() && !MainActivity.inFront; i++) back();
        phone.question();
        step(prompt, PROMPT + "===1");
    }

    @Test public void firstFrame() throws Exception {
        android.util.Log.i("FirstFrame", "launch " + android.os.Process.myPid());
        start(false);
        android.util.Log.i("FirstFrame", "await sign-in");
        step("01-sign-in", "window.writes && " + LOGIN);
        android.util.Log.i("FirstFrame", "captured");
    }

    @Test public void replaceDashboard() throws Exception {
        firstFrame();
        // Compare the same page signal while staying on a document and while replacing it.
        String ready = "SXPhone.postMessage(JSON.stringify({id:'web-ready',method:'webReady',args:{release:''}}))";
        phone.js("window.readyCount=0;SXPhone.addEventListener('message',e=>{"
            + "if(JSON.parse(e.data).id==='web-ready')readyCount++})");
        for (int i = 1; i <= 10; i++) {
            phone.js(ready);
            phone.waitFor("readyCount>=" + i);
        }
        android.util.Log.i("FirstFrame", "stationary control complete");
        for (int i = 1; i <= 32; i++) {
            android.util.Log.i("FirstFrame", "dashboard replacement " + i);
            phone.js("window.replacingPage=true");
            if (i > 16) phone.js("addEventListener('pagehide',()=>{" + ready + "},{once:true})");
            phone.page("/dashboard/");
            phone.waitFor("!window.replacingPage && window.writes && typeof window.SXPhone?.callLogHealth==='function'");
        }
        step("02-replaced", "window.writes && " + LOGIN);
    }

    @Test public void journey() throws Exception {
        start(false);
        step("01-sign-in", "window.writes && " + LOGIN);
        phone.js(LOGIN + ".value='seller';document.getElementById('company-password').value=crypto.randomUUID()");
        feature("company_sign_in");
        step("02-own", "document.getElementById('own-password') && document.body.innerText.includes('Choose your own password')");
        phone.js("document.getElementById('own-password').value=crypto.randomUUID()");
        feature("company_sign_in");
        step("03-calls", "document.querySelectorAll('article time').length===2 && document.body.innerText.includes('Saved to leads')");
        feature("shell_lightbox_leads");
        step("04-leads", "location.pathname.startsWith('/leads') && document.body.innerText.includes('Amber Kite')");
        tap("Array.from(document.querySelectorAll('[aria-label=\"Open Amber Kite\"] span')).find(b=>b.getClientRects().length && b.textContent.trim()==='Amber Kite')");
        step("05-lead", CALL + "?.getClientRects().length && window.SXPhone && document.querySelector('[data-sx-feature=lead_log_call]')");
        roundTrip("06-dial", "07-return");
        feature("wrap_up_didnt_call");
        step("08-cancel", PROMPT + "===0 && writes.length===0 && " + CALL);
        roundTrip("09-repeat", "10-answer");
        feature("wrap_up_talked");
        feature("wrap_up_next_call-back");
        step("11-next", "document.querySelector('[data-sx-feature=wrap_up_next_call-back][aria-pressed=true]')");
        tap("Array.from(document.querySelectorAll('[data-after-call] button')).find(b=>b.innerText.trim()==='Save')");
        step("12-saved", "writes.length===2 && writes[0].path.endsWith('/calls/phone') && writes[1].path.endsWith('/dispose')"
            + " && !('duration_seconds' in writes[0].body) && writes[1].body.connected && writes[1].body.stage==='follow_up' && Date.parse(writes[1].body.follow_up_at)>Date.now()");
        feature("wrap_up_back");
        step("13-follow-up", PROMPT + "===0 && " + CALL + " && /follow.up/i.test(document.body.innerText)");

        feature("lead_log_call");
        step("14-manual", "document.querySelector('[data-sx-feature=wrap_up_no_answer]')");
        feature("wrap_up_no_answer");
        step("15-recorded", "writes.length===3 && writes[2].path.endsWith('/dispose') && writes[2].body.connected===false"
            + " && document.querySelector('[data-sx-feature=wrap_up_back]')");
        feature("wrap_up_back");
        phone.waitFor(PROMPT + "===0 && " + CALL);
        back();
        step("16-back", "document.querySelector('[aria-label=\"Open Amber Kite\"]') && !document.querySelector('[data-sx-feature=lead_log_call]')");
        feature("shell_lightbox_account_and_log_out");
        step("17-account", "document.querySelector('[data-sx-feature=shell_settings_menu_sign_out]')");
        feature("shell_settings_menu_sign_out");
        step("18-signed-out", "!sessionStorage.getItem('picture-session') && " + LOGIN);

        phone.js(LOGIN + ".value='alternate';document.getElementById('company-password').value=crypto.randomUUID()");
        feature("company_sign_in");
        String isolated = "sessionStorage.getItem('picture-session')==='alternate' && " + PROMPT + "===0"
            + " && !/Amber Kite|Indigo Comet|Coral Orbit|Mint Cloud|Ochre Moon|Silver Meadow|0000000001/.test(document.body.innerText)";
        step("19-alternate", isolated + " && document.querySelector('[data-sx-feature=shell_lightbox_leads]')");
        feature("shell_lightbox_leads");
        step("20-separate", isolated + " && document.body.innerText.includes('Blue Sky')");
        back();
        step("21-back-home", isolated + " && !location.pathname.startsWith('/leads')");
    }

    private void existing(String name) throws Exception {
        start(true);
        step(name, CALL + "?.getClientRects().length && window.SXPhone && document.querySelector('[data-sx-feature=lead_log_call]')");
    }

    private void disconnect() throws Exception {
        phone.js("window.fixtureOffline=true;dispatchEvent(new Event('offline'))");
        phone.waitFor("!navigator.onLine");
    }

    private void dismiss(String name) throws Exception {
        feature("wrap_up_didnt_call");
        step(name, "writes.length===0 && " + PROMPT + "===0 && !navigator.onLine");
    }

    @Test public void offlineBefore() throws Exception {
        existing("22-before");
        disconnect();
        step("23-offline", "!navigator.onLine && " + CALL);
        roundTrip("24-offline-dial", "25-offline-return");
        dismiss("26-dismiss");
    }

    @Test public void offlineAfter() throws Exception {
        existing("27-online");
        tap(CALL);
        step("28-dial", null);
        disconnect();
        for (int i = 0; i < 4 && dialer() && !MainActivity.inFront; i++) back();
        phone.question();
        step("29-disconnected", "!navigator.onLine && " + PROMPT + "===1");
        dismiss("30-dismiss");
    }

    @Test public void turn() throws Exception {
        existing("31-portrait");
        try {
            assertTrue(ui.setRotation(UiAutomation.ROTATION_FREEZE_90));
            step("32-landscape", "innerWidth>innerHeight && " + CALL);
            assertTrue(ui.setRotation(UiAutomation.ROTATION_FREEZE_0));
            step("33-upright", "innerWidth<innerHeight && " + CALL);
            feature("lead_log_call");
            step("34-sheet", PROMPT + "===1");
            back();
            step("35-back-sheet", PROMPT + "===0 && !writes.length && " + CALL);
            phone.page("/settings/");
            step("36-settings", "location.pathname.startsWith('/settings') && document.body.innerText.includes('log the call by hand')");
            back();
            step("37-back-settings", "location.pathname.startsWith('/leads') && " + CALL);
        } finally { ui.setRotation(UiAutomation.ROTATION_UNFREEZE); }
    }

    @Test public void interrupt() throws Exception {
        existing("38-before-stop");
        tap(CALL);
        step("39-during", null);
        assertTrue(phone.prefs("sx_lead_dials").getString("rows", "").contains("tick"));
        assertTrue(dialer());
        append("in-dialer.txt", Integer.toString(android.os.Process.myPid()));
        SystemClock.sleep(60000);
        fail("No process stop observed");
    }

    @Test public void restore() throws Exception {
        start(true);
        phone.question();
        step("40-restored", PROMPT + "===1 && document.body.innerText.includes('Amber')");
        feature("wrap_up_didnt_call");
        step("41-dismissed", PROMPT + "===0 && writes.length===0");
        assertFalse(phone.prefs("sx_lead_dials").getString("rows", "").contains("11111111-1111-4111-8111-111111111111"));
    }
}
