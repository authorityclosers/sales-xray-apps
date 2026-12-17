package com.authorityclosers.salesxray;

import android.Manifest;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import android.webkit.WebView;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;
import androidx.webkit.JavaScriptReplyProxy;
import androidx.webkit.WebViewCompat;
import androidx.webkit.WebViewFeature;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Set;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * Ask Dipak's microphone in the app (SpeechRules): the page's window.SpeechRecognition runs on
 * Android's SpeechRecognizer. The microphone is used only between the seller's tap on the mic and the
 * end of what they say; no audio is saved by the app. Before Android's own question, the app says once
 * why it wants the microphone (Play's prominent-disclosure rule).
 */
final class Speech {

    static final int REQUEST = 7108;
    private static final String PREFS = "sx_speech";
    private static final String EXPLAINED = "explained";

    private final AppCompatActivity activity;
    private final Handler main = new Handler(Looper.getMainLooper());
    private SpeechRecognizer recognizer;
    private JavaScriptReplyProxy page;
    private String session;
    private String language;
    private boolean waitingForPermission;

    private Speech(AppCompatActivity activity) {
        this.activity = activity;
    }

    /** The SXSpeech channel and window.SpeechRecognition on our hosts; null when this WebView can't. */
    static Speech install(AppCompatActivity activity, WebView webView, Set<String> hosts) {
        if (!Permissions.declared(activity, Manifest.permission.RECORD_AUDIO)) return null;
        if (
            !WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER) ||
            !WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)
        ) return null;
        Set<String> origins = new HashSet<>();
        for (String host : hosts) origins.add("https://" + host);
        Speech speech = new Speech(activity);
        try {
            WebViewCompat.addWebMessageListener(webView, SpeechRules.CHANNEL, origins, (view, message, origin, isMainFrame, reply) -> {
                if (!isMainFrame || message.getData() == null) return;
                speech.handle(message.getData(), reply);
            });
            WebViewCompat.addDocumentStartJavaScript(webView, SpeechRules.script(), origins);
        } catch (RuntimeException unsupported) {
            return null;
        }
        return speech;
    }

    private void handle(String raw, JavaScriptReplyProxy reply) {
        JSONObject message;
        try {
            message = new JSONObject(raw);
        } catch (JSONException bad) {
            return;
        }
        String asked = message.optString("session");
        switch (message.optString("cmd")) {
            case "start":
                start(asked, message.optString("lang"), reply);
                break;
            case "stop":
                if (asked.equals(session) && recognizer != null) recognizer.stopListening();
                break;
            case "abort":
                if (asked.equals(session)) cancel();
                break;
            default:
                break;
        }
    }

    private void start(String asked, String lang, JavaScriptReplyProxy reply) {
        cancel();
        page = reply;
        session = asked;
        language = SpeechRules.language(lang);
        if (!SpeechRecognizer.isRecognitionAvailable(activity)) {
            finish("service-not-allowed");
            return;
        }
        if (granted()) {
            listen();
            return;
        }
        if (PermissionAsks.blocked(activity, Manifest.permission.RECORD_AUDIO)) {
            String mine = session;
            new AlertDialog.Builder(activity)
                .setTitle("Microphone is off")
                .setMessage(SpeechRules.BLOCKED)
                .setNegativeButton("Type instead", null)
                .setPositiveButton("Open settings", (dialog, which) -> openSettings())
                .show();
            if (mine.equals(session)) finish("not-allowed");
            return;
        }
        if (explained()) {
            ask();
            return;
        }
        String mine = session;
        new AlertDialog.Builder(activity)
            .setTitle(SpeechRules.EXPLAINER_TITLE)
            .setMessage(SpeechRules.EXPLAINER)
            .setNegativeButton("Not now", (dialog, which) -> {
                if (mine.equals(session)) finish("not-allowed");
            })
            .setOnCancelListener(dialog -> {
                if (mine.equals(session)) finish("not-allowed");
            })
            .setPositiveButton("Continue", (dialog, which) -> {
                activity.getSharedPreferences(PREFS, 0).edit().putBoolean(EXPLAINED, true).apply();
                if (mine.equals(session)) ask();
            })
            .show();
    }

    private void ask() {
        waitingForPermission = true;
        PermissionAsks.asked(activity, Manifest.permission.RECORD_AUDIO);
        ActivityCompat.requestPermissions(activity, new String[] { Manifest.permission.RECORD_AUDIO }, REQUEST);
    }

    /** From MainActivity: Android answered the microphone question. */
    void onPermissionResult(int requestCode) {
        if (requestCode != REQUEST || !waitingForPermission) return;
        waitingForPermission = false;
        if (session == null) return;
        if (granted()) listen();
        else finish("not-allowed");
    }

    private void listen() {
        try {
            recognizer = SpeechRecognizer.createSpeechRecognizer(activity);
        } catch (RuntimeException unavailable) {
            finish("service-not-allowed");
            return;
        }
        final String mine = session;
        final SpeechRecognizer active = recognizer;
        active.setRecognitionListener(new RecognitionListener() {
            @Override
            public void onReadyForSpeech(Bundle params) {
                if (current(active)) send(mine, "start", null);
            }

            @Override
            public void onBeginningOfSpeech() {
                if (current(active)) send(mine, "speechstart", null);
            }

            @Override
            public void onRmsChanged(float rmsdB) {}

            @Override
            public void onBufferReceived(byte[] buffer) {}

            @Override
            public void onEndOfSpeech() {}

            @Override
            public void onError(int error) {
                if (current(active)) finish(SpeechRules.shown(SpeechRules.error(error)));
            }

            @Override
            public void onResults(Bundle results) {
                if (!current(active)) return;
                ArrayList<String> words = results == null ? null : results.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
                String text = words == null || words.isEmpty() ? "" : words.get(0);
                if (text == null || text.trim().isEmpty()) {
                    finish(null);
                    return;
                }
                JSONObject result = new JSONObject();
                try {
                    result.put("text", text.trim());
                } catch (JSONException ignored) {}
                send(mine, "result", result);
                finish(null);
            }

            @Override
            public void onPartialResults(Bundle partialResults) {}

            @Override
            public void onEvent(int eventType, Bundle params) {}
        });
        Intent intent = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE, language)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, language)
            .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, false)
            .putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            .putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, activity.getPackageName());
        try {
            active.startListening(intent);
        } catch (RuntimeException failed) {
            finish("audio-capture");
        }
    }

    private boolean current(SpeechRecognizer active) {
        return recognizer == active && session != null;
    }

    /** An error (or none), then the end; the recogniser is let go. */
    private void finish(String error) {
        String mine = session;
        if (mine == null) return;
        if (error != null) {
            JSONObject detail = new JSONObject();
            try {
                detail.put("code", error);
            } catch (JSONException ignored) {}
            send(mine, "error", detail);
        }
        send(mine, "end", null);
        release();
        session = null;
    }

    /** The app went to the background: listening ends, and the page hears that it ended. */
    void stopped() {
        if (waitingForPermission) return;
        if (session == null) return;
        finish(null);
    }

    /** The page aborted or started again: nothing more is sent for the old session. */
    void cancel() {
        waitingForPermission = false;
        release();
        session = null;
    }

    private void release() {
        SpeechRecognizer active = recognizer;
        recognizer = null;
        if (active == null) return;
        try {
            active.cancel();
        } catch (RuntimeException ignored) {}
        try {
            active.destroy();
        } catch (RuntimeException ignored) {}
    }

    private void send(String mine, String type, JSONObject extra) {
        JavaScriptReplyProxy proxy = page;
        if (proxy == null) return;
        JSONObject message = extra == null ? new JSONObject() : extra;
        try {
            message.put("type", type);
            message.put("session", mine);
        } catch (JSONException ignored) {}
        String text = message.toString();
        main.post(() -> {
            try {
                proxy.postMessage(text);
            } catch (RuntimeException ignored) {
                // The page went away.
            }
        });
    }

    private boolean granted() {
        return ContextCompat.checkSelfPermission(activity, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED;
    }

    private boolean explained() {
        return activity.getSharedPreferences(PREFS, 0).getBoolean(EXPLAINED, false);
    }

    private void openSettings() {
        try {
            activity.startActivity(
                new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", activity.getPackageName(), null))
            );
        } catch (RuntimeException ignored) {}
    }
}
