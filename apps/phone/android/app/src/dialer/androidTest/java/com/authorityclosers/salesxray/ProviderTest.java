package com.authorityclosers.salesxray;

import static org.junit.Assert.*;
import android.app.Instrumentation;
import android.content.Intent;
import android.graphics.Bitmap;
import android.view.View;
import android.widget.TextView;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import java.io.File;
import java.io.FileOutputStream;
import java.util.ArrayList;
import org.junit.Test;
import org.junit.runner.RunWith;

@RunWith(AndroidJUnit4.class)
public class ProviderTest {
    private final Instrumentation runner = InstrumentationRegistry.getInstrumentation();

    private TextView find(MainActivity activity, String label) {
        ArrayList<View> matches = new ArrayList<>();
        activity.getWindow().getDecorView().findViewsWithText(matches, label, View.FIND_VIEWS_WITH_TEXT);
        // Android also returns substring matches, including the sentence above the button.
        matches.removeIf(view -> !(view instanceof TextView)
            || !label.contentEquals(((TextView) view).getText()));
        assertEquals(label, 1, matches.size());
        TextView view = (TextView) matches.get(0);
        assertTrue(view.isShown());
        assertEquals(label, view.getText().toString());
        return view;
    }

    @Test public void updatePage() throws Exception {
        MainActivity activity = (MainActivity) runner.startActivitySync(
            new Intent(runner.getTargetContext(), MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        String hint = "Your phone needs a free update";
        runner.runOnMainSync(() -> {
            assertNull(activity.getBridge());
            find(activity, hint);
            find(activity, "Sales XRay needs a newer version of a part of your phone that shows pages. Tap the button, then tap Update in Google Play, and come back.");
            find(activity, "Android System WebView");
            TextView store = find(activity, "Update in Google Play");
            assertSame(activity.findViewById(R.id.webview_store), store);
            assertTrue(store.isClickable());
        });
        runner.waitForIdleSync();
        android.os.SystemClock.sleep(1200);
        File dir = new File(activity.getExternalFilesDir(null), "real-screens");
        assertTrue(dir.isDirectory() || dir.mkdirs());
        Bitmap frame = runner.getUiAutomation().takeScreenshot();
        assertNotNull(frame);
        try (FileOutputStream stream = new FileOutputStream(new File(dir, "update.png"))) {
            assertTrue(frame.compress(Bitmap.CompressFormat.PNG, 100, stream));
        } finally { frame.recycle(); }
        Instrumentation.ActivityMonitor monitor = runner.addMonitor(MainActivity.class.getName(), null, false);
        runner.runOnMainSync(() -> assertTrue(find(activity, "Try again").performClick()));
        MainActivity again = (MainActivity) runner.waitForMonitorWithTimeout(monitor, 15000);
        assertNotNull(again);
        assertNotSame(activity, again);
        runner.runOnMainSync(() -> {
            assertNull(again.getBridge());
            find(again, hint);
        });
    }
    @Test public void embeddedChannel() throws Exception {
        DialerUpdateTest phone = new DialerUpdateTest();
        phone.launch();
        assertEquals("true", phone.js("document.scripts[0].textContent.includes('sx-phone-port')"));
        phone.js("window.replyOk=false; SXPhone.addEventListener('message',e=>{const r=JSON.parse(e.data);"
            + "if(r.id==='probe' && r.ok && r.result.calling && r.result.signIn) window.replyOk=true});"
            + "SXPhone.postMessage(JSON.stringify({id:'probe',method:'status'}))");
        phone.waitFor("window.replyOk");
        File dir = new File(runner.getTargetContext().getExternalFilesDir(null), "real-screens");
        assertTrue(dir.isDirectory() || dir.mkdirs());
        try (java.io.FileWriter out = new java.io.FileWriter(new File(dir, "channel.txt"))) {
            out.write("status=ok");
        }
    }
}
