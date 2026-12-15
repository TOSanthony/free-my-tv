package io.freemytv.iptv;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;

import java.util.ArrayList;
import java.util.Set;

/**
 * The bridge between Free My TV's settings (process :home) and IPTV's choices, which live in IPTV's own process (:iptv).
 * Not exported: only this app calls it. It never answers a password, a username or an address: only whether each is set,
 * and what the last load said (an error text never holds an address, Library.why).
 *   get          every value at once
 *   set          one choice (ext, epg)
 *   signin       a new playlist (type, server, user, pass, url: what is missing is the saved one), read and kept if it works
 *   refresh      the saved playlist, read again
 *   groups       the groups of a kind (arg "0" TV, "1" Films, "2" Séries) and which are left out
 *   toggle       one group of a kind shown or left out (extras: name; no name: all shown)
 *   reapply      the live lists drop the groups left out (when the person leaves their list)
 */
public final class IptvSettingsProvider extends ContentProvider {
    private static volatile boolean busy;
    private static volatile String loadError = "";

    @Override public boolean onCreate() { return true; }

    @Override public Bundle call(String method, String arg, Bundle extras) {
        Context c = getContext();
        if (c == null) return null;
        Prefs.init(c);
        Library.init(c);
        Bundle out = new Bundle();
        try {
            if ("set".equals(method) && arg != null && extras != null) {
                if ("ext".equals(arg)) Prefs.put("ext", "ts".equals(extras.getString("value")) ? "ts" : "m3u8");
                else if ("epg".equals(arg)) setGuide(c, extras.getBoolean("value"));
            } else if ("signin".equals(method) && extras != null) {
                signIn(c, extras);
            } else if ("refresh".equals(method)) {
                if (Prefs.hasSource()) load(c, Source.fromPrefs());
            } else if ("groups".equals(method)) {
                if (!Library.ready) Library.load(c);
                int kind = kind(arg);
                out.putStringArrayList("names", new ArrayList<String>(Library.groupNames(kind)));
                out.putStringArrayList("hidden", new ArrayList<String>(Prefs.hidden(kind)));
            } else if ("toggle".equals(method)) {
                int kind = kind(arg);
                String name = extras == null ? null : extras.getString("name");
                Set<String> hidden = Prefs.hidden(kind);
                if (name == null) hidden.clear();
                else if (!hidden.remove(name)) hidden.add(name);
                Prefs.setHidden(kind, hidden);
            } else if ("reapply".equals(method)) {
                Library.reapply(c);
            }
        } catch (RuntimeException e) {
            out.putString("error", e.getClass().getSimpleName());   // never the message: it could carry an address
        }
        // Whatever was asked, the state comes back with it.
        Source s = Source.fromPrefs();
        out.putString("type", Prefs.hasSource() ? s.type : "");
        out.putString("ext", Prefs.get("ext", "m3u8"));
        out.putBoolean("epg", Epg.on());
        out.putBoolean("epgBusy", Epg.busy());
        out.putBoolean("signedIn", Prefs.hasSource());
        out.putBoolean("xtream", Source.XTREAM.equals(Prefs.get("type", "")));
        out.putBoolean("hasServer", !s.server.isEmpty());
        out.putBoolean("hasUser", !s.user.isEmpty());
        out.putBoolean("hasPass", !s.pass.isEmpty());
        out.putBoolean("hasUrl", !s.url.isEmpty());
        out.putBoolean("busy", busy);
        out.putString("loadError", loadError);
        out.putLong("updated", Prefs.updated());
        return out;
    }

    private static int kind(String arg) {
        return "1".equals(arg) ? 1 : "2".equals(arg) ? 2 : 0;
    }

    private static void load(Context c, Source s) {
        if (busy) return;
        busy = true;
        loadError = "";
        Library.refresh(c, s, new Library.Done() {
            @Override public void done(String error) {
                loadError = error == null ? "" : error;
                busy = false;
            }
        });
    }

    private static void signIn(Context c, Bundle e) {
        Source s = Source.fromPrefs();
        String type = e.getString("type");
        s.type = Source.M3U.equals(type) ? Source.M3U : type != null ? Source.XTREAM : (Prefs.hasSource() ? s.type : Source.XTREAM);
        if (!e.getString("server", "").isEmpty()) s.server = e.getString("server").trim();
        if (!e.getString("user", "").isEmpty()) s.user = e.getString("user").trim();
        if (!e.getString("pass", "").isEmpty()) s.pass = e.getString("pass");
        if (!e.getString("url", "").isEmpty()) s.url = e.getString("url").trim();
        if (Source.XTREAM.equals(s.type) && (s.server.isEmpty() || s.user.isEmpty() || s.pass.isEmpty())) {
            loadError = "Remplissez le serveur, le nom d'utilisateur et le mot de passe.";
            return;
        }
        if (Source.M3U.equals(s.type) && s.url.isEmpty()) {
            loadError = "Entrez l'adresse de la liste.";
            return;
        }
        load(c, s);
    }

    /** Off to on downloads the guide (Xtream only); on to off forgets it. */
    private static void setGuide(Context c, boolean on) {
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
