package com.authorityclosers.salesxray;

import android.content.Context;
import android.webkit.CookieManager;
import org.json.JSONObject;

/** Device boundaries shared by the settings page, the worker and the change job. */
final class PhoneEnvironment {
    static boolean saveStop(android.content.SharedPreferences.Editor edit) { return edit.commit(); }
    static String cookies(Context c) {
        String origin = LeadAlerts.serverUrl(c);
        return origin == null ? null : CookieManager.getInstance().getCookie(origin);
    }
    static CallLogSource source(Context c) { return new CallLogSource(c); }
    static JSONObject directory(Context c) throws Exception {
        return new CaptureApi(c).json("GET", "/v1/me/sales-xray-workspaces", null, null, false);
    }
}
