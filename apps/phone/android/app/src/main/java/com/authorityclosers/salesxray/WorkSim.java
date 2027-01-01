package com.authorityclosers.salesxray;

import android.content.Context;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.os.Build;
import android.telephony.TelephonyManager;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** Read slot readiness without asking for phone state. Account ids stay in private storage.
 * Two slots do not mean two SIMs. When more than one line is possible the seller can
 * identify the most recently used line without exposing any call time to the page. */
final class WorkSim {
    static final String LAYOUT = "slot_layout";
    static final String IDENTIFIED = "identified_accounts";
    static final String LINES = "lines_v1";
    static final String MULTIPLE = "multiple_lines_seen";
    static final String MODE = "line_mode";
    static final String CHOICE = "line_choice";
    final JSONArray lines;
    final String mode;
    final String account;

    WorkSim(int ready, JSONArray lines, String choice) {
        this.lines = lines;
        String selected = lookup(lines, choice);
        boolean single = ready == 1 && lines.length() <= 1;
        mode = !selected.isEmpty() ? "chosen" : single ? "single" : "ask";
        account = single && lines.length() == 1 ? lines.optJSONObject(0).optString("account") : selected;
    }

    static String lookup(JSONArray lines, String choice) {
        for (int i = 0; i < lines.length(); i++) {
            JSONObject line = lines.optJSONObject(i);
            if (line != null && !choice.isEmpty() && choice.equals(line.optString("id"))) return line.optString("account");
        }
        return "";
    }

    boolean accepts(String row) {
        if ("ask".equals(mode)) return false;
        if (row == null || row.isEmpty()) return false;
        return !account.isEmpty() && account.equals(row);
    }

    static String handle(Cursor cursor, int account, int component) {
        String id = cursor.getString(account);
        if (id == null || id.trim().isEmpty()) return "";
        String owner = cursor.getColumnCount() <= component ? "" : cursor.getString(component);
        return owner == null || owner.isEmpty() ? id : owner.length() + ":" + owner + ":" + id;
    }

    static String layout(Context context) {
        try {
            TelephonyManager phone = context.getSystemService(TelephonyManager.class);
            if (phone == null) return "";
            int count = Build.VERSION.SDK_INT >= 30 ? phone.getActiveModemCount() : phone.getPhoneCount();
            StringBuilder result = new StringBuilder();
            for (int i = 0; i < count; i++)
                result.append(Build.VERSION.SDK_INT >= 26 ? phone.getSimState(i) : phone.getSimState()).append('/');
            return result.toString();
        } catch (RuntimeException unavailable) { return ""; }
    }

    static int ready(Context context) {
        try {
            TelephonyManager phone = context.getSystemService(TelephonyManager.class);
            if (phone == null) return 0;
            int count = Build.VERSION.SDK_INT >= 30 ? phone.getActiveModemCount() : phone.getPhoneCount();
            if (Build.VERSION.SDK_INT < 26) return count == 1 && phone.getSimState() == TelephonyManager.SIM_STATE_READY ? 1 : 0;
            int ready = 0;
            for (int i = 0; i < count; i++) {
                int state = phone.getSimState(i);
                if (state == TelephonyManager.SIM_STATE_READY) ready++;
                else if (state != TelephonyManager.SIM_STATE_ABSENT) return 0;
            }
            return ready;
        } catch (RuntimeException unavailable) { return 0; }
    }

    static JSONArray stored(SharedPreferences prefs) {
        try { return new JSONArray(prefs.getString(LINES, "[]")); }
        catch (JSONException unreadable) { return new JSONArray(); }
    }

    static JSONArray labels(SharedPreferences prefs) {
        JSONArray labels = new JSONArray(), lines = stored(prefs);
        try {
            for (int i = 0; i < lines.length(); i++) {
                JSONObject line = lines.getJSONObject(i);
                labels.put(new JSONObject().put("id", line.getString("id")).put("label", line.getString("label")));
            }
        } catch (JSONException ignored) { return new JSONArray(); }
        return labels;
    }

    static WorkSim discover(SharedPreferences prefs, int ready, Cursor cursor, long floor,
                            android.os.CancellationSignal cancellation) throws JSONException {
        if (cursor == null) throw new JSONException("lines_unavailable");
        Map<String, JSONObject> known = new LinkedHashMap<>();
        JSONArray previous = stored(prefs);
        for (int i = 0; i < previous.length(); i++) {
            JSONObject line = previous.getJSONObject(i);
            known.put(line.getString("account"), line);
        }
        while (!cancellation.isCanceled() && cursor.moveToNext()) {
            cancellation.throwIfCanceled();
            String account = BuildConfig.DIRECT ? cursor.getString(0) : handle(cursor, 0, 2);
            long date = cursor.getLong(1);
            if (date < floor || account == null || account.trim().isEmpty()) continue;
            JSONObject line = known.get(account);
            if (line == null) {
                line = new JSONObject().put("account", account).put("id", UUID.randomUUID().toString());
                known.put(account, line);
            }
            if (date > line.optLong("date")) line.put("date", date);
        }
        long recent = 0;
        for (JSONObject line : known.values()) recent = Math.max(recent, line.optLong("date"));
        int index = 0;
        for (JSONObject line : known.values()) {
            String label = "Line " + (++index);
            if (line.optLong("date") == recent) label += " · Most recently used";
            line.put("label", label);
        }
        boolean multiple = prefs.getBoolean(MULTIPLE, false) || ready > 1 || known.size() > 1;
        if (!BuildConfig.DIRECT && (ready == 0 || ready > 1 && known.size() != ready || known.size() > ready))
            return new WorkSim(0, new JSONArray(known.values()), "");
        return new WorkSim(multiple ? 2 : ready, new JSONArray(known.values()), prefs.getString(CHOICE, ""));
    }
}
