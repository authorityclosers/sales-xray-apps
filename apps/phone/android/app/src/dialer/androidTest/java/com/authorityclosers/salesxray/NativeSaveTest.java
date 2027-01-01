package com.authorityclosers.salesxray;

import static org.junit.Assert.*;
import android.app.Instrumentation;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.SharedPreferences;
import android.webkit.ValueCallback;
import android.webkit.WebView;
import androidx.appcompat.app.AppCompatActivity;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;

// Only load this class on the new APK. Older fixtures have no DialerApplication.
@RunWith(AndroidJUnit4.class)
public class NativeSaveTest {
    private final Instrumentation test = InstrumentationRegistry.getInstrumentation();
    private final Context app = test.getTargetContext();
    private SharedPreferences prefs(String name) { return app.getSharedPreferences(name, 0); }

    private final AtomicInteger commits = new AtomicInteger();
    private final AtomicReference<String> rows = new AtomicReference<>("[]");

    private SharedPreferences failingPreferences() {
        SharedPreferences.Editor editor = (SharedPreferences.Editor) Proxy.newProxyInstance(
            getClass().getClassLoader(), new Class<?>[]{SharedPreferences.Editor.class}, (self, method, args) -> {
                if (method.getName().equals("putString")) {
                    if ("rows".equals(args[0])) rows.set((String) args[1]);
                    return self;
                }
                if (method.getName().equals("putBoolean") || method.getName().equals("remove")) return self;
                if (method.getName().equals("apply")) return null;
                if (method.getName().equals("commit")) {
                    commits.incrementAndGet();
                    return false;
                }
                throw new AssertionError(method.getName());
            });
        return (SharedPreferences) Proxy.newProxyInstance(
            getClass().getClassLoader(), new Class<?>[]{SharedPreferences.class}, (self, method, args) -> {
                switch (method.getName()) {
                    case "getString": return "rows".equals(args[0]) ? rows.get() : args[1];
                    case "getBoolean":
                    case "contains": return false;
                    case "edit": return editor;
                    default: throw new AssertionError(method.getName());
                }
            });
    }

    @Test public void failedNativeSave() throws Exception {
        // Exercise Application startup without filling the device or changing the real instance.
        // The real Application also runs during instrumentation. Finish its
        // independent cleanup before seeding the failing Application's input.
        DialerApplication real = (DialerApplication) app.getApplicationContext();
        for (int i = 0; i < 200 && !real.finished(); i++) android.os.SystemClock.sleep(25);
        assertTrue(real.ready() && real.finished());
        SharedPreferences target = failingPreferences();
        Context failingStore = new ContextWrapper(app) {
            @Override public SharedPreferences getSharedPreferences(String name, int mode) {
                return name.equals("sx_lead_dials") ? target : super.getSharedPreferences(name, mode);
            }
        };
        assertTrue(prefs("sx_calls").edit().putString("last", "{}").commit());
        DialerApplication blocked = (DialerApplication) Instrumentation.newApplication(DialerApplication.class, failingStore);
        test.runOnMainSync(blocked::onCreate);
        for (int i = 0; i < 200 && !blocked.finished(); i++) android.os.SystemClock.sleep(25);
        assertTrue(blocked.finished());
        assertEquals(1, commits.get());
        assertFalse(blocked.ready());
        assertTrue(prefs("sx_calls").contains("last"));
        // Deliver the failed native result to the real Activity. The old data stays untouched.
        test.runOnMainSync(() -> ((DialerApplication) app.getApplicationContext()).result(false));
        new DialerUpdateTest().launch();
        assertTrue(prefs("sx_calls").contains("last"));
    }

    @Test public void failedStart() throws Exception {
        JSONObject existing = LeadDials.start("fixture:member", "lead", "previous", 123);
        rows.set(new JSONArray().put(existing).toString());
        SharedPreferences target = failingPreferences();
        LeadDials calls = new LeadDials(new ContextWrapper(app) {
            @Override public SharedPreferences getSharedPreferences(String name, int mode) { return target; }
        });
        try {
            calls.open(null, existing.put("number", "0000000000"));
            fail("The failed save must stop before opening the dialer");
        } catch (IllegalStateException expected) {
            assertEquals("dial_write", expected.getMessage());
        }
        try { calls.returned(); } catch (IllegalStateException expected) {
            assertEquals("dial_write", expected.getMessage());
        }
        JSONArray pending = calls.pending("fixture:member");
        assertEquals(1, pending.length());
        assertEquals("previous", pending.getJSONObject(0).getString("appCallId"));
    }

    @Test public void failedDialSave() throws Exception {
        // A failed commit can still update the in-process copy. The page must be
        // woken on return, but removing the question must not report success.
        JSONObject start = LeadDials.start("fixture:member", "lead", "call", 123);
        rows.set(new JSONArray().put(start).toString());
        SharedPreferences target = failingPreferences();
        AtomicReference<String> signal = new AtomicReference<>();
        AtomicReference<WebView> page = new AtomicReference<>();
        ArrayList<String> replies = new ArrayList<>();
        String pending = new JSONObject().put("id", "check").put("method", "pendingCalls").put("args", start).toString();
        String request = new JSONObject().put("id", "done").put("method", "forgetCall").put("args", start).toString();
        test.runOnMainSync(() -> {
            AppCompatActivity activity = new AppCompatActivity() {
                @Override public Context getApplicationContext() { return app; }
                @Override public SharedPreferences getSharedPreferences(String name, int mode) { return target; }
            };
            page.set(new WebView(app) {
                @Override public void evaluateJavascript(String script, ValueCallback<String> callback) {
                    signal.set(script);
                }
            });
            PhoneBridge bridge = new PhoneBridge(activity, page.get());
            bridge.onResume();
            bridge.handle(pending, replies::add);
            bridge.handle(request, replies::add);
        });
        test.waitForIdleSync();
        test.runOnMainSync(() -> page.get().destroy());
        assertEquals(2, commits.get());
        assertTrue(signal.get().contains("onNative(\"resume\")"));
        assertEquals(2, replies.size());
        JSONArray questions = new JSONObject(replies.get(0)).getJSONArray("result");
        assertEquals(1, questions.length());
        assertEquals("call", questions.getJSONObject(0).getString("appCallId"));
        JSONObject result = new JSONObject(replies.get(1));
        assertEquals("done", result.getString("id"));
        assertFalse(result.getBoolean("ok"));
        assertEquals("failed", result.getString("error"));
    }
}
