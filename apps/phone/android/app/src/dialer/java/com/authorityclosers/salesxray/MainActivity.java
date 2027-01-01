package com.authorityclosers.salesxray;

import android.content.Intent;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.net.Uri;
import android.os.Bundle;
import android.os.Message;
import android.os.SystemClock;
import android.view.ViewGroup;
import android.webkit.RenderProcessGoneDetail;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import androidx.activity.OnBackPressedCallback;
import androidx.annotation.NonNull;
import androidx.core.content.ContextCompat;
import androidx.core.splashscreen.SplashScreen;
import androidx.webkit.WebSettingsCompat;
import androidx.webkit.WebViewCompat;
import androidx.webkit.WebViewFeature;
import com.getcapacitor.BridgeActivity;
import com.getcapacitor.BridgeWebChromeClient;
import com.getcapacitor.BridgeWebViewClient;
import org.json.JSONObject;


/** Company shell. Always serve the embedded pages, including after an update. */
public class MainActivity extends BridgeActivity {
    static volatile boolean inFront;
    private PhoneBridge phone;
    private GoogleSignIn google;
    private StoreUpdates updates;
    private String pendingOpen;
    private boolean pageReady;
    private boolean pageFailed;
    private boolean painted;
    private boolean firstPage = true;
    private volatile boolean preparing = true;
    private final android.os.Handler startup = new android.os.Handler(android.os.Looper.getMainLooper());
    private volatile String preparationUrl;
    private volatile byte[] preparation;
    private Preparation attempt;
    long preparationMillis;
    private final Runnable timeout = () -> {
        if (attempt != null) attempt.finish(false);
    };

    // The shell uses Array.findLast (97), Object.hasOwn and crypto.randomUUID.
    static boolean supportedProvider(String version) {
        if (version == null) return false;
        int end = 0;
        while (end < version.length() && version.charAt(end) >= '0' && version.charAt(end) <= '9') end++;
        if (end == 0) return false;
        try {
            return Integer.parseInt(version.substring(0, end)) >= 97;
        } catch (NumberFormatException invalid) {
            return false;
        }
    }

    private boolean webAvailable() {
        android.content.pm.PackageInfo provider = WebViewCompat.getCurrentWebViewPackage(this);
        return provider != null && supportedProvider(provider.versionName)
            // SXUpgrade must finish before the first company document can open.
            && WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER);
    }

    static String providerName(String id) {
        if ("com.android.chrome".equals(id)) return "Google Chrome";
        if ("com.google.android.webview".equals(storePackage(id))) return "Android System WebView";
        return id;
    }

    private void updateWebView() {
        setContentView(R.layout.dialer_webview_update);
        SafeArea.apply(this);
        findViewById(R.id.webview_title).setVisibility(android.view.View.VISIBLE);
        android.widget.TextView component = findViewById(R.id.webview_component);
        android.content.pm.PackageInfo active = WebViewCompat.getCurrentWebViewPackage(this);
        component.setText(providerName(active == null ? null : active.packageName));
        component.setVisibility(android.view.View.VISIBLE);
        findViewById(R.id.webview_store).setOnClickListener(button -> {
            android.content.pm.PackageInfo provider = null;
            try {
                provider = WebViewCompat.getCurrentWebViewPackage(this);
            } catch (RuntimeException | LinkageError missing) {
                // A missing provider can still be installed from the store.
            }
            String id = storePackage(provider == null ? null : provider.packageName);
            if (!openListing("market://details?id=" + id)
                    && !openListing("https://play.google.com/store/apps/details?id=" + id)) {
                findViewById(R.id.webview_help).setVisibility(android.view.View.VISIBLE);
            }
        });
        findViewById(R.id.webview_retry).setOnClickListener(button -> recreate());
        painted = true;
    }

    @Override protected void load() {
        if (config != null && webAvailable()
                && findViewById(com.getcapacitor.android.R.id.webview) instanceof DialerWebView) super.load();
    }

    // Replace the failed document synchronously. A second WebView navigation can
    // leave the system error and the requested address visible between frames.
    private void pageUnavailable(WebView view) {
        if (pageFailed || isDestroyed()) return;
        view.setVisibility(android.view.View.GONE);
        showRetry("Couldn’t open this page. Check your internet connection and try again.");
    }

    private void showRetry(String message) {
        if (pageFailed || isDestroyed()) return;
        pageFailed = true;
        pageReady = false;
        startup.removeCallbacks(timeout);
        if (phone != null) phone.close();
        phone = null;
        google = null;
        setContentView(R.layout.dialer_webview_update);
        findViewById(R.id.webview_store).setVisibility(android.view.View.GONE);
        android.widget.TextView hint = findViewById(R.id.webview_message);
        hint.setText(message);
        SafeArea.apply(this);
        findViewById(R.id.webview_retry).setOnClickListener(button -> recreate());
        painted = true;
    }

    private boolean rendererGone(WebView view) {
        // A shared renderer can report both windows, in either order.
        showRetry("This page closed. Try again.");
        if (bridge != null && bridge.getWebView() == view) {
            if (view.getParent() instanceof ViewGroup) ((ViewGroup) view.getParent()).removeView(view);
            // Retire Capacitor now so it cannot use or destroy this view again on detach.
            if (!isDestroyed()) bridge.onDestroy();
            bridge = null;
            view.destroy();
        } else {
            closeSignInWindow(view);
        }
        return true;
    }

    private void unavailable() {
        showRetry("Couldn’t open this page. Try again.");
    }

    @Override public void onCreate(Bundle savedInstanceState) {
        SplashScreen splash = SplashScreen.installSplashScreen(this);
        long start = SystemClock.uptimeMillis();
        splash.setKeepOnScreenCondition(() -> !painted && SystemClock.uptimeMillis() - start < 6000);
        config = AppUserAgent.capConfig(this);
        super.onCreate(savedInstanceState);
        if (!webAvailable()) {
            updateWebView();
            return;
        }
        if (getBridge() == null) {
            unavailable();
            return;
        }
        SafeArea.apply(this);
        String site = LeadAlerts.serverUrl(this);
        BundledWeb bundled = BundledWeb.load(this, site);
        DialerWebView webView = (DialerWebView) getBridge().getWebView();
        if (!bundled.on()) {
            unavailable();
            return;
        }
        // The page's ground before it paints follows the phone's light or dark mode.
        webView.setBackgroundColor(ContextCompat.getColor(this, R.color.sx_ground));
        // The page has its own dark design (prefers-color-scheme follows the DayNight theme), so the
        // WebView never darkens it on top (no double darkening on Xiaomi's "dark mode for apps").
        if (WebViewFeature.isFeatureSupported(WebViewFeature.ALGORITHMIC_DARKENING)) {
            WebSettingsCompat.setAlgorithmicDarkeningAllowed(webView.getSettings(), false);
        }
        // Text at its designed size whatever the phone's font size: a text zoom grows the px type but not
        FontScale.apply(webView, getResources().getConfiguration().fontScale, PhoneBridge.HOSTS);
        // window.SXHaptics: one haptics engine for the whole app (owner, 25 Oct 2026). See Haptics.
        Haptics.install(webView, PhoneBridge.HOSTS);
        // Back: through the page's history (it closes sheets and dialogs first); on the first page,
        // the app goes to the background and stays ready, so opening it again is quick. Capacitor's
        // own handler did nothing on the first page.
        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                WebView page = pageFailed ? null : getBridge().getWebView();
                if (!preparing && page != null && page.canGoBack()) page.goBack();
                else moveTaskToBack(true);
            }
        });
        phone = new PhoneBridge(this, webView);
        google = new GoogleSignIn(this, webView);
        updates = new StoreUpdates(this);

        String cleanup = phone.asset("upgrade.js");
        String channel = phone.asset("dialer-channel.js");
        boolean documentStart = WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT);
        if (channel == null) {
            unavailable();
            return;
        }
        LeadDials dials = new LeadDials(this);
        String closedPerson = dials.closedPerson();
        takeOpen(getIntent());
        String pageScript = (documentStart ? "" : channel) + (closedPerson.isEmpty() ? "" :
            "\nObject.defineProperty(window,'sxClosedPerson',{value:" + JSONObject.quote(closedPerson) + "});");
        getBridge()
            .setWebViewClient(
                new BridgeWebViewClient(getBridge()) {
                    @Override
                    public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
                        String url = request.getUrl().toString();
                        if (preparing) {
                            // Only the active preparation document may load.
                            byte[] page = preparation;
                            if (page == null || !request.isForMainFrame() || !url.equals(preparationUrl)
                                    || !"GET".equals(request.getMethod())) return blocked();
                            return new WebResourceResponse("text/html", "UTF-8", 200, "OK",
                                java.util.Collections.singletonMap("Cache-Control", "no-store"),
                                new java.io.ByteArrayInputStream(page));
                        }
                        if (!url.startsWith(site + "/") || reportRequest(request)) return blocked();
                        if (DialerRoutes.auth(url, site)) return super.shouldInterceptRequest(view, request);
                        if (request.isForMainFrame() && !url.equals(site + "/") && DialerRoutes.link(url, site) == null)
                            return blocked();
                        WebResourceResponse local = bundled.serve(request);
                        if (local != null) {
                            if (!pageScript.isEmpty() && DialerRoutes.inlineChannel(url, site, request.isForMainFrame(), local.getMimeType())) {
                                try (java.io.InputStream input = local.getData()) {
                                    String page = DialerRoutes.withChannel(PhoneBridge.read(input), pageScript);
                                    if (page == null) return blocked();
                                    local.setData(new java.io.ByteArrayInputStream(page.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
                                } catch (java.io.IOException error) {
                                    return blocked();
                                }
                            }
                            return local;
                        }
                        // No live fallback for a missing screen, script or stylesheet.
                        String path = request.getUrl().getEncodedPath();
                        if (request.isForMainFrame() || path == null || !path.startsWith("/v1/")
                                || path.startsWith("/v1/telemetry/") || path.contains("/diagnostics")
                                || path.contains("/capture-") || path.contains("/uploads")) return blocked();
                        return super.shouldInterceptRequest(view, request);
                    }

                    @Override
                    public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                        if (preparing || pageFailed) return true;
                        Uri url = request.getUrl();
                        if (!request.isForMainFrame()) return true;
                        if (DialerRoutes.appUpdate(url.toString(), request.hasGesture(), request.isRedirect(), request.getMethod())) {
                            try {
                                startActivity(new Intent(Intent.ACTION_VIEW, url).setPackage("com.android.vending"));
                            } catch (android.content.ActivityNotFoundException | SecurityException unavailable) {
                                android.widget.Toast.makeText(MainActivity.this, "Couldn’t open Google Play.",
                                    android.widget.Toast.LENGTH_SHORT).show();
                            }
                            return true;
                        }
                        if (supportEmail(url)) return true;
                        if (!url.toString().startsWith(site + "/")) return true;
                        if (google.intercept(url, view)) return true;
                        return !DialerRoutes.auth(url.toString(), site) && DialerRoutes.link(url.toString(), site) == null;
                    }

                    @Override
                    public void onPageStarted(WebView view, String url, Bitmap favicon) {
                        if (pageFailed) return;
                        phone.navigate(); // A reload can replace the document without changing its URL.
                        super.onPageStarted(view, url, favicon);
                    }

                    @Override
                    public void onPageCommitVisible(WebView view, String url) {
                        super.onPageCommitVisible(view, url);
                        painted = true;
                        reportFullyDrawn();
                    }

                    @Override public boolean onRenderProcessGone(WebView view, RenderProcessGoneDetail detail) {
                        return rendererGone(view);
                    }

                    @Override public void onReceivedError(WebView view, WebResourceRequest request, WebResourceError error) {
                        if (!request.isForMainFrame()) return;
                        if (preparing && attempt != null) attempt.finish(false);
                        else if (request.getUrl().toString().startsWith(site + "/") && !(site + "/").equals(request.getUrl().toString()))
                            pageUnavailable(view);
                    }

                    @Override public void onReceivedHttpError(WebView view, WebResourceRequest request, WebResourceResponse response) {
                        if (!request.isForMainFrame()) return;
                        if (preparing && attempt != null) attempt.finish(false);
                        else if (request.getUrl().toString().startsWith(site + "/") && !(site + "/").equals(request.getUrl().toString()))
                            pageUnavailable(view);
                    }

                    @Override public void onPageFinished(WebView view, String url) {
                        if (pageFailed) return;
                        super.onPageFinished(view, url);
                        if (preparing || !url.startsWith(site + "/")) return;
                        if ((site + "/").equals(url)) {
                            if (!firstPage) view.loadUrl(site + "/dashboard/");
                            return;
                        }
                        if (firstPage) {
                            view.clearHistory();
                            firstPage = false;
                        }
                        if (documentStart || DialerRoutes.link(url, site) != null) phone.inject(view, url);
                        google.onPageFinished(view, url);
                        pageReady = DialerRoutes.link(url, site) != null;
                        deliverOpen();
                    }
                }
            );
        webView.getSettings().setSupportMultipleWindows(true);
        webView.setWebChromeClient(new BridgeWebChromeClient(getBridge()) {
                @Override
                public boolean onCreateWindow(WebView view, boolean isDialog, boolean isUserGesture, Message resultMsg) {
                    if (pageFailed || !isUserGesture) return false;
                    WebView.WebViewTransport transport = (WebView.WebViewTransport) resultMsg.obj;
                    transport.setWebView(openSignInWindow(view));
                    resultMsg.sendToTarget();
                    return true;
                }

                @Override
                public void onCloseWindow(WebView window) {
                    closeSignInWindow(window);
                }

                @Override
                public boolean onShowFileChooser(WebView view, android.webkit.ValueCallback<Uri[]> callback,
                        android.webkit.WebChromeClient.FileChooserParams params) {
                    callback.onReceiveValue(null);
                    return true;
                }

                @Override
                public void onPermissionRequest(android.webkit.PermissionRequest request) {
                    request.deny();
                }
            }
        );
        long webStart = SystemClock.uptimeMillis();
        attempt = new Preparation(webView, site, cleanup, closedPerson, success -> {
            preparationMillis = SystemClock.uptimeMillis() - webStart;
            boolean closed = success && !closedPerson.isEmpty();
            preparing = false;
            phone.attach(site, documentStart ? channel : null);
            phone.onResume();
            webView.openHome(site + (closed ? "/account-closed/" : "/dashboard/"));
            androidx.core.content.pm.ShortcutManagerCompat.removeAllDynamicShortcuts(this);
            if (!closed) google.take(getIntent());
            webView.postDelayed(updates::start, 4000);
        });
        attempt.start();
        webView.post(() -> SystemBarColors.restore(this));
    }

    // Both origins use empty documents. A later cold start can retire a committed import.
    private final class Preparation {
        private static final String PREVIOUS = "https://salesxray.authorityclosers.com";
        private final DialerWebView web;
        private final String site, script;
        private String person;
        private final java.util.function.Consumer<Boolean> ready;
        private final DialerApplication app = (DialerApplication) getApplication();
        private boolean listening, ended;
        private long deadline;
        private final android.content.SharedPreferences state = getSharedPreferences("sx_local_copies", MODE_PRIVATE);
        private int generation;
        private boolean deferred;
        private final boolean retire = state.contains("previousOrigin") && !app.complete() && new LeadDials(MainActivity.this).closedPerson().isEmpty();

        Preparation(DialerWebView web, String site, String script, String person, java.util.function.Consumer<Boolean> ready) {
            this.web = web;
            this.site = site;
            this.script = script;
            this.person = person;
            this.ready = ready;
        }

        void start() {
            // A deletion confirmed while the app is open starts its own preparation.
            if (app.complete() && person.isEmpty()) {
                finish(true);
                return;
            }
            deadline = app.complete() ? SystemClock.uptimeMillis() + DialerApplication.LIMIT : app.deadline();
            startup.postAtTime(timeout, deadline);
            awaitNative();
        }

        private boolean active() {
            return !ended && !pageFailed && !isDestroyed();
        }

        private void awaitNative() {
            if (!active()) return;
            if (app.deferred() || expired() || script == null) {
                finish(false);
            } else if (!app.finished()) {
                startup.postDelayed(this::awaitNative, 16);
            } else if (!app.ready()) {
                finish(false);
            } else if (!person.isEmpty()) {
                background(() -> {
                    for (String id : person.split(",")) {
                        try { new LeadDials(MainActivity.this).accountClosed(id); }
                        catch (org.json.JSONException error) { throw new IllegalStateException(error); }
                        new LocalCopies(MainActivity.this).eraseOwner(id);
                    }
                }, this::begin);
            } else begin();
        }

        private boolean expired() { return SystemClock.uptimeMillis() >= deadline; }

        private void background(Runnable save, Runnable next) {
            new Thread(() -> {
                try {
                    save.run();
                    startup.post(() -> { if (active()) { if (expired()) finish(false); else next.run(); } });
                } catch (RuntimeException failed) {
                    startup.post(() -> finish(false));
                }
            }, "company-save").start();
        }

        private void begin() {
            run("read", null);
        }

        void finish(boolean success) {
            if (!active()) return;
            ended = true;
            startup.removeCallbacks(timeout);
            generation++;
            if (listening) {
                try { WebViewCompat.removeWebMessageListener(web, "SXUpgrade"); }
                catch (RuntimeException unavailable) { /* Generation already retired. */ }
            }
            preparation = null;
            preparationUrl = null;
            app.result(success);
            ready.accept(success);
        }

        void run(String phase, String payload) {
            if (!active()) return;
            try {
                load(phase, payload);
            } catch (RuntimeException unavailable) {
                finish(false);
            }
        }

        private void load(String phase, String payload) {
            String origin = "install".equals(phase) ? site : PREVIOUS;
            int attempt = ++generation;
            // A note can contain arbitrary markup. It must remain data even inside a script element.
            String input = payload == null ? "null" : JSONObject.quote(payload).replace("<", "\\u003c");
            String html = "<!doctype html><meta name=viewport content='width=device-width'>"
                + "<style>html{color-scheme:light dark}body{font:1rem sans-serif;text-align:center;margin:25vh 24px}"
                + "</style><body>Getting ready…<script>const expiresAt="
                + (System.currentTimeMillis() + deadline - SystemClock.uptimeMillis()) + ",closedPerson="
                + JSONObject.quote(person) + ",retire=" + retire + ",phase=" + JSONObject.quote(phase) + ",previous=JSON.parse(" + input + ");"
                + script + ".then(result=>SXUpgrade.postMessage(JSON.stringify(result)))"
                + ".catch(()=>SXUpgrade.postMessage('failed'))</script>";
            preparation = html.getBytes(java.nio.charset.StandardCharsets.UTF_8);
            preparationUrl = origin + "/";
            WebViewCompat.addWebMessageListener(web, "SXUpgrade", java.util.Collections.singleton(origin),
                (view, message, from, main, reply) -> {
                    if (!main || !preparing || pageFailed || isDestroyed() || attempt != generation
                            || !origin.equals(from.getScheme() + "://" + from.getAuthority())) return;
                    try {
                        String data = message.getData();
                        if (expired() || data == null || !data.startsWith("{")) {
                            finish(false);
                            return;
                        }
                        JSONObject result = new JSONObject(data);
                        WebViewCompat.removeWebMessageListener(web, "SXUpgrade");
                        listening = false;
                        deferred |= result.optBoolean("deferred");
                        int notice = result.optInt("notice") & 15;
                        Runnable next = () -> advance(phase, data, result);
                        if ((notice & ~state.getLong("notice", 0)) != 0) {
                            background(() -> {
                                if (!state.edit().putLong("notice", state.getLong("notice", 0) | notice).commit())
                                    throw new IllegalStateException("notice");
                            }, next);
                        } else next.run();
                    } catch (org.json.JSONException | RuntimeException error) {
                        finish(false);
                    }
                });
            listening = true;
            web.prepare(preparationUrl);
        }

        private void advance(String phase, String data, JSONObject result) {
            if (expired() || deferred) {
                finish(false);
            } else if ("read".equals(phase)) {
                run("install", data);
            } else if (result.optJSONArray("retry") != null) {
                org.json.JSONArray requests = result.optJSONArray("retry");
                background(() -> {
                    LeadDials dials = new LeadDials(MainActivity.this);
                    for (int i = 0; i < requests.length(); i++) {
                        try { dials.accountClosed(requests.optString(i)); }
                        catch (org.json.JSONException error) { throw new IllegalStateException(error); }
                    }
                    person = dials.closedPerson();
                }, this::awaitNative);
            } else if (!result.optBoolean("committed")) {
                finish(false);
            } else if (!state.contains("previousOrigin") || !person.isEmpty()) {
                background(() -> {
                    // Conflicting commands stay isolated at their original addresses.
                    if (result.optInt("conflicts") == 0 && !state.edit().putBoolean("previousOrigin", true).commit())
                        throw new IllegalStateException("import");
                    if (!person.isEmpty() && !new LeadDials(MainActivity.this).finishClosure())
                        throw new IllegalStateException("finish");
                }, () -> finish(true));
            } else finish(true);
        }
    }

    @Override
    public void onConfigurationChanged(@NonNull Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        // Light or dark mode changed (the phone's, or the seller's pick): the ground and the bars
        // take that mode's colours at once, then the page measures and paints them again.
        if (getBridge() != null && getBridge().getWebView() != null) {
            getBridge().getWebView().setBackgroundColor(ContextCompat.getColor(this, R.color.sx_ground));
        }
        SystemBarColors.restore(this);
        if (phone != null) phone.signal("bars");
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        // Capacitor dispatches the initial intent from super.onCreate, before attach.
        if (pageFailed) {
            setIntent(intent);
            return;
        }
        if (phone == null) return;
        phone.signal("launch");
        takeOpen(intent);
        if (preparing) {
            setIntent(intent);
            return;
        }
        google.take(intent);
        deliverOpen();
    }

    @Override protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        if (requestCode == LocalChoice.CREATE) {
            if (phone != null) phone.saveResult(resultCode == RESULT_OK && data != null ? data.getData() : null);
            return;
        }
        super.onActivityResult(requestCode, resultCode, data);
    }

    @Override public void onResume() {
        super.onResume();
        inFront = true;
        if (preparing) return;
        if (phone != null) phone.onResume();
        if (google != null) google.onResume();
        if (updates != null) updates.resume();
    }

    @Override public void onPause() {
        inFront = false;
        super.onPause();
    }

    @Override
    public void onDestroy() {
        startup.removeCallbacks(timeout);
        if (phone != null) phone.close();
        if (updates != null) updates.stop();
        super.onDestroy();
    }

    @Override
    public void onStop() {
        super.onStop();
        if (google != null) google.onStop();
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, @NonNull String[] permissions, @NonNull int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (phone != null) phone.onPermissionResult(requestCode);
    }

    static String storePackage(String provider) {
        // The AOSP system image has no Play listing of its own.
        return provider == null || provider.isEmpty() || "com.android.webview".equals(provider)
            ? "com.google.android.webview" : provider;
    }

    private boolean openListing(String url) {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
            return true;
        } catch (android.content.ActivityNotFoundException | SecurityException unavailable) {
            return false;
        }
    }

    private static boolean reportRequest(WebResourceRequest request) {
        String path = request.getUrl().getPath();
        return path != null && (path.startsWith("/v1/bug-reports")
            || path.endsWith("/phone-log") || path.contains("/phone-log/"));
    }

    private static WebResourceResponse blocked() {
        return new WebResourceResponse("text/plain", "UTF-8", 403, "Unavailable", null, null);
    }

    private boolean supportEmail(Uri uri) {
        if (!"mailto".equals(uri.getScheme()) ||
                !"admin@authorityclosers.com".equals(uri.getSchemeSpecificPart().split("[?]", 2)[0])) return false;
        try {
            startActivity(new Intent(Intent.ACTION_SENDTO, uri));
        } catch (android.content.ActivityNotFoundException ignored) {
            // The help page also displays the address.
        }
        return true;
    }

    private void takeOpen(Intent intent) {
        if (intent == null) return;
        String path = DialerRoutes.alert(intent.getStringExtra(LeadAlerts.EXTRA_OPEN));
        intent.removeExtra(LeadAlerts.EXTRA_OPEN);
        if (Intent.ACTION_VIEW.equals(intent.getAction()) && intent.getData() != null)
            path = DialerRoutes.intentLink(intent.getDataString(), LeadAlerts.serverUrl(this));
        if (path != null) pendingOpen = path;
    }

    private void deliverOpen() {
        if (pendingOpen == null || !pageReady) return;
        String path = pendingOpen;
        pendingOpen = null;
        LeadAlerts.clear(this, Uri.parse("https://x" + path).getQueryParameter("lead"));
        getBridge().getWebView().evaluateJavascript("location.assign(" + JSONObject.quote(path) + ")", null);
    }

    private WebView openSignInWindow(WebView opener) {
        WebView window = new WebView(this);
        WebSettings settings = window.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setUserAgentString(opener.getSettings().getUserAgentString());
        window.setBackgroundColor(Color.TRANSPARENT);
        window.setAlpha(0f);
        window.setWebViewClient(
            new WebViewClient() {
                @Override public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
                    return reportRequest(request) ? blocked() : super.shouldInterceptRequest(view, request);
                }

                @Override public boolean onRenderProcessGone(WebView view, RenderProcessGoneDetail detail) {
                    return rendererGone(view);
                }

                @Override
                public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                    return routeSignInWindow(view, request.getUrl());
                }

                @Override
                public void onPageStarted(WebView view, String url, Bitmap favicon) {
                    super.onPageStarted(view, url, favicon);
                    if (routeSignInWindow(view, Uri.parse(url))) view.stopLoading();
                }
            }
        );
        ((ViewGroup) opener.getParent()).addView(window, new ViewGroup.LayoutParams(1, 1));
        return window;
    }

    /** True when the sign-in window must not load this URL itself. */
    private boolean routeSignInWindow(WebView window, Uri url) {
        if (pageFailed) return true;
        if (url == null || "about".equals(url.getScheme())) return false;
        String site = LeadAlerts.serverUrl(this);
        if (url.toString().startsWith(site + "/") && google.intercept(url, window)) return true;
        if (DialerRoutes.auth(url.toString(), site)) return false;
        window.post(() -> closeSignInWindow(window));
        if (DialerRoutes.link(url.toString(), site) != null) getBridge().getWebView().loadUrl(url.toString());
        else supportEmail(url);
        return true;
    }

    private void closeSignInWindow(WebView window) {
        if (window.getParent() == null) return;
        ((ViewGroup) window.getParent()).removeView(window);
        if (google != null) google.signInWindowClosed(window);
        window.destroy();
    }
}
