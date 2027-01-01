package com.authorityclosers.salesxray;

import static org.junit.Assert.*;
import android.app.Instrumentation;
import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.SystemClock;
import android.view.accessibility.AccessibilityNodeInfo;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import java.io.File;
import java.io.FileOutputStream;
import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;

@RunWith(AndroidJUnit4.class)
public class LocalChoiceTest {
    private final Instrumentation test = InstrumentationRegistry.getInstrumentation();
    private final Context app = test.getTargetContext();
    private final SharedPreferences jobs = app.getSharedPreferences("sx_auto_capture", 0);
    private final SharedPreferences files = app.getSharedPreferences("sx_local_copies", 0);
    private final File dir = new File(app.getFilesDir(), "shared");

    File seed(String name, String owner, String state) throws Exception {
        File file = new File(dir, name + ".m4a");
        assertTrue(dir.isDirectory() || dir.mkdir());
        try (FileOutputStream out = new FileOutputStream(file)) { out.write(new byte[]{1,2,3}); }
        if (owner != null) {
            JSONObject job = new JSONObject().put("identity", owner).put("state", state)
                .put("stamp", 1700000000000L).put("source", Uri.fromFile(file).toString());
            assertTrue(jobs.edit().putString("job:" + name, job.toString()).commit());
        }
        return file;
    }

    @Test public void restartAndOwners() throws Exception {
        for (int i = 0; i < 200 && !((DialerApplication) app.getApplicationContext()).finished(); i++) SystemClock.sleep(25);
        assertTrue(app.getSharedPreferences("sx_lead_dials", 0).getBoolean("clean", false));
        assertTrue(files.edit().clear().commit());
        File a = seed("one", "tenant:a", "cancelled");
        File b = seed("two", "tenant:ab", "held");
        File unknown = seed("three", null, null);
        File sent = seed("four", "tenant:a", "analysing");
        LocalCopies copies = new LocalCopies(app);
        copies.prepare(app);
        assertFalse(sent.exists());
        String snapshot = files.getString("items", null);
        assertNotNull(snapshot);
        for (int stage = 0; stage < 3; stage++) {
            if (stage == 1) assertTrue(jobs.edit().clear().commit());
            copies = new LocalCopies(app);
            copies.prepare(app);
            assertEquals(snapshot, files.getString("items", null));
            assertEquals(1, copies.visible("a", 1).size());
            assertEquals(1, copies.visible("ab", 1).size());
            assertEquals(0, copies.visible("other", 1).size());
            assertTrue(copies.visible("", 1).isEmpty());
        }
        for (String first : new String[]{"a", "ab"}) {
            assertTrue(files.edit().remove("lockedSeen").commit());
            for (String seller : new String[]{first, first.equals("a") ? "ab" : "a"}) {
                assertEquals(seller.equals(first) ? 1 : 0, copies.lockedTimes().size());
                if (seller.equals(first)) {
                    String day = java.text.DateFormat.getDateInstance(java.text.DateFormat.MEDIUM)
                        .format(new java.util.Date(unknown.lastModified()));
                    assertEquals(day, LocalChoice.sharedDay(copies.lockedTimes().get(0)));
                }
                copies.acknowledge("lockedSeen");
                assertEquals(seller.equals("a") ? a : b, copies.source(copies.visible(seller, 1).get(0)));
            }
        }
        copies.later("a", 1);
        assertTrue(new LocalCopies(app).visible("a", 86400000).isEmpty());
        assertEquals(1, copies.visible("ab", 10).size());
        assertEquals(1, copies.visible("a", 86400001).size());
        copies.eraseOwner("a");
        copies.eraseOwner("a");
        assertFalse(a.exists());
        assertTrue(b.exists());
        assertTrue(unknown.exists());
        assertTrue(files.edit().putLong("notice", 4).commit());
        copies.acknowledgeKinds(copies.notice());
        assertTrue(files.edit().putLong("notice", 5).commit());
        assertEquals(1, copies.notice());
        copies.acknowledgeKinds(1);
        assertEquals(0, new LocalCopies(app).notice());
        assertTrue(b.delete() && unknown.delete() && dir.delete());
        copies.eraseOwner("ab");
        assertTrue(copies.visible("ab", 10).isEmpty());
    }

    static AccessibilityNodeInfo find(Instrumentation test, String text) {
        AccessibilityNodeInfo root = test.getUiAutomation().getRootInActiveWindow();
        if (root != null) for (AccessibilityNodeInfo node : root.findAccessibilityNodeInfosByText(text)) {
            if (text.contentEquals(String.valueOf(node.getText()))) return node;
        }
        return null;
    }

    static void press(Instrumentation test, String text) {
        for (int i = 0; i < 80; i++) {
            AccessibilityNodeInfo node = find(test, text);
            if (node != null && node.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return;
            SystemClock.sleep(150);
        }
        fail("Missing action " + text);
    }

}
