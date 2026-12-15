package io.freemytv.iptv;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * What the person watched, for the Accueil tab: the last live channels, and the films and series they stopped in. Kept in the
 * app's private preferences (small JSON lists, newest first), like the place in a film (`Resume`).
 */
final class History {
    /** Goes up at each change, so the Accueil tab knows when to read the lists again. */
    static volatile int version = 0;

    private static final String LIVE = "hist_live";
    private static final String VOD = "hist_vod";
    private static final int LIVE_MAX = 12;
    private static final int VOD_MAX = 30;

    static final class Entry {
        int kind;
        String name = "";
        String group = "";
        String logo = "";
        String url = "";
        String epg = "";
        String plot = "";
        String info = "";
        /** For a series: the episode the person was in ("S1 E3 · Title"). */
        String sub = "";
        long pos;
        long dur;

        Channel channel() {
            return new Channel(name, group, logo.isEmpty() ? null : logo, url, epg, kind, plot, info);
        }

        /** 0 to 1 in the film or episode; 0 when it is not known or the episode is over. */
        float progress() {
            if (dur <= 0 || pos <= 0) return 0f;
            float p = (float) pos / dur;
            return p >= 0.95f ? 0f : p;
        }
    }

    private History() {}

    private static List<Entry> read(String key) {
        List<Entry> out = new ArrayList<Entry>();
        try {
            JSONArray a = new JSONArray(Prefs.get(key, "[]"));
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.getJSONObject(i);
                Entry e = new Entry();
                e.kind = o.optInt("k");
                e.name = o.optString("n");
                e.group = o.optString("g");
                e.logo = o.optString("l");
                e.url = o.optString("u");
                e.epg = o.optString("e");
                e.plot = o.optString("p");
                e.info = o.optString("i");
                e.sub = o.optString("s");
                e.pos = o.optLong("t");
                e.dur = o.optLong("d");
                if (!e.url.isEmpty()) out.add(e);
            }
        } catch (JSONException e) {
            // A damaged list starts again.
        }
        return out;
    }

    private static void write(String key, List<Entry> list) {
        JSONArray a = new JSONArray();
        try {
            for (Entry e : list) {
                JSONObject o = new JSONObject();
                o.put("k", e.kind);
                o.put("n", e.name);
                o.put("g", e.group);
                o.put("l", e.logo);
                o.put("u", e.url);
                o.put("e", e.epg);
                o.put("p", e.plot);
                o.put("i", e.info);
                o.put("s", e.sub);
                o.put("t", e.pos);
                o.put("d", e.dur);
                a.put(o);
            }
        } catch (JSONException e) {
            return;
        }
        Prefs.put(key, a.toString());
        version++;
    }

    private static Entry of(Channel c, String sub, long pos, long dur) {
        Entry e = new Entry();
        e.kind = c.kind;
        e.name = c.name == null ? "" : c.name;
        e.group = c.group == null ? "" : c.group;
        e.logo = c.logo == null ? "" : c.logo;
        e.url = c.url;
        e.epg = c.epgId == null ? "" : c.epgId;
        e.plot = c.plot;
        e.info = c.info;
        e.sub = sub == null ? "" : sub;
        e.pos = pos;
        e.dur = dur;
        return e;
    }

    private static void put(String key, int max, Entry e) {
        List<Entry> l = read(key);
        for (int i = l.size() - 1; i >= 0; i--) if (l.get(i).url.equals(e.url)) l.remove(i);
        if (e != null) l.add(0, e);
        while (l.size() > max) l.remove(l.size() - 1);
        write(key, l);
    }

    /** A live channel the person is watching. */
    static void live(Channel c) {
        if (c == null || c.kind != 0) return;
        List<Entry> l = read(LIVE);
        // Already the last one: nothing to write (a zap back and forth would write all the time).
        if (!l.isEmpty() && l.get(0).url.equals(c.url)) return;
        put(LIVE, LIVE_MAX, of(c, "", 0, 0));
    }

    /**
     * Where the person is in a film (title = the film) or in an episode (title = the series, sub = the episode). A film
     * seen to its end leaves the list; under ten seconds nothing is kept.
     */
    static void vod(Channel title, String sub, long pos, long dur) {
        if (title == null || title.kind == 0) return;
        if (title.kind == 1 && dur > 0 && pos > dur * 0.95) {
            List<Entry> l = read(VOD);
            for (int i = l.size() - 1; i >= 0; i--) if (l.get(i).url.equals(title.url)) l.remove(i);
            write(VOD, l);
            return;
        }
        if (pos < 10000) return;
        put(VOD, VOD_MAX, of(title, sub, pos, dur));
    }

    static List<Entry> live() {
        return read(LIVE);
    }

    static List<Entry> vod() {
        return read(VOD);
    }
}
