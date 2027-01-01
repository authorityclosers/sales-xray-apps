package com.authorityclosers.salesxray;

import android.content.Context;
import android.util.Base64;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import org.json.JSONObject;

/** A confirmation is valid only for the same WebView cookies, origin and seller. */
final class CompanySession {
    final String scope, base, name, token;
    private final Context context;

    private CompanySession(Context c, String scope, String name, String token) {
        context = c.getApplicationContext();
        this.scope = scope;
        this.base = LeadAlerts.serverUrl(c);
        this.name = name;
        this.token = token;
    }

    static String token(Context c) {
        String cookies = PhoneEnvironment.cookies(c);
        if (cookies == null || cookies.isEmpty()) return "";
        try {
            return Base64.encodeToString(MessageDigest.getInstance("SHA-256")
                .digest(cookies.getBytes(StandardCharsets.UTF_8)), Base64.NO_WRAP);
        } catch (java.security.NoSuchAlgorithmException unavailable) { return ""; }
    }

    static CompanySession verify(Context c, boolean needName) throws Exception {
        String token = token(c);
        long epoch = CallLogSync.epoch(c);
        try {
            if (token.isEmpty()) throw new CaptureApi.Failure(401);
            CallLogSync.observeCookies(c, token);
            epoch = CallLogSync.epoch(c);
            CallLogSync.Response response = PhoneEnvironment.source(c).book();
            if (response.code != 200) throw new CaptureApi.Failure(response.code);
            JSONObject book = new JSONObject(response.body);
            String scope = CaptureRules.identity(book);
            if (scope.isEmpty()) throw new CaptureApi.Failure(403);
            String name = needName ? CompanyConsent.company(PhoneEnvironment.directory(c), book.getString("tenant_id")) : "";
            CompanySession session = new CompanySession(c, scope, name, token);
            if (!session.current() || epoch != CallLogSync.epoch(c)) throw new IOException("session_changed");
            CallLogSync.verifiedSeller(c, scope);
            if (needName && name.isEmpty()) throw new IOException("organisation_required");
            return session;
        } catch (CaptureApi.Failure failure) {
            if (failure.code == 401 || failure.code == 403 || failure.code == 409)
                CallLogSync.close(c, epoch, failure.code == 401 ? "signed_out" : "other_company");
            throw failure;
        } finally { CallLogSync.observeCookies(c, token(c)); }
    }

    boolean current() { return !token.isEmpty() && token.equals(token(context)); }
}
