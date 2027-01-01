package com.authorityclosers.salesxray;

import android.Manifest;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;
import androidx.core.app.NotificationCompat;
import androidx.core.content.ContextCompat;

/**
 * "How did the call go?" as a notification, for when another app's after-call
 * screen (Truecaller's, Redmi audit #48) covers Sales Xray after a call placed
 * from a lead. Tapping it brings the app and its after-call sheet back. It goes
 * away as soon as the app is in front again.
 */
final class AfterCallNotice {

    static final String CHANNEL = "after_call";
    private static final int ID = 43;

    private AfterCallNotice() {}

    static void show(Context context, String name) { post(context, name, null); }

    static boolean post(Context context, String name, String tag) {
        if (
            Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            return false;
        }
        NotificationManager manager = context.getSystemService(NotificationManager.class);
        if (manager == null || !manager.areNotificationsEnabled()) return false;
        if (Build.VERSION.SDK_INT >= 26 && manager.getNotificationChannel(CHANNEL) == null) {
            NotificationChannel channel = new NotificationChannel(CHANNEL, "After a call", NotificationManager.IMPORTANCE_HIGH);
            channel.setDescription("Reminds you to log how a call you placed from Sales XRay went.");
            manager.createNotificationChannel(channel);
        }
        if (Build.VERSION.SDK_INT >= 26 && manager.getNotificationChannel(CHANNEL).getImportance() == NotificationManager.IMPORTANCE_NONE)
            return false;
        Intent open = new Intent(context, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT);
        PendingIntent pending = PendingIntent.getActivity(context, 3, open, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        String who = name == null || name.trim().isEmpty() ? "your lead" : name.trim();
        NotificationCompat.Builder builder = new NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_sx)
            .setColor(ContextCompat.getColor(context, R.color.notification_accent))
            .setContentTitle("How did the call with " + who + " go?")
            .setContentText("Tap to log it in Sales XRay.")
            .setContentIntent(pending)
            .setAutoCancel(true)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setPriority(NotificationCompat.PRIORITY_HIGH);
        try {
            manager.notify(tag, ID, builder.setOnlyAlertOnce(true).build());
            return true;
        } catch (SecurityException ignored) {
            return false;
        }
    }

    static void clear(Context context) {
        try {
            NotificationManager manager = context.getSystemService(NotificationManager.class);
            if (manager == null) return;
            manager.cancel(ID);
            for (android.service.notification.StatusBarNotification item : manager.getActiveNotifications())
                if (item.getId() == ID && item.getTag() != null) manager.cancel(item.getTag(), ID);
        } catch (RuntimeException unavailable) { /* Android owns notification delivery. */ }
    }
}
