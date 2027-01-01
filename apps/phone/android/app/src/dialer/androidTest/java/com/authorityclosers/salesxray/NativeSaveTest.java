package com.authorityclosers.salesxray;

import static org.junit.Assert.*;
import android.app.Instrumentation;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.SharedPreferences;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import java.lang.reflect.Proxy;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.Test;
import org.junit.runner.RunWith;

// Only load this class on the new APK. Older fixtures have no DialerApplication.
@RunWith(AndroidJUnit4.class)
public class NativeSaveTest {
    private final Instrumentation test = InstrumentationRegistry.getInstrumentation();
    private final Context app = test.getTargetContext();
    private SharedPreferences prefs(String name) { return app.getSharedPreferences(name, 0); }

    @Test public void failedNativeSave() throws Exception {
        // Exercise Application startup with a failed commit, without filling the device
        // or changing the real application instance used by the next test.
        AtomicBoolean attempted = new AtomicBoolean();
        SharedPreferences.Editor editor = (SharedPreferences.Editor) Proxy.newProxyInstance(
            getClass().getClassLoader(), new Class<?>[]{SharedPreferences.Editor.class}, (self, method, args) -> {
                if (method.getName().equals("putString")) return self;
                if (method.getName().equals("commit")) {
                    attempted.set(true);
                    return false;
                }
                throw new AssertionError(method.getName());
            });
        SharedPreferences target = (SharedPreferences) Proxy.newProxyInstance(
            getClass().getClassLoader(), new Class<?>[]{SharedPreferences.class}, (self, method, args) -> {
                switch (method.getName()) {
                    case "getBoolean":
                    case "contains": return false;
                    case "edit": return editor;
                    default: throw new AssertionError(method.getName());
                }
            });
        Context failingStore = new ContextWrapper(app) {
            @Override public SharedPreferences getSharedPreferences(String name, int mode) {
                return name.equals("sx_lead_dials") ? target : super.getSharedPreferences(name, mode);
            }
        };
        assertTrue(prefs("sx_calls").edit().putString("last", "{}").commit());
        DialerApplication blocked = (DialerApplication) Instrumentation.newApplication(DialerApplication.class, failingStore);
        test.runOnMainSync(blocked::onCreate);
        assertTrue(attempted.get());
        assertFalse(blocked.ready());
        assertTrue(prefs("sx_calls").contains("last"));
    }
}
