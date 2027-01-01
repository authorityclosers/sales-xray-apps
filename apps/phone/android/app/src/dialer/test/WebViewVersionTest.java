package com.authorityclosers.salesxray;

import static org.junit.Assert.*;
import org.junit.Test;

public class WebViewVersionTest {
    @Test public void requireTheShellsJavaScriptFeatures() {
        for (String version : new String[]{null, "", "unknown", "x97", "96", "96.0-vendor", "999999999999.0", "74.0.3729.185", "96.0.4664.141"})
            assertFalse(version, MainActivity.supportedProvider(version));
        for (String version : new String[]{"97", "97.x", "97.0.4692.98-xyz", "97.0.4692.98", "99.0.4844.88", "100.0.4896.60", "109.0.5414.123", "133.0.6943.137"})
            assertTrue(version, MainActivity.supportedProvider(version));
    }

    @Test public void nameTheComponentBeingUpdated() {
        assertEquals("Google Chrome", MainActivity.providerName("com.android.chrome"));
        assertEquals("Android System WebView", MainActivity.providerName("com.android.webview"));
        assertEquals("Android System WebView", MainActivity.providerName(null));
        assertEquals("com.google.android.webview.beta", MainActivity.providerName("com.google.android.webview.beta"));
    }

    @Test public void openTheStoreListingForTheActiveProvider() {
        assertEquals("com.android.chrome", MainActivity.storePackage("com.android.chrome"));
        assertEquals("com.google.android.webview.beta", MainActivity.storePackage("com.google.android.webview.beta"));
        assertEquals("com.google.android.webview", MainActivity.storePackage("com.android.webview"));
        assertEquals("com.google.android.webview", MainActivity.storePackage(null));
    }
}
