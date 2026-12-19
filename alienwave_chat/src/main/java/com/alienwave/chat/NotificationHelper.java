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
    public static final String EXTRA_PEER_USERNAME = "extra_peer_username";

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

    private static int safeRequestCode(String peerId) {
        if (peerId == null || peerId.isEmpty()) {
            return 100;
        }
        return (peerId.hashCode() & 0x7fffffff) % 100000 + 100;
    }

    public static Notification buildSyncNotification(Context ctx, String statusText) {
        ensureChannels(ctx);
        Intent launch = new Intent(ctx, MainActivity.class);
        launch.setAction("com.alienwave.chat.OPEN_HOME");
        launch.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                | Intent.FLAG_ACTIVITY_SINGLE_TOP
                | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent pi = PendingIntent.getActivity(
                ctx, 1, launch, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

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
        String safeName = (username == null || username.isEmpty()) ? peerId : username;
        Intent open = new Intent(ctx, MainActivity.class);
        open.setAction("com.alienwave.chat.OPEN_PEER_" + peerId);
        open.putExtra(EXTRA_PEER_ID, peerId);
        open.putExtra(EXTRA_PEER_USERNAME, safeName);
        open.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                | Intent.FLAG_ACTIVITY_SINGLE_TOP
                | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        int reqCode = safeRequestCode(peerId);
        PendingIntent pi = PendingIntent.getActivity(
                ctx, reqCode, open, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        Notification n = new Notification.Builder(ctx, CHANNEL_MESSAGES)
                .setSmallIcon(android.R.drawable.stat_notify_chat)
                .setContentTitle("@" + safeName)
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
        open.setAction("com.alienwave.chat.OPEN_LINKS");
        open.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                | Intent.FLAG_ACTIVITY_SINGLE_TOP
                | Intent.FLAG_ACTIVITY_CLEAR_TOP);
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
