package com.authorityclosers.salesxray;

import androidx.appcompat.app.AppCompatActivity;


/** Instrumentation host for the system permission prompt with no account or site. */
public final class HistoryPromptActivity extends AppCompatActivity {
    PhoneBridge bridge;

    @Override public void onRequestPermissionsResult(int code, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(code, permissions, results);
        if (bridge != null) bridge.onPermissionResult(code);
    }

    @Override protected void onDestroy() {
        if (bridge != null) bridge.destroy();
        super.onDestroy();
    }
}
