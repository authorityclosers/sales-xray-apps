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
import org.junit.Test;
import org.junit.runner.RunWith;

@RunWith(AndroidJUnit4.class)
public class ScreenMatrixTest {
    private final Instrumentation runner = InstrumentationRegistry.getInstrumentation();
    private final UiAutomation ui = runner.getUiAutomation();
    private final Context app = runner.getTargetContext();
    private final DialerUpdateTest phone = new DialerUpdateTest();
    private final File dir = new File(app.getExternalFilesDir(null), "real-screens");
    private static final String CALL = "document.querySelector('[aria-label=\"Call Amber Kite\"]')";
    private static final String PROMPT = "document.querySelectorAll('section[data-after-call]').length";
    private static final String LOGIN = "document.getElementById('company-login')";
    private static final String LEAD = "/leads/?lead=11111111-1111-4111-8111-111111111111";

    private void start() throws Exception {
        assertTrue(dir.isDirectory() || dir.mkdirs());
        phone.launch();
        if (app.getPackageName().endsWith(".demo")) {
            phone.waitFor("window.offlineDemo");
            return;
        }
        String script = phone.fixture("company.js").replace("MEMBER", "member") + "\n" + phone.fixture("pictures.js");
        runner.runOnMainSync(() -> WebViewCompat.addDocumentStartJavaScript(phone.web, script,
            Collections.singleton("https://app.salesxray.in")));
        phone.page("/dashboard/");
    }

    private void tap(String target) throws Exception {
        phone.waitFor("(" + target + ")?.getClientRects().length && !(" + target + ").disabled");
        phone.js("(" + target + ").scrollIntoView({block:'center',inline:'nearest',behavior:'instant'})");
        SystemClock.sleep(500);
        String point = phone.js("(()=>{const el=" + target + ",r=el.getBoundingClientRect();"
            + "const x=r.left+r.width/2,y=r.top+r.height/2;"
            + "return el.contains(document.elementFromPoint(x,y))?[x,y,innerWidth]:null})()");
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
    }

    private void roundTrip(String dial, String prompt) throws Exception {
        tap(CALL);
        step(dial, null);
        for (int i = 0; i < 4 && dialer() && !MainActivity.inFront; i++) back();
        phone.question();
        step(prompt, PROMPT + "===1");
    }

    @Test public void journey() throws Exception {
        start();
        step("01-sign-in", "window.writes && " + LOGIN);
        phone.js(LOGIN + ".value='seller';document.getElementById('company-password').value=crypto.randomUUID()");
        feature("company_sign_in");
        step("02-own", "document.getElementById('own-password') && document.body.innerText.includes('Choose your own password')");
        phone.js("document.getElementById('own-password').value=crypto.randomUUID()");
        feature("company_sign_in");
        step("03-calls", "document.querySelectorAll('article time').length===2 && document.body.innerText.includes('Saved to leads')");
        feature("shell_lightbox_leads");
        step("04-leads", "location.pathname.startsWith('/leads') && document.body.innerText.includes('Amber Kite')");
        tap("Array.from(document.querySelectorAll('[aria-label=\"Open Amber Kite\"]')).find(b=>b.getClientRects().length)");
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
            + " && writes[1].body.connected && writes[1].body.stage==='follow_up' && Date.parse(writes[1].body.follow_up_at)>Date.now()");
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
    }
}
