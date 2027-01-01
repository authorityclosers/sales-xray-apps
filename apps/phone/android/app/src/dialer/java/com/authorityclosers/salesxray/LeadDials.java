package com.authorityclosers.salesxray;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import java.util.UUID;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** Main thread only. Persist the lead before leaving. Never persist the dialled number. */
final class LeadDials {
    private final SharedPreferences prefs;

    LeadDials(Context context) {
        prefs = context.getSharedPreferences("sx_lead_dials", Context.MODE_PRIVATE);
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
        rows.put(start(scope, lead, id, System.currentTimeMillis()));
        try {
            write(rows);
        } catch (RuntimeException failed) {
            // SharedPreferences can publish the change in memory even on a failed commit.
            rows.remove(rows.length() - 1);
            prefs.edit().putString("rows", rows.toString()).commit();
            throw failed;
        }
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
                if (row.optBoolean("returned") && row.length() == 5) continue;
                // Rebuild old rows too. A return says nothing about a call taking place.
                rows.put(i, start(row.getString("identity"), row.getString("leadId"),
                    row.getString("appCallId"), row.getLong("startedMs")).put("returned", true));
                changed = true;
            }
            if (changed) write(rows);
        } catch (JSONException invalid) {
            throw new IllegalStateException("invalid_dial_store", invalid);
        }
    }

    JSONArray pending(String identity) throws JSONException {
        JSONArray out = new JSONArray();
        if (!scoped(identity) || isClosed(identity.substring(identity.indexOf(':') + 1))) return out;
        JSONArray rows;
        try {
            rows = read();
        } catch (JSONException | ClassCastException damaged) {
            return out;
        }
        for (int i = 0; i < rows.length(); i++) {
            JSONObject row = rows.optJSONObject(i);
            if (row == null || !identity.equals(row.optString("identity")) || !row.optBoolean("returned")
                    || !(row.opt("leadId") instanceof String) || row.optString("leadId").isEmpty()
                    || !(row.opt("appCallId") instanceof String) || row.optString("appCallId").isEmpty()
                    || row.optLong("startedMs") <= 0) continue;
            // The shared question guard needs a non-null end marker. Reuse the local
            // start key in the reply only. No clock read on return or stored end.
            out.put(row.put("endedMs", row.getLong("startedMs")).put("confirmation", "lead_start")
                .put("connected", JSONObject.NULL).put("durationSeconds", JSONObject.NULL)
                .put("result", "unknown").put("final", true));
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

    // The next preparation must also remove this seller's writes in both web stores.
    void accountClosed(String person) throws JSONException {
        if (!person.matches("[a-zA-Z0-9_-]+")) throw new IllegalArgumentException("person");
        String pending = closedPerson();
        if (!isClosed(person)) pending = pending.isEmpty() ? person : pending + "," + person;
        // Persist the intent before reading anything that could be damaged.
        if (!prefs.edit().putString("closedPerson", pending).commit()) throw new IllegalStateException("dial_write");
        JSONArray rows = read();
        for (int i = rows.length() - 1; i >= 0; i--) {
            String owner = rows.getJSONObject(i).optString("identity");
            if (scoped(owner) && owner.endsWith(":" + person)) rows.remove(i);
        }
        if (!prefs.edit().putString("rows", rows.toString()).commit())
            throw new IllegalStateException("dial_write");
    }

    String closedPerson() {
        return prefs.getString("closedPerson", "");
    }

    boolean isClosed(String person) {
        return !person.isEmpty() && java.util.Arrays.asList(closedPerson().split(",")).contains(person);
    }

    boolean finishClosure() {
        String person = closedPerson();
        if (prefs.edit().remove("closedPerson").commit()) return true;
        // Keep the retry scoped even when commit changed only the in-memory copy.
        prefs.edit().putString("closedPerson", person).apply();
        return false;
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
