package com.authorityclosers.salesxray;

import static org.junit.Assert.fail;

import android.app.Notification;
import android.app.NotificationManager;
import android.content.Context;
import android.os.SystemClock;
import android.service.notification.StatusBarNotification;

/** Wait for Android to apply a replacement before comparing its post time across retries. */
final class CompanyNotice {
    private CompanyNotice() {}

    static void await(Context c, String reason) {
        NotificationManager manager = c.getSystemService(NotificationManager.class);
        String expected = CallLogHealth.message(reason);
        for (int n = 0; n < 100; n++) {
            for (StatusBarNotification item : manager.getActiveNotifications()) {
                Notification notice = item.getNotification();
                if ("lead_call_status".equals(notice.getChannelId())
                        && expected.equals(String.valueOf(notice.extras.getCharSequence(Notification.EXTRA_TEXT)))) return;
            }
            SystemClock.sleep(100);
        }
        fail("Expected the current company notification");
    }
}
