package com.authorityclosers.salesxray;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.SystemClock;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;
import androidx.work.ExistingWorkPolicy;
import androidx.work.OneTimeWorkRequest;
import androidx.work.WorkManager;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import javax.crypto.KeyGenerator;
import javax.crypto.Mac;
import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;
import org.json.JSONArray;
import org.json.JSONObject;

/** Equality only. The saved book has no numbers and its per-refresh key is never stored. */
final class LeadIndex {
    static final String KEY = "work_number_index";
    private static final String ALIAS = "sx-work-call-match";
    static final long TTL = TimeUnit.HOURS.toMillis(24);
    private final Mac mac;
    private final JSONObject tags;
    final JSONObject snapshot;

    private LeadIndex(JSONObject data) throws Exception {
        snapshot = data;
        tags = data.getJSONObject("tags");
        KeyStore keys = KeyStore.getInstance("AndroidKeyStore");
        keys.load(null);
        SecretKey key = (SecretKey) keys.getKey(ALIAS, null);
        if (key == null) {
            KeyGenerator generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_HMAC_SHA256, "AndroidKeyStore");
            generator.init(new KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_SIGN)
                .setDigests(KeyProperties.DIGEST_SHA256).build());
            key = generator.generateKey();
        }
        Mac derive = Mac.getInstance("HmacSHA256");
        derive.init(key);
        String context = data.getString("scope") + "/" + data.getString("salt");
        mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(derive.doFinal(context.getBytes(StandardCharsets.UTF_8)), "HmacSHA256"));
    }

    private String tag(String canonical) {
        return Base64.encodeToString(mac.doFinal(canonical.getBytes(StandardCharsets.UTF_8)), Base64.NO_WRAP);
    }

    String match(String raw, long date) {
        String canonical = CaptureRules.canonicalPhone(raw);
        long start = tags.optLong(tag(canonical), -1);
        return !canonical.isEmpty() && start > 0 && date >= start ? canonical : null;
    }

    static String build(Context c, String scope, Map<String, Long> numbers, JSONObject hours) throws Exception {
        int boot = CallLogSync.boot(c);
        if (boot < 0) return null;
        JSONObject data = new JSONObject().put("boot", boot).put("scope", scope).put("salt", UUID.randomUUID().toString())
            .put("tags", new JSONObject()).put("time", System.currentTimeMillis()).put("elapsed", SystemClock.elapsedRealtime())
            .put("person_id", scope.substring(scope.indexOf(':') + 1)).put("numbers", new JSONArray()).put("work_hours", hours);
        LeadIndex index = new LeadIndex(data);
        for (Map.Entry<String, Long> entry : numbers.entrySet())
            index.tags.put(index.tag(entry.getKey()), entry.getValue());
        return data.toString();
    }

    static boolean valid(long at, long now, long elapsed, long uptime) {
        return at > 0 && now >= at && now - at < TTL && elapsed >= 0 && uptime >= elapsed && uptime - elapsed < TTL;
    }

    static boolean expired(Context c, JSONObject data) {
        return data.optInt("boot", -1) < 0 || data.optInt("boot") != CallLogSync.boot(c) || !valid(data.optLong("time"), System.currentTimeMillis(), data.optLong("elapsed"), SystemClock.elapsedRealtime());
    }

    static LeadIndex open(Context c, String scope) {
        try {
            JSONObject data = new JSONObject(CallLogSync.prefs(c).getString(KEY, "{}"));
            if (!scope.equals(data.getString("scope")) || expired(c, data)) return null;
            return new LeadIndex(data);
        } catch (Exception unavailable) { return null; }
    }

    static void scheduleExpiry(Context c) {
        WorkManager.getInstance(c).enqueueUniqueWork(KEY, ExistingWorkPolicy.REPLACE,
            new OneTimeWorkRequest.Builder(IndexExpiry.class).setInitialDelay(TTL, TimeUnit.MILLISECONDS).build());
    }
}
