package com.authorityclosers.salesxray;

import android.content.Context;
import android.webkit.CookieManager;
import java.io.IOException;
import org.json.JSONObject;

/** A fresh company book and its selected workspace from the configured server. */
final class CompanySession {
    final String scope, base, name;
    private final String cookies;

    private CompanySession(String scope, String base, String name, String cookies) {
        this.scope = scope;
        this.base = base;
        this.name = name;
        this.cookies = cookies;
    }

    static CompanySession verify(Context c, boolean needName) throws Exception {
        CaptureApi api = new CaptureApi(c);
        String cookies = CookieManager.getInstance().getCookie(api.base);
        if (cookies == null || cookies.isEmpty()) throw new IOException("signed_out");
        JSONObject book = api.book();
        String scope = CaptureRules.identity(book);
        if (scope.isEmpty()) throw new IOException("organisation_required");
        if (!cookies.equals(CookieManager.getInstance().getCookie(api.base))) throw new IOException("session_changed");
        CallLogSync.verifiedSeller(c, scope);
        String name = needName ? CompanyConsent.company(
            api.json("GET", "/v1/me/sales-xray-workspaces", null, null, false), book.getString("tenant_id")) : "";
        CompanySession session = new CompanySession(scope, api.base, name, cookies);
        if ((needName && name.isEmpty()) || !session.current()) throw new IOException("session_changed");
        return session;
    }

    boolean current() { return cookies.equals(CookieManager.getInstance().getCookie(base)); }
}
