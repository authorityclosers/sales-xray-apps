package com.authorityclosers.salesxray;

import java.util.Arrays;
import java.util.Iterator;
import org.json.JSONException;
import org.json.JSONObject;

/** Setup health describes capture, independently of upload/analysis health. No Android dependencies. */
final class CaptureHealthRules {
    static final int MISSES = 3;
    static final long GRACE_MS = 2 * 60_000L;
    static final long NUDGE_MS = 6 * 60 * 60_000L;
    static final long KEEP_MS = 30L * 24 * 60 * 60_000L;
    /** The days Call uploads counts calls without a recording over. */
    static final int COUNT_DAYS = 7;
    static final class Input {
        boolean on, callAccess, folderLost, canRead, needsFolder, alternative, noRecorder, wrongFolder, dialerChanged;
        String kind = "unknown", recording = "unknown", dialer = "";
        int misses;
        long foundAt;
    }
    static final class State {
        final String state, cause, title, body, fix;
        State(String state, String cause, String title, String body, String fix) {
            this.state = state; this.cause = cause; this.title = title; this.body = body; this.fix = fix;
        }
    }
    private CaptureHealthRules() {}
    static State state(Input i) {
        if (!i.on) return new State("off", "uploads_off", "Automatic capture is off", "Turn it on in Call uploads when you are ready.", "uploads");
        if (i.noRecorder) return new State("no_recorder", "no_recorder", "This phone has no call recorder", "You can still attach a recording yourself.", "manual");
        if (i.folderLost) return new State("permission_lost", "folder_access_lost", "Folder access lost", "Choose your call recordings folder again to restore capture.", "folder");
        if (!i.callAccess) return new State("permission_lost", "call_permission_lost", "Call history access lost", "Allow Phone and Call logs in app settings to match lead recordings.", "appSettings");
        if ("private".equals(i.kind)) {
            if (i.alternative) return new State("switch_dialer", "private_dialer", "Switch your Phone app", "Your current Phone app keeps recordings private. Switch to the installed Phone app that saves files.", "dialer");
            return new State("google_share", "private_dialer", "Share recordings from Phone", "Open the call in Phone and share its recording to Sales XRay.", "share");
        }
        if (neverRecords(i.dialer)) return new State("third_party_dialer", "third_party_dialer", "This Phone app cannot save call recordings", "Switch to your phone's built-in Phone app, then check recording setup.", "dialer");
        if (i.dialerChanged) return new State("switch_dialer", "dialer_changed", "Your Phone app changed", "Check that the new Phone app records calls and choose its recordings folder.", "recorder");
        if (i.needsFolder || !i.canRead) return new State("needs_folder", "needs_folder", "Choose your recordings folder", "Give Sales XRay access to the folder where your Phone app saves call recordings.", "folder");
        if ("off".equals(i.recording)) return new State("not_recording", "recorder_off", "Your phone's recorder is off", "Your Phone app reports automatic recording is off. Turn it on in Phone settings.", "recorder");
        if (i.misses >= MISSES) {
            if (i.wrongFolder) return new State("not_recording", "wrong_folder", "Check your recordings folder", "Three or more answered lead calls have no matching recording. The chosen folder differs from this Phone app's usual folder.", "folder");
            return new State("not_recording", "no_recordings", "No recordings found for recent calls", "Check that your phone's recorder is on and that the selected folder contains its call recordings.", "recorder");
        }
        return new State("ready", i.foundAt > 0 ? "recording_found" : "waiting_first_call", i.foundAt > 0 ? "Call recording is working" : "Waiting for your first recorded call", "Capture is set up. Only recordings matched to your leads are uploaded.", "setup");
    }
    static boolean neverRecords(String dialer) {
        return Arrays.asList("com.truecaller", "com.callapp.contacts", "com.eyecon.global", "com.contapps.android", "com.hb.dialer.free", "com.simplemobiletools.dialer", "org.fossify.phone", "com.hb.apps.aio").contains(dialer);
    }
    /**
     * How many connected lead calls of the last COUNT_DAYS days have no recording on this phone, and how many of them came
     * in. A call whose recording is there but not clear ("ambiguous") is not one of them.
     */
    static JSONObject unrecorded(JSONObject calls, long now) throws JSONException {
        int all = 0, incoming = 0;
        for (Iterator<String> ids = calls == null ? java.util.Collections.emptyIterator() : calls.keys(); ids.hasNext(); ) {
            JSONObject row = calls.optJSONObject(ids.next());
            if (row == null || !"missing".equals(row.optString("outcome"))) continue;
            long age = now - row.optLong("start");
            if (age < 0 || age > COUNT_DAYS * 24L * 60 * 60_000L) continue;
            all++;
            if (row.optBoolean("incoming")) incoming++;
        }
        return new JSONObject().put("calls", all).put("incoming", incoming).put("days", COUNT_DAYS);
    }
    static boolean eligible(long start, long seconds, long since, long now) {
        return start > since && seconds > 0 && seconds <= 24 * 60 * 60 && start <= now && now - start >= seconds * 1000 + GRACE_MS;
    }
    static boolean nudge(State state, int misses, String previous, long last, long now) {
        return misses >= MISSES && !Arrays.asList("ready", "off", "no_recorder", "google_share").contains(state.state)
            && (!state.cause.equals(previous) || now < last || now - last >= NUDGE_MS);
    }
}
