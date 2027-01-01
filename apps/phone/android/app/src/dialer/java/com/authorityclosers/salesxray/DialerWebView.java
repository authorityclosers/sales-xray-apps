package com.authorityclosers.salesxray;

import android.content.Context;
import android.util.AttributeSet;
import com.getcapacitor.CapacitorWebView;

/** Capacitor calls loadUrl from its constructor, before we can install our client. */
public final class DialerWebView extends CapacitorWebView {
    private boolean ready;

    public DialerWebView(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    @Override public void loadUrl(String url) {
        if (ready) super.loadUrl(url);
    }

    void prepare(String origin) {
        super.loadUrl(origin);
    }

    void openHome(String home) {
        ready = true;
        loadUrl(home);
    }
}
