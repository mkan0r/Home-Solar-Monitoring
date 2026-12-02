package com.solarhub.app;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;

import com.solarhub.app.core.AlertChecker;

/** Posts alert notifications on the "Solar alerts" channel. */
final class Notifier {
    static final String CHANNEL = "solar_alerts";

    private Notifier() { }

    static void ensureChannel(Context ctx) {
        NotificationManager nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null || nm.getNotificationChannel(CHANNEL) != null) return;
        NotificationChannel ch = new NotificationChannel(CHANNEL, "Solar alerts", NotificationManager.IMPORTANCE_DEFAULT);
        ch.setDescription("Inverter offline, high grid draw and sign-in reminders");
        nm.createNotificationChannel(ch);
    }

    static boolean allowed(Context ctx) {
        if (Build.VERSION.SDK_INT < 33) return true;
        return ctx.checkSelfPermission("android.permission.POST_NOTIFICATIONS") == PackageManager.PERMISSION_GRANTED;
    }

    static void show(Context ctx, AlertChecker.Alert a) {
        if (!allowed(ctx)) return;
        ensureChannel(ctx);
        NotificationManager nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) return;
        Intent open = new Intent(ctx, MainActivity.class);
        open.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent pi = PendingIntent.getActivity(ctx, a.key.hashCode(), open,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Notification n = new Notification.Builder(ctx, CHANNEL)
                .setSmallIcon(R.drawable.ic_stat_sun)
                .setContentTitle(a.title)
                .setContentText(a.text)
                .setStyle(new Notification.BigTextStyle().bigText(a.text))
                .setContentIntent(pi)
                .setAutoCancel(true)
                .build();
        nm.notify(a.key.hashCode(), n);
    }
}
