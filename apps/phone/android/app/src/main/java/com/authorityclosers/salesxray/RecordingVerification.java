package com.authorityclosers.salesxray;

import android.content.Context;
import android.media.MediaMetadataRetriever;
import android.os.ParcelFileDescriptor;
import java.util.*;
import org.json.*;

/** Local-only setup scan. It cannot create upload jobs, register calls or send audio/names/numbers. */
final class RecordingVerification {
    static final String PREFS = "sx_recording_verification";
    private RecordingVerification() {}
    private static String key(String identity) { return CaptureRules.id(identity, "setup-verify", 0); }
    private static JSONObject load(Context c, String identity) {
        try { return new JSONObject(c.getSharedPreferences(PREFS, 0).getString(key(identity), "{}")); }
        catch (JSONException bad) { return new JSONObject(); }
    }
    private static void save(Context c, String identity, JSONObject data) {
        c.getSharedPreferences(PREFS, 0).edit().putString(key(identity), data.toString()).commit();
    }
    private static String access(Context c) {
        List<String> trees = new ArrayList<>();
        for (android.net.Uri tree : RecordingFolder.trees(c)) trees.add(tree.toString());
        Collections.sort(trees);
        return CaptureRules.id(trees.toString(), String.valueOf(RecordingScanner.hasAudioAccess(c)), RecordingScanner.hasAllFilesAccess() ? 1 : 0);
    }
    private static boolean active(Context c, String identity) {
        return !identity.isEmpty() && identity.equals(CaptureHealth.identity(c));
    }
    private static String dialer(Context c) { return Objects.toString(RecorderProfile.defaultDialer(c), ""); }

    static synchronized JSONObject begin(Context c, String identity) throws JSONException {
        if (!active(c, identity)) return new JSONObject().put("available", false);
        String dialer = dialer(c);
        JSONObject data = new JSONObject().put("token", UUID.randomUUID().toString()).put("requestedAt", System.currentTimeMillis()).put("dialer", dialer).put("access", access(c));
        JSONArray before = new JSONArray();
        for (JSONObject file : RecordingScanner.list(c, 500)) before.put(CaptureRules.id(file.optString("source"), "baseline", 0));
        data.put("baseline", before);
        JSONObject previous = load(c, identity);
        if (previous.has("token")) c.getSharedPreferences(PREFS, 0).edit().putString("archive:" + key(identity) + ":" + previous.optString("token"), previous.toString()).commit();
        save(c, identity, data);
        return status(c, identity);
    }

    static synchronized JSONObject status(Context c, String identity) throws JSONException {
        if (!active(c, identity)) return new JSONObject().put("available", false).put("passed", false);
        JSONObject data = load(c, identity);
        String dialer = dialer(c);
        boolean current = RecordingVerificationRules.current(data, dialer, access(c));
        String kind = RecorderRules.profile(dialer, PhoneSetup.family()).kind;
        boolean accessible = !RecordingFolder.accessLost(c) && (RecordingScanner.hasAudioAccess(c)
            || RecordingScanner.hasAllFilesAccess() || !RecordingFolder.trees(c).isEmpty());
        boolean possible = accessible && !"private".equals(kind) && !"unsupported".equals(kind);
        boolean passed = possible && current && data.optLong("provedAt") > 0;
        // Invalidation is durable: switching back or regranting later must not resurrect an old proof.
        if (data.has("requestedAt") && (!current || !possible)) {
            data.put("invalidated", true); save(c, identity, data);
        }
        passed = passed && !data.optBoolean("invalidated");
        String state = passed ? "verified" : data.optBoolean("invalidated") ? "setup_changed"
            : !data.has("requestedAt") ? "not_started" : RecordingVerificationRules.waiting(data, System.currentTimeMillis()) ? "waiting" : "expired";
        JSONObject result = new JSONObject().put("available", true).put("passed", passed).put("state", state)
            .put("requestedAt", data.optLong("requestedAt") > 0 ? data.optLong("requestedAt") : JSONObject.NULL)
            .put("provedAt", passed ? data.optLong("provedAt") : JSONObject.NULL)
            .put("callSeconds", passed ? data.optLong("seconds") : JSONObject.NULL);
        // Display-only metadata stays on this phone. Counts never constitute proof of a test call.
        List<JSONObject> files = RecordingScanner.list(c, 500);
        files.removeIf(file -> file.optBoolean("inApp") || file.optString("source").startsWith("app:"));
        JSONObject newest = files.isEmpty() ? null : files.get(0);
        result.put("recordingsFound", files.size()).put("countLimited", files.size() >= 500)
            .put("latestFile", newest == null ? JSONObject.NULL : newest.optString("name"))
            .put("latestAt", newest == null ? JSONObject.NULL : newest.optLong("addedMs"))
            .put("hoursSinceLatest", newest == null ? JSONObject.NULL : Math.max(0, System.currentTimeMillis() - newest.optLong("addedMs")) / 3_600_000.0);
        return result;
    }

    /** Fresh authenticated lead book + Android's call log + unique strict duration/time match. */
    static JSONObject detect(Context c, String identity, JSONObject book) throws Exception {
        if (!identity.equals(CaptureRules.identity(book)) || !active(c, identity)) return new JSONObject().put("available", false).put("passed", false);
        JSONObject test;
        synchronized (RecordingVerification.class) { status(c, identity); test = load(c, identity); }
        long now = System.currentTimeMillis();
        if (test.optBoolean("invalidated") || !RecordingVerificationRules.waiting(test, now) || !CallLogSync.hasAccess(c))
            return status(c, identity).put("callLogAccess", CallLogSync.hasAccess(c));
        List<CaptureCallRules.Call> calls = AutoCapture.leadCalls(c, book, test.optLong("requestedAt"), now);
        List<JSONObject> files = RecordingScanner.list(c, 500, test.optLong("requestedAt"));
        Set<String> baseline = new HashSet<>();
        JSONArray old = test.optJSONArray("baseline");
        for (int i = 0; old != null && i < old.length(); i++) baseline.add(old.optString(i));
        files.removeIf(file -> file.optBoolean("inApp") || file.optString("source").startsWith("app:")
            || baseline.contains(CaptureRules.id(file.optString("source"), "baseline", 0)));
        // Avoid opening unrelated audio, and prove the file is still readable rather than trusting a stale media-index duration.
        files.removeIf(file -> {
            for (CaptureCallRules.Call call : calls) {
                long saved = file.optLong("addedMs");
                if (saved >= call.startedMs - RecordingMatch.SAVED_BEFORE_MS
                    && saved <= call.startedMs + call.seconds * 1000L + RecordingMatch.SAVED_AFTER_MS) return false;
            }
            return true;
        });
        for (JSONObject file : files) {
            MediaMetadataRetriever media = new MediaMetadataRetriever();
            try (ParcelFileDescriptor fd = RecordingScanner.descriptor(c, file.optString("source"))) {
                media.setDataSource(fd.getFileDescriptor());
                file.put("durationMs", Long.parseLong(media.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)));
            } catch (Exception unreadable) { file.put("durationMs", 0); }
            finally { try { media.release(); } catch (Exception ignored) {} }
        }
        Map<CaptureCallRules.Call, JSONObject> matches = CaptureCallRules.match(calls, files, new HashSet<>(), TimeZone.getDefault());
        for (Map.Entry<CaptureCallRules.Call, JSONObject> match : matches.entrySet()) {
            if (complete(c, identity, test, match.getKey().startedMs, match.getKey().seconds, match.getValue(), now)) break;
        }
        return status(c, identity).put("callLogAccess", true);
    }

    /** Kept separate so emulator cases exercise persisted boundaries without real calls or traffic. */
    static synchronized boolean complete(Context c, String identity, JSONObject expected, long start, long seconds, JSONObject file, long now) throws JSONException {
        if (!active(c, identity)) return false;
        status(c, identity);
        JSONObject data = load(c, identity);
        JSONArray baseline = data.optJSONArray("baseline");
        String fileKey = file == null ? "" : CaptureRules.id(file.optString("source"), "baseline", 0);
        for (int i = 0; baseline != null && i < baseline.length(); i++) if (fileKey.equals(baseline.optString(i))) return false;
        if (data.optString("token").isEmpty() || !data.optString("token").equals(expected.optString("token")) || data.optBoolean("invalidated")
            || !RecordingVerificationRules.current(data, dialer(c), access(c))
            || !RecordingVerificationRules.proves(data, start, seconds, file, now)) return false;
        data.put("provedAt", now).put("seconds", seconds);
        save(c, identity, data);
        return true;
    }
}
