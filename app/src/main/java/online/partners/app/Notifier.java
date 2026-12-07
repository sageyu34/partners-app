package online.partners.app;

import android.Manifest;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;
import android.service.notification.StatusBarNotification;

/** Notification channels and builders shared by the activity and the keep-alive service. */
final class Notifier {
    static final String CHANNEL_TURNS = "turns";
    static final String CHANNEL_KEEP = "keepalive";
    static final int KEEP_ID = 1001;

    private Notifier() {}

    static void ensureChannels(Context context) {
        NotificationManager manager = context.getSystemService(NotificationManager.class);
        NotificationChannel turns = new NotificationChannel(
                CHANNEL_TURNS, context.getString(R.string.channel_turns), NotificationManager.IMPORTANCE_HIGH);
        turns.enableVibration(true);
        turns.setVibrationPattern(new long[] {0, 120, 80, 120});
        manager.createNotificationChannel(turns);
        NotificationChannel keep = new NotificationChannel(
                CHANNEL_KEEP, context.getString(R.string.channel_keep), NotificationManager.IMPORTANCE_MIN);
        keep.setShowBadge(false);
        manager.createNotificationChannel(keep);
    }

    private static PendingIntent open(Context context) {
        Intent intent = new Intent(context, MainActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        return PendingIntent.getActivity(context, 0, intent, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    static Notification ongoing(Context context) {
        return new Notification.Builder(context, CHANNEL_KEEP)
                .setSmallIcon(R.drawable.ic_stat_partners)
                .setContentTitle(context.getString(R.string.keep_title))
                .setContentText(context.getString(R.string.keep_text))
                .setContentIntent(open(context))
                .setOngoing(true)
                .setCategory(Notification.CATEGORY_SERVICE)
                .build();
    }

    /** "Your turn", "New deal", … raised by the page while the app is in the background. */
    static void alert(Context context, String title, String body, String tag) {
        if (MainActivity.foreground) return;
        if (Build.VERSION.SDK_INT >= 33
                && context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return;
        ensureChannels(context);
        Notification notification = new Notification.Builder(context, CHANNEL_TURNS)
                .setSmallIcon(R.drawable.ic_stat_partners)
                .setContentTitle(title)
                .setContentText(body)
                .setContentIntent(open(context))
                .setAutoCancel(true)
                .setCategory(Notification.CATEGORY_EVENT)
                .setOnlyAlertOnce(false)
                .build();
        context.getSystemService(NotificationManager.class).notify(tag == null ? 0 : tag.hashCode(), notification);
    }

    /** Opening the app answers every pending alert. */
    static void clearAlerts(Context context) {
        NotificationManager manager = context.getSystemService(NotificationManager.class);
        for (StatusBarNotification active : manager.getActiveNotifications()) {
            if (active.getId() != KEEP_ID) manager.cancel(active.getId());
        }
    }
}
