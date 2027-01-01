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
    private android.view.View delayPage;
    private volatile String preparationUrl;
    private volatile byte[] preparation;
    private final Runnable timeout = () -> {
        if (!preparing || pageFailed || isDestroyed() || delayPage != null) return;
        delayPage = getLayoutInflater().inflate(R.layout.dialer_webview_update, null);
        delayPage.setClickable(true);
        delayPage.findViewById(R.id.webview_store).setVisibility(android.view.View.GONE);
        ((android.widget.TextView) delayPage.findViewById(R.id.webview_message))
            .setText("This is taking longer than usual. You can wait or try again.");
        delayPage.findViewById(R.id.webview_retry).setOnClickListener(v -> {
            pageFailed = true;
            recreate();
        });
        addContentView(delayPage, new ViewGroup.LayoutParams(-1, -1));
        painted = true;
    };

    private void stopTimer() {
        startup.removeCallbacks(timeout);
        if (delayPage != null && delayPage.getParent() instanceof ViewGroup)
            ((ViewGroup) delayPage.getParent()).removeView(delayPage);
        delayPage = null;
    }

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
        if (((DialerApplication) getApplication()).ready() && config != null && webAvailable()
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
        findViewById(R.id.webview_retry).setOnClickListener(button -> {
            if (((DialerApplication) getApplication()).ready()) {
                recreate();
            } else {
                // A failed preferences commit can leave unsaved changes in memory.
                startActivity(Intent.makeRestartActivityTask(getComponentName()));
                android.os.Process.killProcess(android.os.Process.myPid());
            }
        });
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
        showRetry("Couldn’t finish updating this phone. Check available storage and try again.");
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
        if (cleanup == null || channel == null) {
            unavailable();
            return;
        }
        LeadDials dials = new LeadDials(this);
        String closedPerson = dials.closedPerson();
        if (!closedPerson.isEmpty()) {
            try {
                new LocalCopies(this).eraseOwner(closedPerson);
            } catch (RuntimeException unavailable) {
                unavailable();
                return;
            }
        }
        if (closedPerson.isEmpty()) takeOpen(getIntent());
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
                            if (!documentStart && DialerRoutes.inlineChannel(url, site, request.isForMainFrame(), local.getMimeType())) {
                                try (java.io.InputStream input = local.getData()) {
                                    String page = DialerRoutes.withChannel(PhoneBridge.read(input), channel);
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
                        if (request.isForMainFrame()) pageUnavailable(view);
                    }

                    @Override public void onReceivedHttpError(WebView view, WebResourceRequest request, WebResourceResponse response) {
                        if (request.isForMainFrame()) pageUnavailable(view);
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
        startup.postDelayed(timeout, 15_000);
        new Preparation(webView, site, cleanup, closedPerson, () -> {
            if (!closedPerson.isEmpty() && !dials.finishClosure()) {
                unavailable();
                return;
            }
            preparing = false;
            phone.attach(site, documentStart ? channel : null);
            phone.onResume();
            webView.openHome(site + (closedPerson.isEmpty() ? "/dashboard/" : "/account-closed/"));
            androidx.core.content.pm.ShortcutManagerCompat.removeAllDynamicShortcuts(this);
            if (closedPerson.isEmpty()) google.take(getIntent());
            webView.postDelayed(updates::start, 4000);
        }).start();
        webView.post(() -> SystemBarColors.restore(this));
    }

    // Read the earlier origin without its page code. Only after a durable import
    // can a second, empty document at that origin retire the original queue.
    private final class Preparation {
        private static final String PREVIOUS = "https://salesxray.authorityclosers.com";
        private final DialerWebView web;
        private final String site, script, person;
        private final Runnable ready;
        private final android.content.SharedPreferences state = getSharedPreferences("sx_local_copies", MODE_PRIVATE);
        private int generation;
        private boolean clear, deferred;

        Preparation(DialerWebView web, String site, String script, String person, Runnable ready) {
            this.web = web;
            this.site = site;
            this.script = script;
            this.person = person;
            this.ready = ready;
        }

        void start() {
            run(state.contains("previousOrigin") ? "install" : "read", null);
        }

        void run(String phase, String payload) {
            String origin = "install".equals(phase) ? site : PREVIOUS;
            int attempt = ++generation;
            // A note can contain arbitrary markup. It must remain data even inside a script element.
            String input = payload == null ? "null" : JSONObject.quote(payload).replace("<", "\\u003c");
            String html = "<!doctype html><meta name=viewport content='width=device-width'>"
                + "<style>html{color-scheme:light dark}body{font:1rem sans-serif;text-align:center;margin:25vh 24px}"
                + "button{font:inherit;min-height:48px}</style><body>Getting ready…<script>"
                + "function prepare(){document.body.textContent='Getting ready…';const closedPerson="
                + JSONObject.quote(person) + ",phase=" + JSONObject.quote(phase) + ",previous=JSON.parse(" + input + ");"
                + script + ".then(result=>SXUpgrade.postMessage(JSON.stringify(result))).catch(()=>{"
                + "SXUpgrade.postMessage('failed');document.body.innerHTML='<p>Couldn’t finish updating this phone. Check available storage.</p>"
                + "<button onclick=retry()>Try again</button>'})}"
                + "function retry(){SXUpgrade.postMessage('retry');prepare()}prepare()</script>";
            preparation = html.getBytes(java.nio.charset.StandardCharsets.UTF_8);
            preparationUrl = origin + "/";
            WebViewCompat.addWebMessageListener(web, "SXUpgrade", java.util.Collections.singleton(origin),
                (view, message, from, main, reply) -> {
                    if (!main || !preparing || pageFailed || isDestroyed() || attempt != generation
                            || !origin.equals(from.getScheme() + "://" + from.getAuthority())) return;
                    String data = message.getData();
                    if ("failed".equals(data)) { stopTimer(); return; }
                    if ("retry".equals(data)) { stopTimer(); startup.postDelayed(timeout, 15_000); return; }
                    if (data == null || !data.startsWith("{")) return;
                    try {
                        JSONObject result = new JSONObject(data);
                        WebViewCompat.removeWebMessageListener(web, "SXUpgrade");
                        deferred |= result.optBoolean("deferred");
                        int notice = result.optInt("notice") & 7;
                        if (notice != 0 && !state.contains("noticeSeen") && !state.edit()
                                .putLong("notice", state.getLong("notice", 0) | notice).commit()) {
                            unavailable();
                            return;
                        }
                        if ("read".equals(phase)) {
                            clear = result.optBoolean("clear");
                            run("install", data);
                            return;
                        }
                        if ("install".equals(phase) && clear && result.optBoolean("committed")) {
                            run("clear", null);
                            return;
                        }
                        if (!deferred && !state.contains("previousOrigin") && !state.edit().putBoolean("previousOrigin", true).commit()) {
                            unavailable();
                            return;
                        }
                        stopTimer();
                        preparation = null;
                        preparationUrl = null;
                        ready.run();
                    } catch (org.json.JSONException error) {
                        unavailable();
                    }
                });
            web.prepare(preparationUrl);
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
