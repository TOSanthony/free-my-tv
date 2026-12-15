package io.freemytv.iptv;

/** Where the playlist comes from: an Xtream account or an M3U address. */
final class Source {
    static final String XTREAM = "xtream";
    static final String M3U = "m3u";

    String type = XTREAM;
    String server = "";
    String user = "";
    String pass = "";
    String url = "";

    static Source fromPrefs() {
        Source s = new Source();
        s.type = Prefs.get("type", XTREAM);
        s.server = Prefs.get("server", "");
        s.user = Prefs.get("user", "");
        s.pass = Prefs.get("pass", "");
        s.url = Prefs.get("url", "");
        return s;
    }

    void save() {
        Prefs.put("type", type);
        Prefs.put("server", server);
        Prefs.put("user", user);
        Prefs.put("pass", pass);
        Prefs.put("url", url);
    }
}
