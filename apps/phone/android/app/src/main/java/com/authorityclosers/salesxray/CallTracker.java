package com.authorityclosers.salesxray;

import android.Manifest;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.telephony.PhoneStateListener;
import android.telephony.ServiceState;
import android.telephony.SubscriptionManager;
import android.telephony.TelephonyCallback;
import android.telephony.TelephonyManager;
import android.util.Log;
import androidx.annotation.RequiresApi;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TimeZone;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * Places a call for a lead and follows it. When the phone hangs up it reads the
 * phone's own call history (connected or not, and for how long) and looks for
 * the recording the phone's dialer saved, and checks it is not silent. The
 * page hears twice: when the call ends, and again when the recording search
 * is done ("final"). Nothing is uploaded here; the page asks the person first.
 */
final class CallTracker {

    interface Listener {
        void onCall(JSONObject call);
    }

    /** Package-wide: "Find my old calls" (OldCalls) reads the used history, never writes it. */
    static final String PREFS = "sx_calls";
    private static final String LAST = "last";
    /** Recordings already given to a call (CallRecordingPick): never given to another. */
    static final String USED = "used_recordings";
    private static final String TAG = "SxCallTracker";
    private static final long LOG_WAIT_MS = 8_000;
    /** Oppo saves the recording well after the call ends (CPH2835, 20 Nov 2026). */
    private static final long RECORDING_WAIT_MS = 60_000;
    private static final int SCAN_LIMIT = 60;
    private static final long POLL_MS = 1_500;
    /** Another app's after-call screen opens a moment after the call ends. */
    private static final long COVER_RETRY_MS = 3_000;
    private static final long COVER_NOTICE_MS = 7_000;
    /** A call older than this is no longer offered to the page. */
    private static final long KEEP_MS = 6L * 60 * 60 * 1000;

    private final AppCompatActivity activity;
    private final Listener listener;
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());
    private TelephonyManager telephony;
    private Object watcher;
    private boolean inCall;
    private boolean finishing;
    /** The call this running app follows and asks about by itself; null once it has, or when the app was closed (AfterCall). */
    static volatile String following;

    CallTracker(AppCompatActivity activity, Listener listener) {
        this.activity = activity;
        this.listener = listener;
    }

    /** Calling, call history and the phone's recordings: the ones this build declares. */
    static String[] wanted(Context context) {
        List<String> list = new ArrayList<>();
        String[] all = {
            Manifest.permission.CALL_PHONE,
            Manifest.permission.READ_PHONE_STATE,
            Manifest.permission.READ_CALL_LOG,
            Build.VERSION.SDK_INT >= 33 ? Manifest.permission.READ_MEDIA_AUDIO : Manifest.permission.READ_EXTERNAL_STORAGE,
        };
        for (String permission : all) {
            // Play's restricted permission is requested only by the corporate CRM disclosure flow.
            if (Manifest.permission.READ_CALL_LOG.equals(permission) && "play".equals(Permissions.store(context))) continue;
            if (Permissions.declared(context, permission)) list.add(permission);
        }
        return list.toArray(new String[0]);
    }

    static String[] missing(Context context) {
        List<String> list = new ArrayList<>();
        for (String permission : wanted(context)) if (!granted(context, permission)) list.add(permission);
        return list.toArray(new String[0]);
    }

    /** Placing and following calls: every one of these this build declares (the Play build: call state only). */
    static boolean hasCallAccess(Context context) {
        for (String permission : new String[] {
            Manifest.permission.CALL_PHONE,
            Manifest.permission.READ_PHONE_STATE,
            Manifest.permission.READ_CALL_LOG,
        }) {
            if (Manifest.permission.READ_CALL_LOG.equals(permission) && "play".equals(Permissions.store(context))) continue;
            if (Permissions.declared(context, permission) && !granted(context, permission)) return false;
        }
        return true;
    }

    private static boolean granted(Context context, String permission) {
        return ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED;
    }

    /** Starts the call: straight to the call when the phone allows it, otherwise the dialer with the number in. */
    JSONObject call(String leadId, String number, String name, String identity) {
        JSONObject call = new JSONObject();
        put(call, "appCallId", java.util.UUID.randomUUID().toString());
        put(call, "identity", identity);
        put(call, "leadId", leadId);
        put(call, "number", number);
        put(call, "name", name);
        put(call, "startedMs", System.currentTimeMillis());
        put(call, "endedMs", JSONObject.NULL);
        put(call, "final", false);
        if (BuildConfig.NO_CALL_LOG) {
            // No call-state access. Only a real return to this activity ends the timer.
            put(call, "dialerStart", SystemClock.elapsedRealtime());
            put(call, "dialerBoot", Settings.Global.getInt(activity.getContentResolver(), Settings.Global.BOOT_COUNT, -1));
            save(call);
            try {
                activity.startActivity(new Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", CaptureRules.dialable(number), null)));
            } catch (RuntimeException unavailable) {
                forget(leadId, identity, call.optString("appCallId"));
                clear();
                throw unavailable;
            }
            JSONObject result = new JSONObject();
            put(result, "started", true);
            put(result, "mode", "dialer");
            return result;
        }
        // No SIM, no service or airplane mode: the call can't go through (UX study item 6).
        put(call, "network", networkProblem());
        synchronized (this) {
            save(call);
            finishing = false;
            inCall = false;
        }
        // The page logs this call; its call-history row only times that dial.
        CallLogSync.rememberInApp(activity, number, System.currentTimeMillis());
        CallLogSync.afterDial(activity, call.optLong("startedMs"));
        TrackedCalls.arm(activity);
        following = call.optString("appCallId");
        AfterCallJob.arm(activity);
        boolean direct = granted(activity, Manifest.permission.CALL_PHONE);
        Uri uri = Uri.fromParts("tel", CaptureRules.dialable(number), null);
        try {
            activity.startActivity(new Intent(direct ? Intent.ACTION_CALL : Intent.ACTION_DIAL, uri));
        } catch (RuntimeException error) {
            direct = false;
            activity.startActivity(new Intent(Intent.ACTION_DIAL, uri));
        }
        AutoCapture.soon(activity);
        watch();
        JSONObject started = new JSONObject();
        put(started, "started", true);
        put(started, "mode", direct ? "direct" : "dialer");
        return started;
    }

    /** The lead's last call, once it has ended; null while it is still on or when there is none. */
    JSONObject last(String leadId, String identity) {
        org.json.JSONArray pending = TrackedCalls.pending(activity, identity);
        for (int i = 0; i < pending.length(); i++) {
            JSONObject pin = pending.optJSONObject(i);
            if (leadId.equals(pin.optString("leadId"))) return pin;
        }
        JSONObject call = load();
        if (call != null && !call.optString("identity").isEmpty()) return null;
        if (call == null || !leadId.equals(call.optString("leadId"))) return null;
        if (System.currentTimeMillis() - call.optLong("startedMs") > KEEP_MS) {
            clear();
            return null;
        }
        if (call.isNull("endedMs")) {
            if (!BuildConfig.NO_CALL_LOG) onResume();
            return null;
        }
        return call;
    }

    void forget(String leadId, String identity, String appCallId) {
        if (!appCallId.isEmpty()) TrackedCalls.handled(activity, identity, appCallId);
        JSONObject call = load();
        if (call != null && leadId.equals(call.optString("leadId")) && (appCallId.isEmpty() || (appCallId.equals(call.optString("appCallId")) && call.optBoolean("final")))) clear();
    }

    /** Back in the app: a call that ended while the app was away is finished here. */
    void onResume() {
        JSONObject call = load();
        if (call == null) return;
        if (BuildConfig.NO_CALL_LOG) {
            if (!call.isNull("endedMs")) return;
            long elapsed = SystemClock.elapsedRealtime() - call.optLong("dialerStart", -1);
            int boot = Settings.Global.getInt(activity.getContentResolver(), Settings.Global.BOOT_COUNT, -1);
            boolean measured = call.has("dialerStart") && call.optInt("dialerBoot", -2) == boot
                && elapsed >= 0 && elapsed <= KEEP_MS;
            put(call, "endedMs", measured ? call.optLong("startedMs") + elapsed : System.currentTimeMillis());
            put(call, "confirmation", measured ? "dialer" : "not_confirmed");
            put(call, "durationSeconds", JSONObject.NULL);
            put(call, "connected", JSONObject.NULL);
            put(call, "result", "unknown");
            put(call, "final", true);
            save(call);
            listener.onCall(copy(call));
            return;
        }
        if (!call.isNull("endedMs")) {
            // The worker can find the provider row after the Activity's search ended.
            JSONObject pin = tracked(call);
            boolean recoveredTalk = pin != null && pin.optBoolean("connected") && !call.optBoolean("connected");
            if (!finishing && System.currentTimeMillis() - call.optLong("startedMs") <= KEEP_MS
                && (!call.optBoolean("final") || recoveredTalk)) {
                finishing = true;
                io.execute(() -> settle(call));
            }
            return;
        }
        if (System.currentTimeMillis() - call.optLong("startedMs") < 3_000) return;
        if (phoneBusy()) return;
        finish();
    }

    void onState(int state) {
        if (state == TelephonyManager.CALL_STATE_OFFHOOK) inCall = true;
        else if (state == TelephonyManager.CALL_STATE_IDLE && inCall) {
            JSONObject call = load();
            if (call != null) { put(call, "endObserved", true); save(call); }
            finish();
        }
    }

    private synchronized void finish() {
        JSONObject call = load();
        if (call == null || finishing || !call.isNull("endedMs")) return;
        finishing = true;
        unwatch();
        put(call, "endedMs", System.currentTimeMillis());
        AutoCapture.afterCall(activity, call.optLong("startedMs"));
        save(call);
        io.execute(() -> settle(call));
    }

    private void settle(JSONObject call) {
        copyHistory(call, tracked(call));
        boolean canRead = waitsForHistory(call) && canReadHistory(call);
        if (canRead) awaitHistory(call, SystemClock.elapsedRealtime() + LOG_WAIT_MS);
        if (!call.has("confirmation")) historyUnavailable(call);
        if (!keep(call)) return;
        listener.onCall(copy(call));
        bringBack();
        watchCovered(call);
        long deadline = SystemClock.elapsedRealtime() + RECORDING_WAIT_MS;
        if (canRead && waitsForHistory(call)) {
            // A provider row or its talk time can arrive after the initial after-call reply.
            // Keep the same recording search budget and publish new evidence when it arrives.
            awaitHistory(call, deadline);
            if (!keep(call)) return;
            if (!waitsForHistory(call)) listener.onCall(copy(call));
        }
        JSONObject recording = findRecording(call, Math.max(0, deadline - SystemClock.elapsedRealtime()));
        if (recording != null) {
            // A silent recording is flagged before anything is sent (#53).
            JSONObject check = AudioLevels.check(activity, recording.optString("source"));
            put(recording, "check", check);
            // Recording works end to end: the setup checklist ticks its test call.
            PhoneSetup.testCallRecorded(activity, check.optString("verdict"));
        }
        put(call, "recording", recording == null ? JSONObject.NULL : recording);
        // No recording: why, and the one tap that fixes it (demo P1, 25 Oct 2026: 2 of 46 calls had one).
        JSONObject missing = recording == null ? RecordingReason.check(activity, call) : null;
        put(call, "recordingMissing", missing == null ? JSONObject.NULL : missing);
        put(call, "final", true);
        if (!keep(call)) return;
        if ("call_log".equals(call.optString("confirmation"))) TrackedCalls.afterCall(activity, call.optString("appCallId"));
        synchronized (this) {
            finishing = false;
        }
        listener.onCall(copy(call));
        if (missing != null) main.post(() -> RecordingReason.prompt(activity, missing, PhoneBridge::pickActiveRecordingsFolder));
    }

    /** Saves the call unless the page has already forgotten it or a newer call started. */
    private synchronized boolean keep(JSONObject call) {
        JSONObject stored = load();
        if (stored == null || stored.optLong("startedMs") != call.optLong("startedMs")) return false;
        save(call);
        return true;
    }

    private JSONObject tracked(JSONObject call) {
        return TrackedCalls.find(activity, call.optString("identity"), call.optString("appCallId"));
    }

    private boolean canReadHistory(JSONObject call) {
        if (!granted(activity, Manifest.permission.READ_CALL_LOG)) return false;
        try {
            JSONObject book = new CaptureApi(activity).book();
            String identity = CaptureRules.identity(book);
            if (identity.isEmpty() || !identity.equals(call.optString("identity"))) return false;
            org.json.JSONArray numbers = book.optJSONArray("numbers");
            for (int i = 0; numbers != null && i < numbers.length(); i++)
                if (CaptureRules.samePhone(call.optString("number"), numbers.optString(i))) return true;
            return false;
        } catch (Exception unavailable) {
            return false;
        }
    }

    private static boolean waitsForHistory(JSONObject call) {
        return !"call_log".equals(call.optString("confirmation"))
            || (call.optInt("rawType") == CallLogRules.ONEPLUS_WIFI_OUTGOING && call.optLong("durationSeconds") == 0);
    }

    private void awaitHistory(JSONObject call, long deadline) {
        do {
            JSONObject pin = tracked(call);
            if (pin == null) return;
            copyHistory(call, pin);
            if (!waitsForHistory(call)) return;
            try {
                copyHistory(call, TrackedCalls.readHistory(activity, pin));
            } catch (JSONException unavailable) {
                return;
            }
            long remaining = deadline - SystemClock.elapsedRealtime();
            if (!waitsForHistory(call) || remaining <= 0) return;
            sleep(Math.min(POLL_MS, remaining));
        } while (true);
    }

    private static void copyHistory(JSONObject call, JSONObject measured) {
        if (measured == null || !"call_log".equals(measured.optString("confirmation"))) return;
        for (String key : new String[] {"logId", "logStartedMs", "rawType", "ringSeconds", "confirmation", "durationSeconds", "connected", "result"})
            if (measured.has(key)) put(call, key, measured.opt(key));
    }

    private static void historyUnavailable(JSONObject call) {
        boolean offline = !call.isNull("network");
        put(call, "durationSeconds", offline ? 0 : JSONObject.NULL);
        put(call, "connected", offline ? false : JSONObject.NULL);
        put(call, "result", offline ? "no_network" : "unknown");
        put(call, "confirmation", offline ? "network_unavailable" : "not_confirmed");
        put(call, "ringSeconds", JSONObject.NULL);
    }

    /**
     * "no_sim", "no_service" or "airplane" when this phone can't place a call
     * now; null when it can (or when the phone won't say).
     */
    @SuppressWarnings("deprecation")
    private String networkProblem() {
        try {
            if (Settings.Global.getInt(activity.getContentResolver(), Settings.Global.AIRPLANE_MODE_ON, 0) != 0) return "airplane";
            TelephonyManager manager = (TelephonyManager) activity.getSystemService(Context.TELEPHONY_SERVICE);
            if (manager == null) return null;
            if (!anySim(manager)) return "no_sim";
            if (Build.VERSION.SDK_INT < 26 || !granted(activity, Manifest.permission.READ_PHONE_STATE)) return null;
            int voice = SubscriptionManager.getDefaultVoiceSubscriptionId();
            TelephonyManager line = voice >= 0 ? manager.createForSubscriptionId(voice) : manager;
            ServiceState state = Build.VERSION.SDK_INT >= 33
                ? line.getServiceState(TelephonyManager.INCLUDE_LOCATION_DATA_NONE)
                : line.getServiceState();
            if (state == null) return null;
            int service = state.getState();
            return service == ServiceState.STATE_OUT_OF_SERVICE || service == ServiceState.STATE_POWER_OFF ? "no_service" : null;
        } catch (RuntimeException error) {
            // The phone won't say (older Android without location access): no guess.
            return null;
        }
    }

    private static boolean anySim(TelephonyManager manager) {
        if (Build.VERSION.SDK_INT < 26) return manager.getSimState() != TelephonyManager.SIM_STATE_ABSENT;
        int slots = Build.VERSION.SDK_INT >= 30 ? manager.getActiveModemCount() : manager.getPhoneCount();
        for (int slot = 0; slot < Math.max(1, slots); slot++) {
            if (manager.getSimState(slot) != TelephonyManager.SIM_STATE_ABSENT) return true;
        }
        return false;
    }

    /**
     * This call's own recording, or null (CallRecordingPick): saved since the call started, the
     * length of this call, and never one already given to another call. Oppo saves late, so the
     * phone keeps looking for up to a minute instead of taking an older file (Oppo CPH2835, 20 Nov
     * 2026: the previous call's recording was sent for the next call). Nothing found or nothing
     * certain: nothing is sent, and the call says why ("recordingSkipped").
     */
    private JSONObject findRecording(JSONObject call, long waitMs) {
        if (!call.optBoolean("connected") || call.optLong("durationSeconds") <= 0) return null;
        if (!RecordingScanner.hasAudioAccess(activity) && !RecordingScanner.hasAllFilesAccess()
            && RecordingFolder.paths(activity).isEmpty()) return null;
        CallRecordingPick.Call wanted = CallRecordingPick.forTrackedCall(call);
        Map<String, Long> lengths = new HashMap<>();
        CallRecordingPick.Result result = CallRecordingPick.await(
            () -> RecordingScanner.list(activity, SCAN_LIMIT),
            wanted,
            usedRecordings(),
            item -> lengthMs(item, lengths),
            TimeZone.getDefault(),
            SystemClock::elapsedRealtime,
            CallTracker::sleep,
            waitMs,
            POLL_MS * 2
        );
        if (result.recording != null) {
            rememberUsed(wanted.key, result.recording);
            return result.recording;
        }
        put(call, "recordingSkipped", result.reason);
        Log.i(TAG, "No recording sent for this call: " + result.reason + " (" + result.files + " files seen)");
        CaptureScanReport.sendCallPick(activity, result.reason, result.files);
        return null;
    }

    /** The media index's length, or read from the file once per file and size; 0 when unknown. */
    private long lengthMs(JSONObject item, Map<String, Long> cache) {
        long known = item.optLong("durationMs");
        if (known > 0) return known;
        String key = item.optString("source") + "#" + item.optLong("size");
        Long cached = cache.get(key);
        if (cached != null) return cached;
        long ms = RecordingScanner.durationMs(activity, item.optString("source"));
        cache.put(key, ms);
        return ms;
    }

    private synchronized String usedRecordings() {
        return prefs().getString(USED, "");
    }

    private synchronized void rememberUsed(String callKey, JSONObject recording) {
        String used = CallRecordingPick.remember(prefs().getString(USED, ""), callKey, recording, CallRecordingPick.USED_MAX);
        prefs().edit().putString(USED, used).commit();
    }

    /**
     * Truecaller and similar apps open their own after-call screen on top of
     * "How did it go?" (Redmi audit #48). If something still covers the app a
     * few seconds after the call, it comes forward once more; if it still
     * can't, a notification asks the seller to log the call.
     */
    private void watchCovered(JSONObject call) {
        long started = call.optLong("startedMs");
        main.postDelayed(() -> {
            if (covered(started)) bringBack();
        }, COVER_RETRY_MS);
        main.postDelayed(() -> {
            // Also with the app closed by now: its page can't ask any more.
            if (latest(started) && !activity.hasWindowFocus()) AfterCall.ask(activity.getApplicationContext(), call);
            if (call.optString("appCallId").equals(following)) following = null;
        }, COVER_NOTICE_MS);
    }

    /** This call is still the latest and the app isn't the one in front. */
    private boolean covered(long started) {
        return latest(started) && !activity.hasWindowFocus() && !activity.isFinishing();
    }

    private boolean latest(long started) {
        JSONObject stored = load();
        return stored != null && stored.optLong("startedMs") == started;
    }

    /** Most phones return to the app after the call; this covers the ones that don't. */
    private void bringBack() {
        main.post(() -> {
            if (activity.hasWindowFocus() || activity.isFinishing()) return;
            try {
                Intent intent = new Intent(activity, MainActivity.class);
                intent.addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT | Intent.FLAG_ACTIVITY_SINGLE_TOP);
                activity.startActivity(intent);
            } catch (RuntimeException ignored) {
                // Android may not let an app come forward by itself; the page asks when it is opened.
            }
        });
    }

    private void watch() {
        if (watcher != null || !granted(activity, Manifest.permission.READ_PHONE_STATE)) return;
        telephony = (TelephonyManager) activity.getSystemService(Context.TELEPHONY_SERVICE);
        if (telephony == null) return;
        try {
            if (Build.VERSION.SDK_INT >= 31) {
                Watcher31 callback = new Watcher31(this);
                telephony.registerTelephonyCallback(ContextCompat.getMainExecutor(activity), callback);
                watcher = callback;
            } else {
                OldWatcher callback = new OldWatcher(this);
                telephony.listen(callback, PhoneStateListener.LISTEN_CALL_STATE);
                watcher = callback;
            }
        } catch (RuntimeException error) {
            // Without call state the call is finished when the person comes back.
            watcher = null;
        }
    }

    @SuppressWarnings("deprecation")
    private void unwatch() {
        Object current = watcher;
        watcher = null;
        if (telephony == null || current == null) return;
        try {
            if (Build.VERSION.SDK_INT >= 31 && current instanceof TelephonyCallback) {
                telephony.unregisterTelephonyCallback((TelephonyCallback) current);
            } else if (current instanceof PhoneStateListener) {
                telephony.listen((PhoneStateListener) current, PhoneStateListener.LISTEN_NONE);
            }
        } catch (RuntimeException ignored) {
            // Already gone.
        }
    }

    @SuppressWarnings("deprecation")
    private boolean phoneBusy() {
        if (!granted(activity, Manifest.permission.READ_PHONE_STATE)) return false;
        try {
            TelephonyManager manager = (TelephonyManager) activity.getSystemService(Context.TELEPHONY_SERVICE);
            return manager != null && manager.getCallState() != TelephonyManager.CALL_STATE_IDLE;
        } catch (RuntimeException error) {
            return false;
        }
    }

    @RequiresApi(31)
    private static final class Watcher31 extends TelephonyCallback implements TelephonyCallback.CallStateListener {

        private final CallTracker tracker;

        Watcher31(CallTracker tracker) {
            this.tracker = tracker;
        }

        @Override
        public void onCallStateChanged(int state) {
            tracker.onState(state);
        }
    }

    @SuppressWarnings("deprecation")
    private static final class OldWatcher extends PhoneStateListener {

        private final CallTracker tracker;

        OldWatcher(CallTracker tracker) {
            this.tracker = tracker;
        }

        @Override
        public void onCallStateChanged(int state, String phoneNumber) {
            tracker.onState(state);
        }
    }

    static String digits(String raw) {
        return raw == null ? "" : raw.replaceAll("\\D", "");
    }

    private SharedPreferences prefs() {
        return activity.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    private synchronized JSONObject load() {
        String raw = prefs().getString(LAST, null);
        if (raw == null) return null;
        try {
            return new JSONObject(raw);
        } catch (JSONException error) {
            return null;
        }
    }

    private synchronized void save(JSONObject call) {
        TrackedCalls.save(activity, call);
        if (!prefs().edit().putString(LAST, call.toString()).commit())
            throw new IllegalStateException("active_call_not_saved");
    }

    private synchronized void clear() {
        // The used recordings stay: a later call must never get one of them.
        prefs().edit().remove(LAST).apply();
    }

    private static JSONObject copy(JSONObject call) {
        try {
            return new JSONObject(call.toString());
        } catch (JSONException error) {
            return new JSONObject();
        }
    }

    private static void put(JSONObject json, String key, Object value) {
        try {
            json.put(key, value);
        } catch (JSONException ignored) {
            // Keys and values here are always valid.
        }
    }

    private static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
        }
    }
}
