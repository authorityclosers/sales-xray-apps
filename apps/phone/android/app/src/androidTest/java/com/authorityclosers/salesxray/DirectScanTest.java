package com.authorityclosers.salesxray;

import static org.junit.Assert.*;

import android.content.ContentProvider;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.SharedPreferences;
import android.content.pm.ProviderInfo;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.webkit.CookieManager;
import androidx.test.platform.app.InstrumentationRegistry;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLStreamHandler;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.BeforeClass;
import org.junit.Test;

/** Use a fresh offline test install on API 29 or later. Both history and HTTPS are in memory. */
public class DirectScanTest {
    private final Context app = InstrumentationRegistry.getInstrumentation().getTargetContext();
    private final SharedPreferences log = app.getSharedPreferences("sx_call_log", 0);
    private final SharedPreferences offers = app.getSharedPreferences("sx_recording_queue", 0);
    private static final List<ByteArrayOutputStream> posts = new ArrayList<>();
    private static Runnable onBook, onBatch, onRow;
    private static String book, person;
    private Context fixture;
    private boolean stopped;

    @BeforeClass public static void transport() {
        URL.setURLStreamHandlerFactory(protocol -> !"https".equals(protocol) ? null : new URLStreamHandler() {
            @Override protected HttpURLConnection openConnection(URL url) {
                return new HttpURLConnection(url) {
                    @Override public void disconnect() {}
                    @Override public boolean usingProxy() { return false; }
                    @Override public void connect() {}
                    @Override public int getResponseCode() { return 200; }
                    @Override public OutputStream getOutputStream() {
                        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
                        posts.add(bytes);
                        return bytes;
                    }
                    @Override public InputStream getInputStream() {
                        boolean get = url.getPath().endsWith("/phone-book");
                        (get ? onBook : onBatch).run();
                        String body = get ? "{\"person_id\":\"" + person + "\",\"numbers\":" + book + "}"
                            : "{\"logged\":1,\"calls\":[{\"log_id\":\"1\",\"lead_id\":\"lead\",\"event_id\":\"event\"}]}";
                        return new ByteArrayInputStream(body.getBytes(StandardCharsets.UTF_8));
                    }
                };
            }
        });
    }

    @Before public void start() {
        posts.clear();
        person = "fixture-A";
        onBook = onBatch = onRow = () -> {};
        book = "[\"+916581234567\"]";
        assertTrue(log.edit().clear().putBoolean("on", true).putLong("since", 1).commit());
        assertTrue(offers.edit().clear().commit());
        CookieManager.getInstance().setCookie(LeadAlerts.serverUrl(app), "sx_fixture=scan; Secure; Path=/");
        ContentProvider history = new ContentProvider() {
            @Override public boolean onCreate() { return true; }
            @Override public String getType(Uri uri) { return null; }
            @Override public Uri insert(Uri uri, ContentValues values) { throw new AssertionError(); }
            @Override public int delete(Uri uri, String where, String[] args) { throw new AssertionError(); }
            @Override public int update(Uri uri, ContentValues values, String where, String[] args) { throw new AssertionError(); }
            @Override public Cursor query(Uri uri, String[] columns, String where, String[] args, String order) {
                MatrixCursor rows = new MatrixCursor(columns) {
                    @Override public String getString(int column) {
                        if (getPosition() == 1 && column == 1) onRow.run();
                        return super.getString(column);
                    }
                };
                long date = System.currentTimeMillis() - 60000;
                for (int i = 0; i < 102; i++) {
                    rows.addRow(new Object[] { i, i == 0 ? "+6581234567" : "6581234567", date + i, 15, 1, "" });
                }
                return rows;
            }
        };
        ProviderInfo info = new ProviderInfo();
        info.authority = "call_log";
        history.attachInfo(app, info);
        fixture = new ContextWrapper(app) {
            @Override public int checkPermission(String permission, int pid, int uid) {
                // Read only the in-memory provider, without a device grant.
                if (android.Manifest.permission.READ_CALL_LOG.equals(permission)) return 0;
                return super.checkPermission(permission, pid, uid);
            }
            @Override public ContentResolver getContentResolver() { return ContentResolver.wrap(history); }
        };
    }

    @After public void stop() {
        CallLogSync.setOn(app, false, "");
    }

    private void off() {
        stopped = true;
        CallLogSync.setOn(app, false, "");
    }

    private void checkStop(int batches) {
        CallLogSync.run(fixture);
        assertTrue("reached switch", stopped);
        assertEquals("batches at switch", batches, posts.size());
        assertFalse(log.contains("last_sync"));
        assertFalse(log.contains("unknown"));
        assertFalse(offers.contains("queue"));
    }

    @Test public void offWithinRow() {
        onRow = this::off;
        checkStop(0);
        assertFalse(log.contains("device"));
        assertEquals(1, log.getLong("since", 0));
    }

    @Test public void offBetweenBatches() {
        onBatch = this::off;
        checkStop(1);
        assertEquals(1, log.getLong("since", 0));
    }

    @Test public void offDuringFinalReply() {
        onBatch = () -> {
            if (posts.size() == 2) off();
        };
        checkStop(2);
        assertEquals(1, log.getLong("since", 0));
        assertFalse(log.contains("state"));
    }

    @Test public void newIntervalStartsIndependently() {
        onBook = () -> {
            off();
            assertTrue(CallLogSync.setOn(app, true, "fixture"));
        };
        checkStop(0);
        assertFalse(log.contains("person"));
        assertEquals("never", log.getString("state", ""));
    }

    @Test public void secondBookKeepsItsCountry() throws Exception {
        person = "fixture-B";
        book = "[\"+6581234567\"]";
        CallLogSync.run(fixture);
        assertEquals(1, posts.size());
        org.json.JSONArray calls = new JSONObject(posts.get(0).toString("UTF-8")).getJSONArray("calls");
        assertEquals(1, calls.length());
        assertEquals("0", calls.getJSONObject(0).getString("log_id"));
        assertEquals("+6581234567", calls.getJSONObject(0).getString("number"));
        assertEquals(15, calls.getJSONObject(0).getInt("duration_seconds"));
    }

    @Test public void multipleEntriesNeedManualSelection() {
        book = "[\"+916581234567\",\"6581234567\"]";
        CallLogSync.run(fixture);
        assertEquals("ok", log.getString("state", ""));
        assertTrue(posts.isEmpty());
    }

    @Test public void oneLeadPerNumber() throws Exception {
        CallLogSync.run(fixture);
        assertEquals(2, posts.size());
        assertEquals(100, new JSONObject(posts.get(0).toString("UTF-8")).getJSONArray("calls").length());
        assertEquals(1, new JSONObject(posts.get(1).toString("UTF-8")).getJSONArray("calls").length());
        assertTrue(log.getString("unknown", "").contains("+6581234567"));
        assertTrue(offers.getString("queue", "").contains("+916581234567"));
    }
}
