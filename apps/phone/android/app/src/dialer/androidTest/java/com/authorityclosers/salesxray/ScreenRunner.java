package com.authorityclosers.salesxray;

import android.os.Bundle;
import androidx.test.runner.AndroidJUnitRunner;

/** Run just the installed journey when a device service supplies no test selection. */
public class ScreenRunner extends AndroidJUnitRunner {
    @Override public void onCreate(Bundle args) {
        if (!args.containsKey("class")) args.putString("class", ScreenMatrixTest.class.getName() + "#demoWalk");
        super.onCreate(args);
    }
}
