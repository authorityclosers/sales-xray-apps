package com.authorityclosers.salesxray;

import android.Manifest;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.webkit.CookieManager;
import android.webkit.WebMessage;
import android.webkit.WebMessagePort;
import android.webkit.WebView;
import android.widget.Toast;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;
import androidx.webkit.WebViewCompat;
import com.google.firebase.messaging.FirebaseMessaging;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.Executor;
import java.util.function.Consumer;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** Messages only from the top-level company page. Responses return to that page alone. */
final class PhoneBridge {
    // Connect can complete on either production host. Only the configured origin gets lead data.
    static final Set<String> HOSTS = new HashSet<>(Arrays.asList("app.salesxray.in", "salesxray.authorityclosers.com"));
    private static final int REQUEST_PUSH = 7104;
    private static java.lang.ref.WeakReference<PhoneBridge> current = new java.lang.ref.WeakReference<>(null);
    private final AppCompatActivity activity;
    private final WebView webView;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final NativeSignIn nativeSignIn;
    private final LeadDials calls;
    private final Replies replies;
    private Consumer<String> pushReply;
    private String pushId;
    private String script;
    private WebMessagePort requests;
    private LocalChoice localChoice;
    private final Runnable resumeClosure = this::resumeClosure;

    private void resumeClosure() {
        main.removeCallbacks(resumeClosure);
        if (!calls.closedPerson().isEmpty() && !activity.isDestroyed()) activity.recreate();
    }

    private void retireChoice() {
        if (localChoice != null) localChoice.close();
        localChoice = null;
    }

    void saveResult(Uri uri) {
        if (localChoice != null) localChoice.result(uri);
    }

    private void localPage(String scope) throws JSONException {
        String person = LeadDials.scoped(scope) ? scope.substring(scope.indexOf(':') + 1) : "";
        if (localChoice != null && !localChoice.forPerson(person)) retireChoice();
        if (person.isEmpty() || calls.isClosed(person) || localChoice != null || calls.pending(scope).length() != 0) return;
        localChoice = new LocalChoice(activity, person);
        localChoice.show();
    }

    PhoneBridge(AppCompatActivity activity, WebView webView) {
        this.activity = activity;
        this.webView = webView;
        replies = new Replies(activity::runOnUiThread);
        nativeSignIn = new NativeSignIn(activity);
        calls = new LeadDials(activity);
    }

    void onResume() {
        try {
            calls.returned();
        } catch (RuntimeException unavailable) {
            // A failed commit can still leave the returned start in memory.
            saveFailed();
        }
        // Each page must ask for its own account. Never broadcast another seller's result.
        signal("resume");
    }

    private void saveFailed() {
        Toast.makeText(activity.getApplicationContext(),
            "Couldn’t save changes on this phone. Check available storage.", Toast.LENGTH_LONG).show();
    }

    static void signalActive(String event) {
        PhoneBridge bridge = current.get();
        if (bridge != null) bridge.signal(event);
    }

    void attach(String site, String documentStartScript) {
        current = new java.lang.ref.WeakReference<>(this);
        if (documentStartScript != null) {
            WebViewCompat.addDocumentStartJavaScript(webView, documentStartScript, java.util.Collections.singleton(site));
        }
    }

    // Deliver a private port only to the top frame on the exact application
    // origin. A queued message from a retired frame cannot address its successor.
    private void connect(WebView view, String site) {
        if (requests != null) return;
        WebMessagePort[] ports = view.createWebMessageChannel();
        WebMessagePort receiver = ports[0];
        requests = receiver;
        receiver.setWebMessageCallback(new WebMessagePort.WebMessageCallback() {
            @Override public void onMessage(WebMessagePort port, WebMessage message) {
                if (receiver != requests || message.getData() == null) return;
                String data = message.getData();
                if (data.length() < 38 || data.charAt(36) != ':') return;
                String page = data.substring(0, 36);
                if (!page.matches("[0-9a-f-]{36}")) return;
                handle(data.substring(37), replies.bind(text ->
                    view.evaluateJavascript(delivery(site, page, text), null)));
            }
        });
        view.postWebMessage(new WebMessage("sx-phone-port", new WebMessagePort[]{ports[1]}), Uri.parse(site));
    }

    private void disconnect() {
        WebMessagePort previous = requests;
        requests = null;
        if (previous != null) previous.close();
    }

    // Check again inside the renderer. The next document can commit after the UI
    // thread checked its generation, including a reload of the exact same URL.
    static String delivery(String site, String page, String text) {
        return "if(location.origin===" + JSONObject.quote(site)
            + "&&window.SXPhone?.page===" + JSONObject.quote(page)
            + "){window.SXPhone.dispatchEvent(new MessageEvent('message',{data:" + JSONObject.quote(text) + "}))}";
    }

    static final class Replies {
        private final Executor ui;
        private int document;
        private boolean closed;

        Replies(Executor ui) { this.ui = ui; }

        Consumer<String> bind(Consumer<String> proxy) {
            int source = document;
            return text -> ui.execute(() -> {
                if (!closed && source == document) proxy.accept(text);
            });
        }

        void navigate() { document++; }
        void close() { closed = true; }
    }

    void navigate() {
        retireChoice();
        replies.navigate();
        disconnect();
        pushReply = null;
        pushId = null;
    }

    void close() {
        retireChoice();
        replies.close();
        main.removeCallbacksAndMessages(null);
        disconnect();
        if (current.get() == this) current.clear();
    }

    void inject(WebView view, String url) {
        Uri uri = Uri.parse(url);
        if (!"https".equals(uri.getScheme()) || !HOSTS.contains(uri.getHost())) return;
        String site = LeadAlerts.serverUrl(activity);
        String currentUrl = view.getUrl();
        if (site == null || !url.startsWith(site + "/") || currentUrl == null || !currentUrl.startsWith(site + "/")) return;
        connect(view, site);
        // window.SXHaptics for a WebView that couldn't add it before the page's own scripts (Haptics.install).
        view.evaluateJavascript(HapticRules.script(), null);
        if (script == null) script = asset("sx-phone.js");
        if (script != null) view.evaluateJavascript(script, null);
    }

    void signal(String event) {
        main.post(() -> webView.evaluateJavascript("window.__sxPhone&&window.__sxPhone.onNative(" + JSONObject.quote(event) + ")", null));
    }

    void onPermissionResult(int requestCode) {
        if (requestCode == REQUEST_PUSH && pushReply != null) {
            Consumer<String> reply = pushReply;
            String id = pushId;
            pushReply = null;
            pushId = null;
            fetchToken(reply, id);
            return;
        }
    }

    void handle(String raw, Consumer<String> reply) {
        String id = null;
        try {
            JSONObject message = new JSONObject(raw);
            id = message.optString("id");
            JSONObject args = message.optJSONObject("args");
            if (args == null) args = new JSONObject();
            switch (message.optString("method")) {
                case "requestCallAccess":
                case "status":
                    reply(reply, id, status());
                    break;
                case "nativeSignIn": {
                    // Other configured methods use the web sign-in flow.
                    if (!"google".equals(args.optString("provider"))) {
                        fail(reply, id, "unsupported");
                        break;
                    }
                    final String signInId = id;
                    nativeSignIn.start(
                        args,
                        new NativeSignIn.Done() {
                            @Override
                            public void token(String token) {
                                JSONObject result = new JSONObject();
                                try {
                                    result.put("token", token);
                                } catch (JSONException ignored) {}
                                reply(reply, signInId, result);
                            }

                            @Override
                            public void failed(String code) {
                                fail(reply, signInId, code);
                            }
                        }
                    );
                    break;
                }
                case "call":
                    try {
                        calls.open(activity, args);
                        reply(reply, id, new JSONObject().put("mode", "dialer").put("started", true));
                    } catch (RuntimeException unavailable) {
                        fail(reply, id, "dialer_unavailable");
                    }
                    break;
                case "pendingCalls":
                    reply(reply, id, calls.pending(args.optString("identity")));
                    break;
                case "lastCall":
                    reply(reply, id, calls.last(args.optString("identity"), args.optString("leadId")));
                    break;
                case "localPage":
                    try {
                        localPage(args.optString("identity"));
                        reply(reply, id, new JSONObject());
                    } catch (RuntimeException unavailable) {
                        saveFailed();
                        fail(reply, id, "failed");
                    }
                    break;
                case "accountClosed":
                    if (args.optBoolean("ready")) {
                        if (!calls.isClosed(args.getString("person"))) {
                            fail(reply, id, "failed");
                            break;
                        }
                        reply(reply, id, new JSONObject());
                        resumeClosure();
                        break;
                    }
                    try {
                        calls.accountClosed(args.getString("person"));
                        retireChoice();
                        pushReset();
                    } catch (RuntimeException unavailable) {
                        saveFailed();
                        fail(reply, id, "failed");
                        // Even a refused commit can leave a pending cleanup in memory.
                        if (!calls.closedPerson().isEmpty()) activity.recreate();
                        break;
                    }
                    reply(reply, id, new JSONObject());
                    main.postDelayed(resumeClosure, 5000);
                    break;
                case "forgetCall":
                    try {
                        calls.forget(args.optString("identity"), args.optString("leadId"), args.optString("appCallId"));
                    } catch (RuntimeException unavailable) {
                        saveFailed();
                        fail(reply, id, "failed");
                        break;
                    }
                    reply(reply, id, new JSONObject());
                    break;
                case "callLogHealth":
                case "chooseSim":
                case "checkCallsNow":
                    reply(reply, id, new JSONObject().put("v", 1).put("state", "unsupported")
                        .put("lastCheckedAt", JSONObject.NULL).put("lastLoggedAt", JSONObject.NULL)
                        .put("waiting", 0).put("sim", "single").put("sims", new JSONArray()));
                    break;
                case "webReady":
                    reply(reply, id, new JSONObject().put("nativeContract", LiveWebRules.NATIVE_CONTRACT));
                    break;
                case "haptic":
                    haptic(args.optString("kind"));
                    reply(reply, id, new JSONObject());
                    break;
                case "alertSample":
                    // How a lead alert, or an urgent one (its own sound), sounds on this phone.
                    reply(reply, id, new JSONObject().put("shown", LeadAlerts.sample(activity, args.optBoolean("urgent"))));
                    break;
                case "pushStatus":
                    reply(reply, id, pushState());
                    break;
                case "pushEnable":
                    pushEnable(reply, id, args);
                    break;
                case "clearOfflineSession":
                    // Only the app origin and its two supported session cookie names.
                    try {
                        CookieManager cookies = CookieManager.getInstance();
                        String origin = LeadAlerts.serverUrl(activity) + "/";
                        for (String name : new String[]{"__Host-ac_session", "ac_session"})
                            cookies.setCookie(origin, name + "=; Max-Age=0; Path=/; Secure; HttpOnly");
                        cookies.flush();
                        String left = cookies.getCookie(origin);
                        if (left != null && java.util.regex.Pattern.compile("(?:^|; *)(__Host-ac_session|ac_session)=").matcher(left).find())
                            throw new IllegalStateException();
                        reply(reply, id, new JSONObject());
                    } catch (RuntimeException unavailable) {
                        fail(reply, id, "failed");
                    }
                    break;
                case "pushReset":
                    pushReset();
                    reply(reply, id, pushState());
                    break;
                case "theme": {
                    // The seller's Light, Dark or System pick in Sales X-Ray (owner, 24 Oct 2026).
                    boolean previous = NightMode.dark(activity);
                    String mode = NightMode.set(activity, args.optString("mode", "system"));
                    boolean dark = NightMode.dark(activity);
                    // AppCompat can update the activity in place without a system
                    // configuration change reaching the existing WebView.
                    if (dark != previous) {
                        webView.dispatchConfigurationChanged(new android.content.res.Configuration(
                            activity.getResources().getConfiguration()));
                    }
                    reply(reply, id, new JSONObject().put("mode", mode).put("dark", dark));
                    break;
                }
                case "bars":
                    // The colours at the top and bottom of the page, from sx-phone.js.
                    SystemBarColors.paint(activity, args.optString("status"), args.optString("nav"));
                    reply(reply, id, new JSONObject());
                    break;
                default:
                    fail(reply, id, "unknown_method");
            }
        } catch (JSONException error) {
            fail(reply, id, "bad_message");
        }
    }

    private JSONObject status() throws JSONException {
        return new JSONObject().put("platform", "android").put("version", BuildConfig.VERSION_NAME)
            .put("store", "play").put("calling", true).put("callAccess", true).put("audio", false)
            .put("callLog", false).put("autoAttach", false).put("autoCapture", false)
            .put("theme", NightMode.saved(activity)).put("dark", NightMode.dark(activity))
            .put("connect", false).put("signIn", true).put("push", true)
            .put("inAppReview", false).put("nativeSignIn", new JSONArray().put("google"))
            .put("haptics", new JSONArray(Arrays.asList(HapticRules.TOKENS)))
            .put("nativeContract", LiveWebRules.NATIVE_CONTRACT);
    }

    private void haptic(String kind) {
        main.post(() -> Haptics.play(activity, webView, kind));
    }

    private JSONObject pushState() {
        JSONObject state = new JSONObject();
        try {
            state.put("supported", true);
            state.put("allowed", LeadAlerts.allowed(activity));
            String token = LeadAlerts.token(activity);
            state.put("token", token == null ? JSONObject.NULL : token);
        } catch (JSONException ignored) {}
        return state;
    }

    /** Lead alerts on: start Firebase with Sales Xray's settings, ask to notify once, get the address. */
    private void pushEnable(Consumer<String> reply, String id, JSONObject config) {
        if (!LeadAlerts.configure(activity, config)) {
            fail(reply, id, "push_config");
            return;
        }
        if (
            Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(activity, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            pushReply = reply;
            pushId = id;
            ActivityCompat.requestPermissions(activity, new String[] { Manifest.permission.POST_NOTIFICATIONS }, REQUEST_PUSH);
            return;
        }
        fetchToken(reply, id);
    }

    private void fetchToken(Consumer<String> reply, String id) {
        if (!LeadAlerts.allowed(activity) || !LeadAlerts.init(activity)) {
            reply(reply, id, pushState());
            return;
        }
        try {
            FirebaseMessaging messaging = FirebaseMessaging.getInstance();
            LeadAlerts.prefs(activity).edit().remove("signed_out").apply();
            messaging.setAutoInitEnabled(true);
            messaging
                .getToken()
                .addOnCompleteListener(task -> {
                    if (task.isSuccessful() && task.getResult() != null && !LeadAlertService.signedOut(activity))
                        LeadAlerts.saveToken(activity, task.getResult());
                    reply(reply, id, pushState());
                });
        } catch (RuntimeException error) {
            fail(reply, id, "push_unavailable");
        }
    }

    /** Signed out on this phone: drop its alert address, so no alert reaches it. */
    private void pushReset() {
        pushReply = null;
        pushId = null;
        if (LeadAlertService.signedOut(activity) && LeadAlerts.token(activity) == null) return;
        LeadAlerts.prefs(activity).edit().putBoolean("signed_out", true).apply();
        LeadAlerts.forget(activity);
        try {
            if (!LeadAlerts.init(activity)) return;
            FirebaseMessaging messaging = FirebaseMessaging.getInstance();
            messaging.setAutoInitEnabled(false);
            messaging.deleteToken();
        } catch (RuntimeException ignored) {
            // Firebase isn't running; the server drops the address on its next failed send.
        }
    }

    private void reply(Consumer<String> proxy, String id, Object result) {
        JSONObject message = new JSONObject();
        try {
            message.put("id", id);
            message.put("ok", true);
            message.put("result", result);
        } catch (JSONException ignored) {}
        proxy.accept(message.toString());
    }

    private void fail(Consumer<String> proxy, String id, String code) {
        JSONObject message = new JSONObject();
        try {
            message.put("id", id == null ? JSONObject.NULL : id);
            message.put("ok", false);
            message.put("error", code);
        } catch (JSONException ignored) {}
        proxy.accept(message.toString());
    }

    String asset(String name) {
        try (InputStream stream = activity.getAssets().open(name)) {
            return read(stream);
        } catch (IOException error) {
            return null;
        }
    }

    static String read(InputStream stream) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        int count;
        while ((count = stream.read(buffer)) > 0) out.write(buffer, 0, count);
        return out.toString(StandardCharsets.UTF_8.name());
    }
}
