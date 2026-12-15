package io.freemytv.iptv;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.HashSet;
import java.util.Set;

/** What the person chose, and the playlist they signed in with. */
final class Prefs {
    private static SharedPreferences sp;

    private Prefs() {}

    static void init(Context c) {
        DiskCache.init(c);
        Launcher.init(c);
        if (sp == null) sp = c.getApplicationContext().getSharedPreferences("tvosiptv", Context.MODE_PRIVATE);
    }

    static String get(String k, String d) { return sp.getString(k, d); }

    static void put(String k, String v) { sp.edit().putString(k, v).apply(); }

    static int themeMode() { return sp.getInt("theme", 0); }

    static void setThemeMode(int m) { sp.edit().putInt("theme", m).apply(); }

    static boolean hasSource() { return !get("type", "").isEmpty(); }

    /** Groups left out, by what they hold: 0 TV, 1 Films, 2 Séries. */
    static Set<String> hidden(int kind) {
        return new HashSet<String>(sp.getStringSet(kind == 0 ? "hidden" : "hidden" + kind, new HashSet<String>()));
    }

    static void setHidden(int kind, Set<String> s) {
        sp.edit().putStringSet(kind == 0 ? "hidden" : "hidden" + kind, new HashSet<String>(s)).apply();
    }

    static long getLong(String k, long d) { return sp.getLong(k, d); }

    static void putLong(String k, long v) { sp.edit().putLong(k, v).apply(); }

    static long updated() { return sp.getLong("updated", 0L); }

    static void setUpdated(long t) { sp.edit().putLong("updated", t).apply(); }
}
