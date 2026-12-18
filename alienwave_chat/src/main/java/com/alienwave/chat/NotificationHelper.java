package com.alienwave.chat;

import android.Manifest;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;

/**
 * System NotificationChannel & deep-link notification helper (zero support-library deps).
 */
public final class NotificationHelper {

    public static final String CHANNEL_MESSAGES = "chat_messages";
    public static final String CHANNEL_SYNC = "chat_sync";
    public static final int NOTIF_SYNC_ID = 4101;
    public static final String EXTRA_PEER_ID = "extra_peer_id";

    private NotificationHelper() {
    }

    public static void ensureChannels(Context ctx) {
        NotificationManager nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) {
            return;
        }
        NotificationChannel msgCh = new NotificationChannel(
                CHANNEL_MESSAGES, "Chat Messages", NotificationManager.IMPORTANCE_HIGH);
        msgCh.setDescription("Incoming chat messages and link requests");
        nm.createNotificationChannel(msgCh);

        NotificationChannel syncCh = new NotificationChannel(
                CHANNEL_SYNC, "Background Sync", NotificationManager.IMPORTANCE_LOW);
        syncCh.setDescription("WebSocket message listener");
        nm.createNotificationChannel(syncCh);
    }

    public static boolean hasPostPermission(Context ctx) {
        if (Build.VERSION.SDK_INT >= 33) {
            return ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                    == PackageManager.PERMISSION_GRANTED;
        }
        return true;
    }

    public static Notification buildSyncNotification(Context ctx, String statusText) {
        ensureChannels(ctx);
        Intent launch = new Intent(ctx, MainActivity.class);
        launch.setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent pi = PendingIntent.getActivity(
                ctx, 0, launch, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        return new Notification.Builder(ctx, CHANNEL_SYNC)
                .setSmallIcon(android.R.drawable.stat_notify_chat)
                .setContentTitle("Alienwave Chat")
                .setContentText(statusText)
                .setOngoing(true)
                .setContentIntent(pi)
                .build();
    }

    public static void notifyMessage(Context ctx, String peerId, String username, String text) {
        if (!hasPostPermission(ctx)) {
            return;
        }
        ensureChannels(ctx);
        NotificationManager nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) {
            return;
        }
        Intent open = new Intent(ctx, MainActivity.class);
        open.putExtra(EXTRA_PEER_ID, peerId);
        open.setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        int reqCode = peerId != null ? peerId.hashCode() : 1;
        PendingIntent pi = PendingIntent.getActivity(
                ctx, reqCode, open, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        Notification n = new Notification.Builder(ctx, CHANNEL_MESSAGES)
                .setSmallIcon(android.R.drawable.stat_notify_chat)
                .setContentTitle("@" + (username == null || username.isEmpty() ? peerId : username))
                .setContentText(text)
                .setAutoCancel(true)
                .setContentIntent(pi)
                .build();
        nm.notify(reqCode, n);
    }

    public static void notifyLinkRequest(Context ctx, String fromUsername) {
        if (!hasPostPermission(ctx)) {
            return;
        }
        ensureChannels(ctx);
        NotificationManager nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) {
            return;
        }
        Intent open = new Intent(ctx, MainActivity.class);
        open.setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent pi = PendingIntent.getActivity(
                ctx, 4200, open, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        Notification n = new Notification.Builder(ctx, CHANNEL_MESSAGES)
                .setSmallIcon(android.R.drawable.stat_notify_chat)
                .setContentTitle("Link Request")
                .setContentText("@" + fromUsername + " wants to chat")
                .setAutoCancel(true)
                .setContentIntent(pi)
                .build();
        nm.notify(4200, n);
    }
}
