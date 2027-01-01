package com.authorityclosers.salesxray;

import android.util.Log;
import androidx.appcompat.app.AppCompatActivity;
import java.util.Arrays;
import java.util.List;
import com.facebook.CallbackManager;
import com.facebook.FacebookCallback;
import com.facebook.FacebookException;
import com.facebook.FacebookSdk;
import com.facebook.login.LoginManager;
import com.facebook.login.LoginResult;

final class SocialLogin {
    static List<String> providers() { return Arrays.asList("google", "facebook"); }
    private static final String TAG = "SalesXraySignIn";
    private static final List<String> FACEBOOK_PERMISSIONS = Arrays.asList("public_profile", "email");

    static void facebook(AppCompatActivity activity, String appId, String clientToken, NativeSignIn.Done done) {
        try {
            FacebookSdk.setApplicationId(appId);
            FacebookSdk.setClientToken(clientToken);
            FacebookSdk.setAutoLogAppEventsEnabled(false);
            FacebookSdk.setAdvertiserIDCollectionEnabled(false);
            if (!FacebookSdk.isInitialized()) {
                // The app ID differs per environment, so the SDK starts here, not from the manifest.
                FacebookSdk.sdkInitialize(activity.getApplicationContext());
            }
        } catch (RuntimeException error) {
            Log.w(TAG, "Facebook sign-in: the SDK did not start");
            done.failed("unavailable");
            return;
        }
        LoginManager login = LoginManager.getInstance();
        CallbackManager callbacks = CallbackManager.Factory.create();
        login.registerCallback(
            callbacks,
            new FacebookCallback<LoginResult>() {
                @Override
                public void onSuccess(LoginResult result) {
                    login.unregisterCallback(callbacks);
                    String token = result.getAccessToken().getToken();
                    // Sales X-Ray keeps no Facebook token on the phone.
                    login.logOut();
                    done.token(token);
                }

                @Override
                public void onCancel() {
                    login.unregisterCallback(callbacks);
                    done.failed("cancelled");
                }

                @Override
                public void onError(FacebookException error) {
                    login.unregisterCallback(callbacks);
                    Log.w(TAG, "Facebook sign-in: " + error.getClass().getSimpleName());
                    done.failed("failed");
                }
            }
        );
        try {
            login.logIn(activity, callbacks, FACEBOOK_PERMISSIONS);
        } catch (RuntimeException error) {
            login.unregisterCallback(callbacks);
            Log.w(TAG, "Facebook sign-in: could not open");
            done.failed("unavailable");
        }
    }
}
