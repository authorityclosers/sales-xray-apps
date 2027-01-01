package com.authorityclosers.salesxray;

import android.content.Context;
import org.json.JSONArray;
import org.json.JSONObject;

/** The isolated emulator has no network account. Real workers run against these same boundaries. */
final class PhoneEnvironment {
    static volatile String session = "first";
    static volatile CallLogSource endpoint;
    static volatile boolean refuseStop;
    static boolean saveStop(android.content.SharedPreferences.Editor edit) {
        return !refuseStop && edit.commit();
    }
    static String cookies(Context c) { return session; }
    static CallLogSource source(Context c) {
        CallLogSource active = endpoint;
        if (active != null) return active;
        return new CallLogSource(c) {
            @Override CallLogSync.Response book() { return new CallLogSync.Response(0, null); }
            @Override CallLogSync.Response post(String path, String body, String scope) {
                throw new AssertionError("Missing journey endpoint");
            }
        };
    }
    static JSONObject directory(Context c) throws Exception {
        JSONObject item = new JSONObject().put("kind", "organisation").put("sales_xray_enabled", true)
            .put("name", "Team").put("tenant_id", "workspace");
        return new JSONObject().put("workspaces", new JSONArray().put(item)).put("selected_tenant_id", "workspace");
    }
}
