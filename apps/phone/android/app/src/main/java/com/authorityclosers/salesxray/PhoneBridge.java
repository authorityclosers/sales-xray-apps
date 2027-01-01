package com.authorityclosers.salesxray;

import android.Manifest;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.util.Base64;
import android.view.HapticFeedbackConstants;
import android.webkit.WebView;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;
import androidx.webkit.JavaScriptReplyProxy;
import androidx.webkit.WebViewCompat;
import androidx.webkit.WebViewFeature;
import com.google.firebase.messaging.FirebaseMessaging;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * The page talks to the phone through one origin-restricted message channel
 * ("SXPhone"). Only Sales X-Ray's own sites can call it, and it works under the
 * site's content security policy. It places a lead's call and reports how the
 * call went, and it lists and reads the phone's own call recordings.
 */
final class PhoneBridge {

    /**
     * Sales X-Ray's own sites: the SXPhone bridge, Connect, Google sign-in, lead alerts, font scale and
     * haptics take only these (exact host, https). app.salesxray.in serves the same web app beside the old
     * host, which stays (salesxray.in, 2 Nov 2026); new builds start on app.salesxray.in.
     */
    static final Set<String> HOSTS = new HashSet<>(
        Arrays.asList(
            "salesxray.authorityclosers.com",
            "app.salesxray.in",
        "app-staging.salesxray.in",
            "salesxray-staging.authorityclosers.com",
            "salesxray-dev.authorityclosers.com"
        )
    );

    private static final int REQUEST_AUDIO = 7101;
    private static final int REQUEST_NOTIFY = 7102;
    private static final int REQUEST_CALL = 7103;
    private static final int REQUEST_PUSH = 7104;
    private static final int REQUEST_LOG = 7105;
    private static final int REQUEST_ALERTS = 7106;
    private static final int REQUEST_MIC = 7107;

    /** The bridge of the open app, for signals from outside the page (lead alerts). */
    private static volatile PhoneBridge active;
    private static final int CHUNK = 512 * 1024;

    private final AppCompatActivity activity;
    private final WebView webView;
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());
    private String script;
    private String launchSource;
    private JavaScriptReplyProxy pendingReply;
    private String pendingId;
    /** The page that spoke last: a call's result is sent there. */
    private JavaScriptReplyProxy events;
    private final CallTracker calls;
    private final ConnectFlow connect;
    /** Google and Facebook sign-in inside the app (NativeSignIn). */
    private final NativeSignIn nativeSignIn;
    private BundledWeb bundled;
    /** Live web updates (LiveWeb): the page's ready signal goes there. */
    private LiveWeb live;
    private JavaScriptReplyProxy pushReply;
    private String pushId;
    private JavaScriptReplyProxy logReply;
    private String logId;
    private String logSim;
    private volatile int setupGeneration;
    private CompanyConsent.Yes approval;
    private android.app.Dialog setupPage;
    private JavaScriptReplyProxy setupReply;
    private String setupId;
    private final Runnable expireSetup = this::cancelSetup;

    private void cancelSetup() {
        setupGeneration++;
        main.removeCallbacks(expireSetup);
        if (setupPage != null) setupPage.dismiss();
        setupPage = null;
        if (setupReply != null) fail(setupReply, setupId, "cancelled");
        else if (logReply != null) fail(logReply, logId, "cancelled");
        setupReply = logReply = null;
        approval = null;
    }

    private int beginSetup(JavaScriptReplyProxy proxy, String id) {
        cancelSetup();
        if (!BuildConfig.DIRECT) {
            setupReply = proxy;
            setupId = id;
            main.postDelayed(expireSetup, 110_000);
        }
        return setupGeneration;
    }

    private void finishSetup(JavaScriptReplyProxy proxy, String id) {
        if (proxy == setupReply && id != null && id.equals(setupId)) {
            setupReply = null;
            main.removeCallbacks(expireSetup);
        }
    }

    void destroy() {
        cancelSetup();
        if (active == this) active = null;
    }

    android.app.Dialog currentPage() { return setupPage; }
    /** "Choose your recordings folder" (S8): Android's folder picker, and the page waiting on it. */
    private final ActivityResultLauncher<Uri> folderPicker;
    private JavaScriptReplyProxy folderReply;
    private String folderId;

    PhoneBridge(AppCompatActivity activity, WebView webView, ConnectFlow connect) {
        this.activity = activity;
        this.webView = webView;
        this.calls = new CallTracker(activity, this::sendCall);
        this.connect = connect;
        this.nativeSignIn = new NativeSignIn(activity);
        this.folderPicker = !BuildConfig.DIRECT ? null : activity.registerForActivityResult(new ActivityResultContracts.OpenDocumentTree(), this::folderPicked);
    }

    void setBundledWeb(BundledWeb bundled) {
        this.bundled = bundled;
    }

    void setLiveWeb(LiveWeb live) {
        this.live = live;
    }

    /** The app's own copy of the web app, and its live updates. */
    private JSONObject webShellStatus() throws JSONException {
        JSONObject status = bundled == null ? new JSONObject().put("available", false) : bundled.status();
        if (live != null) status.put("liveWeb", live.status());
        return status;
    }

    void onResume() {
        calls.onResume();
        signal("resume");
    }

    static boolean sameSeller(String requested, String verified, int started, int current) {
        return started == current && !verified.isEmpty() && verified.equals(requested);
    }

    private void withSeller(String requested, Runnable deliver, Runnable denied) {
        if (BuildConfig.DIRECT && requested.isEmpty()) { deliver.run(); return; }
        int generation = setupGeneration;
        io.execute(() -> {
            try {
                CompanySession session = CompanySession.verify(activity, false);
                main.post(() -> {
                    if (sameSeller(requested, session.scope, generation, setupGeneration)
                            && currentCompanyPage(generation, session)) deliver.run();
                    else denied.run();
                });
            } catch (Exception unavailable) { main.post(denied); }
        });
    }

    private void dialRecord(JavaScriptReplyProxy proxy, String id, JSONObject args, String method) {
        String seller = args.optString("identity");
        withSeller(seller, () -> {
            if ("pendingCalls".equals(method)) {
                calls.onResume();
                reply(proxy, id, TrackedCalls.pending(activity, seller));
            } else if ("lastCall".equals(method)) {
                reply(proxy, id, calls.last(args.optString("leadId"), seller));
            } else {
                calls.forget(args.optString("leadId"), seller, args.optString("appCallId"));
                reply(proxy, id, new JSONObject());
            }
        }, () -> fail(proxy, id, "unavailable"));
    }

    private void sendCall(JSONObject call) {
        JSONObject message = new JSONObject();
        try {
            message.put("event", "call");
            message.put("call", call);
        } catch (JSONException ignored) {}
        String text = message.toString();
        withSeller(call.optString("identity"), () -> {
            JavaScriptReplyProxy proxy = events;
            if (proxy == null) return;
            try {
                if (!BuildConfig.DIRECT && !CallLogSync.isOn(activity)) {
                    try { message.put("call", TrackedCalls.manual(call)); }
                    catch (JSONException invalid) { return; }
                    proxy.postMessage(message.toString());
                } else proxy.postMessage(text);
            } catch (RuntimeException ignored) {
                // The page went away; it asks again when it opens.
            }
        }, () -> {});
    }

    /** The recordings folder picker, for the "no recording" prompt's one tap (RecordingReason). */
    static void pickActiveRecordingsFolder() {
        PhoneBridge bridge = active;
        if (bridge == null || !RecordingFolder.supported()) return;
        try {
            bridge.folderPicker.launch(RecordingFolder.initial(bridge.activity));
        } catch (RuntimeException ignored) {
            // No document picker on this phone: setup still offers it.
        }
    }

    static void healthChanged(JSONObject health, String reason, String words) {
        PhoneBridge bridge = active;
        if (bridge == null) return;
        bridge.main.post(() -> {
            String url = bridge.webView.getUrl();
            if (url == null) return;
            Uri page = Uri.parse(url);
            if (!"https".equals(page.getScheme()) || !HOSTS.contains(page.getHost())) return;
            if (!BuildConfig.DIRECT) {
                if (CompanyConsent.sameOrigin(LeadAlerts.serverUrl(bridge.activity), page))
                    bridge.webView.evaluateJavascript("window.dispatchEvent(new CustomEvent('sx:call-log-health',{detail:{}}))", null);
                return;
            }
            try {
                JSONObject detail = new JSONObject(health.toString()).put("reason", reason).put("message", words);
                bridge.webView.evaluateJavascript("window.dispatchEvent(new CustomEvent('sx:call-log-health',{detail:JSON.parse("
                    + JSONObject.quote(detail.toString()) + ")}))", null);
            } catch (JSONException ignored) {}
        });
    }

    static void signalActive(String event) {
        PhoneBridge bridge = active;
        if (bridge != null) bridge.signal(event);
    }

    void attach() {
        active = this;
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) return;
        Set<String> origins = new HashSet<>();
        for (String host : HOSTS) origins.add("https://" + host);
        String sessionHook = asset("sx-call-session.js");
        String configured = LeadAlerts.serverUrl(activity);
        if (sessionHook != null && configured != null && WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT))
            WebViewCompat.addDocumentStartJavaScript(webView, sessionHook, java.util.Collections.singleton(configured));
        WebViewCompat.addWebMessageListener(webView, "SXPhone", origins, (view, message, origin, isMainFrame, reply) -> {
            if (!isMainFrame || message.getData() == null) return;
            events = reply;
            handle(message.getData(), reply, origin);
        });
    }

    /** Adds the "Calls on this phone" panel to Sales X-Ray pages only. */
    void inject(WebView view, String url) {
        Uri uri = Uri.parse(url);
        if (!"https".equals(uri.getScheme()) || !HOSTS.contains(uri.getHost())) return;
        // window.SXHaptics for a WebView that couldn't add it before the page's own scripts (Haptics.install).
        view.evaluateJavascript(HapticRules.script(), null);
        if (CompanyConsent.sameOrigin(LeadAlerts.serverUrl(activity), uri)) {
            String hook = asset("sx-call-session.js");
            if (hook != null) view.evaluateJavascript(hook, null);
        }
        if (script == null) script = asset("sx-phone.js");
        if (script != null) view.evaluateJavascript(script, null);
    }

    void takeLaunch(Intent intent) {
        if (intent == null) return;
        String source = intent.getStringExtra(RecordingWatchWorker.EXTRA_SOURCE);
        if (source != null) launchSource = source;
        intent.removeExtra(RecordingWatchWorker.EXTRA_SOURCE);
    }

    void signal(String event) {
        main.post(() -> webView.evaluateJavascript("window.__sxPhone&&window.__sxPhone.onNative(" + JSONObject.quote(event) + ")", null));
    }

    void onPermissionResult(int requestCode) {
        if (requestCode == REQUEST_LOG && logReply != null) {
            JavaScriptReplyProxy reply = logReply;
            String id = logId;
            logReply = null;
            logId = null;
            if (!BuildConfig.DIRECT) {
                CompanyConsent.Yes yes = approval;
                approval = null;
                if (yes != null && CallLogSync.hasAccess(activity)) {
                    confirmCompany(reply, id, yes, setupGeneration);
                    return;
                }
            } else if (CallLogSync.hasAccess(activity)) CallLogSync.setOn(activity, true, logSim);
            pageStatus(reply, id, false);
            return;
        }
        if (requestCode == REQUEST_PUSH && pushReply != null) {
            JavaScriptReplyProxy reply = pushReply;
            String id = pushId;
            pushReply = null;
            pushId = null;
            fetchToken(reply, id);
            return;
        }
        if (requestCode == REQUEST_ALERTS && pendingReply != null) {
            JavaScriptReplyProxy reply = pendingReply;
            String id = pendingId;
            pendingReply = null;
            pendingId = null;
            io.execute(() -> reply(reply, id, setupStatus()));
            return;
        }
        if (requestCode == REQUEST_MIC && pendingReply != null) {
            JavaScriptReplyProxy reply = pendingReply;
            String id = pendingId;
            pendingReply = null;
            pendingId = null;
            reply(reply, id, recordResult(AppRecorder.hasMic(activity) ? AppRecorder.start(activity, micLead) : "no_mic"));
            return;
        }
        if ((requestCode == REQUEST_AUDIO || requestCode == REQUEST_NOTIFY || requestCode == REQUEST_CALL) && pendingReply != null) {
            if (requestCode == REQUEST_NOTIFY) RecordingWatchWorker.setWatching(activity, true);
            reply(pendingReply, pendingId, status());
            pendingReply = null;
            pendingId = null;
        }
    }

    private void handle(String raw, JavaScriptReplyProxy reply, Uri origin) {
        String id = null;
        try {
            JSONObject message = new JSONObject(raw);
            id = message.optString("id");
            JSONObject args = message.optJSONObject("args");
            if (args == null) args = new JSONObject();
            String method = message.optString("method");
            if (!BuildConfig.DIRECT && (method.startsWith("callLog") || Arrays.asList("chooseSim", "checkCallsNow",
                    "pendingCalls", "lastCall", "forgetCall", "call").contains(method))
                    && !CompanyConsent.sameOrigin(LeadAlerts.serverUrl(activity), origin)) {
                fail(reply, id, "unavailable"); return;
            }
            if (!BuildConfig.DIRECT && (method.startsWith("autoCapture") || method.startsWith("captureHealth")
                || method.startsWith("record") || method.startsWith("callRecorder")
                || Arrays.asList("requestAccess", "pickRecordingsFolder", "openAllFiles", "list", "read", "setWatch",
                    "callCheck", "checkRecording", "pendingRecordings", "findOldRecordings", "consumeLaunch").contains(method))) {
                fail(reply, id, "unavailable");
                return;
            }
            switch (method) {
                case "status":
                    reply(reply, id, status());
                    break;
                case "nativeSignIn": {
                    // Android's Google sheet or the Facebook app; the token goes back to this page only.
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
                case "requestAccess":
                    requestAccess(reply, id);
                    break;
                case "requestCallAccess":
                    requestCallAccess(reply, id);
                    break;
                case "call":
                    placeCall(reply, id, args);
                    break;
                case "pendingCalls":
                case "lastCall":
                case "forgetCall":
                    dialRecord(reply, id, args, method);
                    break;
                case "openAllFiles":
                    openAllFilesSettings();
                    reply(reply, id, status());
                    break;
                case "pickRecordingsFolder":
                    pickRecordingsFolder(reply, id);
                    break;
                case "telemetry": {
                    // The app's own telemetry, for the page to send under consent B (DeviceTelemetry).
                    String asked = id;
                    io.execute(() -> reply(reply, asked, DeviceTelemetry.drain(activity)));
                    break;
                }
                case "telemetryConsent": {
                    boolean on = args.optBoolean("on", true);
                    DeviceTelemetry.setConsent(activity, on);
                    reply(reply, id, new JSONObject().put("on", on));
                    break;
                }
                case "screenshot": {
                    // "Picture of this screen" for Report a problem: the app's window as the seller
                    // sees it, in memory only (Redmi bug #13). The page waits 2 s, then copies itself.
                    final String shotId = id;
                    final int maxEdge = args.optInt("maxEdge", ScreenshotRules.DEFAULT_EDGE);
                    final String format = args.optString("format", "jpeg");
                    final int quality = args.optInt("quality", 82);
                    main.post(() ->
                        Screenshot.take(activity, maxEdge, format, quality, io, new Screenshot.Done() {
                            @Override
                            public void picture(String base64, String type) {
                                JSONObject result = new JSONObject();
                                try {
                                    result.put("data", base64);
                                    result.put("type", type);
                                } catch (JSONException ignored) {}
                                reply(reply, shotId, result);
                            }

                            @Override
                            public void failed(String code) {
                                fail(reply, shotId, code);
                            }
                        })
                    );
                    break;
                }
                case "review": {
                    // Google Play's review card (Play build; the page asks after a "Great" rating).
                    final String reviewId = id;
                    main.post(() ->
                        StoreReview.ask(activity, shown -> {
                            JSONObject result = new JSONObject();
                            try {
                                result.put("shown", shown);
                            } catch (JSONException ignored) {}
                            reply(reply, reviewId, result);
                        })
                    );
                    break;
                }
                case "pendingRecordings": {
                    // Lead calls the phone logged by itself, with the recording it found for each (owner, 22 Oct).
                    String asked = id;
                    io.execute(() -> reply(reply, asked, RecordingQueue.pending(activity)));
                    break;
                }
                case "recordingHandled": {
                    // Analysed, or "not this call": the call leaves the list.
                    String asked = id;
                    String event = args.optString("eventId");
                    io.execute(() -> {
                        RecordingQueue.handled(activity, event);
                        reply(reply, asked, RecordingQueue.pending(activity));
                    });
                    break;
                }
                case "findOldRecordings": {
                    // "Find my old calls" (20 Nov 2026): the last two weeks' lead calls with no recording
                    // on Sales X-Ray, matched to the recordings on the phone. Read-only (OldCalls).
                    String asked = id;
                    JSONObject ask = args;
                    io.execute(() -> {
                        try {
                            reply(reply, asked, OldCalls.find(activity, ask));
                        } catch (RuntimeException error) {
                            fail(reply, asked, "scan_failed");
                        }
                    });
                    break;
                }
                case "webShell":
                    // The app's own copy of the web app (S9): built from which version, on or off, and its live updates.
                    reply(reply, id, webShellStatus());
                    break;
                case "setWebShell": {
                    // "Use the live website" (support, or a page the copy can't show): the page reloads.
                    if (bundled != null) bundled.setLive(args.optBoolean("live"));
                    reply(reply, id, webShellStatus());
                    main.post(webView::reload);
                    break;
                }
                case "webReady": {
                    // The page is up (the web app's root layout says so once it has hydrated): a new web
                    // update has proved it starts (LiveWeb), so it isn't rolled back.
                    LiveWeb target = live;
                    if (target != null) main.post(target::ready);
                    reply(reply, id, new JSONObject().put("nativeContract", LiveWebRules.NATIVE_CONTRACT));
                    break;
                }
                case "checkRecording": {
                    // Is anyone heard? Decoded on the phone, nothing sent (#53).
                    String asked = id;
                    String source = args.optString("source");
                    io.execute(() -> reply(reply, asked, AudioLevels.check(activity, source)));
                    break;
                }
                case "list":
                    list(reply, id, args.optInt("limit", 200));
                    break;
                case "read":
                    read(reply, id, args.optString("source"), args.optLong("offset", 0));
                    break;
                case "setWatch":
                    setWatch(reply, id, args.optBoolean("on"));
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
                case "pushReset":
                    pushReset();
                    reply(reply, id, pushState());
                    break;
                case "autoCaptureStates": {
                    final String asked = id;
                    io.execute(() -> {
                        try { reply(reply, asked, new JSONObject().put("items", AutoCapture.states(activity, new CaptureApi(activity)))); }
                        catch (Exception e) { fail(reply, asked, "capture_unavailable"); }
                    });
                    break;
                }
                case "autoCaptureLocalStates": {
                    // Local metadata only: must stay responsive without a network or the scan executor.
                    reply(reply, id, new JSONObject().put("items", AutoCapture.localStates(activity, args.optString("identity"))));
                    break;
                }
                case "autoCaptureAnalyseNow": {
                    reply(reply, id, new JSONObject().put("accepted", AutoCapture.analyseNow(activity,
                        args.optString("identity"), args.optString("id"), args.optString("eventId"))));
                    break;
                }
                case "autoCaptureDecline": {
                    // The origin-restricted page may suppress its local queued upload even offline.
                    // Reads and uploads still require the current authenticated lead book.
                    reply(reply, id, new JSONObject().put("declined", AutoCapture.decline(activity, args.optString("id"), args.optString("identity"))));
                    break;
                }
                case "captureHealthBind":
                case "captureHealth":
                case "captureHealthNoRecorder":
                case "captureHealthFix": {
                    // Local health remains readable without a server. The page supplies its active identity.
                    final String asked = id;
                    final String scope = args.optString("identity");
                    final String action = message.optString("method");
                    final boolean noRecorder = args.optBoolean("noRecorder");
                    io.execute(() -> {
                        try {
                            if ("captureHealthBind".equals(action)) {
                                JSONObject book = new CaptureApi(activity).book();
                                if (!scope.equals(CaptureRules.identity(book))) { fail(reply, asked, "capture_unavailable"); return; }
                                CaptureHealth.bind(activity, book);
                                CaptureHealth.arm(activity);
                            }
                            if ("captureHealthNoRecorder".equals(action)) CaptureHealth.markNoRecorder(activity, scope, noRecorder);
                            JSONObject health = CaptureHealth.snapshot(activity, scope);
                            if ("captureHealthFix".equals(action) && health.optBoolean("available")) {
                                String fix = health.optString("fix");
                                main.post(() -> RecordingReason.fix(activity, fix, PhoneBridge::pickActiveRecordingsFolder));
                            }
                            reply(reply, asked, health);
                        } catch (Exception e) { fail(reply, asked, "capture_unavailable"); }
                    });
                    break;
                }
                case "autoCaptureStatus": {
                    final String asked = id;
                    io.execute(() -> {
                        try { reply(reply, asked, AutoCapture.status(activity).put("on", AutoCapture.enabled(activity, new CaptureApi(activity).book()))); }
                        catch (Exception e) { fail(reply, asked, "capture_unavailable"); }
                    });
                    break;
                }
                case "autoCaptureSetup": {
                    final String asked = id;
                    final boolean on = args.optBoolean("on");
                    final boolean wifi = args.optBoolean("wifiOnly", CaptureRules.WIFI_ONLY_DEFAULT);
                    io.execute(() -> {
                        try {
                            if (!on) {
                                AutoCapture.configure(activity, new JSONObject(), false, wifi);
                                reply(reply, asked, AutoCapture.status(activity));
                                return;
                            }
                            CaptureApi api = new CaptureApi(activity);
                            JSONObject book = api.book();
                            JSONObject policy = api.policy();
                            JSONObject consent = api.consent();
                            if (!CaptureRules.consent(consent, policy.optString("policy_sha256")) || CaptureRules.identity(book).isEmpty()) {
                                fail(reply, asked, "standing_consent_required"); return;
                            }
                            // The edge refuses every upload while the contact profile is incomplete (30 Oct 2026):
                            // say so before uploads turn on, not with a held call later.
                            if (!api.eligible()) { fail(reply, asked, "profile_required"); return; }
                            String words = consent.getJSONObject("notice").getString("text");
                            main.post(() -> new androidx.appcompat.app.AlertDialog.Builder(activity)
                                .setTitle("Automatically upload lead calls")
                                .setMessage(words + "\n\nSales XRay checks your phone's call recordings (the folder you choose, and the call-recording folders Android's audio access shows), including in the background. Only recordings of calls with your leads are uploaded to your workspace for analysis: the lead's number in the file's name or in the call history, and a matching time. You have 60 seconds to Undo before upload. Audio is encrypted in transit and can be deleted from Calls. Turn this off in Settings at any time.\n\n" + policy.optString("privacy_details"))
                                .setNegativeButton("Not now", (dialog, which) -> { try { reply(reply, asked, AutoCapture.status(activity)); } catch (Exception ignored) { fail(reply, asked, "capture_unavailable"); } })
                                .setOnCancelListener(dialog -> { try { reply(reply, asked, AutoCapture.status(activity)); } catch (Exception ignored) { fail(reply, asked, "capture_unavailable"); } })
                                .setPositiveButton("Turn on", (dialog, which) -> io.execute(() -> {
                                    try {
                                        JSONObject fresh = api.book();
                                        if (!CaptureRules.identity(book).equals(CaptureRules.identity(fresh)) || !CaptureRules.consent(api.consent(), api.policy().optString("policy_sha256"))) throw new Exception();
                                        int earlier = AutoCapture.offPeriodCalls(activity, fresh);
                                        if (earlier == 0) {
                                            AutoCapture.configure(activity, fresh, true, wifi);
                                            reply(reply, asked, AutoCapture.status(activity));
                                            return;
                                        }
                                        // Calls saved while uploads were off: the seller decides; nothing is chosen for them.
                                        main.post(() -> new androidx.appcompat.app.AlertDialog.Builder(activity)
                                            .setTitle("Upload calls from while uploads were off?")
                                            .setMessage((earlier == 1 ? "1 lead call recording was" : earlier + " lead call recordings were")
                                                + " saved on this phone after uploads were turned off at "
                                                + java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.MEDIUM, java.text.DateFormat.SHORT).format(new java.util.Date(AutoCapture.offAt(activity)))
                                                + ". Upload them for analysis too? Each still gets its 60-second Undo.")
                                            .setCancelable(false)
                                            .setNegativeButton("Skip them", (inner, button) -> io.execute(() -> turnOn(reply, asked, fresh, wifi, false)))
                                            .setPositiveButton("Upload them", (inner, button) -> io.execute(() -> turnOn(reply, asked, fresh, wifi, true)))
                                            .show());
                                    } catch (Exception e) { fail(reply, asked, "capture_unavailable"); }
                                })).show());
                        } catch (Exception e) { fail(reply, asked, "capture_unavailable"); }
                    });
                    break;
                }
                case "autoCaptureRetryOne": {
                    // Retry on one held call (the upload-status screen); the upload checks everything again.
                    final String asked = id;
                    final String job = args.optString("id", "");
                    io.execute(() -> {
                        try { AutoCapture.retry(activity, job); reply(reply, asked, AutoCapture.status(activity)); }
                        catch (Exception e) { fail(reply, asked, "capture_unavailable"); }
                    });
                    break;
                }
                case "autoCaptureRetry": {
                    // Try again on the capture-health card: held calls whose cause is gone go now.
                    final String asked = id;
                    io.execute(() -> {
                        try { AutoCapture.now(activity); reply(reply, asked, AutoCapture.status(activity)); }
                        catch (Exception e) { fail(reply, asked, "capture_unavailable"); }
                    });
                    break;
                }
                case "callCheck":
                    showCallCheck();
                    reply(reply, id, new JSONObject().put("opened", true));
                    break;
                case "callLogSignOut":
                    cancelSetup();
                    CallLogSync.signOut(activity);
                    if (BuildConfig.DIRECT) AutoCapture.stop(activity, CaptureRules.SIGNED_OUT);
                    AfterCallNotice.clear(activity);
                    reply(reply, id, new JSONObject().put("on", false));
                    break;
                case "callLogSession":
                    cancelSetup();
                    CallLogSync.sessionChanged(activity);
                    reply(reply, id, new JSONObject());
                    break;
                case "callLogHealth":
                    pageStatus(reply, id, true);
                    break;
                case "chooseSim":
                case "checkCallsNow": {
                    String asked = id;
                    if (!BuildConfig.DIRECT && "chooseSim".equals(method)) {
                        companyPage(reply, asked, beginSetup(reply, asked), true, false);
                        break;
                    }
                    String choice = args.optString("id");
                    io.execute(() -> {
                        if ("chooseSim".equals(method) && !CallLogSync.chooseSim(activity, choice)) {
                            fail(reply, asked, "unknown_sim");
                            return;
                        }
                        CallLogSync.run(activity);
                        pageStatus(reply, asked, true);
                    });
                    break;
                }
                case "callLogStatus":
                    pageStatus(reply, id, false);
                    break;
                case "callLogSetup":
                    callLogSetup(reply, id, args.optBoolean("on"), args.optString("sim", ""));
                    break;
                case "callLogSync": {
                    // "Sync now". With days (at most 365; older apps ignore it) the call history is
                    // read that far back again (CallLogRules.lookBackFrom), before "Find my old calls".
                    // The whole history is also read again once a day by itself (CallLogSync DEEP_*).
                    String asked = id;
                    int days = Math.max(0, Math.min(CallLogRules.LOOK_BACK_DAYS, args.optInt("days", 0)));
                    io.execute(() -> { CallLogSync.run(activity, days); pageStatus(reply, asked, false); });
                    break;
                }
                case "unknownCalls": {
                    // Work calls with numbers that aren't leads: shown here only.
                    JSONObject result = new JSONObject();
                    result.put("items", CallLogSync.unknown(activity));
                    reply(reply, id, result);
                    break;
                }
                case "ignoreNumber":
                    CallLogSync.ignore(activity, args.optString("number"));
                    reply(reply, id, new JSONObject().put("items", CallLogSync.unknown(activity)));
                    break;
                case "forgetUnknown":
                    CallLogSync.forget(activity, args.optString("number"));
                    reply(reply, id, new JSONObject().put("items", CallLogSync.unknown(activity)));
                    break;
                case "setupStatus": {
                    String asked = id;
                    io.execute(() -> reply(reply, asked, setupStatus()));
                    break;
                }
                case "setupOpen": {
                    JSONObject result = new JSONObject();
                    // Which screen opened: the one asked for, "appSettings" instead, or none (no resume coming).
                    String screen = PhoneSetup.screen(activity, args.optString("what"));
                    result.put("opened", screen != null);
                    result.put("screen", screen == null ? JSONObject.NULL : screen);
                    reply(reply, id, result);
                    break;
                }
                case "setupMark": {
                    PhoneSetup.mark(activity, args.optString("what"), args.optBoolean("done"));
                    String asked = id;
                    io.execute(() -> reply(reply, asked, setupStatus()));
                    break;
                }
                case "requestNotifications":
                    requestNotifications(reply, id);
                    break;
                case "theme": {
                    // The seller's Light, Dark or System pick in Sales X-Ray (owner, 24 Oct 2026).
                    String mode = NightMode.set(activity, args.optString("mode", "system"));
                    reply(reply, id, new JSONObject().put("mode", mode).put("dark", NightMode.dark(activity)));
                    break;
                }
                case "bars":
                    // The colours at the top and bottom of the page, from sx-phone.js.
                    SystemBarColors.paint(activity, args.optString("status"), args.optString("nav"));
                    reply(reply, id, new JSONObject());
                    break;
                case "recorderStatus": {
                    // Which dialer, where it saves, and whether recording is on (RecorderProfile).
                    String asked = id;
                    io.execute(() -> reply(reply, asked, RecorderProfile.status(activity)));
                    break;
                }
                case "recorderOpen": {
                    JSONObject result = new JSONObject();
                    result.put("opened", RecorderProfile.open(activity, args.optString("what")));
                    reply(reply, id, result);
                    break;
                }
                case "recordStart": {
                    String lead = args.optString("leadId", "");
                    if (!AppRecorder.available(activity)) {
                        reply(reply, id, recordResult("unavailable"));
                        break;
                    }
                    if (!AppRecorder.hasMic(activity)) {
                        micLead = lead;
                        pendingReply = reply;
                        pendingId = id;
                        PermissionAsks.asked(activity, Manifest.permission.RECORD_AUDIO);
                        ActivityCompat.requestPermissions(activity, new String[] { Manifest.permission.RECORD_AUDIO }, REQUEST_MIC);
                        break;
                    }
                    reply(reply, id, recordResult(AppRecorder.start(activity, lead)));
                    break;
                }
                case "recordStop":
                    AppRecorder.stop(activity);
                    reply(reply, id, AppRecorder.state(activity));
                    break;
                case "recordState":
                    reply(reply, id, AppRecorder.state(activity));
                    break;
                case "callRecorderStatus":
                    reply(reply, id, CallRecorderService.status(activity));
                    break;
                case "callRecorderSet":
                    // The in-app switch; Android's Accessibility switch is the seller's own tap.
                    CallRecorderService.setWanted(activity, args.optBoolean("on"));
                    reply(reply, id, CallRecorderService.status(activity));
                    break;
                case "callRecorderConsent":
                    CallRecorderService.consentShown(activity);
                    reply(reply, id, CallRecorderService.status(activity));
                    break;
                case "callRecorderOpen": {
                    // "accessibility": Android's list, where the seller turns the recorder on;
                    // "appInfo": App info, for "Allow restricted settings" on sideloaded apps.
                    String what = args.optString("what");
                    Intent intent = "appInfo".equals(what)
                        ? new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + activity.getPackageName()))
                        : new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS);
                    boolean opened;
                    try {
                        activity.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                        opened = true;
                    } catch (RuntimeException error) {
                        opened = false;
                    }
                    reply(reply, id, new JSONObject().put("opened", opened));
                    break;
                }
                case "openConnect": {
                    // Facebook or Google sign-in for a Connect, in the phone's browser (ConnectFlow).
                    JSONObject result = new JSONObject();
                    result.put("opened", connect.open(args.optString("url"), webView.getUrl()));
                    reply(reply, id, result);
                    break;
                }
                case "consumeLaunch": {
                    JSONObject result = new JSONObject();
                    result.put("source", launchSource == null ? JSONObject.NULL : launchSource);
                    launchSource = null;
                    reply(reply, id, result);
                    break;
                }
                default:
                    fail(reply, id, "unknown_method");
            }
        } catch (JSONException error) {
            fail(reply, id, "bad_message");
        }
    }

    private String micLead = "";

    private JSONObject recordResult(String outcome) {
        JSONObject result = AppRecorder.state(activity);
        try {
            result.put("outcome", outcome);
        } catch (JSONException ignored) {}
        return result;
    }

    private JSONObject status() {
        JSONObject status = new JSONObject();
        try {
            status.put("platform", "android");
            status.put("sdk", Build.VERSION.SDK_INT);
            status.put("audio", BuildConfig.DIRECT && RecordingScanner.hasAudioAccess(activity));
            status.put("allFiles", RecordingScanner.hasAllFilesAccess());
            // What this build declares: a Play build has no All files access to ask for.
            status.put("allFilesSupported", RecorderProfile.allFilesSupported(activity));
            // MIUI's hidden recordings (#49) and the folder the seller picked instead (S8).
            List<String> picked = RecordingFolder.paths(activity);
            status.put("recordingsHidden", BuildConfig.DIRECT && RecorderRules.needsAllFiles(RecorderProfile.profile(activity), Build.VERSION.SDK_INT, RecordingScanner.hasAllFilesAccess(), picked));
            status.put("folderPickSupported", RecordingFolder.supported());
            // Google Play In-App Review: the Play build only.
            status.put("inAppReview", StoreReview.available());
            // The app's own telemetry: "telemetry" and "telemetryConsent" (1.0.25).
            status.put("telemetry", true);
            // Light, Dark or System: what the app keeps, and the mode it shows now ("theme" call).
            status.put("theme", NightMode.saved(activity));
            status.put("dark", NightMode.dark(activity));
            // "Picture of this screen" (Report a problem, Redmi bug #13).
            status.put("screenshot", true);
            status.put("folderPicked", !picked.isEmpty());
            status.put("notifications", notificationsAllowed());
            status.put("watching", BuildConfig.DIRECT && RecordingWatchWorker.watching(activity));
            status.put("calling", true);
            status.put("callAccess", CallTracker.hasCallAccess(activity));
            status.put("push", true);
            status.put("callLog", CallLogSync.supported(activity));
            status.put("store", Permissions.store(activity));
            status.put("setup", true);
            status.put("connect", true);
            // Facebook and Apple sign-in also open in the phone's browser (GoogleSignIn).
            status.put("signIn", true);
            // Google and Facebook sign in inside the app (NativeSignIn, 23 Oct 2026).
            status.put("nativeSignIn", new JSONArray(NativeSignIn.providers()));
            // Logged lead calls wait here with their recording; recordings are checked for silence
            // (app 0.3.80+, owner 22 Oct).
            status.put("autoAttach", BuildConfig.DIRECT);
            status.put("autoCapture", BuildConfig.DIRECT);
            // Capture health: why calls wait (profile, minutes, sign-in, network...) and Try again (30 Oct 2026).
            status.put("autoCaptureHealth", BuildConfig.DIRECT);
            status.put("audioCheck", BuildConfig.DIRECT);
            status.put("webShell", bundled != null && bundled.on());
            // What this build's native side offers a web release (LiveWebRules.NATIVE_CONTRACT).
            status.put("nativeContract", LiveWebRules.NATIVE_CONTRACT);
            status.put("version", versionName());
            // window.SXHaptics's tokens (owner, 25 Oct 2026).
            status.put("haptics", new JSONArray(Arrays.asList(HapticRules.TOKENS)));
            // Pushes with urgency "urgent" go to the Urgent work channel, with its own sound (AlertRules).
            status.put("urgentAlerts", true);
            // The phone's font size, as window.SXFontScale has it (FontScale).
            status.put("fontScale", FontScaleRules.number(activity.getResources().getConfiguration().fontScale));
        } catch (JSONException ignored) {}
        return status;
    }

    private String versionName() {
        try {
            return activity.getPackageManager().getPackageInfo(activity.getPackageName(), 0).versionName;
        } catch (PackageManager.NameNotFoundException error) {
            return "";
        }
    }

    private boolean notificationsAllowed() {
        return (
            Build.VERSION.SDK_INT < 33 ||
            ContextCompat.checkSelfPermission(activity, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        );
    }

    private void requestAccess(JavaScriptReplyProxy reply, String id) {
        if (RecordingScanner.hasAudioAccess(activity)) {
            reply(reply, id, status());
            return;
        }
        pendingReply = reply;
        pendingId = id;
        String permission = audioPermission();
        PermissionAsks.asked(activity, permission);
        ActivityCompat.requestPermissions(activity, new String[] { permission }, REQUEST_AUDIO);
    }

    private void requestCallAccess(JavaScriptReplyProxy reply, String id) {
        String[] missing = CallTracker.missing(activity);
        if (missing.length == 0) {
            reply(reply, id, status());
            return;
        }
        pendingReply = reply;
        pendingId = id;
        PermissionAsks.asked(activity, missing);
        ActivityCompat.requestPermissions(activity, missing, REQUEST_CALL);
    }

    private void placeCall(JavaScriptReplyProxy reply, String id, JSONObject args) {
        String leadId = args.optString("leadId");
        String number = args.optString("number");
        if (leadId.isEmpty() || CallTracker.digits(number).length() < 6) {
            fail(reply, id, "bad_call");
            return;
        }
        // The page's Vibration switch: it sends vibrate false when the seller turned buzzing off.
        if (args.optBoolean("vibrate", true)) main.post(() -> webView.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY));
        try {
            reply(reply, id, calls.call(leadId, number, args.optString("name"), args.optString("identity")));
        } catch (RuntimeException error) {
            fail(reply, id, "call_failed");
        }
    }

    /** One of the app's haptic tokens (HapticRules): tap, success, warning, error, urgent. */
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
    private void pushEnable(JavaScriptReplyProxy reply, String id, JSONObject config) {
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

    private void fetchToken(JavaScriptReplyProxy reply, String id) {
        if (!LeadAlerts.allowed(activity) || !LeadAlerts.init(activity)) {
            reply(reply, id, pushState());
            return;
        }
        try {
            FirebaseMessaging messaging = FirebaseMessaging.getInstance();
            messaging.setAutoInitEnabled(true);
            messaging
                .getToken()
                .addOnCompleteListener(task -> {
                    if (task.isSuccessful() && task.getResult() != null) LeadAlerts.saveToken(activity, task.getResult());
                    reply(reply, id, pushState());
                });
        } catch (RuntimeException error) {
            fail(reply, id, "push_unavailable");
        }
    }

    /**
     * The page shows a sign-in screen: this phone drops its alert address, so no alert reaches a signed-out phone.
     * Direct stops uploads. The call log distinguishes expiry from a confirmed sign-out.
     */
    private void pushReset() {
        cancelSetup();
        if (BuildConfig.DIRECT) AutoCapture.stop(activity, CaptureRules.SIGNED_OUT);
        CallLogSync.signInShown(activity);
        AfterCallNotice.clear(activity);
        if (LeadAlerts.token(activity) == null) return;
        LeadAlerts.forget(activity);
        if (!LeadAlerts.init(activity)) return;
        try {
            FirebaseMessaging.getInstance().deleteToken();
        } catch (RuntimeException ignored) {
            // Firebase isn't running; the server drops the address on its next failed send.
        }
    }

    /** The phone setup checklist (UX study item 7), with this app's version. */
    private JSONObject setupStatus() {
        JSONObject status = PhoneSetup.status(activity);
        try {
            status.put("version", versionName());
            // Permissions Android won't ask about again: the page offers "Open settings" (setupOpen appSettings).
            JSONObject blocked = new JSONObject();
            blocked.put("calls", PermissionAsks.anyBlocked(activity, CallTracker.wanted(activity)));
            blocked.put("notifications", Build.VERSION.SDK_INT >= 33 && PermissionAsks.blocked(activity, Manifest.permission.POST_NOTIFICATIONS));
            blocked.put("recordings", PermissionAsks.blocked(activity, audioPermission()));
            blocked.put("microphone", PermissionAsks.blocked(activity, Manifest.permission.RECORD_AUDIO));
            status.put("blocked", blocked);
        } catch (JSONException ignored) {}
        return status;
    }

    private static String audioPermission() {
        return Build.VERSION.SDK_INT >= 33 ? Manifest.permission.READ_MEDIA_AUDIO : Manifest.permission.READ_EXTERNAL_STORAGE;
    }

    /** Notifications alone (lead alerts and new recordings use them); older Android opens the settings. */
    private void requestNotifications(JavaScriptReplyProxy reply, String id) {
        if (PhoneSetup.notificationsAllowed(activity)) {
            io.execute(() -> reply(reply, id, setupStatus()));
            return;
        }
        if (
            Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(activity, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            pendingReply = reply;
            pendingId = id;
            PermissionAsks.asked(activity, Manifest.permission.POST_NOTIFICATIONS);
            ActivityCompat.requestPermissions(activity, new String[] { Manifest.permission.POST_NOTIFICATIONS }, REQUEST_ALERTS);
            return;
        }
        PhoneSetup.open(activity, "notifications");
        io.execute(() -> reply(reply, id, setupStatus()));
    }

    private void turnOn(JavaScriptReplyProxy reply, String id, JSONObject book, boolean wifi, boolean includeOffPeriod) {
        try {
            AutoCapture.configure(activity, book, true, wifi, includeOffPeriod);
            reply(reply, id, AutoCapture.status(activity));
        } catch (Exception e) { fail(reply, id, "capture_unavailable"); }
    }

    private void showCallCheck() {
        io.execute(() -> {
            try {
                JSONObject check = CallCheck.read(activity);
                main.post(() -> { if (!activity.isFinishing()) CallCheck.show(activity, check, this::showCallCheck); });
            } catch (Exception unavailable) {
                main.post(() -> {
                    if (!activity.isFinishing()) new androidx.appcompat.app.AlertDialog.Builder(activity)
                        .setTitle("Check call tracking").setMessage("The phone could not read call history. Check the call-history permission in Phone setup and try again.")
                        .setPositiveButton("Close", null).show();
                });
            }
        });
    }

    /** Work calls logged by themselves (UX study item 5): call history access is asked for once. */
    private int cancelForStop() {
        cancelSetup();
        return setupGeneration;
    }

    private void callLogSetup(JavaScriptReplyProxy reply, String id, boolean on, String sim) {
        final int generation = on ? beginSetup(reply, id) : cancelForStop();
        if (on && !BuildConfig.DIRECT) {
            companyPage(reply, id, generation, CallLogSync.isOn(activity), true);
            return;
        }
        if (!on) {
            if (logReply != null) {
                fail(logReply, logId, "cancelled");
                logReply = null;
            }
            String result = CallLogSync.stopFromPage(activity);
            if ("other_company".equals(result)) {
                reply(reply, id, CallLogHealth.page(activity, "", false, result));
                return;
            }
            if ("stop_not_saved".equals(result)) {
                fail(reply, id, "stop_not_saved");
                new androidx.appcompat.app.AlertDialog.Builder(activity).setTitle("Call logging paused")
                    .setMessage("Couldn’t save Off. Free some space and try again before closing the app.")
                    .setCancelable(false).setPositiveButton("Try again", (d, which) -> retryStop()).show();
                return;
            }
            pageStatus(reply, id, false); return;
        }
        // Verify corporate login off the UI thread BEFORE showing any permission prompt.
        io.execute(() -> {
            try {
                JSONObject book = new CaptureApi(activity).book();
                String scope = CaptureRules.identity(book);
                if (scope.isEmpty()) { fail(reply, id, "organisation_required"); return; }
                if (CallLogSync.isOn(activity) && !scope.equals(CallLogSync.prefs(activity).getString("workspace_identity", ""))) {
                    fail(reply, id, "other_company");
                    return;
                }
                main.post(() -> new androidx.appcompat.app.AlertDialog.Builder(activity)
                    .setTitle("Log your company's lead calls").setMessage(AutoCapture.DISCLOSURE)
                    .setNegativeButton("Not now", (dialog, which) -> reply(reply, id, CallLogSync.status(activity)))
                    .setOnCancelListener(dialog -> reply(reply, id, CallLogSync.status(activity)))
                    .setPositiveButton("Enable call logging", (dialog, which) -> io.execute(() -> {
                        try {
                            if (!scope.equals(CaptureRules.identity(new CaptureApi(activity).book()))) {
                                fail(reply, id, "organisation_required"); return;
                            }
                            main.post(() -> enableLog(reply, id, scope, sim, generation));
                        } catch (Exception e) { fail(reply, id, "organisation_required"); }
                    })).show());
            } catch (Exception e) { fail(reply, id, "organisation_required"); }
        });
    }

    private void retryStop() {
        if (CallLogSync.setOn(activity, false, "")) return;
        new androidx.appcompat.app.AlertDialog.Builder(activity).setTitle("Couldn’t save Off")
            .setMessage("Free some space and try again before closing the app.")
            .setCancelable(false).setPositiveButton("Try again", (d, which) -> retryStop()).show();
    }

    private void pageStatus(JavaScriptReplyProxy proxy, String id, boolean health) {
        if (BuildConfig.DIRECT || (!CallLogSync.isOn(activity))) {
            reply(proxy, id, CallLogHealth.page(activity, "", health));
            return;
        }
        final int generation = setupGeneration;
        io.execute(() -> {
            try {
                CompanySession session = CompanySession.verify(activity, false);
                main.post(() -> reply(proxy, id, CallLogHealth.page(activity,
                    currentCompanyPage(generation, session) ? session.scope : "", health)));
            } catch (Exception unavailable) {
                String reason = "offline";
                if (unavailable instanceof CaptureApi.Failure) {
                    int code = ((CaptureApi.Failure) unavailable).code;
                    reason = code == 401 ? "signed_out" : code == 403 || code == 409 ? "other_company" : "server";
                } else if ("signed_out".equals(unavailable.getMessage()) || "session_changed".equals(unavailable.getMessage())) {
                    reason = "signed_out";
                }
                reply(proxy, id, CallLogHealth.page(activity, "", health, reason));
            }
        });
    }

    private boolean currentCompanyPage(int generation, CompanySession session) {
        String url = webView.getUrl();
        return generation == setupGeneration && !activity.isFinishing() && !activity.isDestroyed()
            && url != null && CompanyConsent.sameOrigin(session.base, Uri.parse(url)) && session.current();
    }

    private void companyPage(JavaScriptReplyProxy reply, String id, int generation, boolean choose, boolean setup) {
        io.execute(() -> {
            try {
                CompanySession session = CompanySession.verify(activity, true);
                if (choose) CallLogSync.run(activity);
                main.post(() -> {
                    if (!currentCompanyPage(generation, session) || logReply != null) {
                        fail(reply, id, "unavailable"); return;
                    }
                    if (choose) {
                        if (!CallLogSync.isOn(activity) || !session.scope.equals(CallLogSync.prefs(activity).getString("workspace_identity", ""))) {
                            fail(reply, id, "other_company"); return;
                        }
                        setupPage = CompanyConsent.choose(activity, session.name,
                                CallLogSync.prefs(activity).getBoolean(WorkSim.IDENTIFIED, false)
                                    ? WorkSim.stored(CallLogSync.prefs(activity)) : new JSONArray(), choice -> {
                            if (generation != setupGeneration) return;
                            if (choice == null) { pageStatus(reply, id, !setup); return; }
                            io.execute(() -> {
                                try {
                                    CompanySession fresh = CompanySession.verify(activity, false);
                                    if (!session.scope.equals(fresh.scope) || generation != setupGeneration
                                            || !fresh.current() || !CallLogSync.chooseSim(activity, choice, fresh.scope)) { fail(reply, id, "unknown_sim"); return; }
                                    CallLogSync.run(activity);
                                    pageStatus(reply, id, !setup);
                                } catch (Exception error) { fail(reply, id, "unavailable"); }
                            });
                        });
                        return;
                    }
                    setupPage = CompanyConsent.show(activity, session.name, session.scope, session.base, yes -> {
                        if (generation != setupGeneration) return;
                        if (yes == null) { pageStatus(reply, id, false); return; }
                        if (!currentCompanyPage(generation, session)) { fail(reply, id, "unavailable"); return; }
                        if (!CallLogSync.hasAccess(activity)) {
                            logReply = reply;
                            logId = id;
                            approval = yes;
                            CallLogSync.requestAccess(activity, REQUEST_LOG);
                        } else confirmCompany(reply, id, yes, generation);
                    });
                });
            } catch (Exception error) { fail(reply, id, "organisation_required"); }
        });
    }

    private void confirmCompany(JavaScriptReplyProxy reply, String id, CompanyConsent.Yes yes, int generation) {
        io.execute(() -> {
            try {
                CompanySession fresh = CompanySession.verify(activity, false);
                if (!yes.scope.equals(fresh.scope) || !fresh.current() || generation != setupGeneration) { fail(reply, id, "unavailable"); return; }
                long insertion = PhoneEnvironment.source(activity).newestId();
                main.post(() -> {
                    if (!currentCompanyPage(generation, fresh) || !CallLogSync.acceptAt(activity, yes, fresh.scope, insertion)) {
                        fail(reply, id, "unavailable"); return;
                    }
                    if ("ask".equals(CallLogHealth.read(activity).optString("sim"))) {
                        companyPage(reply, id, generation, true, true);
                    } else pageStatus(reply, id, false);
                });
            } catch (Exception error) { fail(reply, id, "organisation_required"); }
        });
    }

    private void enableLog(JavaScriptReplyProxy reply, String id, String scope, String sim, int generation) {
        if (generation != setupGeneration || activity.isFinishing() || activity.isDestroyed() || logReply != null) {
            fail(reply, id, "unavailable"); return;
        }
        try { CallLogSync.authorize(activity, scope); }
        catch (IllegalStateException other) { fail(reply, id, "other_company"); return; }
        if (CallLogSync.supported(activity) && !CallLogSync.hasAccess(activity)) {
            logReply = reply;
            logId = id;
            logSim = sim;
            CallLogSync.requestAccess(activity, REQUEST_LOG);
        } else {
            CallLogSync.setOn(activity, true, sim);
            pageStatus(reply, id, false);
        }
    }

    private void setWatch(JavaScriptReplyProxy reply, String id, boolean on) {
        if (on && !notificationsAllowed()) {
            pendingReply = reply;
            pendingId = id;
            ActivityCompat.requestPermissions(activity, new String[] { Manifest.permission.POST_NOTIFICATIONS }, REQUEST_NOTIFY);
            return;
        }
        RecordingWatchWorker.setWatching(activity, on);
        reply(reply, id, status());
    }

    private void pickRecordingsFolder(JavaScriptReplyProxy reply, String id) {
        if (!RecordingFolder.supported()) {
            fail(reply, id, "unsupported");
            return;
        }
        if (folderReply != null) fail(folderReply, folderId, "superseded");
        folderReply = reply;
        folderId = id;
        try {
            folderPicker.launch(RecordingFolder.initial(activity));
        } catch (RuntimeException error) {
            folderReply = null;
            folderId = null;
            fail(reply, id, "no_picker");
        }
    }

    /** The seller picked a folder (or backed out): keep the grant, then send the new checklist. */
    private void folderPicked(Uri tree) {
        JavaScriptReplyProxy reply = folderReply;
        String id = folderId;
        folderReply = null;
        folderId = null;
        boolean kept = RecordingFolder.keep(activity, tree);
        if (reply == null) {
            // Picked from the "no recording" prompt: the page hears so and reads the checklist again.
            if (kept) signal("recordings");
            return;
        }
        io.execute(() -> {
            JSONObject result = setupStatus();
            try {
                result.put("picked", kept);
                result.put("status", status());
            } catch (JSONException ignored) {}
            reply(reply, id, result);
        });
    }

    private void openAllFilesSettings() {
        if (Build.VERSION.SDK_INT < 30) return;
        try {
            Intent intent = new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION);
            intent.setData(Uri.parse("package:" + activity.getPackageName()));
            activity.startActivity(intent);
        } catch (RuntimeException error) {
            activity.startActivity(new Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION));
        }
    }

    private void list(JavaScriptReplyProxy reply, String id, int limit) {
        io.execute(() -> {
            JSONObject result = new JSONObject();
            try {
                result.put("items", RecordingScanner.toJson(RecordingScanner.list(activity, Math.max(1, Math.min(limit, 500)))));
            } catch (JSONException ignored) {}
            reply(reply, id, result);
        });
    }

    private void read(JavaScriptReplyProxy reply, String id, String source, long offset) {
        io.execute(() -> {
            try (InputStream stream = RecordingScanner.open(activity, source)) {
                long skipped = 0;
                while (skipped < offset) {
                    long step = stream.skip(offset - skipped);
                    if (step <= 0) break;
                    skipped += step;
                }
                ByteArrayOutputStream out = new ByteArrayOutputStream(CHUNK);
                byte[] buffer = new byte[64 * 1024];
                int total = 0;
                int count;
                while (total < CHUNK && (count = stream.read(buffer, 0, Math.min(buffer.length, CHUNK - total))) > 0) {
                    out.write(buffer, 0, count);
                    total += count;
                }
                boolean eof = total < CHUNK || stream.read() < 0;
                JSONObject result = new JSONObject();
                result.put("data", Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP));
                result.put("eof", eof);
                reply(reply, id, result);
            } catch (IOException | JSONException | RuntimeException error) {
                fail(reply, id, "read_failed");
            }
        });
    }

    private void reply(JavaScriptReplyProxy proxy, String id, Object result) {
        JSONObject message = new JSONObject();
        try {
            message.put("id", id);
            message.put("ok", true);
            message.put("result", result);
        } catch (JSONException ignored) {}
        int generation = setupGeneration;
        main.post(() -> {
            finishSetup(proxy, id);
            try {
                if (generation != setupGeneration && message.optBoolean("ok")) {
                    fail(proxy, id, "cancelled");
                    return;
                }
                proxy.postMessage(message.toString());
            }
            catch (RuntimeException pageGone) { /* The next page reads durable status. */ }
        });
    }

    private void fail(JavaScriptReplyProxy proxy, String id, String code) {
        JSONObject message = new JSONObject();
        try {
            message.put("id", id == null ? JSONObject.NULL : id);
            message.put("ok", false);
            message.put("error", code);
        } catch (JSONException ignored) {}
        int generation = setupGeneration;
        main.post(() -> {
            finishSetup(proxy, id);
            try {
                if (generation != setupGeneration && message.optBoolean("ok")) {
                    fail(proxy, id, "cancelled");
                    return;
                }
                proxy.postMessage(message.toString());
            }
            catch (RuntimeException pageGone) { /* The next page reads durable status. */ }
        });
    }

    private String asset(String name) {
        try (InputStream stream = activity.getAssets().open(name)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[8192];
            int count;
            while ((count = stream.read(buffer)) > 0) out.write(buffer, 0, count);
            return out.toString(StandardCharsets.UTF_8.name());
        } catch (IOException error) {
            return null;
        }
    }
}
