package com.authorityclosers.salesxray;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.SystemClock;
import android.provider.Settings;
import java.util.UUID;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** Main thread only. Persist the lead before leaving. Never persist the dialled number. */
final class LeadDials {
    private final SharedPreferences prefs;
    private final Context context;

    LeadDials(Context context) {
        this.context = context.getApplicationContext();
        prefs = context.getSharedPreferences("sx_lead_dials", Context.MODE_PRIVATE);
    }

    private int boot() {
        return Settings.Global.getInt(context.getContentResolver(), Settings.Global.BOOT_COUNT, -1);
    }

    private JSONArray read() throws JSONException {
        return new JSONArray(prefs.getString("rows", "[]"));
    }

    private void write(JSONArray rows) {
        if (!prefs.edit().putString("rows", rows.toString()).commit()) throw new IllegalStateException("dial_write");
    }

    static boolean scoped(String identity) {
        return identity.matches("[^:\\s]+:[^:\\s]+");
    }

    static JSONObject start(String identity, String lead, String id, long at) throws JSONException {
        return new JSONObject().put("identity", identity).put("leadId", lead)
            .put("appCallId", id).put("startedMs", at);
    }

    void open(Activity activity, JSONObject args) throws JSONException {
        String scope = args.optString("identity");
        String lead = args.optString("leadId");
        String number = args.optString("number").replaceAll("[ ()-]", "");
        if (!scoped(scope) || lead.isEmpty() || !number.matches("[+]?[0-9]{6,20}"))
            throw new IllegalArgumentException("invalid_dial");
        JSONArray rows = read();
        String id = UUID.randomUUID().toString();
        rows.put(start(scope, lead, id, System.currentTimeMillis())
            .put("boot", boot()).put("tick", SystemClock.elapsedRealtime()));
        write(rows);
        try {
            activity.startActivity(new Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", number, null)));
        } catch (RuntimeException error) {
            forget(scope, lead, id);
            throw error;
        }
    }

    void returned() {
        try {
            JSONArray rows = read();
            boolean changed = false;
            for (int i = 0; i < rows.length(); i++) {
                JSONObject row = rows.getJSONObject(i);
                if (row.has("endedMs")) continue;
                long start = row.getLong("startedMs");
                int boot = boot();
                long elapsed = SystemClock.elapsedRealtime() - row.optLong("tick", Long.MAX_VALUE);
                boolean timed = boot >= 0 && row.optInt("boot", -1) == boot && elapsed >= 0;
                row.remove("tick");
                row.remove("boot");
                row.put("endedMs", start + (timed ? elapsed : 0))
                    .put("confirmation", timed ? "dialer" : "lead_start")
                    .put("connected", JSONObject.NULL).put("durationSeconds", JSONObject.NULL)
                    .put("result", "unknown").put("final", true);
                changed = true;
            }
            if (changed) write(rows);
        } catch (JSONException invalid) {
            throw new IllegalStateException("invalid_dial_store", invalid);
        }
    }

    JSONArray pending(String identity) throws JSONException {
        JSONArray out = new JSONArray();
        if (!scoped(identity)) return out;
        JSONArray rows = read();
        for (int i = 0; i < rows.length(); i++) {
            JSONObject row = rows.getJSONObject(i);
            if (identity.equals(row.optString("identity")) && row.has("endedMs")) out.put(row);
        }
        return out;
    }

    Object last(String identity, String lead) throws JSONException {
        JSONArray rows = pending(identity);
        for (int i = 0; i < rows.length(); i++) {
            JSONObject row = rows.getJSONObject(i);
            if (lead.equals(row.optString("leadId"))) return row;
        }
        return JSONObject.NULL;
    }

    void forget(String identity, String lead, String id) throws JSONException {
        JSONArray rows = read();
        for (int i = 0; i < rows.length(); i++) {
            JSONObject row = rows.getJSONObject(i);
            if (identity.equals(row.optString("identity")) && lead.equals(row.optString("leadId"))
                    && id.equals(row.optString("appCallId"))) {
                rows.remove(i);
                write(rows);
                return;
            }
        }
    }
}
