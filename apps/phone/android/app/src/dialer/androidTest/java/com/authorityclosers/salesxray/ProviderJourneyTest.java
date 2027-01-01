package com.authorityclosers.salesxray;

import static org.junit.Assert.*;
import android.app.Instrumentation;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import androidx.webkit.WebViewCompat;
import androidx.webkit.WebViewFeature;
import java.nio.charset.StandardCharsets;
import android.app.UiAutomation;
import android.content.Context;
import android.graphics.Bitmap;
import android.os.SystemClock;
import android.view.InputDevice;
import android.accessibilityservice.AccessibilityService;
import android.view.MotionEvent;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import java.io.File;
import java.io.FileOutputStream;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.FileWriter;
import org.junit.Rule;
import org.junit.rules.TestWatcher;
import org.junit.runner.Description;
import org.junit.Test;
import org.junit.runner.RunWith;

@RunWith(AndroidJUnit4.class)
public class ProviderJourneyTest {
    private final Instrumentation runner = InstrumentationRegistry.getInstrumentation();
    private final UiAutomation ui = runner.getUiAutomation();
    private final Context app = runner.getTargetContext();
    private final DialerUpdateTest phone = new DialerUpdateTest();
    private final File dir = new File(app.getExternalFilesDir(null), "real-screens");
    private static final String CALL = "document.querySelector('[aria-label=\"Call Amber Kite\"]:not([data-sx-feature=leads_row_call])')";
    private static final String PROMPT = "document.querySelectorAll('section[data-after-call]').length";
    private static final String LOGIN = "document.getElementById('company-login')";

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

    private void contrast(String mode) throws Exception {
        phone.waitFor("document.documentElement.dataset.theme==='" + mode + "'");
        phone.js("document.querySelector('[data-sx-feature=company_delete_help]').scrollIntoView({block:'center'})");
        SystemClock.sleep(600);
        JSONObject result = new JSONObject(phone.js("""
            (() => {
              const button = document.querySelector('[data-sx-feature=company_delete_help]');
              const r = button.getBoundingClientRect();
              if (!button.contains(document.elementFromPoint(r.left+r.width/2,r.top+r.height/2))) return null;
              const ctx = document.createElement('canvas').getContext('2d');
              const rgb = color => {
                ctx.clearRect(0,0,1,1);
                ctx.fillStyle=color;
                ctx.fillRect(0,0,1,1);
                return Array.from(ctx.getImageData(0,0,1,1).data);
              };
              const fg=rgb(getComputedStyle(button).color);
              let bg;
              for (let el=button; el; el=el.parentElement) {
                const style=getComputedStyle(el);
                if (+style.opacity!==1 || style.backgroundImage!=='none') return null;
                bg=rgb(style.backgroundColor);
                if (bg[3]) break;
              }
              if (fg[3]!==255 || bg[3]!==255) return null;
              const L = color => color.slice(0,3).map(v=>v/255)
                .map(v=>v<=.04045?v/12.92:((v+.055)/1.055)**2.4)
                .reduce((sum,v,i)=>sum+v*[.2126,.7152,.0722][i],.05);
              return {fg,bg,ratio:Math.max(L(fg),L(bg))/Math.min(L(fg),L(bg))};
            })()
            """));
        append("contrast.jsonl", result.put("theme", mode).toString());
        capture("delete-" + mode);
        assertTrue(result.toString(), result.getDouble("ratio") >= 4.5);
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
        assertTrue("System Back", ui.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK));
        SystemClock.sleep(1100);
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
        if (ready != null) {
            String state = phone.js("[location.pathname,document.documentElement.dataset.theme,"
                + "(window.writes??[]).map(w=>w.path.split('/').pop())]");
            append("states.jsonl", new JSONObject().put("step", name).put("state", new JSONArray(state)).toString());
        }
        append("completed.txt", name);
    }

    private void question() throws Exception {
        phone.waitFor(PROMPT + "===1 && document.body.innerText.includes('How did it go?')"
            + " && !document.body.innerText.includes('Time away from the app')");
        JSONObject trip = new JSONArray(phone.prefs("sx_lead_dials").getString("rows", "")).getJSONObject(0);
        assertTrue(trip.getBoolean("returned"));
        assertEquals(5, trip.length());
        for (String key : new String[]{"tick", "boot", "endedMs", "durationSeconds", "ringSeconds"})
            assertFalse(key, trip.has(key));
        assertEquals("0", phone.js("writes.length"));
        assertEquals("false", phone.js("/logged automatically|talked for|recordings folder|call logging|set up call|logged, with their recording/i.test(document.body.innerText)"));
        assertEquals("true", phone.js("document.documentElement.scrollWidth<=innerWidth+1"));
    }

    private void roundTrip(String dial, String prompt) throws Exception {
        tap(CALL);
        step(dial, null);
        for (int i = 0; i < 4 && dialer() && !MainActivity.inFront; i++) back();
        question();
        step(prompt, PROMPT + "===1");
    }

    private void checkChannel() throws Exception {
        boolean early = androidx.webkit.WebViewFeature.isFeatureSupported(androidx.webkit.WebViewFeature.DOCUMENT_START_SCRIPT);
        assertEquals(Boolean.toString(!early), phone.js("document.scripts[0].textContent.includes('sx-phone-port')"));
        assertEquals("true", phone.js("typeof SXPhone.page==='string' && window===top && SXPhone.callLogHealth().state==='unsupported'"));
        phone.js("window.replyOk=false; SXPhone.addEventListener('message',e=>{const r=JSON.parse(e.data);"
            + "if(r.id==='probe' && r.ok && r.result.calling && r.result.signIn) window.replyOk=true});"
            + "SXPhone.postMessage(JSON.stringify({id:'probe',method:'status'}))");
        phone.waitFor("window.replyOk");
        append("channel.txt", "pid=" + android.os.Process.myPid() + " documentStart=" + early + " status=ok");
    }

    // The release APK stays unchanged. Supply only synthetic API responses in the test process.
    private void installResponses() throws Exception {
        String origin = "https://app.salesxray.in";
        String script = phone.fixture("walk-company.js").replace("MEMBER", "member")
            + "\n" + phone.fixture("walk-pictures.js") + "\nwindow.walkReady=true;";
        assertFalse(script.contains("</script"));
        runner.runOnMainSync(() -> {
            if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
                WebViewCompat.addDocumentStartJavaScript(phone.web, script, java.util.Collections.singleton(origin));
                return;
            }
            // On 97 the app inserts its own channel first. Keep that script and all
            // page callbacks intact, placing the fixture immediately after the channel.
            WebViewClient client = phone.web.getWebViewClient();
            phone.web.setWebViewClient(new WebViewClient() {
                @Override public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest req) {
                    WebResourceResponse response = client.shouldInterceptRequest(view, req);
                    if (!req.isForMainFrame() || !req.getUrl().toString().startsWith(origin + "/")
                            || response == null || !"text/html".equals(response.getMimeType())) return response;
                    try (java.io.InputStream stream = response.getData()) {
                        String html = PhoneBridge.read(stream);
                        int end = html.indexOf("</script>");
                        if (end < 0 || !html.substring(0, end).contains("sx-phone-port"))
                            throw new IllegalStateException("Expected the embedded channel before page scripts");
                        end += "</script>".length();
                        String page = html.substring(0, end) + "<script>" + script + "</script>" + html.substring(end);
                        response.setData(new java.io.ByteArrayInputStream(page.getBytes(StandardCharsets.UTF_8)));
                        return response;
                    } catch (java.io.IOException e) { throw new IllegalStateException(e); }
                }
                @Override public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
                    return client.shouldOverrideUrlLoading(v, r);
                }
                @Override public void onPageStarted(WebView v, String url, Bitmap icon) { client.onPageStarted(v, url, icon); }
                @Override public void onPageCommitVisible(WebView v, String url) { client.onPageCommitVisible(v, url); }
                @Override public void onPageFinished(WebView v, String url) { client.onPageFinished(v, url); }
                @Override public void onReceivedError(WebView v, WebResourceRequest r, android.webkit.WebResourceError e) {
                    client.onReceivedError(v, r, e);
                }
                @Override public void onReceivedHttpError(WebView v, WebResourceRequest r, WebResourceResponse response) {
                    client.onReceivedHttpError(v, r, response);
                }
                @Override public boolean onRenderProcessGone(WebView v, android.webkit.RenderProcessGoneDetail d) {
                    return client.onRenderProcessGone(v, d);
                }
            });
        });
        phone.page("/dashboard/");
        phone.waitFor("window.walkReady");
    }

    private void throughSignOut() throws Exception {
        assertTrue(dir.isDirectory() || dir.mkdirs());
        phone.launch();
        installResponses();
        step("01-sign-in", "window.writes && " + LOGIN);
        checkChannel();
        contrast("light");
        feature("company_theme");
        contrast("dark");
        feature("company_theme");
        phone.waitFor("document.documentElement.dataset.theme==='light'");
        String fullHeight = phone.js("Math.round(visualViewport.height)");
        phone.js(LOGIN + ".value='seller';document.getElementById('company-password').value=crypto.randomUUID()");
        feature("company_sign_in");
        step("02-own", "document.getElementById('own-password') && document.body.innerText.includes('Choose your own password')");
        // The first keyboard can still be opening when the password form paints.
        // Dismiss it before measuring the single touchscreen tap on Save.
        phone.js("(()=>{const field=document.getElementById('own-password');field.value=crypto.randomUUID();field.blur()})()");
        phone.waitFor("!document.getElementById('own-password').matches(':focus')"
            + " && Math.round(visualViewport.height)===" + fullHeight);
        feature("company_sign_in");
        step("03-calls", "document.querySelectorAll('article time:not([datetime^=PT])').length===2 && document.body.innerText.includes('Saved to leads')");
        tap("document.querySelector('nav[aria-label=Main] [aria-label=Leads]')");
        step("04-leads", "location.pathname.startsWith('/leads') && document.body.innerText.includes('Amber Kite')");
        String row = "Array.from(document.querySelectorAll('[data-lead-row]')).find(b=>b.innerText.includes('Amber Kite'))";
        phone.waitFor("document.querySelectorAll('[data-lead-row]').length===6");
        tap(row);
        step("05-lead", CALL + "?.getClientRects().length && window.SXPhone && document.querySelector('[data-sx-feature=lead_log_call]')");
        try {
            assertTrue(ui.setRotation(UiAutomation.ROTATION_FREEZE_90));
            step("05-landscape", "innerWidth>innerHeight && " + CALL);
            assertTrue(ui.setRotation(UiAutomation.ROTATION_FREEZE_0));
            step("05-upright", "innerWidth<innerHeight && " + CALL);
            feature("lead_log_call");
            phone.waitFor(PROMPT + "===1");
            back();
            step("05-back", PROMPT + "===0 && !writes.length && " + CALL);
        } finally { ui.setRotation(UiAutomation.ROTATION_UNFREEZE); }
        roundTrip("06-dial", "07-return");
        feature("wrap_up_didnt_call");
        step("08-cancel", PROMPT + "===0 && writes.length===0 && " + CALL);
        roundTrip("09-repeat", "10-answer");
        feature("wrap_up_talked");
        phone.waitFor("document.querySelector('[data-sx-feature=wrap_up_next_call-back]')");
        assertEquals("0", phone.js("document.querySelectorAll('[data-sx-feature^=wrap_up_next_][aria-pressed=true]').length"));
        feature("wrap_up_next_call-back");
        step("11-next", "document.querySelector('[data-sx-feature=wrap_up_next_call-back][aria-pressed=true]')");
        tap("Array.from(document.querySelectorAll('[data-after-call] button')).find(b=>b.innerText.trim()==='Save')");
        step("12-saved", "writes.length===2 && writes[0].path.endsWith('/calls/phone') && writes[1].path.endsWith('/dispose')"
            + " && Object.keys(writes[0].body).join()==='command_id' && writes[1].body.connected && writes[1].body.stage==='follow_up' && Date.parse(writes[1].body.follow_up_at)>Date.now()");
        feature("wrap_up_back");
        step("13-follow-up", PROMPT + "===0 && " + CALL + " && /follow.up/i.test(document.body.innerText)");

        assertEquals("false", phone.js("/Invalid Date|called · Not connected/i.test(document.body.innerText)"));
        feature("lead_log_call");
        step("14-manual", "document.querySelector('[data-sx-feature=wrap_up_no_answer]')");
        assertEquals("2", phone.js("writes.length"));
        feature("wrap_up_no_answer");
        // A manual entry now records its own call before the disposition.
        step("15-recorded", "writes.length===5 && writes[2].path.endsWith('/calls/phone')"
            + " && writes[2].body.command_id && writes[2].body.command_id!==writes[0].body.command_id"
            + " && !('duration_seconds' in writes[2].body) && Date.parse(writes[2].body.tracked_started_at)"
            + " && writes[3].path.endsWith('/confirmation') && writes[3].body.connected===false"
            + " && writes[4].path.endsWith('/dispose') && writes[4].body.connected===false"
            + " && document.querySelector('[data-sx-feature=wrap_up_back]')");
        feature("wrap_up_back");
        phone.waitFor(PROMPT + "===0 && " + CALL);
        back();
        step("16-back", row + " && !document.querySelector('[data-sx-feature=lead_log_call]')");
        tap("document.querySelector('nav[aria-label=Main] [aria-label=Settings]')");
        String signOut = "Array.from(document.querySelectorAll('button')).find(b=>b.innerText.trim()==='Sign out')";
        step("17-account", "location.pathname.startsWith('/settings') && " + signOut);
        tap(signOut);
        step("18-signed-out", "!sessionStorage.getItem('picture-session') && " + LOGIN);

    }

    @Test public void sellerWalk() throws Exception {
        assertEquals("com.authorityclosers.salesxray", app.getPackageName());
        java.util.concurrent.atomic.AtomicBoolean error = new java.util.concurrent.atomic.AtomicBoolean();
        ui.setOnAccessibilityEventListener(event -> {
            String text = event.getText().toString();
            if (text.contains("ERR_CACHE_MISS") || text.contains("Webpage not available")) error.set(true);
        });
        try {
            throughSignOut();
            assertFalse("Unexpected WebView error page", error.get());
        } finally {
            ui.setOnAccessibilityEventListener(null);
        }
    }
}
