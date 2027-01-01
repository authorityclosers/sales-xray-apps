package com.authorityclosers.salesxray;

import android.app.Activity;
import android.os.Bundle;

/** Instrumentation host for the system permission prompt with no account or site. */
public final class HistoryPromptActivity extends Activity {
    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        if (saved == null) CallLogSync.requestAccess(this, 1);
    }
}
