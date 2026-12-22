package com.authorityclosers.salesxray;

import android.content.Context;
import android.content.SharedPreferences;
import androidx.work.*;
import java.util.*;
import java.util.concurrent.TimeUnit;
import org.json.*;

/** Durable, identity-scoped capture evidence. No numbers, file names or lead IDs are kept here. */
final class CaptureHealth {
    static final String PREFS = "sx_capture_health";
    static final String WORK = "sx-capture-health";
    /** Calls kept at hand: two weeks of a busy seller, as one look reads them. Older ones go to the archive. */
    private static final int MAX_ROWS = 1000;
    private CaptureHealth() {}
    static SharedPreferences prefs(Context c) { return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE); }
    static String identity(Context c) {
        return prefs(c).getString("activeIdentity", AutoCapture.prefs(c).getString("identity", ""));
    }
    /** Called only with a freshly authenticated phone book, never a page-supplied identity alone. */
    static void bind(Context c, JSONObject book) {
        String identity = CaptureRules.identity(book);
        if (!identity.isEmpty()) prefs(c).edit().putString("activeIdentity", identity).commit();
    }
    private static String key(String identity) { return CaptureRules.id(identity, "capture-health", 0); }
    static JSONObject load(Context c, String identity) {
        try { return new JSONObject(prefs(c).getString(key(identity), "{}")); }
        catch (JSONException unreadable) { return new JSONObject(); }
    }
    private static void save(Context c, String identity, JSONObject data) {
        prefs(c).edit().putString(key(identity), data.toString()).commit();
    }
    /** Existing jobs count as found even if the rep declined; ambiguous evidence is never called missing. */
    static void observe(Context c, String identity, List<CaptureCallRules.Call> calls,
                        Map<CaptureCallRules.Call, JSONObject> matches, Set<CaptureCallRules.Call> ambiguous, long now) throws JSONException {
        synchronized (CaptureHealth.class) {
            if (!active(c, identity)) return;
            JSONObject data = load(c, identity);
            List<JSONObject> jobs = AutoCapture.jobs(c);
            for (CaptureCallRules.Call call : calls) {
                String id = CaptureRules.id(identity, call.number, call.startedMs);
                boolean found = matches.containsKey(call);
                for (JSONObject job : jobs) {
                    if (identity.equals(job.optString("identity")) && job.optString("source").length() > 0
                        && (id.equals(job.optString("id")) || CaptureCallRules.covered(Collections.singletonList(job), call.number, call.startedMs))) found = true;
                }
                recordInto(c, identity, data, id, call.startedMs, call.seconds, found ? "found" : ambiguous.contains(call) ? "ambiguous" : "missing",
                    CallLogRules.normalType(call.rawType, call.seconds, false) == CallLogRules.INCOMING, now);
            }
            prune(c, identity, data, now);
            save(c, identity, data);
        }
        JSONObject health = snapshot(c, identity);
        nudge(c, identity, health, now);
    }
    /** Idempotent observations, including a file found late, are reduced in call order rather than scan order. */
    static synchronized void record(Context c, String identity, String id, long start, long seconds, String outcome, long now) throws JSONException {
        if (!active(c, identity)) return;
        JSONObject data = load(c, identity);
        recordInto(c, identity, data, id, start, seconds, outcome, false, now);
        prune(c, identity, data, now);
        save(c, identity, data);
    }
    private static boolean active(Context c, String identity) {
        return !identity.isEmpty() && identity.equals(identity(c)) && identity.equals(AutoCapture.prefs(c).getString("identity", "")) && AutoCapture.prefs(c).getBoolean("on", false);
    }
    private static void recordInto(Context c, String identity, JSONObject data, String id, long start, long seconds, String outcome, boolean incoming, long now) throws JSONException {
        if (!CaptureHealthRules.eligible(start, seconds, AutoCapture.prefs(c).getLong("since", now), now)) return;
        JSONObject rows = data.optJSONObject("calls");
        if (rows == null) rows = new JSONObject();
        JSONObject before = rows.optJSONObject(id);
        if (before == null) {
            try { before = new JSONObject(prefs(c).getString("archive:" + key(identity) + ":" + id, "{}")); }
            catch (JSONException unreadable) { before = null; }
        }
        if (before != null && "found".equals(before.optString("outcome"))) outcome = "found";
        JSONObject row = new JSONObject().put("start", start).put("outcome", outcome);
        if (incoming || (before != null && before.optBoolean("incoming"))) row.put("incoming", true);
        rows.put(id, row);
        data.put("calls", rows);
    }
    private static void prune(Context c, String identity, JSONObject data, long now) {
        JSONObject rows = data.optJSONObject("calls");
        if (rows == null) return;
        List<String> ids = new ArrayList<>();
        Iterator<String> keys = rows.keys();
        while (keys.hasNext()) ids.add(keys.next());
        ids.sort(Comparator.comparingLong(k -> rows.optJSONObject(k).optLong("start")));
        int excess = ids.size() - MAX_ROWS;
        SharedPreferences.Editor archive = prefs(c).edit();
        List<String> archived = new ArrayList<>();
        for (String old : ids) {
            if (excess-- > 0 || now - rows.optJSONObject(old).optLong("start") > CaptureHealthRules.KEEP_MS) {
                archive.putString("archive:" + key(identity) + ":" + old, rows.optJSONObject(old).toString());
                archived.add(old);
            }
        }
        // Persist the archive before retiring active entries: interruption may duplicate, never lose evidence.
        if (!archived.isEmpty() && archive.commit()) for (String old : archived) rows.remove(old);
    }
    /** Connected lead calls of the last days this phone found no recording for, made and taken (CaptureHealthRules.unrecorded). */
    static JSONObject unrecorded(Context c, String identity) throws JSONException {
        boolean known = !identity.isEmpty() && identity.equals(identity(c));
        return CaptureHealthRules.unrecorded(known ? load(c, identity).optJSONObject("calls") : null, System.currentTimeMillis());
    }
    static JSONObject snapshot(Context c, String identity) throws JSONException {
        return snapshot(c, identity, RecorderProfile.status(c));
    }
    static JSONObject snapshot(Context c, String identity, JSONObject recorder) throws JSONException {
        if (identity.isEmpty() || !identity.equals(identity(c)))
            return new JSONObject().put("supported", true).put("available", false);
        JSONObject data = load(c, identity);
        long since = identity.equals(AutoCapture.prefs(c).getString("identity", "")) ? AutoCapture.prefs(c).getLong("since", Long.MAX_VALUE) : Long.MAX_VALUE;
        long now = System.currentTimeMillis();
        List<JSONObject> rows = new ArrayList<>();
        JSONObject calls = data.optJSONObject("calls");
        if (calls != null) {
            Iterator<String> ids = calls.keys();
            while (ids.hasNext()) {
                JSONObject row = calls.optJSONObject(ids.next());
                if (row != null && row.optLong("start") > since && now - row.optLong("start") <= CaptureHealthRules.KEEP_MS) rows.add(row);
            }
        }
        rows.sort(Comparator.comparingLong(r -> r.optLong("start")));
        int misses = 0;
        long found = 0;
        for (JSONObject row : rows) {
            if ("found".equals(row.optString("outcome"))) { misses = 0; found = row.optLong("start"); }
            else if ("missing".equals(row.optString("outcome"))) misses++;
            // Ambiguity breaks a consecutive-missing sequence without claiming a successful recording.
            else misses = 0;
        }
        CaptureHealthRules.Input i = new CaptureHealthRules.Input();
        i.on = !identity.equals(AutoCapture.prefs(c).getString("identity", "")) || AutoCapture.prefs(c).getBoolean("on", false);
        i.callAccess = CallLogSync.hasAccess(c);
        i.folderLost = RecordingFolder.accessLost(c);
        i.canRead = RecordingScanner.hasAudioAccess(c) || RecordingScanner.hasAllFilesAccess() || !RecordingFolder.trees(c).isEmpty();
        i.needsFolder = recorder.optBoolean("needsAllFiles");
        i.kind = recorder.optString("kind"); i.recording = recorder.optString("recording"); i.dialer = recorder.isNull("dialer") ? "" : recorder.optString("dialer");
        i.noRecorder = noRecorder(c, identity, i.dialer);
        JSONArray others = recorder.optJSONArray("otherDialers");
        for (int j = 0; others != null && j < others.length(); j++) {
            JSONObject other = others.optJSONObject(j);
            if (other != null && other.optBoolean("savesToFolder")) i.alternative = true;
        }
        List<String> picked = RecordingFolder.paths(c);
        i.wrongFolder = !picked.isEmpty() && !RecordingFolderRules.coversAny(picked, RecorderProfile.profile(c).folders);
        String verified = data.optString("verifiedDialer");
        i.dialerChanged = !verified.isEmpty() && !i.dialer.isEmpty() && !verified.equals(i.dialer);
        i.misses = misses; i.foundAt = found;
        CaptureHealthRules.State state = CaptureHealthRules.state(i);
        // A matching recording verifies the current dialer only when that match was observed with it.
        return new JSONObject().put("supported", true).put("available", true).put("state", state.state).put("cause", state.cause)
            .put("title", state.title).put("body", state.body).put("fix", state.fix).put("consecutiveMisses", misses)
            .put("lastFoundAt", found > 0 ? found : JSONObject.NULL).put("checkedAt", now);
    }
    static boolean noRecorder(Context c, String identity, String dialer) {
        return !identity.isEmpty() && identity.equals(identity(c)) && (dialer == null ? "" : dialer).equals(load(c, identity).optString("noRecorderDialer", "!"));
    }
    static synchronized void markNoRecorder(Context c, String identity, boolean value) throws JSONException {
        if (identity.isEmpty() || !identity.equals(identity(c))) return;
        JSONObject data = load(c, identity);
        if (value) data.put("noRecorderDialer", Objects.toString(RecorderProfile.defaultDialer(c), ""));
        else data.remove("noRecorderDialer");
        save(c, identity, data);
    }
    static synchronized void verifiedDialer(Context c, String identity) throws JSONException {
        if (!active(c, identity)) return;
        JSONObject data = load(c, identity);
        data.put("verifiedDialer", RecorderProfile.defaultDialer(c));
        save(c, identity, data);
    }
    private static synchronized void nudge(Context c, String identity, JSONObject health, long now) throws JSONException {
        if (!active(c, identity)) return;
        JSONObject data = load(c, identity);
        CaptureHealthRules.State state = new CaptureHealthRules.State(health.optString("state"), health.optString("cause"), health.optString("title"), health.optString("body"), health.optString("fix"));
        String throttle = "nudgeAt:" + state.cause;
        if (!CaptureHealthRules.nudge(state, health.optInt("consecutiveMisses"), data.has(throttle) ? state.cause : "", data.optLong(throttle), now)
            || !AutoCapture.noticesAllowed(c)) return;
        RecordingReason.healthNotice(c, health);
        data.put(throttle, now);
        save(c, identity, data);
        PhoneBridge.signalActive("recordings");
    }
    static void arm(Context c) {
        WorkManager.getInstance(c).enqueueUniquePeriodicWork(WORK, ExistingPeriodicWorkPolicy.UPDATE,
            new PeriodicWorkRequest.Builder(CaptureHealthWorker.class, 15, TimeUnit.MINUTES)
                .setConstraints(new Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()).build());
        WorkManager.getInstance(c).enqueueUniqueWork(WORK + "-now", ExistingWorkPolicy.KEEP,
            new OneTimeWorkRequest.Builder(CaptureHealthWorker.class)
                .setConstraints(new Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()).build());
    }
    /** A fresh account/lead book binds the request; only coarse setup state leaves this class. */
    static void report(Context c, CaptureApi api) throws Exception {
        String identity = identity(c);
        if (identity.isEmpty() || !identity.equals(CaptureRules.identity(api.book()))) return;
        api.identity = identity;
        JSONObject health = snapshot(c, identity);
        if (!health.optBoolean("available")) return;
        JSONObject body = new JSONObject().put("device", CallLogSync.deviceId(c))
            .put("state", health.getString("state")).put("cause", health.getString("cause"))
            .put("consecutive_misses", health.getInt("consecutiveMisses"));
        // The endpoint must enforce this same identity header, as every other background request does.
        api.json("POST", "/v1/sales-xray/call-ai/capture-setup/state", body, null, false);
    }
}
