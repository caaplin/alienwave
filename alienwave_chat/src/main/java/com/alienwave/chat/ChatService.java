package com.alienwave.chat;

import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;

import org.json.JSONObject;

import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Background WebSocket listener that persists incoming events to SQLite and triggers notifications.
 */
public class ChatService extends Service {

    public static final String PREFS = "alienwave_chat_prefs";
    public static final String KEY_SERVER_URL = "server_url";
    public static final String KEY_API_KEY = "api_key";
    public static final String KEY_USER_ID = "user_id";
    public static final String KEY_USERNAME = "username";
    public static final String KEY_CONN_MODE = "conn_mode";
    public static final String KEY_NOTIFS = "notifs_enabled";
    public static final String KEY_INVERTED = "inverted";

    public static final String MODE_WS = "WS";
    public static final String MODE_POLL = "POLL";

    public interface EventListener {
        void onConnectionStateChanged(boolean online, String label);
        void onIncomingMessage(ChatModel.ChatMsg msg, String fromUsername);
        void onLinkEvent();
    }

    private static volatile EventListener activeListener;
    private static volatile String activePeerIdVisible;
    private static volatile boolean uiForeground = false;

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final AtomicBoolean running = new AtomicBoolean(false);
    private Thread workerThread;
    private ChatStore store;
    private volatile ChatClient.WsSession currentSession;

    public static void setUiState(boolean foreground, String openPeerId, EventListener listener) {
        uiForeground = foreground;
        activePeerIdVisible = openPeerId;
        activeListener = listener;
    }

    public static void startOrRestart(Context ctx) {
        Intent i = new Intent(ctx.getApplicationContext(), ChatService.class);
        try {
            ctx.getApplicationContext().startForegroundService(i);
        } catch (RuntimeException ignored) {
            try {
                ctx.getApplicationContext().startService(i);
            } catch (RuntimeException ignored2) {
            }
        }
    }

    public static void stopServiceNow(Context ctx) {
        ctx.getApplicationContext().stopService(new Intent(ctx.getApplicationContext(), ChatService.class));
    }

    @Override
    public void onCreate() {
        super.onCreate();
        store = new ChatStore(this);
        try {
            startForeground(NotificationHelper.NOTIF_SYNC_ID,
                    NotificationHelper.buildSyncNotification(this, "Listening for messages"));
        } catch (RuntimeException ignored) {
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        startWorkerIfNeeded();
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        running.set(false);
        ChatClient.WsSession s = currentSession;
        if (s != null) {
            s.close();
        }
        if (workerThread != null) {
            workerThread.interrupt();
        }
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    private void startWorkerIfNeeded() {
        if (running.compareAndSet(false, true)) {
            workerThread = new Thread(new Runnable() {
                @Override
                public void run() {
                    runLoop();
                }
            }, "awchat-ws-loop");
            workerThread.start();
        } else {
            ChatClient.WsSession s = currentSession;
            if (s != null) {
                s.close();
            }
        }
    }

    private void runLoop() {
        SharedPreferences prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        int backoffMs = 2000;

        while (running.get()) {
            String url = prefs.getString(KEY_SERVER_URL, "");
            String key = prefs.getString(KEY_API_KEY, "");
            String mode = prefs.getString(KEY_CONN_MODE, MODE_WS);

            if (url.trim().isEmpty() || key.trim().isEmpty()) {
                notifyState(false, "NO KEY");
                sleepQuietly(3000);
                continue;
            }

            if (MODE_POLL.equals(mode)) {
                try {
                    drainOffline(url, key, prefs);
                    notifyState(true, "POLL");
                } catch (Exception e) {
                    notifyState(false, "OFFLINE");
                }
                sleepQuietly(5000);
                continue;
            }

            try {
                notifyState(false, "SYNC");
                drainOffline(url, key, prefs);

                final ChatClient.WsSession ws = ChatClient.openWebSocket(url, key);
                currentSession = ws;
                backoffMs = 2000;
                notifyState(true, "WS");

                Thread pinger = new Thread(new Runnable() {
                    @Override
                    public void run() {
                        while (running.get() && currentSession == ws) {
                            try {
                                Thread.sleep(20000);
                                ws.sendPing();
                            } catch (Exception e) {
                                break;
                            }
                        }
                    }
                }, "awchat-ws-ping");
                pinger.setDaemon(true);
                pinger.start();

                while (running.get()) {
                    String frame = ws.readTextFrame();
                    if (frame == null) {
                        break;
                    }
                    handleFrame(frame, prefs);
                }
            } catch (Exception e) {
                notifyState(false, "OFFLINE");
            } finally {
                if (currentSession != null) {
                    currentSession.close();
                    currentSession = null;
                }
            }

            sleepQuietly(backoffMs);
            backoffMs = Math.min(backoffMs * 2, 12000);
        }
    }

    private void drainOffline(String url, String key, SharedPreferences prefs) throws Exception {
        List<JSONObject> pending = ChatClient.drainPending(url, key);
        for (JSONObject obj : pending) {
            handleIncomingMessageJson(obj, prefs);
        }
    }

    private void handleFrame(String raw, SharedPreferences prefs) {
        try {
            JSONObject obj = new JSONObject(raw);
            String type = obj.optString("type", "");
            if ("message".equals(type)) {
                handleIncomingMessageJson(obj, prefs);
            } else if ("link_request".equals(type)) {
                String fromU = obj.optString("from_username", "user");
                if (prefs.getBoolean(KEY_NOTIFS, true) && !uiForeground) {
                    NotificationHelper.notifyLinkRequest(this, fromU);
                }
                mainHandler.post(new Runnable() {
                    @Override
                    public void run() {
                        EventListener l = activeListener;
                        if (l != null) {
                            l.onLinkEvent();
                        }
                    }
                });
            } else if ("link_updated".equals(type)) {
                mainHandler.post(new Runnable() {
                    @Override
                    public void run() {
                        EventListener l = activeListener;
                        if (l != null) {
                            l.onLinkEvent();
                        }
                    }
                });
            }
        } catch (Exception ignored) {
        }
    }

    private void handleIncomingMessageJson(JSONObject obj, SharedPreferences prefs) {
        long seq = obj.optLong("seq", System.currentTimeMillis() / 1000L);
        String fromId = obj.optString("from_id", "");
        final String fromU = obj.optString("from_username", fromId);
        String text = obj.optString("text", "");
        long ts = obj.optLong("ts", System.currentTimeMillis() / 1000L);
        if (fromId.isEmpty() || text.isEmpty()) {
            return;
        }

        final ChatModel.ChatMsg msg = new ChatModel.ChatMsg(seq, fromId, false, text, ts);
        boolean viewingThisPeer = uiForeground && fromId.equals(activePeerIdVisible);
        store.saveMessage(msg, fromU, !viewingThisPeer);

        if (!viewingThisPeer && prefs.getBoolean(KEY_NOTIFS, true)) {
            NotificationHelper.notifyMessage(this, fromId, fromU, text);
        }

        mainHandler.post(new Runnable() {
            @Override
            public void run() {
                EventListener l = activeListener;
                if (l != null) {
                    l.onIncomingMessage(msg, fromU);
                }
            }
        });
    }

    private void notifyState(final boolean online, final String label) {
        mainHandler.post(new Runnable() {
            @Override
            public void run() {
                EventListener l = activeListener;
                if (l != null) {
                    l.onConnectionStateChanged(online, label);
                }
            }
        });
    }

    private void sleepQuietly(int ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException ignored) {
        }
    }
}
