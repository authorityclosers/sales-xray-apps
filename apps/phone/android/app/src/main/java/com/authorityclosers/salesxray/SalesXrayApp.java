package com.authorityclosers.salesxray;

import android.app.Application;
import androidx.annotation.NonNull;
import androidx.work.Configuration;

/** Starts Firebase early when lead alerts are on, so an alert can arrive with the app closed. */
public class SalesXrayApp extends Application implements Configuration.Provider {

    /** Android started this process to show a screen, not for an alert, a job or the call recorder (WebViewStart). */
    private static boolean startedForScreen;
    /** A screen has opened in this process. */
    private static boolean screenOpened;

    /**
     * Whether the screen opening now is the one Android started this process for: the first screen of a process
     * started to show one. A process a lead alert or a background job started, or a later screen, says nothing about
     * the start by its age (sx.app_launch). Main thread.
     */
    static boolean opensForStart() {
        boolean first = startedForScreen && !screenOpened;
        screenOpened = true;
        return first;
    }

    @Override
    public void onCreate() {
        super.onCreate();
        // Opening a screen: WebView's engine starts in the background while Android creates it (bug #67).
        startedForScreen = WebViewStart.ifOpening(this);
        // "SalesXrayApp/<this build's version>" for the page and the app's own calls.
        AppUserAgent.remember(this);
        // The first process after package replacement may be a worker, receiver or screen.
        if (!BuildConfig.DIRECT) CallLogSync.retireLegacyAtStart(this);
        // The seller's Light, Dark or System pick, before any screen opens.
        NightMode.applySaved(this);
        LeadAlerts.init(this);
    }

    /**
     * WorkManager starts the first time the app uses it (call logging, call capture), on that thread, not on the
     * main thread at every start (about 0.24 s on a Note 8 Pro; the manifest turns its start-up provider off).
     */
    @NonNull
    @Override
    public Configuration getWorkManagerConfiguration() {
        // WorkManager's own JobScheduler ids stay below the call-end trigger's job (CaptureTriggerJob.JOB_ID).
        return new Configuration.Builder().setJobSchedulerJobIdRange(0, 999_999_999).build();
    }
}
