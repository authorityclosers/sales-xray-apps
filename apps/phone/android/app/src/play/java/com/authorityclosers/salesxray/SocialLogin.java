package com.authorityclosers.salesxray;

import androidx.appcompat.app.AppCompatActivity;
import java.util.Collections;
import java.util.List;

final class SocialLogin {
    static List<String> providers() { return Collections.singletonList("google"); }
    static void facebook(AppCompatActivity activity, String appId, String clientToken, NativeSignIn.Done done) {
        done.failed("unavailable");
    }
}
