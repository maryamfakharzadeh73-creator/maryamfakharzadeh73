package ir.peyk.app;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;
import java.util.ArrayList;
import java.util.List;

class Store extends SQLiteOpenHelper {
    Store(Context c) { super(c, "peyk_local.db", null, 1); }

    @Override public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE bots(username TEXT PRIMARY KEY, token TEXT, script TEXT)");
        db.execSQL("CREATE TABLE messages(id INTEGER PRIMARY KEY AUTOINCREMENT, peer TEXT, from_me INTEGER, text TEXT, at INTEGER)");
    }

    @Override public void onUpgrade(SQLiteDatabase db, int oldV, int newV) { }

    void add(String peer, boolean fromMe, String text) {
        ContentValues v = new ContentValues();
        v.put("peer", peer);
        v.put("from_me", fromMe ? 1 : 0);
        v.put("text", text);
        v.put("at", System.currentTimeMillis());
        getWritableDatabase().insert("messages", null, v);
    }

    /** Each row: {from_me ("1" or "0"), text}. */
    List<String[]> messages(String peer) {
        List<String[]> out = new ArrayList<>();
        try (Cursor c = getReadableDatabase().rawQuery(
                "SELECT from_me, text FROM messages WHERE peer=? ORDER BY id", new String[]{peer})) {
            while (c.moveToNext()) out.add(new String[]{c.getString(0), c.getString(1)});
        }
        return out;
    }

    List<String> botNames() {
        List<String> out = new ArrayList<>();
        try (Cursor c = getReadableDatabase().rawQuery("SELECT username FROM bots ORDER BY username", null)) {
            while (c.moveToNext()) out.add(c.getString(0));
        }
        return out;
    }

    boolean hasBot(String username) {
        try (Cursor c = getReadableDatabase().rawQuery(
                "SELECT 1 FROM bots WHERE username=?", new String[]{username})) {
            return c.moveToFirst();
        }
    }

    String script(String username) {
        try (Cursor c = getReadableDatabase().rawQuery(
                "SELECT script FROM bots WHERE username=?", new String[]{username})) {
            return c.moveToFirst() ? c.getString(0) : "";
        }
    }

    void createBot(String username, String token, String script) {
        ContentValues v = new ContentValues();
        v.put("username", username);
        v.put("token", token);
        v.put("script", script);
        getWritableDatabase().insert("bots", null, v);
    }
}
