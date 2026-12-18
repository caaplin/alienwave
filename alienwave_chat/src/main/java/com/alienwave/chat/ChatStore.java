package com.alienwave.chat;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

import java.util.ArrayList;
import java.util.List;

/**
 * Local SQLite cache for linked peers, unread badges, and offline-readable chat threads.
 */
public final class ChatStore extends SQLiteOpenHelper {

    private static final String DB_NAME = "alienwave_chat_local.db";
    private static final int DB_VERSION = 1;

    public ChatStore(Context context) {
        super(context.getApplicationContext(), DB_NAME, null, DB_VERSION);
    }

    @Override
    public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE IF NOT EXISTS peers ("
                + "user_id TEXT PRIMARY KEY, "
                + "username TEXT NOT NULL, "
                + "online INTEGER NOT NULL DEFAULT 0, "
                + "unread INTEGER NOT NULL DEFAULT 0, "
                + "last_text TEXT NOT NULL DEFAULT '', "
                + "last_ts INTEGER NOT NULL DEFAULT 0)");
        db.execSQL("CREATE TABLE IF NOT EXISTS messages ("
                + "id INTEGER PRIMARY KEY AUTOINCREMENT, "
                + "seq INTEGER NOT NULL, "
                + "peer_id TEXT NOT NULL, "
                + "outgoing INTEGER NOT NULL, "
                + "text TEXT NOT NULL, "
                + "ts INTEGER NOT NULL, "
                + "UNIQUE(seq, peer_id, outgoing))");
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_msg_peer_seq ON messages(peer_id, seq, id)");
    }

    @Override
    public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        db.execSQL("DROP TABLE IF EXISTS messages");
        db.execSQL("DROP TABLE IF EXISTS peers");
        onCreate(db);
    }

    public synchronized void replacePeers(List<ChatModel.Peer> serverPeers) {
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            for (ChatModel.Peer sp : serverPeers) {
                int existingUnread = 0;
                String existingLast = sp.lastText;
                long existingTs = sp.lastTs;
                try (Cursor c = db.rawQuery(
                        "SELECT unread, last_text, last_ts FROM peers WHERE user_id = ?",
                        new String[]{sp.userId})) {
                    if (c.moveToFirst()) {
                        existingUnread = c.getInt(0);
                        if (existingLast.isEmpty()) {
                            existingLast = c.getString(1);
                        }
                        if (existingTs == 0) {
                            existingTs = c.getLong(2);
                        }
                    }
                }
                ContentValues cv = new ContentValues();
                cv.put("user_id", sp.userId);
                cv.put("username", sp.username);
                cv.put("online", sp.online ? 1 : 0);
                cv.put("unread", existingUnread);
                cv.put("last_text", existingLast == null ? "" : existingLast);
                cv.put("last_ts", existingTs);
                db.insertWithOnConflict("peers", null, cv, SQLiteDatabase.CONFLICT_REPLACE);
            }
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }

    public synchronized void upsertPeer(String userId, String username, boolean online) {
        SQLiteDatabase db = getWritableDatabase();
        ContentValues cv = new ContentValues();
        cv.put("user_id", userId);
        cv.put("username", username);
        cv.put("online", online ? 1 : 0);
        int updated = db.update("peers", cv, "user_id = ?", new String[]{userId});
        if (updated == 0) {
            cv.put("unread", 0);
            cv.put("last_text", "");
            cv.put("last_ts", 0);
            db.insertWithOnConflict("peers", null, cv, SQLiteDatabase.CONFLICT_REPLACE);
        }
    }

    public synchronized void saveMessage(ChatModel.ChatMsg msg, String peerUsername, boolean incrementUnread) {
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            if (peerUsername != null && !peerUsername.isEmpty()) {
                upsertPeer(msg.peerId, peerUsername, true);
            }
            ContentValues mv = new ContentValues();
            mv.put("seq", msg.seq);
            mv.put("peer_id", msg.peerId);
            mv.put("outgoing", msg.outgoing ? 1 : 0);
            mv.put("text", msg.text);
            mv.put("ts", msg.tsSec);
            long inserted = db.insertWithOnConflict("messages", null, mv, SQLiteDatabase.CONFLICT_IGNORE);

            ContentValues pv = new ContentValues();
            pv.put("last_text", msg.text);
            pv.put("last_ts", msg.tsSec);
            db.update("peers", pv, "user_id = ?", new String[]{msg.peerId});

            if (incrementUnread && inserted != -1 && !msg.outgoing) {
                db.execSQL("UPDATE peers SET unread = unread + 1 WHERE user_id = ?", new String[]{msg.peerId});
            }
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }

    public synchronized void clearUnread(String peerId) {
        SQLiteDatabase db = getWritableDatabase();
        ContentValues cv = new ContentValues();
        cv.put("unread", 0);
        db.update("peers", cv, "user_id = ?", new String[]{peerId});
    }

    public synchronized List<ChatModel.Peer> listPeers() {
        SQLiteDatabase db = getReadableDatabase();
        List<ChatModel.Peer> out = new ArrayList<>();
        try (Cursor c = db.rawQuery(
                "SELECT user_id, username, online, unread, last_text, last_ts FROM peers "
                        + "ORDER BY last_ts DESC, username ASC",
                null)) {
            while (c.moveToNext()) {
                out.add(new ChatModel.Peer(
                        c.getString(0),
                        c.getString(1),
                        c.getInt(2) != 0,
                        c.getInt(3),
                        c.getString(4),
                        c.getLong(5)
                ));
            }
        }
        return out;
    }

    public synchronized ChatModel.Peer findPeer(String peerId) {
        SQLiteDatabase db = getReadableDatabase();
        try (Cursor c = db.rawQuery(
                "SELECT user_id, username, online, unread, last_text, last_ts FROM peers WHERE user_id = ?",
                new String[]{peerId})) {
            if (c.moveToFirst()) {
                return new ChatModel.Peer(
                        c.getString(0),
                        c.getString(1),
                        c.getInt(2) != 0,
                        c.getInt(3),
                        c.getString(4),
                        c.getLong(5)
                );
            }
        }
        return null;
    }

    public synchronized List<ChatModel.ChatMsg> listMessages(String peerId) {
        SQLiteDatabase db = getReadableDatabase();
        List<ChatModel.ChatMsg> out = new ArrayList<>();
        try (Cursor c = db.rawQuery(
                "SELECT seq, peer_id, outgoing, text, ts FROM messages WHERE peer_id = ? "
                        + "ORDER BY seq ASC, id ASC",
                new String[]{peerId})) {
            while (c.moveToNext()) {
                out.add(new ChatModel.ChatMsg(
                        c.getLong(0),
                        c.getString(1),
                        c.getInt(2) != 0,
                        c.getString(3),
                        c.getLong(4)
                ));
            }
        }
        return out;
    }

    public synchronized void clearAll() {
        SQLiteDatabase db = getWritableDatabase();
        db.execSQL("DELETE FROM messages");
        db.execSQL("DELETE FROM peers");
    }
}
