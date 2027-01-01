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
import java.util.HashSet;
import java.util.Set;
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
    private final Set<String> tags = new HashSet<>();
    final JSONObject snapshot;

    private LeadIndex(JSONObject data) throws Exception {
        snapshot = data;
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

    String match(String raw) {
        String canonical = CaptureRules.canonicalPhone(raw);
        return !canonical.isEmpty() && tags.contains(tag(canonical)) ? canonical : null;
    }

    static String build(String scope, Set<String> numbers, JSONObject hours) throws Exception {
        JSONObject data = new JSONObject().put("scope", scope).put("salt", UUID.randomUUID().toString())
            .put("time", System.currentTimeMillis()).put("elapsed", SystemClock.elapsedRealtime())
            .put("person_id", scope.substring(scope.indexOf(':') + 1)).put("numbers", new JSONArray()).put("work_hours", hours);
        LeadIndex index = new LeadIndex(data);
        for (String number : numbers) index.tags.add(index.tag(number));
        return data.put("tags", new JSONArray(index.tags)).toString();
    }

    static boolean valid(long at, long now, long elapsed, long uptime) {
        return at > 0 && now >= at && now - at < TTL && (uptime < elapsed || uptime - elapsed < TTL);
    }

    static boolean expired(JSONObject data) {
        return !valid(data.optLong("time"), System.currentTimeMillis(), data.optLong("elapsed"), SystemClock.elapsedRealtime());
    }

    static LeadIndex open(SharedPreferences p, String scope) {
        try {
            JSONObject data = new JSONObject(p.getString(KEY, "{}"));
            if (!scope.equals(data.getString("scope")) || expired(data)) return null;
            LeadIndex index = new LeadIndex(data);
            JSONArray tags = data.getJSONArray("tags");
            for (int i = 0; i < tags.length(); i++) index.tags.add(tags.getString(i));
            return index;
        } catch (Exception unavailable) { return null; }
    }

    static void scheduleExpiry(Context c) {
        WorkManager.getInstance(c).enqueueUniqueWork(KEY, ExistingWorkPolicy.REPLACE,
            new OneTimeWorkRequest.Builder(IndexExpiry.class).setInitialDelay(TTL, TimeUnit.MILLISECONDS).build());
    }
}
