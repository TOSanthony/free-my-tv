package io.freemytv.iptv;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/** The films and series the person put in their favourites, newest first, in the app's private preferences (like `History`). */
final class Favorites {
    /** Goes up at each change, so the Accueil tab knows when to read the list again. */
    static volatile int version = 0;

    private static final String KEY = "favorites";
    private static final int MAX = 200;

    private Favorites() {}

    private static List<Channel> read() {
        List<Channel> out = new ArrayList<Channel>();
        try {
            JSONArray a = new JSONArray(Prefs.get(KEY, "[]"));
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.getJSONObject(i);
                String url = o.optString("u");
                if (url.isEmpty()) continue;
                String logo = o.optString("l");
                out.add(new Channel(o.optString("n"), o.optString("g"), logo.isEmpty() ? null : logo, url, "", o.optInt("k"),
                        o.optString("p"), o.optString("i")));
            }
        } catch (JSONException e) {
            // A damaged list starts again.
        }
        return out;
    }

    private static void write(List<Channel> list) {
        JSONArray a = new JSONArray();
        try {
            for (Channel c : list) {
                JSONObject o = new JSONObject();
                o.put("k", c.kind);
                o.put("n", c.name == null ? "" : c.name);
                o.put("g", c.group == null ? "" : c.group);
                o.put("l", c.logo == null ? "" : c.logo);
                o.put("u", c.url);
                o.put("p", c.plot);
                o.put("i", c.info);
                a.put(o);
            }
        } catch (JSONException e) {
            return;
        }
        Prefs.put(KEY, a.toString());
        version++;
    }

    static List<Channel> all() {
        return read();
    }

    static boolean has(Channel c) {
        if (c == null || c.url == null) return false;
        for (Channel f : read()) if (f.url.equals(c.url)) return true;
        return false;
    }

    /** Adds the title, or takes it out when it is already there. Returns true when it is a favourite now. */
    static boolean toggle(Channel c) {
        if (c == null || c.url == null || c.kind == 0) return false;
        List<Channel> l = read();
        for (int i = l.size() - 1; i >= 0; i--) {
            if (l.get(i).url.equals(c.url)) {
                l.remove(i);
                write(l);
                return false;
            }
        }
        l.add(0, c);
        while (l.size() > MAX) l.remove(l.size() - 1);
        write(l);
        return true;
    }
}
