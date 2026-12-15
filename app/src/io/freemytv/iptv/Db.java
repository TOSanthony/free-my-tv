package io.freemytv.iptv;

import android.content.Context;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

/** The playlist on the TV: one row per channel, film or series, one per episode of an M3U series. Never opened on the UI thread. */
final class Db extends SQLiteOpenHelper {
    private static Db one;

    private Db(Context c) {
        super(c, "library.db", null, 3);
    }

    static synchronized SQLiteDatabase get(Context c) {
        if (one == null) one = new Db(c.getApplicationContext());
        return one.getWritableDatabase();
    }

    @Override public void onConfigure(SQLiteDatabase db) {
        // Readers (a page opening) don't wait for the playlist being written.
        db.enableWriteAheadLogging();
    }

    @Override public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE item(id INTEGER PRIMARY KEY AUTOINCREMENT, kind INTEGER NOT NULL, grp TEXT NOT NULL, "
                + "pos INTEGER NOT NULL, name TEXT NOT NULL, lower TEXT NOT NULL, logo TEXT NOT NULL, url TEXT NOT NULL, "
                + "epg TEXT NOT NULL, plot TEXT NOT NULL, info TEXT NOT NULL, added INTEGER NOT NULL DEFAULT 0)");
        db.execSQL("CREATE INDEX item_added ON item(added)");
        db.execSQL("CREATE INDEX item_kind_group ON item(kind, grp, pos)");
        db.execSQL("CREATE TABLE episode(series TEXT NOT NULL, season INTEGER NOT NULL, num INTEGER NOT NULL, "
                + "title TEXT NOT NULL, url TEXT NOT NULL)");
        db.execSQL("CREATE INDEX episode_series ON episode(series)");
        createGuide(db);
    }

    /** The TV guide (Epg): the programmes of the next hours, per channel id. */
    private static void createGuide(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE IF NOT EXISTS epg(chan TEXT NOT NULL, start INTEGER NOT NULL, stop INTEGER NOT NULL, title TEXT NOT NULL)");
        db.execSQL("CREATE INDEX IF NOT EXISTS epg_chan ON epg(chan, start)");
    }

    @Override public void onUpgrade(SQLiteDatabase db, int from, int to) {
        if (from < 2) {
            // When the provider added the title (seconds), for "Ajoutés récemment": 0 until the list is read again.
            db.execSQL("ALTER TABLE item ADD COLUMN added INTEGER NOT NULL DEFAULT 0");
            db.execSQL("CREATE INDEX item_added ON item(added)");
        }
        if (from < 3) createGuide(db);
    }
}
