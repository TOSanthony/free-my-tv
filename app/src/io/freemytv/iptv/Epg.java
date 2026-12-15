package io.freemytv.iptv;

import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteStatement;
import android.text.format.DateFormat;
import android.util.Xml;

import org.xmlpull.v1.XmlPullParser;

import java.io.InputStream;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TimeZone;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * The TV guide (XMLTV) of an Xtream account, from the same server as the playlist. Off by default (Réglages): it is read
 * only for the channels of the list, and only what is on now and in the next hours is kept (table epg).
 */
final class Epg {
    static final class Prog {
        long start;
        long stop;
        String title;
    }

    private static final ExecutorService IO = Executors.newSingleThreadExecutor();
    private static final long KEEP_MS = 24L * 3600 * 1000;
    private static final long DAY_MS = 24L * 3600 * 1000;
    private static final int MAX_REPLAY_DAYS = 3;
    private static final long AHEAD_MS = 8L * 3600 * 1000;
    static final long MAX_AGE = 12L * 3600 * 1000;
    private static volatile Map<String, Prog[]> map = Collections.emptyMap();
    private static volatile boolean busy;
    private static volatile long loadedAt;

    private Epg() {}

    static boolean on() {
        return "1".equals(Prefs.get("epg", "0"));
    }

    static void setOn(boolean on) {
        Prefs.put("epg", on ? "1" : "0");
        if (!on) {
            map = Collections.emptyMap();
        }
    }

    static long updatedAt() {
        return Prefs.getLong("epg_at", 0L);
    }

    static boolean busy() {
        return busy;
    }

    /** What is on now for this channel (null: nothing known). Safe on the UI thread. */
    static Prog now(String id) {
        Prog[] p = lookup(id);
        long t = System.currentTimeMillis();
        if (p != null) for (Prog g : p) if (g.start <= t && t < g.stop) return g;
        return null;
    }

    /** What follows it. */
    static Prog next(String id) {
        Prog[] p = lookup(id);
        long t = System.currentTimeMillis();
        if (p != null) for (Prog g : p) if (g.start > t) return g;
        return null;
    }

    private static Prog[] lookup(String id) {
        if (id == null || id.isEmpty() || !on()) return null;
        return map.get(id.toLowerCase());
    }

    static String clock(long ms) {
        return DateFormat.format("HH:mm", new Date(ms)).toString();
    }

    /** "20:00 Title · Ensuite 21:30 Other", or "" when the guide knows nothing for this channel. */
    static String line(String id) {
        Prog n = now(id);
        if (n == null) return "";
        Prog x = next(id);
        String s = clock(n.start) + " " + n.title;
        return x == null ? s : s + " · Ensuite " + clock(x.start) + " " + x.title;
    }

    /** At app start: reads what is kept (and downloads again when it is old). */
    static void start(final Context ctx) {
        if (!on()) return;
        IO.execute(new Runnable() {
            @Override public void run() {
                load(ctx);
            }
        });
        if (System.currentTimeMillis() - updatedAt() > MAX_AGE && Prefs.hasSource()) refresh(ctx, Source.fromPrefs(), null);
    }

    /** Downloads the guide and keeps it; done is called on the UI thread, error null when it worked. */
    static void refresh(final Context ctx, final Source s, final Library.Done done) {
        if (busy) return;
        busy = true;
        IO.execute(new Runnable() {
            @Override public void run() {
                String error = null;
                try {
                    if (!Source.XTREAM.equals(s.type)) throw new Exception("Le guide demande un compte Xtream");
                    download(ctx, s);
                    load(ctx);
                } catch (Exception e) {
                    String m = e.getMessage();
                    error = e instanceof java.io.IOException && m != null && m.startsWith("Erreur HTTP") ? m
                            : e instanceof java.io.IOException ? "Guide injoignable"
                            : m != null && m.startsWith("Le guide") ? m : "Guide illisible";
                }
                busy = false;
                final String shown = error;
                if (done != null) Library.ui(new Runnable() {
                    @Override public void run() {
                        done.done(shown);
                    }
                });
            }
        });
    }

    private static String enc(String s) throws java.io.UnsupportedEncodingException {
        return URLEncoder.encode(s, "UTF-8");
    }

    private static void download(Context ctx, Source s) throws Exception {
        SQLiteDatabase db = Db.get(ctx);
        Set<String> ids = new HashSet<String>();
        // Channels with replay keep their past programmes too (up to 3 days), for the replay list.
        Map<String, Long> past = new HashMap<String, Long>();
        Cursor c = db.rawQuery("SELECT epg, info FROM item WHERE kind=0 AND epg<>''", null);
        try {
            while (c.moveToNext()) {
                String id = c.getString(0).toLowerCase();
                ids.add(id);
                String info = c.getString(1);
                if (info != null && info.startsWith("arch:")) {
                    try {
                        int days = Math.min(MAX_REPLAY_DAYS, Integer.parseInt(info.substring(5)));
                        Long old = past.get(id);
                        if (old == null || old < days * DAY_MS) past.put(id, days * DAY_MS);
                    } catch (NumberFormatException e) {
                        // No replay for this one.
                    }
                }
            }
        } finally {
            c.close();
        }
        if (ids.isEmpty()) throw new Exception("Le guide : aucune chaîne n'a d'identifiant de guide");
        String url = Xtream.base(s.server) + "/xmltv.php?username=" + enc(s.user) + "&password=" + enc(s.pass);
        long now = System.currentTimeMillis();
        InputStream in = Http.open(url);
        try {
            XmlPullParser p = Xml.newPullParser();
            p.setInput(in, null);
            db.beginTransaction();
            try {
                db.execSQL("DELETE FROM epg");
                SQLiteStatement ins = db.compileStatement("INSERT INTO epg(chan,start,stop,title) VALUES(?,?,?,?)");
                Calendar cal = Calendar.getInstance(TimeZone.getTimeZone("UTC"));
                int kept = 0;
                int ev = p.getEventType();
                while (ev != XmlPullParser.END_DOCUMENT) {
                    if (ev == XmlPullParser.START_TAG && "programme".equals(p.getName())) {
                        String chan = p.getAttributeValue(null, "channel");
                        long start = time(cal, p.getAttributeValue(null, "start"));
                        long stop = time(cal, p.getAttributeValue(null, "stop"));
                        String title = "";
                        // The title is the first child; the rest (description, icon...) is skipped.
                        int depth = p.getDepth();
                        while (!(ev == XmlPullParser.END_TAG && p.getDepth() == depth)) {
                            ev = p.next();
                            if (ev == XmlPullParser.START_TAG && "title".equals(p.getName()) && title.isEmpty()) {
                                title = p.nextText().trim();
                            }
                        }
                        String key = chan == null ? "" : chan.toLowerCase();
                        Long back = past.get(key);
                        if (!key.isEmpty() && !title.isEmpty() && stop > now - (back == null ? 0L : back)
                                && start < now + KEEP_MS && ids.contains(key)) {
                            ins.bindString(1, key);
                            ins.bindLong(2, start);
                            ins.bindLong(3, stop);
                            ins.bindString(4, title);
                            ins.executeInsert();
                            kept++;
                        }
                    }
                    ev = p.next();
                }
                if (kept == 0) throw new Exception("Le guide est vide pour ces chaînes");
                db.setTransactionSuccessful();
            } finally {
                db.endTransaction();
            }
        } finally {
            in.close();
        }
        Prefs.putLong("epg_at", System.currentTimeMillis());
    }

    /** "20261212130000 +0100" → milliseconds; 0 when it can't be read. */
    private static long time(Calendar cal, String s) {
        if (s == null || s.length() < 14) return 0L;
        try {
            cal.clear();
            cal.set(Integer.parseInt(s.substring(0, 4)), Integer.parseInt(s.substring(4, 6)) - 1, Integer.parseInt(s.substring(6, 8)),
                    Integer.parseInt(s.substring(8, 10)), Integer.parseInt(s.substring(10, 12)), Integer.parseInt(s.substring(12, 14)));
            long t = cal.getTimeInMillis();
            String z = s.substring(14).trim();
            if (z.length() >= 5 && (z.charAt(0) == '+' || z.charAt(0) == '-')) {
                long off = (Integer.parseInt(z.substring(1, 3)) * 60L + Integer.parseInt(z.substring(3, 5))) * 60000L;
                t -= z.charAt(0) == '-' ? -off : off;
            }
            return t;
        } catch (RuntimeException e) {
            return 0L;
        }
    }

    /** What is on now and in the next hours, into memory (off the UI thread). */
    static void load(Context ctx) {
        long now = System.currentTimeMillis();
        Map<String, List<Prog>> tmp = new HashMap<String, List<Prog>>();
        Cursor c = Db.get(ctx).rawQuery("SELECT chan,start,stop,title FROM epg WHERE stop>? AND start<? ORDER BY chan,start",
                new String[] {String.valueOf(now), String.valueOf(now + AHEAD_MS)});
        try {
            while (c.moveToNext()) {
                List<Prog> l = tmp.get(c.getString(0));
                if (l == null) {
                    l = new ArrayList<Prog>(3);
                    tmp.put(c.getString(0), l);
                }
                if (l.size() >= 3) continue;
                Prog g = new Prog();
                g.start = c.getLong(1);
                g.stop = c.getLong(2);
                g.title = c.getString(3);
                l.add(g);
            }
        } finally {
            c.close();
        }
        Map<String, Prog[]> out = new HashMap<String, Prog[]>();
        for (Map.Entry<String, List<Prog>> e : tmp.entrySet()) out.put(e.getKey(), e.getValue().toArray(new Prog[0]));
        map = out;
        loadedAt = now;
    }

    /** The programmes of a channel that have begun, newest first (the one on now included). Off the UI thread. */
    static List<Prog> past(Context ctx, String id, int days) {
        List<Prog> out = new ArrayList<Prog>();
        if (id == null || id.isEmpty()) return out;
        long now = System.currentTimeMillis();
        long from = now - Math.min(days, MAX_REPLAY_DAYS) * DAY_MS;
        Cursor c = Db.get(ctx).rawQuery("SELECT start,stop,title FROM epg WHERE chan=? AND stop>? AND start<? ORDER BY start DESC LIMIT 300",
                new String[] {id.toLowerCase(), String.valueOf(from), String.valueOf(now)});
        try {
            while (c.moveToNext()) {
                Prog g = new Prog();
                g.start = c.getLong(0);
                g.stop = c.getLong(1);
                g.title = c.getString(2);
                out.add(g);
            }
        } finally {
            c.close();
        }
        return out;
    }

    /** The memory copy is old (the app stayed open for hours): read it again, quietly. */
    static void freshen(final Context ctx) {
        if (!on() || System.currentTimeMillis() - loadedAt < 30 * 60000L) return;
        loadedAt = System.currentTimeMillis();
        IO.execute(new Runnable() {
            @Override public void run() {
                load(ctx);
            }
        });
    }

    /** The row of Réglages. */
    static String summary() {
        if (!on()) return "Non";
        if (busy) return "Téléchargement…";
        long t = updatedAt();
        return t == 0 ? "Oui" : "Oui · " + DateFormat.format("d MMM, HH:mm", new Date(t));
    }
}
