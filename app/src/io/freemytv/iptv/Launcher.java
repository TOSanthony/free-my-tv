package io.freemytv.iptv;

import android.content.Context;
import android.content.SharedPreferences;

/**
 * What Free My TV's own settings decide for IPTV too: the theme, the navigation sounds and the TMDB key. They are
 * read from the launcher's preferences file (another process wrote it, hence MODE_MULTI_PROCESS: it reads the file
 * again on each call), so IPTV has no copy of them to keep in step.
 */
final class Launcher {
    private static Context app;

    private Launcher() {}

    static void init(Context c) {
        if (app == null) app = c.getApplicationContext();
    }

    @SuppressWarnings("deprecation")
    private static SharedPreferences sp() {
        return app == null ? null : app.getSharedPreferences("settings", Context.MODE_MULTI_PROCESS);
    }

    /** "auto", "light", "dark" or "schedule", as the launcher saved it. */
    static String theme() {
        SharedPreferences s = sp();
        String v = s == null ? "auto" : s.getString("theme", "auto");
        return "light".equals(v) || "dark".equals(v) || "schedule".equals(v) ? v : "auto";
    }

    /** Dark between the launcher's two times of day (minutes since midnight; the end may be the earlier one). */
    static boolean darkNow() {
        SharedPreferences s = sp();
        int from = s == null ? 19 * 60 : s.getInt("darkFrom", 19 * 60), until = s == null ? 6 * 60 + 30 : s.getInt("darkUntil", 6 * 60 + 30);
        java.util.Calendar c = java.util.Calendar.getInstance();
        int now = c.get(java.util.Calendar.HOUR_OF_DAY) * 60 + c.get(java.util.Calendar.MINUTE);
        return from <= until ? now >= from && now < until : now >= from || now < until;
    }

    static boolean sounds() {
        SharedPreferences s = sp();
        return s == null || s.getBoolean("sounds", true);
    }

    static String tmdbKey() {
        SharedPreferences s = sp();
        return s == null ? "" : s.getString("tmdbKey", "").trim();
    }
}
