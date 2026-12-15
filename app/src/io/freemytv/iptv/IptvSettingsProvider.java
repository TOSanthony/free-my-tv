package io.freemytv.iptv;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;

/**
 * The bridge between Free My TV's settings (process :home) and IPTV's choices, which live in IPTV's own process (:iptv).
 * Not exported: only this app calls it. `get` answers every value at once; `set` changes one; `refresh` reads the
 * playlist again. Never answers a password or an address: the sign-in stays inside IPTV.
 */
public final class IptvSettingsProvider extends ContentProvider {
    @Override public boolean onCreate() { return true; }

    @Override public Bundle call(String method, String arg, Bundle extras) {
        android.content.Context c = getContext();
        if (c == null) return null;
        Prefs.init(c);
        Library.init(c);
        Bundle out = new Bundle();
        try {
            if ("get".equals(method)) {
                out.putInt("theme", Prefs.themeMode());
                out.putString("ext", Prefs.get("ext", "m3u8"));
                out.putBoolean("sounds", Click.on());
                out.putBoolean("epg", Epg.on());
                out.putBoolean("epgBusy", Epg.busy());
                out.putBoolean("signedIn", Prefs.hasSource());
                out.putBoolean("xtream", Source.XTREAM.equals(Prefs.get("type", "")));
                out.putLong("updated", Prefs.updated());
            } else if ("set".equals(method) && arg != null && extras != null) {
                if ("theme".equals(arg)) Prefs.setThemeMode(Math.max(0, Math.min(2, extras.getInt("value"))));
                else if ("ext".equals(arg)) Prefs.put("ext", "ts".equals(extras.getString("value")) ? "ts" : "m3u8");
                else if ("sounds".equals(arg)) Prefs.put("sounds", extras.getBoolean("value") ? "1" : "0");
                else if ("epg".equals(arg)) setGuide(c, extras.getBoolean("value"));
            } else if ("refresh".equals(method)) {
                if (Prefs.hasSource()) Library.refresh(c, Source.fromPrefs(), new Library.Done() {
                    @Override public void done(String error) {}
                });
            }
        } catch (RuntimeException e) {
            out.putString("error", e.getClass().getSimpleName());   // never the message: it could carry an address
        }
        return out;
    }

    /** Off to on downloads the guide (Xtream only); on to off forgets it. */
    private static void setGuide(android.content.Context c, boolean on) {
        if (!on) {
            Epg.setOn(false);
            return;
        }
        if (Epg.busy() || !Source.XTREAM.equals(Prefs.get("type", ""))) return;
        Epg.setOn(true);
        Epg.refresh(c, Source.fromPrefs(), new Library.Done() {
            @Override public void done(String error) {
                if (error != null) Epg.setOn(false);
            }
        });
    }

    @Override public Cursor query(Uri u, String[] p, String s, String[] a, String o) { return null; }
    @Override public String getType(Uri u) { return null; }
    @Override public Uri insert(Uri u, ContentValues v) { return null; }
    @Override public int delete(Uri u, String s, String[] a) { return 0; }
    @Override public int update(Uri u, ContentValues v, String s, String[] a) { return 0; }
}
