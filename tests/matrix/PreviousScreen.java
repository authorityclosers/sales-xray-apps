package com.authorityclosers.salesxray;

import static org.junit.Assert.*;
import android.app.Instrumentation;
import android.app.UiAutomation;
import android.graphics.Bitmap;
import android.os.SystemClock;
import android.view.InputDevice;
import android.view.MotionEvent;
import android.webkit.CookieManager;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import androidx.webkit.WebViewCompat;
import java.io.File;
import java.io.FileOutputStream;
import java.util.Collections;
import org.json.JSONArray;
import org.junit.Test;
import org.junit.runner.RunWith;

/** Continue with the preserved session and its unanswered fixture lead. */
@RunWith(AndroidJUnit4.class)
public class PreviousScreen {
    private final Instrumentation runner = InstrumentationRegistry.getInstrumentation();
    private final UiAutomation ui = runner.getUiAutomation();
    private final DialerUpdateTest phone = new DialerUpdateTest();

    private void frame(String name) throws Exception {
        SystemClock.sleep(1000);
        Bitmap image = ui.takeScreenshot();
        assertNotNull(image);
        File folder = new File(runner.getTargetContext().getExternalFilesDir(null), "real-screens");
        assertTrue(folder.isDirectory() || folder.mkdirs());
        try (FileOutputStream stream = new FileOutputStream(new File(folder, name + ".png"))) {
            assertTrue(image.compress(Bitmap.CompressFormat.PNG, 100, stream));
        } finally { image.recycle(); }
    }

    @Test public void previous() throws Exception {
        String site = "https://app.salesxray.in";
        assertTrue(CookieManager.getInstance().getCookie(site + "/").contains("sx_fixture=present"));
        phone.launch();
        String script = phone.fixture("company.js").replace("MEMBER", "member")
            .replace("11111111-1111-4111-8111-111111111111", DialerUpdateTest.PRIOR_LEAD);
        runner.runOnMainSync(() -> WebViewCompat.addDocumentStartJavaScript(phone.web, script, Collections.singleton(site)));
        phone.page("/leads/?lead=" + DialerUpdateTest.PRIOR_LEAD);
        String dismiss = "document.querySelector('[data-sx-feature=wrap_up_didnt_call]')";
        try {
            phone.waitFor("document.querySelectorAll('section[data-after-call]').length===1 && " + dismiss
                + " && document.body.innerText.includes('Sample') && !writes.length");
            phone.js(dismiss + ".scrollIntoView({block:'center'})");
            frame("00-pending");
            JSONArray at = new JSONArray(phone.js("(()=>{const b=" + dismiss + ",r=b.getBoundingClientRect();"
                + "const x=r.left+r.width/2,y=r.top+r.height/2;return b.contains(document.elementFromPoint(x,y))?[x,y,innerWidth]:null})()"));
            int[] origin = new int[2];
            runner.runOnMainSync(() -> phone.web.getLocationOnScreen(origin));
            double scale = phone.web.getWidth() / at.getDouble(2);
            long down = SystemClock.uptimeMillis();
            for (int a : new int[]{MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP}) {
                MotionEvent e = MotionEvent.obtain(down, SystemClock.uptimeMillis(), a,
                    (float)(origin[0]+scale*at.getDouble(0)), (float)(origin[1]+scale*at.getDouble(1)), 0);
                e.setSource(InputDevice.SOURCE_TOUCHSCREEN);
                try { assertTrue(ui.injectInputEvent(e, true)); } finally { e.recycle(); }
                SystemClock.sleep(80);
            }
            phone.waitFor("!document.querySelector('section[data-after-call]') && !writes.length");
            frame("00-resolved");
            assertEquals("[]", phone.prefs("sx_lead_dials").getString("rows", ""));
        } catch (Exception | AssertionError failure) {
            frame("00-stopped");
            throw failure;
        }
    }
}
