package com.authorityclosers.salesxray;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.os.Build;
import android.provider.CallLog;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;
import org.json.JSONObject;

/** On-device support check, restricted to the last lead call. No numbers or diagnostics are uploaded. */
final class CallCheck {
    private CallCheck() {}

    static JSONObject read(Context context) throws Exception {
        JSONObject result = new JSONObject().put("maker", Build.MANUFACTURER).put("model", Build.MODEL)
            .put("android", Build.VERSION.SDK_INT).put("state", "needs_access");
        if (!CallLogSync.isOn(context) || ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CALL_LOG)
            != PackageManager.PERMISSION_GRANTED) return result;
        JSONObject call = new JSONObject(context.getSharedPreferences(CallTracker.PREFS, Context.MODE_PRIVATE).getString("last", "{}"));
        long started = call.optLong("startedMs");
        long cutoff = CallLogSync.status(context).optLong("fromMs");
        if (started <= 0 || started < cutoff) return result.put("state", "needs_test_call");
        result.put("state", "waiting_for_log");
        String[] columns = { CallLog.Calls.NUMBER, CallLog.Calls.TYPE, CallLog.Calls.DURATION };
        try (Cursor cursor = context.getContentResolver().query(CallLog.Calls.CONTENT_URI, columns,
            CallLog.Calls.DATE + " >= ? AND " + CallLog.Calls.DATE + " <= ?",
            new String[] { String.valueOf(started - CallLogRules.IN_APP_BEFORE_MS), String.valueOf(started + CallLogRules.IN_APP_AFTER_MS) },
            CallLog.Calls.DATE + " ASC")) {
            int matches = 0;
            while (cursor != null && cursor.moveToNext()) {
                if (!CaptureRules.samePhone(call.optString("number"), cursor.getString(0))) continue;
                matches++;
                int type = cursor.getInt(1);
                long seconds = cursor.getLong(2);
                // The test call is placed from the app; rawType keeps the OEM's own code for the report.
                int kind = CallLogRules.normalType(type, seconds, true);
                result.put("rawType", type).put("seconds", seconds)
                    .put("answered", (kind == CallLogRules.INCOMING || kind == CallLogRules.OUTGOING) && seconds > 0)
                    .put("state", CallLogRules.direction(kind) == null ? "not_confirmed" : "found");
            }
            if (matches > 1) {
                result.put("state", "ambiguous");
                result.remove("rawType");
                return ambiguous(result);
            }
        }
        return result;
    }

    private static JSONObject ambiguous(JSONObject result) {
        result.remove("seconds");
        result.remove("answered");
        return result;
    }

    static void show(AppCompatActivity activity, JSONObject check, Runnable again) {
        String state = check.optString("state");
        String text = check.optString("maker") + " " + check.optString("model") + " · Android API " + check.optInt("android") + "\n\n";
        switch (state) {
            case "found":
            case "not_confirmed":
                text += "OEM call type: " + check.optInt("rawType") + "\nTalk time: " + check.optLong("seconds") + " seconds\n" +
                    ("not_confirmed".equals(state) ? "Not confirmed: this phone wrote an unrecognised call type." :
                        check.optBoolean("answered") ? "Answered" : "Not connected");
                break;
            case "needs_access": text += "Enable work-call logging in Phone setup and allow call history, then check again."; break;
            case "ambiguous": text += "More than one call fits. Make a new test call to a lead, then check again."; break;
            default: text += "Call a test lead from Sales X-Ray, talk for 10 seconds and hang up. Then tap Check again. The phone may take a moment to save its log.";
        }
        new AlertDialog.Builder(activity).setTitle("Check call tracking").setMessage(text)
            .setNegativeButton("Close", null).setPositiveButton("Check again", (dialog, which) -> again.run()).show();
    }
}
