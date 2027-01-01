package com.authorityclosers.salesxray;

import androidx.appcompat.app.AppCompatActivity;
import android.os.Bundle;

/** Instrumentation host for the system permission prompt with no account or site. */
public final class HistoryPromptActivity extends AppCompatActivity {
    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        if (saved == null && !CallLogSync.hasAccess(this)) CallLogSync.requestAccess(this, 1);
    }
}
