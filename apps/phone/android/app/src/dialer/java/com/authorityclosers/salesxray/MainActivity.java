package com.authorityclosers.salesxray;

import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.net.Uri;
import android.os.Bundle;
import android.os.Message;
import android.os.SystemClock;
import android.view.ViewGroup;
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
    private ConnectFlow connect;
    private StoreUpdates updates;
    private String pendingOpen;
    private boolean pageReady;
    private boolean painted;
    private boolean firstPage = true;
    private volatile boolean preparing = true;

    @Override protected void load() {
        if (((DialerApplication) getApplication()).ready() && config != null
                && findViewById(com.getcapacitor.android.R.id.webview) instanceof DialerWebView) super.load();
    }

    private void unavailable() {
        android.widget.TextView hint = new android.widget.TextView(this);
        hint.setText("Couldn’t finish updating this phone. Check available storage and restart the app.");
        hint.setGravity(android.view.Gravity.CENTER);
        setContentView(hint);
        painted = true;
    }

    @Override public void onCreate(Bundle savedInstanceState) {
        SplashScreen splash = SplashScreen.installSplashScreen(this);
        long start = SystemClock.uptimeMillis();
        splash.setKeepOnScreenCondition(() -> !painted && SystemClock.uptimeMillis() - start < 6000);
        config = AppUserAgent.capConfig(this);
        super.onCreate(savedInstanceState);
        if (getBridge() == null) {
            unavailable();
            return;
        }
        SafeArea.apply(this);
        String site = LeadAlerts.serverUrl(this);
        BundledWeb bundled = BundledWeb.load(this, site);
        DialerWebView webView = (DialerWebView) getBridge().getWebView();
        if (!bundled.on() || !WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) {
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
                WebView page = getBridge().getWebView();
                if (page.canGoBack()) page.goBack();
                else moveTaskToBack(true);
            }
        });
        connect = new ConnectFlow(this, webView);
        phone = new PhoneBridge(this, webView, connect);
        google = new GoogleSignIn(this, webView);
        updates = new StoreUpdates(this);

        takeOpen(getIntent());
        getBridge()
            .setWebViewClient(
                new BridgeWebViewClient(getBridge()) {
                    @Override
                    public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
                        if (preparing) return new WebResourceResponse("text/plain", "UTF-8", null);
                        WebResourceResponse local = bundled.serve(request);
                        return local != null ? local : super.shouldInterceptRequest(view, request);
                    }

                    @Override
                    public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                        if (preparing) return true;
                        if (request.isForMainFrame() && google.intercept(request.getUrl(), view)) return true;
                        return super.shouldOverrideUrlLoading(view, request);
                    }

                    @Override
                    public void onPageCommitVisible(WebView view, String url) {
                        super.onPageCommitVisible(view, url);
                        painted = true;
                        reportFullyDrawn();
                    }

                    @Override public void onPageFinished(WebView view, String url) {
                        super.onPageFinished(view, url);
                        if (preparing || (site + "/").equals(url)) return;
                        if (firstPage) {
                            view.clearHistory();
                            firstPage = false;
                        }
                        phone.inject(view, url);
                        google.onPageFinished(view, url);
                        Uri page = Uri.parse(url);
                        pageReady = "https".equals(page.getScheme()) && PhoneBridge.HOSTS.contains(page.getHost());
                        deliverOpen();
                    }
                }
            );
        webView.getSettings().setSupportMultipleWindows(true);
        webView.setWebChromeClient(new BridgeWebChromeClient(getBridge()) {
                @Override
                public boolean onCreateWindow(WebView view, boolean isDialog, boolean isUserGesture, Message resultMsg) {
                    if (!isUserGesture) return false;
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
                public void onPermissionRequest(android.webkit.PermissionRequest request) {
                    request.deny();
                }
            }
        );
        String cleanup = phone.asset("upgrade.js");
        if (cleanup == null) {
            unavailable();
            return;
        }
        WebViewCompat.addWebMessageListener(webView, "SXUpgrade", java.util.Collections.singleton(site),
            (view, message, origin, main, reply) -> {
                if (!preparing || !main || !"complete".equals(message.getData())) return;
                WebViewCompat.removeWebMessageListener(webView, "SXUpgrade");
                preparing = false;
                phone.attach();
                phone.onResume();
                webView.openHome(site + "/dashboard/");
                AppShortcuts.publish(this);
                google.take(getIntent());
                webView.postDelayed(updates::start, 4000);
            });
        String html = "<!doctype html><meta name=viewport content='width=device-width'><body><script>"
            + "function prepare(){" + cleanup + ".then(()=>SXUpgrade.postMessage('complete')).catch(()=>{"
            + "document.body.innerHTML='<p>Couldn’t finish updating this phone. Check available storage.</p>"
            + "<button onclick=prepare()>Try again</button>'})}prepare()</script>";
        webView.loadDataWithBaseURL(site + "/", html, "text/html", "utf-8", null);
        webView.post(() -> SystemBarColors.restore(this));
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

    /** Screens an alert or a long-press shortcut may open: Leads, Calls, Chats and Home. */
    static boolean opensInApp(String path) {
        for (String start : new String[] { "/leads", "/analysis/calls", "/chats", "/dashboard", "/settings" }) {
            if (path.equals(start) || path.startsWith(start + "/") || path.startsWith(start + "#") || path.startsWith(start + "?")) return true;
        }
        return false;
    }

    private void takeOpen(Intent intent) {
        if (intent == null) return;
        String path = intent.getStringExtra(LeadAlerts.EXTRA_OPEN);
        intent.removeExtra(LeadAlerts.EXTRA_OPEN);
        if (Intent.ACTION_VIEW.equals(intent.getAction()) && intent.getData() != null) {
            String linked = AppLinkRules.path(intent.getData().toString(), LeadAlerts.serverUrl(this));
            if (linked != null) pendingOpen = linked;
        }
        if (path != null && (opensInApp(path) || ReviewAlertRules.isPath(path))) pendingOpen = path;
    }

    /** Opens the alert's lead or Report in the page (a fresh mark each time, so the same one opens again). */
    private void deliverOpen() {
        if (pendingOpen == null || !pageReady) return;
        // A plain anchor (#calls-setup) is a place on the page, not a list of marks: it stays as it is.
        int hash = pendingOpen.indexOf('#');
        String path = hash >= 0 && !pendingOpen.substring(hash).contains("=") ? pendingOpen
            : pendingOpen + (hash >= 0 ? "&" : "#") + "n=" + System.currentTimeMillis();
        pendingOpen = null;
        Uri parsed = Uri.parse("https://x" + path.replace('#', '?'));
        if (ReviewAlertRules.isPath(path)) ReviewAlerts.clear(this);
        else LeadAlerts.clear(this, parsed.getQueryParameter("lead"));
        getBridge().getWebView().evaluateJavascript("location.assign(" + JSONObject.quote(path) + ")", null);
    }

    /**
     * A window the page opened (window.open). It stays invisible: it only hosts
     * Google sign-in's start, which goes to a Custom Tab, and its /auth/complete,
     * which messages the page. Any other page it tries to show goes to the app
     * (Sales Xray) or the browser (anything else).
     */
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
        if (url == null || "about".equals(url.getScheme())) return false;
        if (google.intercept(url, window)) return true;
        if (GoogleSignIn.staysInSignInWindow(url)) return false;
        window.post(() -> closeSignInWindow(window));
        if ("https".equals(url.getScheme()) && PhoneBridge.HOSTS.contains(url.getHost())) {
            getBridge().getWebView().loadUrl(url.toString());
        } else {
            try {
                startActivity(new Intent(Intent.ACTION_VIEW, url));
            } catch (ActivityNotFoundException ignored) {
                // Nothing on the phone opens it; the page stays as it is.
            }
        }
        return true;
    }

    private void closeSignInWindow(WebView window) {
        if (window.getParent() == null) return;
        ((ViewGroup) window.getParent()).removeView(window);
        google.signInWindowClosed(window);
        window.destroy();
    }
}
