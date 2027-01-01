package com.authorityclosers.salesxray;

import static org.junit.Assert.*;

import android.Manifest;
import android.app.Instrumentation;
import android.app.NotificationManager;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.os.SystemClock;
import android.view.accessibility.AccessibilityNodeInfo;
import androidx.test.core.app.ActivityScenario;
import androidx.test.core.app.ApplicationProvider;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.TimeUnit;
import androidx.work.WorkInfo;
import androidx.work.WorkManager;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;

/** Runner starts each phase in a new process. No account, real call, or external service. */
@RunWith(AndroidJUnit4.class)
public class CompanyJourneyTest {
    private final Context c = ApplicationProvider.getApplicationContext();
    private static final String SCOPE = "workspace:seller";
    private static final String LEAD = "5".repeat(10);
    private static final String OTHER = "4".repeat(10);

    private final class Fixture extends CallLogSource {
        int bookCode = 200, sendCode = 200, slots = 1, checks, scans, posts, beats;
        String workspace = "workspace", person = "seller";
        final Set<String> received = new HashSet<>();
        long start;
        boolean rows = true;
        int pageSize;
        boolean volume, noAccounts, clockBack;
        long latest, queriedFrom, assigned = 1;
        int localRow;
        CountDownLatch reading, resume;

        Fixture() { super(c); start = Math.max(CallLogSync.status(c).optLong("fromMs"), CallLogSync.prefs(c).getLong("window_start", 0)); }
        long anchor;
        @Override long anchorDate(long id, long floor) { return anchor; }
        @Override long newestId() { return latest; }
        boolean sameHandle;
        String component = "";
        @Override String layout() { return Integer.toString(slots); }
        @Override int ready() { return slots; }
        @Override Cursor lines(long floor) {
            MatrixCursor lines = new MatrixCursor(new String[]{"account", "date", "component"});
            if (noAccounts) return lines;
            lines.addRow(new Object[]{"line-a", start, component});
            if (slots == 2) lines.addRow(new Object[]{sameHandle ? "line-a" : "line-b", start + 2, component});
            return lines;
        }
        @Override Cursor history(String[] columns, long floor, long from, long id) {
            scans++;
            queriedFrom = from;
            assertTrue(floor >= start);
            MatrixCursor result = new MatrixCursor(columns) {
                @Override public String getString(int column) {
                    if (reading != null && column == 1 && getLong(0) == 4) {
                        reading.countDown();
                        try { assertTrue(resume.await(45, TimeUnit.SECONDS)); }
                        catch (InterruptedException e) { throw new AssertionError(e); }
                    }
                    return super.getString(column);
                }
            };
            if (pageSize > 0) {
                assertTrue(idOrder);
                for (long n = afterId + 1; n <= pageSize; n++)
                    result.addRow(new Object[]{n, n == 601 ? LEAD : OTHER, start, 27, 1, "line-a", component});
            } else if (localRow > 0) {
                result.addRow(new Object[]{localRow, localRow == 7 ? OTHER : LEAD, start, 27, 1, "line-a", component});
            } else if (clockBack) {
                result.addRow(new Object[]{1, LEAD, start, 30, 1, "line-a", component});
                result.addRow(new Object[]{2, LEAD, start + 1, 30, 1, "line-a", component});
            } else if (volume) {
                // In every group of three, two lead calls and one unrelated call share a timestamp.
                for (int n = 0; n < 300; n++)
                    result.addRow(new Object[]{100 + n, n % 3 == 2 ? OTHER : LEAD, start, 15, 1, "line-a", component});
            } else if (rows) {
                result.addRow(new Object[]{1, LEAD, start - 1, 31, 2, "line-a", component});
                result.addRow(new Object[]{2, LEAD, start, 33, 2, "line-a", component});
                result.addRow(new Object[]{6, "+" + LEAD, start, 34, 1, "line-a", component});
                result.addRow(new Object[]{3, OTHER, start + 1, 35, 1, "line-a", component});
                if (slots == 2) {
                    result.addRow(new Object[]{4, LEAD, start + 2, 38, 2, "line-b", component});
                    result.addRow(new Object[]{5, LEAD, start + 3, 25, 2, null, component});
                }
            }
            return result;
        }
        @Override CallLogSync.Response book() {
            checks++;
            try {
                JSONObject book = new JSONObject().put("tenant_id", workspace).put("person_id", person)
                    .put("organisation_workspace", true).put("numbers", new JSONArray().put(LEAD));
                if (assigned > 0) book.put("since", new JSONObject().put(LEAD, assigned));
                return new CallLogSync.Response(bookCode, bookCode == 200 ? book.toString() : null);
            } catch (Exception e) { throw new AssertionError(e); }
        }
        @Override CallLogSync.Response post(String path, String body, String scope) {
            assertEquals(SCOPE, scope);
            assertFalse(body.contains(OTHER));
            assertFalse(body.contains("line-"));
            try {
                JSONObject request = new JSONObject(body);
                if (path.equals("/v1/sales-xray/call-ai/capture-setup/call-log-health")) {
                    assertEquals(4, request.length());
                    assertTrue(request.has("lastCheckedAt") && request.has("waiting") && request.has("state"));
                    assertEquals(BuildConfig.VERSION_NAME, request.getString("appVersion"));
                    beats++;
                    return new CallLogSync.Response(200, "{\"ok\":true}");
                }
                assertEquals("/v1/lead-desk/phone-log", path);
                posts++;
                JSONArray calls = request.getJSONArray("calls");
                if (volume) {
                    assertEquals(100, calls.length());
                    int added = 0;
                    for (int i = 0; i < calls.length(); i++) {
                        JSONObject call = calls.getJSONObject(i);
                        assertTrue(LEAD.equals(call.getString("number")));
                        assertFalse(call.has("localAccount"));
                        assertTrue((call.getInt("log_id") - 100) % 3 != 2);
                        if (received.add(PendingCallRules.key(call))) added++;
                    }
                    return new CallLogSync.Response(200, new JSONObject().put("logged", added)
                        .put("already", calls.length() - added).put("skipped", 0).toString());
                }
                assertEquals(1, calls.length());
                JSONObject call = calls.getJSONObject(0);
                assertTrue(LEAD.equals(call.getString("number")));
                assertEquals(localRow == -1 ? "8" : slots == 2 ? "4" : "2", call.getString("log_id"));
                if (sendCode != 200) return new CallLogSync.Response(sendCode, null);
                boolean first = received.add(request.getString("device_id") + ":" + PendingCallRules.key(call));
                return new CallLogSync.Response(200, new JSONObject().put("logged", first ? 1 : 0)
                    .put("already", first ? 0 : 1).put("skipped", 0).toString());
            } catch (Exception e) { throw new AssertionError(e); }
        }
    }

    private CompanyConsent.Yes tap(String scope) {
        AtomicReference<CompanyConsent.Yes> answer = new AtomicReference<>();
        try (ActivityScenario<HistoryPromptActivity> host = ActivityScenario.launch(HistoryPromptActivity.class)) {
            host.onActivity(a -> {
                android.app.Dialog page = CompanyConsent.show(a, "Team", scope, LeadAlerts.serverUrl(c), answer::set);
                assertTrue(page.isShowing());
                page.findViewById(android.R.id.button1).performClick();
                assertFalse(page.isShowing());
            });
        }
        return answer.get();
    }

    private void environment(String name, Object value) throws Exception {
        PhoneEnvironment.class.getDeclaredField(name).set(null, value);
    }

    private void worker(Fixture f) throws Exception {
        environment("endpoint", f);
        try {
            androidx.work.testing.TestWorkerBuilder.from(c, CallLogWorker.class, Runnable::run).build().doWork();
        } finally { environment("endpoint", null); }
    }

    private void enable() {
        assertFalse(CallLogSync.setOn(c, true, ""));
        assertTrue(CallLogSync.accept(c, tap(SCOPE), SCOPE));
    }

    private final class Page implements AutoCloseable {
        final ActivityScenario<HistoryPromptActivity> activity = ActivityScenario.launch(HistoryPromptActivity.class);
        final java.util.concurrent.BlockingQueue<String> results = new java.util.concurrent.LinkedBlockingQueue<>();
        android.webkit.WebView view;

        Page() throws Exception {
            activity.onActivity(a -> {
                view = new android.webkit.WebView(a);
                view.getSettings().setBlockNetworkLoads(true);
                view.getSettings().setJavaScriptEnabled(true);
                a.setContentView(view);
                a.bridge = new PhoneBridge(a, view, null);
                a.bridge.attach();
                view.setWebChromeClient(new android.webkit.WebChromeClient() {
                    @Override public void onReceivedTitle(android.webkit.WebView web, String title) {
                        if (title.startsWith("result-")) results.add(title.substring(7));
                    }
                });
                view.loadDataWithBaseURL(LeadAlerts.serverUrl(c) + "/", "<script>"
                    + "SXPhone.addEventListener('message',e=>{const r=JSON.parse(e.data);"
                    + "document.title='result-'+JSON.stringify(r)});document.title='result-ready';"
                    + "</script>", "text/html", "UTF-8", null);
            });
            assertEquals("ready", results.poll(20, TimeUnit.SECONDS));
        }

        void send(String method, int id, String arguments) {
            activity.onActivity(a -> view.evaluateJavascript(
                "SXPhone.postMessage(JSON.stringify({id:'q" + id + "',method:'" + method + "',args:" + arguments + "}))", null));
        }

        JSONObject answer() throws Exception {
            String result = results.poll(20, TimeUnit.SECONDS);
            assertNotNull("Page response", result);
            return new JSONObject(result);
        }

        void tapPositive(boolean tap) {
            java.util.concurrent.atomic.AtomicBoolean shown = new java.util.concurrent.atomic.AtomicBoolean();
            for (int n = 0; n < 200 && !shown.get(); n++) {
                SystemClock.sleep(75);
                activity.onActivity(a -> {
                    android.app.Dialog dialog = a.bridge.currentPage();
                    if (dialog == null || !dialog.isShowing()) return;
                    shown.set(true);
                    android.view.View button = dialog.findViewById(android.R.id.button1);
                    assertTrue(button.getFilterTouchesWhenObscured());
                    if (tap) button.performClick();
                });
            }
            assertTrue("Native page", shown.get());
        }

        @Override public void close() { activity.close(); }
    }

    @Test public void pageSetupAndSessionChanges() throws Exception {
        Fixture f = new Fixture();
        f.rows = false;
        environment("endpoint", f);
        try (Page page = new Page()) {
            page.send("callLogSetup", 1, "{on:true}");
            page.tapPositive(false);
            page.send("callLogSession", 2, "{}");
            JSONObject cancelled = page.answer();
            assertEquals("q1", cancelled.getString("id"));
            assertEquals("cancelled", cancelled.getString("error"));
            assertEquals("q2", page.answer().getString("id"));
            assertFalse(CallLogSync.isOn(c));
            page.send("callLogSetup", 3, "{on:true}");
            page.tapPositive(true);
            assertTrue(page.answer().getJSONObject("result").getBoolean("on"));
            page.send("chooseSim", 4, "{}");
            page.tapPositive(false);
            page.send("chooseSim", 5, "{}");
            assertEquals("q4", page.answer().getString("id"));
            page.tapPositive(false);
            page.send("callLogSignOut", 6, "{}");
            assertEquals("q5", page.answer().getString("id"));
            assertEquals("q6", page.answer().getString("id"));
            assertFalse(CallLogSync.prefs(c).contains(CallLogSync.SESSION));
            page.send("checkCallsNow", 7, "{}");
            assertTrue(page.answer().getBoolean("ok"));
            assertTrue(CallLogSync.prefs(c).contains(CallLogSync.SESSION));
        } finally { environment("endpoint", null); }
        CallLogSync.setOn(c, false, "");
    }

    @Test public void firstStart() throws Exception {
        assertTrue(BuildConfig.COMPANY);
        assertTrue(AppUserAgent.current().endsWith(" SalesXrayCompany/1"));
        assertArrayEquals(new String[]{Manifest.permission.READ_CALL_LOG}, CallLogSync.wanted());
        assertEquals("off", CallLogHealth.read(c).getString("state"));
        assertFalse(CallLogSync.hasAccess(c));
        assertEquals(Intent.ACTION_OPEN_DOCUMENT, RecordingPicker.intent(c, null).getAction());
        assertTrue(ShareIn.wants(new Intent(Intent.ACTION_SEND).setType("audio/*")));
        assertFalse(RecordingFolder.supported());
        Fixture off = new Fixture();
        CallLogSync.run(c, 0, off);
        assertEquals(0, off.checks);
        CallLogSync.authorize(c, SCOPE);
        Instrumentation test = InstrumentationRegistry.getInstrumentation();
        Fixture endpoint = new Fixture();
        endpoint.rows = false;
        environment("endpoint", endpoint);
        try (Page page = new Page()) {
            page.send("callLogSetup", 1, "{on:true}");
            page.tapPositive(true);
            assertFalse(CallLogSync.isOn(c));
            assertFalse(CallLogSync.hasAccess(c));
            boolean clicked = false;
            for (int i = 0; i < 100 && !clicked; i++) {
                SystemClock.sleep(150);
                AccessibilityNodeInfo root = test.getUiAutomation().getRootInActiveWindow();
                if (root == null) continue;
                for (AccessibilityNodeInfo item : root.findAccessibilityNodeInfosByText("Allow")) {
                    if ("Allow".equalsIgnoreCase(String.valueOf(item.getText())) && item.isClickable()) {
                        clicked = item.performAction(AccessibilityNodeInfo.ACTION_CLICK);
                        break;
                    }
                }
            }
            assertTrue("Call history question", clicked);
            for (int i = 0; i < 50 && !CallLogSync.hasAccess(c); i++) SystemClock.sleep(100);
            assertTrue(CallLogSync.hasAccess(c));
            assertTrue(page.answer().getJSONObject("result").getBoolean("on"));
        } finally { environment("endpoint", null); }
        assertTrue(CallLogSync.isOn(c));
        CallLogSync.setOn(c, false, "");
        CompanyConsent.Yes once = tap(SCOPE);
        assertTrue(CallLogSync.accept(c, once, SCOPE));
        assertFalse(CallLogSync.accept(c, once, SCOPE));
        Fixture f = new Fixture();
        SystemClock.sleep(100);
        CallLogSync.run(c, 0, f);
        assertEquals("single", CallLogHealth.read(c).getString("sim"));
        assertEquals(1, f.received.size());
        assertEquals(1, f.beats);
        assertFalse(CallLogHealth.read(c).isNull("lastLoggedAt"));
        CallLogSync.setOn(c, false, "");
        CallLogSync.run(c, 365, f);
        assertEquals(1, f.checks);
        assertEquals(1, f.beats);
        SystemClock.sleep(50);
        enable();
        assertTrue(CallLogSync.status(c).optLong("fromMs") > f.start);
    }

    @Test public void twoHundredLeadCallsAndOneHundredOthers() throws Exception {
        Fixture f = new Fixture();
        f.volume = true;
        CallLogSync.run(c, 0, f);
        assertEquals(2, f.posts);
        assertEquals(200, f.received.size());
        CallLogSync.run(c, 365, f);
        assertEquals(200, f.received.size());
        assertEquals(0, CallLogHealth.read(c).getInt("waiting"));
    }

    @Test public void twoPeopleAndSignOut() throws Exception {
        Fixture a = new Fixture();
        assertTrue(CallLogSync.prefs(c).contains(LeadIndex.KEY));
        CallLogSync.verifiedSeller(c, "workspace:second");
        assertFalse(CallLogSync.prefs(c).contains(LeadIndex.KEY));
        assertEquals("paused_other_company", CallLogHealth.read(c).getString("state"));
        a.person = "second";
        CallLogSync.run(c, 0, a);
        assertEquals("paused_other_company", CallLogHealth.read(c).getString("state"));
        assertEquals(0, a.scans);
        SystemClock.sleep(30);
        a.person = "seller";
        CallLogSync.run(c, 365, a);
        assertEquals(0, a.posts);
        CallLogSync.signOut(c);
        assertEquals("paused_signed_out", CallLogHealth.read(c).getString("state"));
        a.person = "second";
        CallLogSync.run(c, 365, a);
        assertEquals("paused_other_company", CallLogHealth.read(c).getString("state"));
        a.person = "seller";
        CallLogSync.run(c, 365, a);
        assertTrue(CallLogSync.isOn(c));
        assertEquals(0, a.posts);
        assertTrue(CallLogSync.status(c).getLong("fromMs") > a.start);
        Fixture resumed = new Fixture();
        CallLogSync.run(c, 365, resumed);
        assertEquals(1, resumed.posts);
    }

    @Test public void confirmedCallsAndNewSignIn() throws Exception {
        CallLogSync.setOn(c, false, "");
        enable();
        Fixture prior = new Fixture();
        prior.sendCode = 503;
        worker(prior);
        assertEquals(1, prior.posts);
        Fixture second = new Fixture();
        second.localRow = 8;
        assertTrue(CallLogSync.providerChanged(c, second));
        assertEquals(2, CallLogHealth.read(c).getInt("waiting"));
        second.bookCode = 401;
        int scans = second.scans;
        worker(second);
        assertEquals(scans, second.scans);
        assertEquals(1, CallLogHealth.read(c).getInt("waiting"));
        assertFalse(CallLogSync.providerChanged(c, new Fixture()));
        Fixture other = new Fixture();
        other.person = "second";
        worker(other);
        assertEquals(0, other.posts + other.scans);
        Fixture owner = new Fixture();
        owner.rows = false;
        worker(owner);
        assertEquals(1, owner.received.size());
        assertEquals(0, CallLogHealth.read(c).getInt("waiting"));
        environment("session", "next");
        assertFalse(CallLogSync.providerChanged(c, new Fixture()));
        assertEquals("paused_signed_out", CallLogHealth.read(c).getString("state"));
        environment("session", "");
        worker(owner);
        assertEquals(1, owner.checks);
        environment("session", "first");
        worker(owner);
        assertTrue(CallLogSync.status(c).getLong("fromMs") > prior.start);
    }

    @Test public void localPagesAcrossHistoryChanges() throws Exception {
        CallLogSync.setOn(c, false, "");
        enable();
        Fixture book = new Fixture();
        book.rows = false;
        book.noAccounts = true;
        worker(book);
        Fixture change = new Fixture();
        change.pageSize = 601;
        environment("endpoint", change);
        try {
            android.app.job.JobScheduler jobs = c.getSystemService(android.app.job.JobScheduler.class);
            android.content.ComponentName job = new android.content.ComponentName(c, AfterCallJob.class);
            assertEquals(android.app.job.JobScheduler.RESULT_SUCCESS, jobs.schedule(
                new android.app.job.JobInfo.Builder(AfterCallJob.JOB_ID, job).setOverrideDeadline(0).build()));
            for (int n = 0; n < 200 && CallLogHealth.read(c).getInt("waiting") == 0; n++) SystemClock.sleep(100);
            assertEquals(1, CallLogHealth.read(c).getInt("waiting"));
            assertEquals(2, change.scans);
            assertEquals(601, CallLogSync.prefs(c).getLong("checked_provider_id", 0));
            change.pageSize = 602;
            assertFalse(CallLogSync.providerChanged(c, change));
            assertEquals(602, CallLogSync.prefs(c).getLong("checked_provider_id", 0));
            SystemClock.sleep(300);
            assertEquals(0, change.checks + change.posts + change.beats);
            assertFalse(CallLogSync.prefs(c).getString("offline_matches", "").contains(OTHER));
        } finally { environment("endpoint", null); }
    }

    @Test public void localBookUsesThisBoot() throws Exception {
        CallLogSync.setOn(c, false, "");
        enable();
        Fixture f = new Fixture();
        f.rows = false;
        worker(f);
        android.content.SharedPreferences p = CallLogSync.prefs(c);
        JSONObject index = new JSONObject(p.getString(LeadIndex.KEY, "{}"));
        index.put("boot", CallLogSync.boot(c) - 1);
        assertTrue(p.edit().putString(LeadIndex.KEY, index.toString()).commit());
        assertFalse(CallLogSync.providerChanged(c, new Fixture()));
        assertFalse(p.contains(LeadIndex.KEY));
        worker(f);
        index = new JSONObject(p.getString(LeadIndex.KEY, "{}"));
        index.put("elapsed", SystemClock.elapsedRealtime() + 60_000);
        assertTrue(p.edit().putString(LeadIndex.KEY, index.toString()).commit());
        androidx.work.testing.TestWorkerBuilder.from(c, IndexExpiry.class, Runnable::run).build().doWork();
        assertFalse(p.contains(LeadIndex.KEY));
    }

    @Test public void localChangeAndOfflineCall() throws Exception {
        CallLogSync.setOn(c, false, "");
        assertFalse(CallLogSync.prefs(c).contains(LeadIndex.KEY));
        enable();
        Fixture book = new Fixture();
        book.rows = false;
        book.noAccounts = true;
        CallLogSync.run(c, 0, book);
        assertNotNull(LeadIndex.open(c, SCOPE));
        assertNull(LeadIndex.open(c, "workspace:second"));
        assertFalse(CallLogSync.prefs(c).getString(LeadIndex.KEY, "").contains(LEAD));
        Fixture stranger = new Fixture();
        stranger.localRow = 7;
        String before = CallLogHealth.page(c, SCOPE, true).toString();
        assertFalse(CallLogSync.providerChanged(c, stranger));
        assertEquals(0, stranger.checks + stranger.posts + stranger.beats);
        assertEquals(before, CallLogHealth.page(c, SCOPE, true).toString());
        Fixture offline = new Fixture();
        offline.localRow = 8;
        offline.bookCode = 0;
        CallLogSync.run(c, 0, offline);
        assertEquals(0, offline.posts + offline.beats);
        JSONObject minimal = CallLogHealth.page(c, "", false, "offline");
        assertEquals("offline", minimal.getString("state"));
        assertEquals(0, minimal.getInt("pending"));
        assertTrue(minimal.isNull("lastSyncMs"));
        assertEquals(1, CallLogHealth.read(c).getInt("waiting"));
        assertFalse(CallLogSync.prefs(c).getString("pending_rows_v1:" + SCOPE, "").contains(OTHER));
    }

    @Test public void offlineReceiptAfterReboot() throws Exception {
        assertNull(LeadIndex.open(c, SCOPE));
        assertFalse(CallLogSync.providerChanged(c, new Fixture()));
        assertFalse(CallLogSync.prefs(c).contains(LeadIndex.KEY));
        assertEquals(1, CallLogHealth.read(c).getInt("waiting"));
        Fixture replay = new Fixture();
        replay.localRow = -1;
        replay.rows = false;
        replay.noAccounts = true;
        CallLogSync.run(c, 0, replay);
        CallLogSync.run(c, 365, replay);
        assertEquals(1, replay.posts);
        assertEquals(1, replay.received.size());
        assertEquals(0, CallLogHealth.read(c).getInt("waiting"));
        replay.person = "second";
        CallLogSync.run(c, 0, replay);
        assertFalse(CallLogSync.prefs(c).contains(LeadIndex.KEY));
    }

    @Test public void clockSetBackBeforeConsent() throws Exception {
        CallLogSync.setOn(c, false, "");
        Fixture before = new Fixture();
        before.latest = 1;
        assertTrue(CallLogSync.accept(c, tap(SCOPE), SCOPE, before));
        Fixture after = new Fixture();
        after.latest = 2;
        after.clockBack = true;
        SystemClock.sleep(20);
        CallLogSync.run(c, 365, after);
        assertEquals(1, after.received.size());
        assertEquals(1, after.afterId);
        assertTrue(CallLogSync.prefs(c).edit().putLong("window_clock", Long.MAX_VALUE).commit());
        after.latest = 0;
        assertEquals("clock", CallLogSync.run(c, 365, after).getString("state"));
        assertEquals(1, after.posts);
        SystemClock.sleep(20);
        long cutoff = CallLogSync.status(c).getLong("fromMs");
        assertTrue(cutoff >= after.start);
        after.latest = 901;
        after.anchor = cutoff + 1;
        worker(after);
        assertEquals(1, after.posts);
        after.latest = 1;
        worker(after);
        assertEquals("clock", CallLogSync.status(c).getString("state"));
        assertEquals(1, after.posts);
        Fixture fresh = new Fixture();
        fresh.latest = 2;
        fresh.anchor = fresh.start;
        worker(fresh);
        assertEquals(1, fresh.posts);
        fresh.anchor++;
        worker(fresh);
        assertEquals("clock", CallLogSync.status(c).getString("state"));
        assertEquals(1, fresh.posts);
    }

    @Test public void leadAssignmentAppliesToEveryCheck() throws Exception {
        CallLogSync.setOn(c, false, "");
        enable();
        Fixture f = new Fixture();
        f.assigned = 0;
        worker(f);
        f.assigned = f.start + 1;
        CallLogSync.run(c, 365, f);
        Fixture local = new Fixture();
        local.localRow = 8;
        assertFalse(CallLogSync.providerChanged(c, local));
        assertEquals(0, f.posts + CallLogHealth.read(c).getInt("waiting"));
        f.assigned = f.start;
        f.sendCode = 503;
        CallLogSync.run(c, 365, f);
        assertEquals(1, f.posts);
        assertEquals(1, CallLogHealth.read(c).getInt("waiting"));
        f.rows = false;
        f.sendCode = 200;
        f.assigned = f.start + 1;
        worker(f);
        f.assigned = 0;
        worker(f);
        assertEquals(1, f.posts);
        f.assigned = f.start;
        worker(f);
        assertEquals(1, f.received.size());
    }

    @Test public void dailyRepairAndRecentChecks() throws Exception {
        CallLogSync.setOn(c, false, "");
        enable();
        Fixture f = new Fixture();
        f.rows = false;
        CallLogSync.run(c, 0, f);
        android.content.SharedPreferences p = CallLogSync.prefs(c);
        long earlier = System.currentTimeMillis() - 3_600_000L;
        assertTrue(p.edit().putLong("since", f.start + 7_200_000L)
            .putLong("deep_at", f.start + 6_300_000L).putLong("deep_done", earlier).commit());
        CallLogSync.run(c, 0, f);
        assertEquals(f.start + 6_300_000L, f.queriedFrom);
        assertEquals(earlier, p.getLong("deep_done", 0));
        assertTrue(p.edit().putLong("deep_at", f.start + 6_300_000L)
            .putLong("deep_done", earlier - 86_400_000L).commit());
        f.rows = true;
        CallLogSync.run(c, 0, f);
        assertEquals(f.start, f.queriedFrom);
        assertTrue(p.getLong("deep_done", 0) > earlier);
        assertEquals(1, f.received.size());
    }

    @Test public void twoReadyLines() throws Exception {
        CallLogSync.setOn(c, false, "");
        enable();
        Fixture f = new Fixture();
        f.slots = 2;
        f.noAccounts = true;
        CallLogSync.run(c, 0, f);
        assertEquals("ask", CallLogHealth.read(c).getString("sim"));
        assertEquals(0, f.scans);
    }

    @Test public void removedLineStillNeedsChoice() throws Exception {
        Fixture f = new Fixture();
        f.slots = 1;
        CallLogSync.run(c, 365, f);
        assertEquals("ask", CallLogHealth.read(c).getString("sim"));
        assertEquals(0, f.scans + f.posts);
        assertFalse(CallLogSync.prefs(c).contains("pending_rows_v1:" + SCOPE));
    }

    @Test public void twoLinesWaitForChoice() throws Exception {
        CallLogSync.setOn(c, false, "");
        enable();
        Fixture f = new Fixture();
        f.slots = 2;
        SystemClock.sleep(50);
        for (int days : new int[]{0, 365}) {
            CallLogSync.run(c, days, f);
            JSONObject health = CallLogHealth.read(c);
            assertEquals("ask", health.getString("sim"));
            assertEquals(2, health.getJSONArray("sims").length());
            assertFalse(CallLogSync.chooseSim(c, "unknown", SCOPE));
            assertEquals(0, health.getInt("waiting"));
            assertFalse(CallLogSync.prefs(c).contains("pending_rows_v1:" + SCOPE));
            assertEquals(0, f.scans);
            assertEquals(0, f.posts);
        }
        assertEquals(2, f.beats);
        assertTrue(f.received.isEmpty());
        String work = CallLogHealth.read(c).getJSONArray("sims").getJSONObject(1).getString("id");
        AtomicReference<String> picked = new AtomicReference<>();
        try (ActivityScenario<HistoryPromptActivity> host = ActivityScenario.launch(HistoryPromptActivity.class)) {
            host.onActivity(a -> {
                android.app.Dialog page = CompanyConsent.choose(a, "Team", WorkSim.stored(CallLogSync.prefs(c)), picked::set);
                android.view.View use = page.findViewById(android.R.id.button1);
                assertFalse(use.isEnabled());
                android.widget.RadioGroup lines = page.findViewById(android.R.id.list);
                assertEquals(2, lines.getChildCount());
                lines.getChildAt(1).performClick();
                assertTrue(use.isEnabled());
                use.performClick();
                assertFalse(page.isShowing());
            });
        }
        assertEquals(work, picked.get());
        assertFalse(CallLogSync.chooseSim(c, work, "workspace:second"));
        assertEquals("ask", CallLogHealth.read(c).getString("sim"));
        assertTrue(CallLogSync.chooseSim(c, work, SCOPE));
        CallLogSync.run(c, 0, f);
        assertEquals(0, f.posts);
        assertEquals(0, CallLogHealth.read(c).getInt("waiting"));
        f.start = CallLogSync.status(c).getLong("fromMs");
        SystemClock.sleep(20);
        CallLogSync.run(c, 0, f);
        assertEquals(2, f.scans);
        assertEquals(1, f.received.size());
        CallLogSync.setOn(c, false, "");
        enable();
    }

    @Test public void distinctAccountsAndLineChanges() throws Exception {
        CallLogSync.setOn(c, false, "");
        enable();
        Fixture f = new Fixture();
        f.slots = 2;
        f.sameHandle = true;
        worker(f);
        String only = WorkSim.stored(CallLogSync.prefs(c)).getJSONObject(0).getString("id");
        assertFalse(CallLogSync.chooseSim(c, only, SCOPE));
        assertEquals(0, f.scans + f.posts);
        f.sameHandle = false;
        worker(f);
        assertTrue(CallLogSync.chooseSim(c, only, SCOPE));
        f.start = CallLogSync.status(c).getLong("fromMs");
        f.component = "other.provider";
        worker(f);
        assertEquals("ask", CallLogHealth.read(c).getString("sim"));
        assertFalse(CallLogSync.chooseSim(c, only, SCOPE));
        assertEquals(0, f.scans + f.posts);
        f.slots = 1;
        worker(f);
        assertEquals("ask", CallLogHealth.read(c).getString("sim"));
        assertEquals(0, f.scans + f.posts);
        CallLogSync.setOn(c, false, "");
        enable();
    }

    @Test public void pausedAndTwoLines() throws Exception {
        assertTrue("Optional notice grant", PhoneSetup.notificationsAllowed(c));
        Fixture f = new Fixture();
        f.slots = 2;
        CallLogSync.run(c, 0, f);
        JSONObject health = CallLogHealth.read(c);
        assertEquals("ask", health.getString("sim"));
        assertEquals(0, f.posts);
        assertFalse(CallLogSync.chooseSim(c, "unknown", SCOPE));
        String choice = health.getJSONArray("sims").getJSONObject(1).getString("id");
        assertTrue(CallLogSync.chooseSim(c, choice, SCOPE));
        f.start = CallLogSync.status(c).getLong("fromMs");
        for (int n = 0; n < 50 && statusNotice() == 0; n++) SystemClock.sleep(100);
        assertTrue("Line choice notice", statusNotice() > 0);
        for (int code : new int[]{503, 403, 401}) {
            SystemClock.sleep(550);
            f.sendCode = code;
            CallLogSync.run(c, 0, f);
            assertTrue(CallLogSync.isOn(c));
            assertEquals(1, CallLogHealth.read(c).getInt("waiting"));
        }
        assertEquals("paused_signed_out", CallLogHealth.read(c).getString("state"));
        f.sendCode = 200;
        for (int code : new int[]{401, 403, 0, 502}) {
            SystemClock.sleep(550);
            f.bookCode = code;
            CallLogSync.run(c, 0, f);
            assertEquals(1, CallLogHealth.read(c).getInt("waiting"));
        }
        f.bookCode = 200;
        f.workspace = "another";
        CallLogSync.run(c, 0, f);
        assertEquals("paused_other_company", CallLogHealth.read(c).getString("state"));
        for (String viewer : new String[]{"", "another:seller", "workspace:second"}) {
            JSONObject safe = CallLogHealth.page(c, viewer, true);
            assertTrue(safe.isNull("lastCheckedAt") && safe.isNull("lastLoggedAt"));
            assertEquals(0, safe.getInt("waiting"));
            assertEquals(0, safe.getJSONArray("sims").length());
            assertEquals(0, CallLogHealth.page(c, viewer, false).getInt("pending"));
            assertFalse(CallLogSync.chooseSim(c, choice, viewer));
        }
        SystemClock.sleep(500);
        for (int n = 0; n < 50 && statusNotice() == 0; n++) SystemClock.sleep(100);
        CompanyNotice.await(c, "other_company");
        long first = statusNotice();
        assertTrue("Company notice is visible", first > 0);
        CallLogSync.run(c, 0, f);
        SystemClock.sleep(300);
        assertEquals("Retry must not repost", first, statusNotice());
        assertEquals(3, f.posts);
        assertTrue(f.received.isEmpty());
        f.workspace = "workspace";
        f.rows = false;
        JSONObject result = CallLogSync.run(c, 0, f);
        assertEquals("State " + result.optString("state") + ", posts " + f.posts + ", beats " + f.beats, 1, f.received.size());
        assertEquals(0, CallLogHealth.read(c).getInt("waiting"));
        f.rows = true;
        CallLogSync.run(c, 365, f);
        assertEquals(1, f.received.size());
        f.start = CallLogSync.prefs(c).getLong("window_start", f.start);
        SystemClock.sleep(30);
        CallLogSync.run(c, 365, f);
        assertEquals(2, f.received.size());
        f.sendCode = 503;
        CallLogSync.run(c, 365, f);
        assertEquals(1, CallLogHealth.read(c).getInt("waiting"));
    }

    private long statusNotice() {
        NotificationManager manager = c.getSystemService(NotificationManager.class);
        long posted = 0;
        for (android.service.notification.StatusBarNotification notice : manager.getActiveNotifications()) {
            if ("lead_call_status".equals(notice.getNotification().getChannelId())) {
                assertEquals("Only one status notification", 0L, posted);
                posted = notice.getPostTime();
            }
        }
        return posted;
    }

    @Test public void companyTelemetryAfterUpdate() throws Exception {
        android.content.SharedPreferences p = c.getSharedPreferences("sx_telemetry", Context.MODE_PRIVATE);
        assertTrue(DeviceTelemetry.on(c));
        JSONObject fields = new JSONObject().put("media_calls_24h", 1).put("newest_age_s", 20);
        JSONObject event = new JSONObject().put("name", "sx.capture_scan").put("fields", fields);
        assertTrue(p.edit().putString("capture_scan", event.toString()).commit());
        assertFalse(DeviceTelemetry.drain(c).toString().contains("sx.capture_scan"));
        assertFalse(p.contains("capture_scan"));
        DeviceTelemetry.captureScan(c, fields);
        assertFalse(p.contains("capture_scan"));
    }

    @Test public void installedCompanyUpdate() throws Exception {
        InstalledCompanyTest.assertSession(c);
        assertFalse(c.getSharedPreferences("sx_calls", Context.MODE_PRIVATE).contains("last"));
        assertFalse(CallLogSync.prefs(c).contains("pending_rows_v1:workspace:other"));
        for (String scope : new String[]{SCOPE, "workspace:other"}) {
            JSONArray unanswered = TrackedCalls.pending(c, scope);
            assertEquals(1, unanswered.length());
            JSONObject dial = unanswered.getJSONObject(0);
            assertEquals("previous", dial.getString("appCallId"));
            for (String key : new String[]{"recording", "durationSeconds", "confirmation", "logId", "ack"})
                assertFalse(dial.has(key));
        }
        assertEquals(100219L, c.getPackageManager().getPackageInfo(c.getPackageName(), 0).getLongVersionCode());
        assertFalse(CallLogSync.prefs(c).getBoolean("on", true));
        assertFalse(CallLogSync.prefs(c).contains("consent_from_v1"));
        assertFalse(CallLogSync.isOn(c));
        assertFalse(CallLogSync.prefs(c).contains("pending_rows_v1:" + SCOPE));
        Fixture unchanged = new Fixture();
        CallLogSync.run(c, 365, unchanged);
        assertEquals(0, unchanged.checks + unchanged.scans + unchanged.posts + unchanged.beats);
        previousConsent();
        InstalledCompanyTest.assertSession(c);
        assertEquals(SCOPE, CaptureRules.identity(new JSONObject(new Fixture().book().body)));
    }

    @Test public void previousConsent() throws Exception {
        assertEquals("1.0.219", BuildConfig.VERSION_NAME);
        assertTrue(BuildConfig.VERSION_CODE > 100218);
        assertTrue(CallLogSync.hasHistoryAccess(c));
        assertEquals(SCOPE, CallLogSync.prefs(c).getString("workspace_identity", ""));
        assertFalse(CallLogSync.prefs(c).getBoolean("on", true));
        staysOff();
        assertFalse(CallLogSync.accept(c, null, SCOPE));
        assertFalse(CallLogSync.accept(c, tap(SCOPE), "workspace:other"));
        assertFalse(CompanyConsent.sameOrigin(LeadAlerts.serverUrl(c), android.net.Uri.parse("https://example.invalid/")));
        CountDownLatch declined = new CountDownLatch(1);
        try (ActivityScenario<HistoryPromptActivity> host = ActivityScenario.launch(HistoryPromptActivity.class)) {
            host.onActivity(a -> {
                android.app.Dialog page = CompanyConsent.show(a, "Team", SCOPE, LeadAlerts.serverUrl(c), yes -> {
                    if (yes == null) declined.countDown();
                });
                page.findViewById(android.R.id.button2).performClick();
            });
            assertTrue(declined.await(5, TimeUnit.SECONDS));
        }
        assertFalse(CallLogSync.isOn(c));
        // The disclosure page requests setup only after a positive answer. The grant remains.
        long answer = System.currentTimeMillis();
        CallLogSync.authorize(c, SCOPE);
        enable();
        Fixture f = new Fixture();
        assertTrue(f.start >= answer);
        assertTrue(CallLogSync.prefs(c).edit().putLong("test_accepted_at", f.start).commit());
        assertEquals(0, CallLogHealth.read(c).getInt("waiting"));
        CallLogSync.run(c, 365, f);
        assertEquals(1, f.received.size());
    }

    @Test public void renewedConsent() throws Exception {
        long accepted = CallLogSync.prefs(c).getLong("test_accepted_at", 0);
        assertTrue(accepted > 0);
        assertTrue(CallLogSync.isOn(c));
        assertEquals(accepted, CallLogSync.status(c).getLong("fromMs"));
        assertTrue(CallLogSync.hasHistoryAccess(c));
    }

    @Test public void updated() throws Exception {
        assertTrue(CallLogSync.isOn(c));
        assertEquals("chosen", CallLogHealth.read(c).getString("sim"));
        assertEquals(1, CallLogHealth.read(c).getInt("waiting"));
        assertTrue(CallLogSync.hasHistoryAccess(c));
        android.app.job.JobScheduler jobs = c.getSystemService(android.app.job.JobScheduler.class);
        for (int i = 0; i < 100 && jobs.getPendingJob(AfterCallJob.JOB_ID) == null; i++) SystemClock.sleep(100);
        assertNotNull("History change trigger restored", jobs.getPendingJob(AfterCallJob.JOB_ID));
    }

    @Test public void revoked() throws Exception {
        Fixture f = new Fixture();
        CallLogSync.run(c, 0, f);
        assertEquals("paused_permission", CallLogHealth.read(c).getString("state"));
        assertEquals(1, CallLogHealth.read(c).getInt("waiting"));
        assertEquals(0, f.posts);
        assertEquals(1, f.beats);
    }

    @Test public void restored() throws Exception {
        assertTrue("History permission restored", CallLogSync.hasHistoryAccess(c));
        assertTrue(CallLogSync.isOn(c));
        assertEquals("chosen", CallLogHealth.read(c).getString("sim"));
        assertEquals(1, CallLogHealth.read(c).getInt("waiting"));
        Fixture f = new Fixture();
        f.slots = 2;
        f.rows = false;
        JSONObject result = CallLogSync.run(c, 0, f);
        assertEquals("State " + result.optString("state") + ", posts " + f.posts + ", beats " + f.beats, 1, f.received.size());
        assertEquals(0, CallLogHealth.read(c).getInt("waiting"));
        CallLogSync.run(c, 0, f);
        assertEquals(1, f.posts);
    }

    private void stopFromSettings() throws Exception { settingsReply("r.ok && r.result.on===false"); }

    private void settingsReply(String expected) throws Exception {
        CountDownLatch answered = new CountDownLatch(1);
        try (ActivityScenario<HistoryPromptActivity> scenario = ActivityScenario.launch(HistoryPromptActivity.class)) {
            scenario.onActivity(activity -> {
                android.webkit.WebView view = new android.webkit.WebView(activity);
                view.getSettings().setBlockNetworkLoads(true);
                view.getSettings().setJavaScriptEnabled(true);
                activity.setContentView(view);
                new PhoneBridge(activity, view, null).attach();
                view.setWebChromeClient(new android.webkit.WebChromeClient() {
                    @Override public void onReceivedTitle(android.webkit.WebView web, String title) {
                        if ("stopped".equals(title)) answered.countDown();
                    }
                });
                view.loadDataWithBaseURL(LeadAlerts.serverUrl(c) + "/", "<script>"
                    + "SXPhone.addEventListener('message',e=>{const r=JSON.parse(e.data);"
                    + "if(r.id==='settings' && (" + expected
                    + "))document.title='stopped'});"
                    + "SXPhone.postMessage(JSON.stringify({id:'settings',method:'callLogSetup',args:{on:false,sim:''}}));"
                    + "</script>", "text/html", "UTF-8", null);
            });
            assertTrue("Settings received off", answered.await(30, TimeUnit.SECONDS));
        }
    }

    private boolean hasWork() throws Exception {
        for (WorkInfo info : WorkManager.getInstance(c).getWorkInfosByTag(CallLogWorker.class.getName()).get(5, TimeUnit.SECONDS))
            if (!info.getState().isFinished()) return true;
        return false;
    }

    @Test public void anotherSellerCanPause() throws Exception {
        enable();
        Fixture owner = new Fixture();
        owner.sendCode = 503;
        worker(owner);
        assertEquals(1, owner.posts);
        Fixture other = new Fixture();
        other.person = "second";
        worker(other);
        settingsReply("r.ok && r.result.state==='other_company' && r.result.on");
        assertEquals(1, CallLogHealth.read(c).getInt("waiting"));
        assertFalse(CallLogSync.providerChanged(c, other));
        owner.rows = false;
        owner.sendCode = 200;
        worker(owner);
        assertEquals(1, owner.received.size());
        owner.bookCode = 0;
        worker(owner);
        stopFromSettings();
        assertFalse(CallLogSync.isOn(c));
    }

    @Test public void settingsRetriesLocalStop() throws Exception {
        enable();
        Fixture f = new Fixture();
        worker(f);
        assertEquals(1, f.posts);
        environment("refuseStop", true);
        try {
            settingsReply("!r.ok && r.error==='stop_not_saved'");
            assertTrue(CallLogSync.stopUnsaved());
            assertFalse(CallLogSync.isOn(c));
            worker(f);
            assertEquals(1, f.posts);
            assertNull(c.getSystemService(android.app.job.JobScheduler.class).getPendingJob(AfterCallJob.JOB_ID));
        } finally { environment("refuseStop", false); }
        stopFromSettings();
        assertFalse(CallLogSync.stopUnsaved());
        staysOff();
    }

    @Test public void settingsOff() throws Exception {
        assertTrue("Notice access after reboot", PhoneSetup.notificationsAllowed(c));
        Fixture f = new Fixture();
        f.slots = 2;
        CallLogSync.run(c, 0, f);
        assertEquals(1, f.received.size());
        f.sendCode = 503;
        CallLogSync.run(c, 365, f);
        assertEquals(1, CallLogHealth.read(c).getInt("waiting"));
        for (int i = 0; i < 50 && statusNotice() == 0; i++) SystemClock.sleep(100);
        assertTrue(statusNotice() > 0);
        long now = System.currentTimeMillis();
        TrackedCalls.save(c, new JSONObject().put("identity", SCOPE).put("appCallId", "open").put("startedMs", now));
        TrackedCalls.save(c, new JSONObject().put("identity", SCOPE).put("appCallId", "measuring")
            .put("number", LEAD).put("startedMs", f.start + 2));
        CallLogSync.afterDial(c, now);
        assertTrue(hasWork());
        assertNotNull(c.getSystemService(android.app.job.JobScheduler.class).getPendingJob(AfterCallJob.JOB_ID));
        f.reading = new CountDownLatch(1);
        f.resume = new CountDownLatch(1);
        java.util.concurrent.FutureTask<JSONObject> scan = new java.util.concurrent.FutureTask<>(() -> CallLogSync.run(c, 365, f));
        new Thread(scan).start();
        try {
            assertTrue(f.reading.await(10, TimeUnit.SECONDS));
            stopFromSettings();
            assertTrue(f.cancellation.isCanceled());
        } finally { f.resume.countDown(); }
        assertFalse(scan.get(10, TimeUnit.SECONDS).getBoolean("on"));
        JSONObject unmeasured = TrackedCalls.find(c, SCOPE, "measuring");
        assertFalse(unmeasured.has("logId") || unmeasured.has("durationSeconds") || unmeasured.has("confirmation"));
        assertEquals(2, f.posts);
        assertEquals(1, f.received.size());
        assertEquals(2, f.beats);
        staysOff();
    }

    @Test public void staysOff() throws Exception {
        assertTrue(CallLogSync.hasAccess(c));
        assertEquals("off", CallLogHealth.read(c).getString("state"));
        assertFalse(CallLogSync.prefs(c).contains("pending_rows_v1:" + SCOPE));
        assertEquals(0, CallLogHealth.read(c).getInt("waiting"));
        assertEquals(0, CallLogHealth.read(c).getJSONArray("sims").length());
        assertEquals(0L, statusNotice());
        assertFalse(hasWork());
        android.app.job.JobScheduler jobs = c.getSystemService(android.app.job.JobScheduler.class);
        assertNull(jobs.getPendingJob(AfterCallJob.JOB_ID));
        CallLogSync.signInShown(c);
        CallLogSync.authorize(c, SCOPE);
        CallLogSync.soon(c);
        CallLogSync.schedule(c);
        CallLogSync.enqueue(c);
        CallLogSync.afterDial(c, System.currentTimeMillis());
        AfterCallJob.arm(c);
        Fixture f = new Fixture();
        CallLogSync.run(c, 365, f);
        assertEquals(0, f.checks + f.scans + f.posts + f.beats);
        assertFalse(CallLogSync.isOn(c));
        assertFalse(hasWork());
        assertNull(jobs.getPendingJob(AfterCallJob.JOB_ID));
    }

    @Test public void oneReceiptForTwoDialAttempts() throws Exception {
        enable();
        Fixture f = new Fixture();
        for (int n = 0; n < 2; n++) {
            TrackedCalls.save(c, new JSONObject().put("identity", SCOPE).put("appCallId", "attempt-" + n)
                .put("number", LEAD).put("leadId", "lead").put("startedMs", f.start - n * 30_000L));
        }
        assertTrue(TrackedCalls.covers(c, SCOPE, LEAD, f.start, "2"));
        f.sendCode = 503;
        CallLogSync.run(c, 0, f);
        JSONArray queue = new JSONArray(CallLogSync.prefs(c).getString("pending_rows_v1:" + SCOPE, "[]"));
        assertEquals(1, queue.length());
        JSONObject receipt = queue.getJSONObject(0);
        assertEquals("2", receipt.getString("log_id"));
        assertEquals(CallLogRules.iso(f.start), receipt.getString("started_at"));
        assertFalse(receipt.has("app_call_id") || receipt.optBoolean("in_app"));
        f.sendCode = 200;
        f.rows = false;
        CallLogSync.run(c, 0, f);
        assertEquals(1, f.received.size());
        assertEquals(0, CallLogHealth.read(c).getInt("waiting"));
        CallLogSync.setOn(c, false, "");
    }
}
