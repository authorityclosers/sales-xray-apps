package com.authorityclosers.salesxray;

import android.content.Context;
import android.database.Cursor;
import android.os.CancellationSignal;
import android.provider.CallLog;
import android.webkit.CookieManager;
import java.net.HttpURLConnection;

/** One check uses one origin and one session, with an identity guard on every write. */
class CallLogSource {
    final Context context;
    private String base;
    private String cookies;
    final CancellationSignal cancellation = new CancellationSignal();
    private volatile HttpURLConnection connection;

    void attach(HttpURLConnection request) {
        connection = request;
        cancellation.throwIfCanceled();
    }

    void cancel() {
        cancellation.cancel();
        HttpURLConnection request = connection;
        if (request != null) {
            // Disconnect may block on an OEM socket. The switch never waits for the network.
            new Thread(request::disconnect, "call-log-cancel").start();
        }
    }

    CallLogSource(Context context) { this.context = context; }

    long afterId;
    boolean idOrder;

    /** Establish an insertion boundary without looking at numbers, dates or accounts. */
    long newestId() {
        try (Cursor ids = context.getContentResolver().query(CallLog.Calls.CONTENT_URI,
                new String[]{CallLog.Calls._ID}, null, null, CallLog.Calls._ID + " DESC", cancellation)) {
            if (ids == null) return -1;
            return ids.moveToFirst() ? ids.getLong(0) : 0;
        } catch (RuntimeException unavailable) { return -1; }
    }

    long anchorDate(long id, long floor) {
        if (id <= 0) return 0;
        try (Cursor cursor = context.getContentResolver().query(CallLog.Calls.CONTENT_URI,
                new String[]{CallLog.Calls.DATE}, CallLog.Calls._ID + " = ? AND " + CallLog.Calls.DATE + " >= ?",
                new String[]{String.valueOf(id), String.valueOf(floor)}, null, cancellation)) {
            if (cursor == null) throw new IllegalStateException("history_unavailable");
            return cursor.moveToFirst() ? cursor.getLong(0) : 0;
        }
    }

    String layout() { return WorkSim.layout(context); }

    int ready() { return WorkSim.ready(context); }

    Cursor lines(long floor) {
        return context.getContentResolver().query(CallLog.Calls.CONTENT_URI,
            new String[] {CallLog.Calls.PHONE_ACCOUNT_ID, CallLog.Calls.DATE, CallLog.Calls.PHONE_ACCOUNT_COMPONENT_NAME},
            CallLog.Calls._ID + " > ? AND " + CallLog.Calls.DATE + " >= ?",
            new String[] {String.valueOf(afterId), String.valueOf(floor)}, null, cancellation);
    }

    Cursor history(String[] columns, long floor, long from, long id) {
        return context.getContentResolver().query(CallLog.Calls.CONTENT_URI, columns,
            CallLog.Calls._ID + " > ? AND " + CallLog.Calls.DATE + " >= ? AND (" + CallLog.Calls.DATE + " > ? OR (" +
                CallLog.Calls.DATE + " = ? AND " + CallLog.Calls._ID + " > ?))",
            new String[] {String.valueOf(afterId), String.valueOf(floor), String.valueOf(from), String.valueOf(from), String.valueOf(id)},
            (idOrder ? "" : CallLog.Calls.DATE + " ASC, ") + CallLog.Calls._ID + " ASC", cancellation);
    }

    CallLogSync.Response book() {
        base = LeadAlerts.serverUrl(context);
        if (base == null) return new CallLogSync.Response(0, null);
        cookies = CookieManager.getInstance().getCookie(base);
        if (cookies == null || cookies.isEmpty()) return new CallLogSync.Response(401, null);
        return CallLogSync.request(this, "GET", base + "/v1/lead-desk/phone-book", base, cookies, null, null);
    }

    boolean current() {
        return cookies != null && cookies.equals(CookieManager.getInstance().getCookie(base)) && !cancellation.isCanceled();
    }

    CallLogSync.Response post(String path, String body, String scope) {
        if (!current()) return new CallLogSync.Response(409, null);
        return CallLogSync.request(this, "POST", base + path, base, cookies, body, scope);
    }
}
