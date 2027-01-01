package com.authorityclosers.salesxray;

import static org.junit.Assert.*;
import android.app.Instrumentation;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import androidx.webkit.WebViewCompat;
import java.util.Collections;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.TimeUnit;
import org.junit.Test;
import org.junit.runner.RunWith;

/** Compare a static listener with an observer attached to an already open page.
 * Only a plain WebView and two inline documents. No activity, app bridge or rotation. */
@RunWith(AndroidJUnit4.class)
public class DocumentControlTest {
    private static final String SITE = "https://example.test";
    private final Instrumentation test = InstrumentationRegistry.getInstrumentation();
    private WebView web;

    @Test public void staticListener() throws Exception { compare(false); }
    @Test public void observerAfterLoad() throws Exception { compare(true); }

    private void observe() {
        WebViewCompat.addWebMessageListener(web, "observer", Collections.singleton(SITE),
            (v, msg, origin, main, reply) -> {});
    }

    private void compare(boolean late) throws Exception {
        for (int i = 1; i <= 30; ++i) {
            android.util.Log.i("Documents", "begin " + i + " late=" + late);
            ArrayBlockingQueue<String> finished = new ArrayBlockingQueue<>(4);
            ArrayBlockingQueue<String> events = new ArrayBlockingQueue<>(8);
            test.runOnMainSync(() -> {
                web = new WebView(test.getTargetContext());
                web.getSettings().setJavaScriptEnabled(true);
                web.setWebViewClient(new WebViewClient() {
                    @Override public void onPageFinished(WebView v, String url) { finished.offer(url); }
                });
                WebViewCompat.addWebMessageListener(web, "channel", Collections.singleton(SITE),
                    (v, msg, origin, main, reply) -> events.offer(msg.getData()));
                if (!late) observe();
                web.loadDataWithBaseURL(SITE + "/first", "<body>First</body>", "text/html", "UTF-8", null);
            });
            assertNotNull(finished.poll(12, TimeUnit.SECONDS));
            test.runOnMainSync(() -> {
                web.evaluateJavascript("channel.postMessage('ready')", null);
                if (late) observe();
                web.loadDataWithBaseURL(SITE + "/next",
                    "<body>Next<script>channel.postMessage('next')</script></body>", "text/html", "UTF-8", null);
            });
            assertNotNull(finished.poll(12, TimeUnit.SECONDS));
            String value = events.poll(5, TimeUnit.SECONDS);
            if ("ready".equals(value)) value = events.poll(5, TimeUnit.SECONDS);
            assertEquals("next", value);
            test.runOnMainSync(() -> web.destroy());
            android.util.Log.i("Documents", "finished " + i);
        }
    }
}
