package com.authorityclosers.salesxray;

import android.content.Context;
import androidx.annotation.NonNull;
import androidx.work.WorkerParameters;

/** Follows the server's analysis after the upload job has successfully finished. Never sends audio. */
public class CaptureAnalysisWorker extends CaptureUploadWorker {
    public CaptureAnalysisWorker(@NonNull Context c, @NonNull WorkerParameters p) { super(c, p); }
    @Override boolean analysisOnly() { return true; }
}
