package com.authorityclosers.salesxray;

import android.app.ActivityManager;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.PowerManager;
import androidx.core.app.NotificationCompat;
import org.json.JSONException;
import org.json.JSONObject;

/** Public v1 state is intentionally small. Transient reasons stay on this phone. */
final class CallLogHealth {
    static final String CHECKED = "last_checked_at";
    static final String LOGGED = "last_logged_at";
    private static final String NOTICE = "call_log_notice";
    private static final String CHANNEL = "lead_call_status";
    private static final int ID = 7630;
    private static String lastEvent;

    static String state(boolean supported, boolean enabled, boolean permission, String reason) {
        if (!supported) return "unsupported";
        if (!enabled) return "off";
        if (!permission || "no_access".equals(reason)) return "paused_permission";
        if ("signed_out".equals(reason)) return "paused_signed_out";
        if ("other_company".equals(reason) || "refused".equals(reason)) return "paused_other_company";
        return "on";
    }

    static boolean limited(Context c) {
        ActivityManager activity = c.getSystemService(ActivityManager.class);
        PowerManager power = c.getSystemService(PowerManager.class);
        return (Build.VERSION.SDK_INT >= 28 && activity != null && activity.isBackgroundRestricted())
            || (power != null && power.isPowerSaveMode());
    }

    static JSONObject read(Context c) {
        SharedPreferences p = CallLogSync.prefs(c);
        JSONObject status = CallLogSync.status(c);
        boolean on = status.optBoolean("on");
        String state = state(status.optBoolean("supported"), on, status.optBoolean("historyAccess"), status.optString("state"));
        JSONObject result = new JSONObject();
        try {
            result.put("v", 1).put("state", state)
                .put("lastCheckedAt", p.contains(CHECKED) ? p.getLong(CHECKED, 0) : JSONObject.NULL)
                .put("lastLoggedAt", p.contains(LOGGED) ? p.getLong(LOGGED, 0) : JSONObject.NULL)
                .put("waiting", status.optInt("pending"))
                // Before access the page has only the consent step. No line is eligible until discovery.
                .put("sim", on ? p.getString(WorkSim.MODE, "ask") : "single")
                .put("sims", on ? status.getJSONArray("sims") : new org.json.JSONArray());
        } catch (JSONException ignored) {}
        return result;
    }

    /** Account and usage metadata stay native. An unverified page sees no prior account's history. */
    static JSONObject page(Context c, String verified, boolean health) {
        return page(c, verified, health, "signed_out");
    }

    static JSONObject page(Context c, String verified, boolean health, String unavailable) {
        if (BuildConfig.DIRECT) return health ? read(c) : CallLogSync.status(c);
        SharedPreferences p = CallLogSync.prefs(c);
        boolean on = CallLogSync.isOn(c);
        boolean own = on && !verified.isEmpty() && verified.equals(p.getString("workspace_identity", ""));
        JSONObject result = own ? (health ? read(c) : CallLogSync.status(c)) : new JSONObject();
        try {
            result.put("sims", new org.json.JSONArray());
            if (!health) result.put("sim", "");
            if (!own) {
                String reason = !on ? "off" : verified.isEmpty() ? unavailable : "other_company";
                if (health) result.put("v", 1).put("state", state(CallLogSync.supported(c), on, true, reason))
                    .put("lastCheckedAt", JSONObject.NULL).put("lastLoggedAt", JSONObject.NULL).put("waiting", 0).put("sim", "single");
                else result.put("on", on).put("supported", CallLogSync.supported(c)).put("access", CallLogSync.hasAccess(c))
                    .put("state", reason).put("message", message(reason)).put("pending", 0)
                    .put("lastLogged", 0).put("lastSyncMs", JSONObject.NULL);
            }
        } catch (JSONException ignored) {}
        return result;
    }

    static JSONObject heartbeat(JSONObject health, String version) throws JSONException {
        return new JSONObject().put("state", health.getString("state"))
            .put("lastCheckedAt", health.get("lastCheckedAt")).put("waiting", health.getInt("waiting"))
            .put("appVersion", version);
    }

    static String message(String reason) {
        switch (reason) {
            case "signed_out": return "Sign in again to log your waiting calls.";
            case "no_access": return "Allow call history again to log your waiting calls.";
            case "refused":
            case "other_company": return "Return to your company to log your waiting calls.";
            case "offline": return "Your calls will sync when you’re back online.";
            case "server":
            case "error": return "Couldn’t check calls. We’ll try again automatically.";
            case "clock": return "Check the phone date and time, then set up call logging again.";
            case "battery": return "Battery limits may delay calls. Open the app to check now.";
            case "updated": return "App updated. Checking for calls you missed.";
            case "restarted": return "Phone restarted. Checking for calls you missed.";
            case "choose_sim": return "Make a call on your work SIM, then choose the most recently used line.";
            default: return "";
        }
    }

    static synchronized void publish(Context c) {
        SharedPreferences p = CallLogSync.prefs(c);
        JSONObject health = read(c);
        String reason = !CallLogSync.isOn(c) ? "off" : !CallLogSync.hasHistoryAccess(c) ? "no_access" : p.getString("state", "");
        String text = message(reason);
        if (!BuildConfig.DIRECT) health.remove("sims");
        String snapshot = health.toString() + reason;
        if (!snapshot.equals(lastEvent)) {
            lastEvent = snapshot;
            PhoneBridge.healthChanged(health, reason, text);
        }
        NotificationManager manager = c.getSystemService(NotificationManager.class);
        if (manager == null) return;
        if (text.isEmpty()) {
            if ("off".equals(reason) || p.contains(NOTICE)) {
                manager.cancel(ID);
                p.edit().remove(NOTICE).apply();
            }
            return;
        }
        if (reason.equals(p.getString(NOTICE, "")) || !PhoneSetup.notificationsAllowed(c)) return;
        try {
            if (Build.VERSION.SDK_INT >= 26) {
                manager.createNotificationChannel(new NotificationChannel(CHANNEL, "Call logging", NotificationManager.IMPORTANCE_DEFAULT));
                if (manager.getNotificationChannel(CHANNEL).getImportance() == NotificationManager.IMPORTANCE_NONE) return;
            }
            PendingIntent open = PendingIntent.getActivity(c, ID, new Intent(c, MainActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
            manager.notify(ID, new NotificationCompat.Builder(c, CHANNEL).setSmallIcon(R.drawable.ic_stat_sx)
                .setContentTitle("Calls with leads").setContentText(text).setStyle(new NotificationCompat.BigTextStyle().bigText(text))
                .setContentIntent(open).setAutoCancel(true).setOnlyAlertOnce(true).build());
            p.edit().putString(NOTICE, reason).apply();
        } catch (SecurityException disabled) { /* The page remains available. */ }
    }
}
