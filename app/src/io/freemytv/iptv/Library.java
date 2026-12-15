package io.freemytv.iptv;

import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteStatement;
import android.os.Handler;
import android.os.Looper;
import android.util.LruCache;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The playlist, kept on the TV in a database (`Db`) so the app opens at once: the live channels and the names of the groups are
 * read at start; the films and series of a group only when it is shown. Read again from the server when the person asks.
 */
final class Library {
    interface Done {
        /** error is null when it worked. */
        void done(String error);
    }

    /** Live channels by group, in the order the playlist lists them (the groups switched off left out). */
    static volatile Map<String, List<Channel>> live = new LinkedHashMap<String, List<Channel>>();
    static volatile int total = 0;
    /** The saved playlist was read (or there is none): the screens can be built. */
    static volatile boolean ready = false;
    /** Goes up each time the playlist changes, so a screen knows its lists are old. */
    static volatile int version = 0;

    /** Every group name of TV, Films, Séries, hidden or not, in the playlist's order. */
    private static volatile List<String> names0 = new ArrayList<String>();
    private static volatile List<String> names1 = new ArrayList<String>();
    private static volatile List<String> names2 = new ArrayList<String>();
    /** Called on the UI thread when the lists were rebuilt (a group hidden or shown). */
    static volatile Runnable changed;

    /** The movie or series whose page is open. */
    static Channel detail;

    /** What the player zaps through: the list the person opened a channel from. */
    static List<Channel> zapList = new ArrayList<Channel>();
    static int zapPos = 0;

    private static final ExecutorService IO = Executors.newSingleThreadExecutor();
    private static final ExecutorService FETCH = Executors.newFixedThreadPool(2);
    /** "Show name S01E02 Title" in an M3U list. */
    private static final Pattern SXE = Pattern.compile("^(.*?)[\\s._-]*[Ss](\\d{1,3})\\s*[Ee](\\d{1,4})\\b[\\s._:-]*(.*)$");
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    /** The last few groups of films or series opened, so going back to one costs nothing. */
    private static final LruCache<String, List<Channel>> GROUPS = new LruCache<String, List<Channel>>(8);
    private static final String COLS = "grp,name,logo,url,epg,plot,info";
    private static Context app;

    private Library() {}

    static void init(Context c) {
        app = c.getApplicationContext();
    }

    private static File tsv(Context c) {
        return new File(c.getFilesDir(), "channels.tsv");
    }

    /** At start, off the UI thread: the live channels and the groups' names (and the old file, once, into the database). */
    static void load(Context c) {
        init(c);
        try {
            SQLiteDatabase db = Db.get(app);
            File old = tsv(app);
            if (old.exists()) {
                // A playlist saved by an earlier version: kept in the database from now on.
                try {
                    if (!hasItems(db)) store(readTsv(old));
                } catch (Exception e) {
                    // Damaged: the playlist is read again from the server.
                }
                old.delete();
            }
            readAll(db);
        } catch (Exception e) {
            // No database: the screens show an empty list, "Mettre à jour la liste" fills it.
        }
        ready = true;
    }

    private static boolean hasItems(SQLiteDatabase db) {
        Cursor c = db.rawQuery("SELECT 1 FROM item LIMIT 1", null);
        try {
            return c.moveToFirst();
        } finally {
            c.close();
        }
    }

    private static List<Channel> readTsv(File f) throws IOException {
        BufferedReader r = new BufferedReader(new InputStreamReader(new FileInputStream(f), "UTF-8"), 1 << 16);
        List<Channel> list = new ArrayList<Channel>();
        try {
            String line;
            while ((line = r.readLine()) != null) {
                String[] p = line.split("\t", -1);
                if (p.length < 6) continue;
                try {
                    list.add(new Channel(p[0], p[1], p[2].isEmpty() ? null : p[2], p[3], p[4], Integer.parseInt(p[5])));
                } catch (NumberFormatException e) {
                    // A bad line is skipped.
                }
            }
        } finally {
            r.close();
        }
        return list;
    }

    private static void readAll(SQLiteDatabase db) {
        readLive(db);
        names0 = groupsOf(db, 0);
        names1 = groupsOf(db, 1);
        names2 = groupsOf(db, 2);
        GROUPS.evictAll();
        version++;
    }

    /** The live channels by group, without the groups the person switched off. */
    private static void readLive(SQLiteDatabase db) {
        LinkedHashMap<String, List<Channel>> g = new LinkedHashMap<String, List<Channel>>();
        Set<String> hidden = Prefs.hidden(0);
        Map<String, String> names = new HashMap<String, String>();
        int n = 0;
        Cursor c = db.rawQuery("SELECT " + COLS + " FROM item WHERE kind=0 ORDER BY pos", null);
        try {
            while (c.moveToNext()) {
                if (hidden.contains(c.getString(0))) continue;
                Channel ch = row(c, 0, names);
                List<Channel> l = g.get(ch.group);
                if (l == null) {
                    l = new ArrayList<Channel>();
                    g.put(ch.group, l);
                }
                l.add(ch);
                n++;
            }
        } finally {
            c.close();
        }
        total = n;
        live = g;
    }

    private static List<String> groupsOf(SQLiteDatabase db, int kind) {
        List<String> out = new ArrayList<String>();
        Cursor c = db.rawQuery("SELECT grp FROM item WHERE kind=? GROUP BY grp ORDER BY MIN(pos)", new String[]{String.valueOf(kind)});
        try {
            while (c.moveToNext()) out.add(c.getString(0));
        } finally {
            c.close();
        }
        return out;
    }

    private static Channel row(Cursor c, int kind) {
        return row(c, kind, null);
    }

    /** names: one shared String per group (a long list repeats each group name thousands of times), or null. */
    private static Channel row(Cursor c, int kind, Map<String, String> names) {
        String logo = c.getString(2);
        String group = c.getString(0);
        if (names != null) {
            String known = names.get(group);
            if (known == null) names.put(group, group); else group = known;
        }
        return new Channel(c.getString(1), group, logo == null || logo.isEmpty() ? null : logo, c.getString(3),
                c.getString(4), kind, c.getString(5), c.getString(6));
    }

    /** The films (1) or series (2) of one group. Off the UI thread; the last few groups are kept in memory. */
    static List<Channel> items(int kind, String group) {
        return items(kind, group, 0);
    }

    /** sort 0: the playlist's order; 1: the most recently added first (the provider's date; the rest keeps its order). */
    static List<Channel> items(int kind, String group, int sort) {
        String key = kind + "\u0001" + group + "\u0001" + sort;
        List<Channel> l = GROUPS.get(key);
        if (l != null) return l;
        l = new ArrayList<Channel>();
        try {
            Cursor c = Db.get(app).rawQuery("SELECT " + COLS + " FROM item WHERE kind=? AND grp=? ORDER BY " + (sort == 1 ? "added DESC,pos" : "pos"),
                    new String[]{String.valueOf(kind), group});
            try {
                while (c.moveToNext()) l.add(row(c, kind));
            } finally {
                c.close();
            }
        } catch (Exception e) {
            // An empty group.
        }
        GROUPS.put(key, l);
        return l;
    }

    /** Whether the playlist holds the providers' dates of addition for this kind (none until the list is read again after the update). Off the UI thread. */
    static boolean hasAddedDates(int kind) {
        try {
            Cursor c = Db.get(app).rawQuery("SELECT 1 FROM item WHERE kind=? AND added>0 LIMIT 1", new String[]{String.valueOf(kind)});
            try {
                return c.moveToFirst();
            } finally {
                c.close();
            }
        } catch (Exception e) {
            return true;
        }
    }

    /** The same, when it is already in memory (so the UI thread can show it at once), else null. */
    static List<Channel> cachedItems(int kind, String group, int sort) {
        return GROUPS.get(kind + "\u0001" + group + "\u0001" + sort);
    }

    /**
     * Every film (1) or series (2) of the groups not in hidden, as one list ("Tout"). Off the UI thread. Not kept in memory
     * (it can be tens of thousands), and without the summaries (a title's page reads its own).
     */
    static List<Channel> all(int kind, Set<String> hidden, int sort) {
        List<Channel> out = new ArrayList<Channel>();
        try {
            Cursor c = Db.get(app).rawQuery("SELECT grp,name,logo,url,epg,'','' FROM item WHERE kind=? ORDER BY "
                    + (sort == 1 ? "added DESC,pos" : "pos"), new String[]{String.valueOf(kind)});
            try {
                while (c.moveToNext()) {
                    if (!hidden.contains(c.getString(0))) out.add(row(c, kind));
                }
            } finally {
                c.close();
            }
        } catch (Exception e) {
            // Nothing to show.
        }
        return out;
    }

    /** Films or series whose name has every word (lower case), in the playlist's order, never from a group in hidden. */
    static List<Channel> search(int kind, String[] words, Set<String> hidden, int max) {
        List<Channel> out = new ArrayList<Channel>();
        StringBuilder q = new StringBuilder("SELECT " + COLS + " FROM item WHERE kind=?");
        String[] args = new String[1 + words.length];
        args[0] = String.valueOf(kind);
        for (int i = 0; i < words.length; i++) {
            q.append(" AND instr(lower,?)>0");
            args[i + 1] = words[i];
        }
        q.append(" ORDER BY pos");
        try {
            Cursor c = Db.get(app).rawQuery(q.toString(), args);
            try {
                while (out.size() < max && c.moveToNext()) {
                    if (!hidden.contains(c.getString(0))) out.add(row(c, kind));
                }
            } finally {
                c.close();
            }
        } catch (Exception e) {
            // Nothing found.
        }
        return out;
    }

    /** The films and series the provider added last, newest first, never from a group switched off. Off the UI thread. */
    static List<Channel> recent(int max) {
        List<Channel> out = new ArrayList<Channel>();
        Set<String> h1 = Prefs.hidden(1);
        Set<String> h2 = Prefs.hidden(2);
        try {
            Cursor c = Db.get(app).rawQuery("SELECT " + COLS + ",kind FROM item WHERE kind IN (1,2) AND added>0 ORDER BY added DESC LIMIT 300", null);
            try {
                while (out.size() < max && c.moveToNext()) {
                    int kind = c.getInt(7);
                    if ((kind == 1 ? h1 : h2).contains(c.getString(0))) continue;
                    out.add(row(c, kind));
                }
            } finally {
                c.close();
            }
        } catch (Exception e) {
            // Nothing to show.
        }
        return out;
    }

    /** The episodes of a series made from an M3U list (its "mseries:" address), in order. Off the UI thread. */
    static List<Episode> episodesOf(String key) {
        List<Episode> out = new ArrayList<Episode>();
        try {
            Cursor c = Db.get(app).rawQuery("SELECT season,num,title,url FROM episode WHERE series=? ORDER BY season,num",
                    new String[]{key});
            try {
                while (c.moveToNext()) out.add(new Episode(c.getInt(0), c.getInt(1), c.getString(2), c.getString(3), ""));
            } finally {
                c.close();
            }
        } catch (Exception e) {
            // No episodes.
        }
        return out;
    }

    private static void bind(SQLiteStatement st, int i, String s) {
        st.bindString(i, s == null ? "" : s);
    }

    /** Replaces the saved playlist, in one transaction. An M3U list gives every episode as an entry: they are gathered by series. */
    private static void store(List<Channel> all) {
        SQLiteDatabase db = Db.get(app);
        db.beginTransaction();
        try {
            db.execSQL("DELETE FROM item");
            db.execSQL("DELETE FROM episode");
            SQLiteStatement ins = db.compileStatement("INSERT INTO item(kind,grp,pos,name,lower,logo,url,epg,plot,info,added) VALUES(?,?,?,?,?,?,?,?,?,?,?)");
            SQLiteStatement ep = db.compileStatement("INSERT INTO episode(series,season,num,title,url) VALUES(?,?,?,?,?)");
            HashSet<String> made = new HashSet<String>();
            long pos = 0;
            for (Channel ch : all) {
                if (ch.kind == 2 && !ch.url.startsWith("series:")) {
                    String series = ch.name == null ? "" : ch.name.trim();
                    int season = 1;
                    int num = 1;
                    String title = "";
                    Matcher m = SXE.matcher(series);
                    if (m.matches() && !m.group(1).trim().isEmpty()) {
                        series = m.group(1).trim();
                        season = Integer.parseInt(m.group(2));
                        num = Integer.parseInt(m.group(3));
                        title = m.group(4).trim();
                    }
                    String key = "mseries:" + ch.group + "\u0001" + series;
                    if (made.add(key)) {
                        insert(ins, 2, ch.group, pos++, series, ch.logo, key, "", "", "", 0L);
                    }
                    ep.clearBindings();
                    bind(ep, 1, key);
                    ep.bindLong(2, season);
                    ep.bindLong(3, num);
                    bind(ep, 4, title);
                    bind(ep, 5, ch.url);
                    ep.executeInsert();
                } else {
                    insert(ins, ch.kind, ch.group, pos++, ch.name, ch.logo, ch.url, ch.epgId, ch.plot, ch.info, ch.added);
                }
            }
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }

    private static void insert(SQLiteStatement st, int kind, String group, long pos, String name, String logo, String url,
                               String epg, String plot, String info, long added) {
        String n = name == null ? "" : name;
        st.clearBindings();
        st.bindLong(1, kind);
        bind(st, 2, group);
        st.bindLong(3, pos);
        bind(st, 4, n);
        bind(st, 5, n.toLowerCase(java.util.Locale.ROOT));
        bind(st, 6, logo);
        bind(st, 7, url);
        bind(st, 8, epg);
        bind(st, 9, plot);
        bind(st, 10, info);
        st.bindLong(11, added);
        st.executeInsert();
    }

    /** Builds the live lists again (after a group was hidden or shown), off the UI thread. */
    static void reapply(Context ctx) {
        init(ctx);
        IO.execute(new Runnable() {
            @Override public void run() {
                try {
                    // Only the live lists drop the groups switched off here; Films and Séries filter theirs when shown.
                    readLive(Db.get(app));
                } catch (Exception e) {
                    // Kept as they were.
                }
                MAIN.post(new Runnable() {
                    @Override public void run() {
                        Runnable r = changed;
                        if (r != null) r.run();
                    }
                });
            }
        });
    }

    /** Work that must not wait behind a playlist download: a page's details. */
    static void background(Runnable r) {
        FETCH.execute(r);
    }

    static void ui(Runnable r) {
        MAIN.post(r);
    }

    /** The groups of TV (0), Films (1) or Séries (2), hidden or not. */
    static List<String> groupNames(int kind) {
        return new ArrayList<String>(kind == 0 ? names0 : kind == 1 ? names1 : names2);
    }

    /** All live groups, hidden or not. */
    static List<String> groupNames() {
        return new ArrayList<String>(live.keySet());
    }

    /** The groups the person left on. */
    static List<String> visibleGroups() {
        Set<String> hidden = Prefs.hidden(0);
        List<String> out = new ArrayList<String>();
        for (String g : live.keySet()) if (!hidden.contains(g)) out.add(g);
        return out;
    }

    /** Every live channel of the visible groups, in order. */
    static List<Channel> visibleAll() {
        Set<String> hidden = Prefs.hidden(0);
        List<Channel> out = new ArrayList<Channel>();
        for (Map.Entry<String, List<Channel>> e : live.entrySet()) if (!hidden.contains(e.getKey())) out.addAll(e.getValue());
        return out;
    }

    static String streamUrl(Channel c) {
        if (Source.XTREAM.equals(Prefs.get("type", "")) && "ts".equals(Prefs.get("ext", "m3u8"))
                && c.kind == 0 && c.url.endsWith(".m3u8")) {
            return c.url.substring(0, c.url.length() - 5) + ".ts";
        }
        return c.url;
    }

    static String why(Exception e) {
        if (e instanceof UnknownHostException) return "Serveur introuvable";
        if (e instanceof SocketTimeoutException) return "Le serveur ne répond pas";
        if (e instanceof IOException && e.getMessage() != null && !e.getMessage().contains("://")
                && !e.getMessage().startsWith("Failed")) {
            return e.getMessage();
        }
        return "Connexion impossible";
    }

    /** Reads the playlist from the source off the UI thread. A source that works is kept as the TV's. */
    static void refresh(final Context ctx, final Source s, final Done cb) {
        init(ctx);
        IO.execute(new Runnable() {
            @Override public void run() {
                String error = null;
                try {
                    List<Channel> list;
                    if (Source.M3U.equals(s.type)) {
                        java.io.InputStream in = Http.open(s.url.trim());
                        try {
                            list = M3u.parse(in);
                        } finally {
                            in.close();
                        }
                    } else {
                        Xtream.check(s);
                        list = Xtream.live(s);
                        // A subscription without films or series, or a server that fails there, still gives its channels.
                        try {
                            list.addAll(Xtream.movies(s));
                        } catch (Exception e) {
                            // Skipped.
                        }
                        try {
                            list.addAll(Xtream.shows(s));
                        } catch (Exception e) {
                            // Skipped.
                        }
                    }
                    if (list.isEmpty()) throw new IOException("La liste est vide");
                    store(list);
                    readAll(Db.get(app));
                    ready = true;
                    s.save();
                    Prefs.setUpdated(System.currentTimeMillis());
                } catch (Exception e) {
                    error = why(e);
                }
                final String result = error;
                MAIN.post(new Runnable() {
                    @Override public void run() { cb.done(result); }
                });
            }
        });
    }
}
