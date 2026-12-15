package io.freemytv.iptv;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.io.UnsupportedEncodingException;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;

/** The Xtream Codes player API. */
final class Xtream {
    private Xtream() {}

    static String base(String server) {
        String s = server.trim();
        if (!s.startsWith("http://") && !s.startsWith("https://")) s = "http://" + s;
        while (s.endsWith("/")) s = s.substring(0, s.length() - 1);
        return s;
    }

    private static String enc(String s) {
        try {
            return URLEncoder.encode(s, "UTF-8");
        } catch (UnsupportedEncodingException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String api(String base, String user, String pass, String action) {
        return base + "/player_api.php?username=" + enc(user) + "&password=" + enc(pass)
                + (action == null ? "" : "&action=" + action);
    }

    /** A date the server gives in seconds since 1970 (as text), 0 when it is missing or not a number. */
    private static long secs(JSONObject o, String key) {
        try {
            return Long.parseLong(str(o, key));
        } catch (NumberFormatException e) {
            return 0L;
        }
    }

    /** A string field, empty when it is missing or null (org.json would give "null"). */
    private static String str(JSONObject o, String key) {
        if (o == null || o.isNull(key)) return "";
        return o.optString(key, "").trim();
    }

    /**
     * The programmes of one live channel that the server can replay (its own list, with has_archive), newest first, begun
     * already. Empty when the server doesn't give it. Off the UI thread.
     */
    static List<Epg.Prog> archive(Source s, Channel c, int days) {
        List<Epg.Prog> out = new ArrayList<Epg.Prog>();
        try {
            int dot = c.url.lastIndexOf('.');
            int slash = c.url.lastIndexOf('/');
            if (slash < 0 || dot < slash) return out;
            String id = c.url.substring(slash + 1, dot);
            JSONObject o = new JSONObject(Http.string(api(base(s.server), s.user, s.pass, "get_simple_data_table&stream_id=" + enc(id))));
            JSONArray a = o.optJSONArray("epg_listings");
            if (a == null) return out;
            long now = System.currentTimeMillis();
            long from = now - days * 86400000L;
            for (int i = 0; i < a.length(); i++) {
                JSONObject e = a.getJSONObject(i);
                if (!"1".equals(str(e, "has_archive"))) continue;
                long start = secs(e, "start_timestamp") * 1000L;
                long stop = secs(e, "stop_timestamp") * 1000L;
                if (start <= 0 || stop <= start || start >= now || stop < from) continue;
                String title = str(e, "title");
                try {
                    String d = new String(android.util.Base64.decode(title, android.util.Base64.DEFAULT), "UTF-8").trim();
                    if (!d.isEmpty()) title = d;
                } catch (Exception x) {
                    // Not encoded: as it is.
                }
                if (title.isEmpty()) continue;
                Epg.Prog g = new Epg.Prog();
                g.start = start;
                g.stop = stop;
                g.title = title;
                out.add(g);
            }
            java.util.Collections.sort(out, new java.util.Comparator<Epg.Prog>() {
                @Override public int compare(Epg.Prog x, Epg.Prog y) {
                    return x.start == y.start ? 0 : x.start < y.start ? 1 : -1;
                }
            });
        } catch (Exception e) {
            // The guide's own list is used instead.
        }
        return out;
    }

    /** The time zone the server reads replay start times in (its own, from the account answer); null when unknown. */
    static String serverZone(Source s) {
        try {
            JSONObject o = new JSONObject(Http.string(api(base(s.server), s.user, s.pass, null)));
            JSONObject info = o.optJSONObject("server_info");
            String z = info == null ? "" : info.optString("timezone", "").trim();
            return z.isEmpty() ? null : z;
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * The address of a replay: the live address of the channel, with the start (in the server's zone, to the minute)
     * and the length in minutes. Null for an address that is not an Xtream live one.
     */
    static String timeshift(Channel c, long startMs, long stopMs, String zone) {
        int i = c.url.indexOf("/live/");
        int dot = c.url.lastIndexOf('.');
        if (i < 0 || dot < i) return null;
        long minutes = Math.max(1L, (stopMs - startMs + 59999L) / 60000L);
        java.text.SimpleDateFormat f = new java.text.SimpleDateFormat("yyyy-MM-dd:HH-mm", java.util.Locale.US);
        java.util.TimeZone tz = zone == null ? null : java.util.TimeZone.getTimeZone(zone);
        f.setTimeZone(tz == null ? java.util.TimeZone.getDefault() : tz);
        String rest = c.url.substring(i + 6, dot);               // user/pass/id
        int slash = rest.lastIndexOf('/');
        if (slash < 0) return null;
        return c.url.substring(0, i) + "/timeshift/" + rest.substring(0, slash) + "/" + minutes + "/"
                + f.format(new java.util.Date(startMs)) + "/" + rest.substring(slash + 1) + ".ts";
    }

    /** Throws when the server refuses the account. */
    static void check(Source s) throws IOException {
        String base = base(s.server);
        try {
            JSONObject o = new JSONObject(Http.string(api(base, s.user, s.pass, null)));
            JSONObject info = o.optJSONObject("user_info");
            if (info == null || !"1".equals(info.optString("auth"))) throw new IOException("Identifiants refusés");
            String status = info.optString("status");
            if (status.length() > 0 && !status.equalsIgnoreCase("Active")) throw new IOException("Abonnement non actif");
        } catch (JSONException e) {
            throw new IOException("Ce serveur n'est pas un serveur Xtream");
        }
    }

    private static Map<String, String> categories(String base, Source s, String action) throws IOException, JSONException {
        Map<String, String> names = new HashMap<String, String>();
        JSONArray cats = new JSONArray(Http.string(api(base, s.user, s.pass, action)));
        for (int i = 0; i < cats.length(); i++) {
            JSONObject c = cats.getJSONObject(i);
            names.put(str(c, "category_id"), str(c, "category_name"));
        }
        return names;
    }

    private static String groupOf(Map<String, String> names, JSONObject o) {
        String g = names.get(str(o, "category_id"));
        return g == null || g.isEmpty() ? "Sans groupe" : g;
    }

    static List<Channel> live(Source s) throws IOException {
        String base = base(s.server);
        try {
            Map<String, String> names = categories(base, s, "get_live_categories");
            JSONArray streams = new JSONArray(Http.string(api(base, s.user, s.pass, "get_live_streams")));
            List<Channel> out = new ArrayList<Channel>(streams.length());
            String prefix = base + "/live/" + enc(s.user) + "/" + enc(s.pass) + "/";
            for (int i = 0; i < streams.length(); i++) {
                JSONObject o = streams.getJSONObject(i);
                String id = str(o, "stream_id");
                if (id.isEmpty()) continue;
                // A channel with replay (tv_archive) keeps its number of days in the info field: "arch:3".
                String arch = "";
                if ("1".equals(str(o, "tv_archive"))) {
                    int days = 0;
                    try {
                        days = Integer.parseInt(str(o, "tv_archive_duration"));
                    } catch (NumberFormatException e) {
                        // The default below.
                    }
                    arch = "arch:" + (days > 0 ? days : 3);
                }
                out.add(new Channel(str(o, "name"), groupOf(names, o), str(o, "stream_icon"), prefix + id + ".m3u8",
                        str(o, "epg_channel_id"), 0, "", arch));
            }
            return out;
        } catch (JSONException e) {
            throw new IOException("Réponse inattendue du serveur");
        }
    }

    /** The movies (kind 1). The address already holds the file's extension. */
    static List<Channel> movies(Source s) throws IOException {
        String base = base(s.server);
        try {
            Map<String, String> names = categories(base, s, "get_vod_categories");
            JSONArray streams = new JSONArray(Http.string(api(base, s.user, s.pass, "get_vod_streams")));
            List<Channel> out = new ArrayList<Channel>(streams.length());
            String prefix = base + "/movie/" + enc(s.user) + "/" + enc(s.pass) + "/";
            for (int i = 0; i < streams.length(); i++) {
                JSONObject o = streams.getJSONObject(i);
                String id = str(o, "stream_id");
                if (id.isEmpty()) continue;
                String ext = str(o, "container_extension");
                if (ext.isEmpty()) ext = "mp4";
                out.add(new Channel(str(o, "name"), groupOf(names, o), str(o, "stream_icon"), prefix + id + "." + ext, "", 1,
                        plotOf(o), meta(o), secs(o, "added")));
            }
            return out;
        } catch (JSONException e) {
            throw new IOException("Réponse inattendue du serveur");
        }
    }

    /** The series (kind 2). Their address is "series:" and the series' number; the episodes come when the page opens. */
    static List<Channel> shows(Source s) throws IOException {
        String base = base(s.server);
        try {
            Map<String, String> names = categories(base, s, "get_series_categories");
            JSONArray list = new JSONArray(Http.string(api(base, s.user, s.pass, "get_series")));
            List<Channel> out = new ArrayList<Channel>(list.length());
            for (int i = 0; i < list.length(); i++) {
                JSONObject o = list.getJSONObject(i);
                String id = str(o, "series_id");
                if (id.isEmpty()) continue;
                out.add(new Channel(str(o, "name"), groupOf(names, o), str(o, "cover"), "series:" + id, "", 2, plotOf(o), meta(o), secs(o, "last_modified")));
            }
            return out;
        } catch (JSONException e) {
            throw new IOException("Réponse inattendue du serveur");
        }
    }

    /** Year, genre, length and rating, whatever the server gives, on one line. */
    private static String meta(JSONObject info) {
        StringBuilder b = new StringBuilder();
        String date = str(info, "releasedate");
        if (date.isEmpty()) date = str(info, "release_date");
        if (date.isEmpty()) date = str(info, "releaseDate");
        if (date.isEmpty()) date = str(info, "year");
        if (date.length() >= 4) add(b, date.substring(0, 4));
        add(b, str(info, "genre"));
        String dur = str(info, "duration");
        if (dur.isEmpty()) dur = str(info, "episode_run_time");
        if (!dur.isEmpty() && !dur.equals("0") && !dur.equals("00:00:00")) add(b, dur.contains(":") ? dur : dur + " min");
        String rating = str(info, "rating");
        if (rating.isEmpty()) rating = str(info, "rating_5based");
        try {
            if (!rating.isEmpty() && Double.parseDouble(rating) > 0) add(b, "★ " + rating);
        } catch (NumberFormatException e) {
            // Not a number: leave it out.
        }
        return b.toString();
    }

    private static void add(StringBuilder b, String part) {
        if (part.isEmpty()) return;
        if (b.length() > 0) b.append(" · ");
        b.append(part);
    }

    private static String plotOf(JSONObject info) {
        String p = str(info, "plot");
        return p.isEmpty() ? str(info, "description") : p;
    }

    /** The number of a movie, from its address ".../123.mp4". */
    static String idOf(String url) {
        String t = url.substring(url.lastIndexOf('/') + 1);
        int dot = t.indexOf('.');
        return dot < 0 ? t : t.substring(0, dot);
    }

    /** A film's or series' page is kept this long before the server is asked again. */
    private static final long PAGE_AGE = 7L * 24 * 3600 * 1000;

    static Detail movieInfo(Source s, String vodId) throws IOException {
        String base = base(s.server);
        Detail d = new Detail();
        try {
            JSONObject o = new JSONObject(Http.cached(api(base, s.user, s.pass, "get_vod_info&vod_id=" + enc(vodId)), PAGE_AGE));
            JSONObject info = o.optJSONObject("info");
            if (info != null) {
                d.plot = plotOf(info);
                d.meta = meta(info);
                JSONArray bd = info.optJSONArray("backdrop_path");
                if (bd != null && bd.length() > 0) d.backdrop = bd.optString(0, "").trim();
                else d.backdrop = str(info, "backdrop_path");
                if (!d.backdrop.startsWith("http")) d.backdrop = "";
                d.trailer = str(info, "youtube_trailer");
                if (d.trailer.isEmpty()) d.trailer = str(info, "trailer");
            }
        } catch (JSONException e) {
            throw new IOException("Réponse inattendue du serveur");
        }
        return d;
    }

    static Detail seriesInfo(Source s, String seriesId) throws IOException {
        String base = base(s.server);
        Detail d = new Detail();
        try {
            JSONObject o = new JSONObject(Http.cached(api(base, s.user, s.pass, "get_series_info&series_id=" + enc(seriesId)), PAGE_AGE));
            JSONObject info = o.optJSONObject("info");
            if (info != null) {
                d.plot = plotOf(info);
                d.meta = meta(info);
                JSONArray bd = info.optJSONArray("backdrop_path");
                if (bd != null && bd.length() > 0) d.backdrop = bd.optString(0, "").trim();
                else d.backdrop = str(info, "backdrop_path");
                if (!d.backdrop.startsWith("http")) d.backdrop = "";
                d.trailer = str(info, "youtube_trailer");
                if (d.trailer.isEmpty()) d.trailer = str(info, "trailer");
            }
            String prefix = base + "/series/" + enc(s.user) + "/" + enc(s.pass) + "/";
            Object eps = o.opt("episodes");
            if (eps instanceof JSONObject) {
                JSONObject m = (JSONObject) eps;
                Iterator<String> it = m.keys();
                while (it.hasNext()) {
                    String key = it.next();
                    readSeason(d, prefix, m.optJSONArray(key), parse(key));
                }
            } else if (eps instanceof JSONArray) {
                JSONArray a = (JSONArray) eps;
                for (int i = 0; i < a.length(); i++) readSeason(d, prefix, a.optJSONArray(i), i + 1);
            }
        } catch (JSONException e) {
            throw new IOException("Réponse inattendue du serveur");
        }
        Collections.sort(d.episodes, new Comparator<Episode>() {
            @Override public int compare(Episode a, Episode b) {
                return a.season != b.season ? (a.season < b.season ? -1 : 1) : (a.number < b.number ? -1 : a.number > b.number ? 1 : 0);
            }
        });
        return d;
    }

    private static int parse(String s) {
        try {
            return Integer.parseInt(s.trim());
        } catch (NumberFormatException e) {
            return 1;
        }
    }

    private static void readSeason(Detail d, String prefix, JSONArray a, int fallbackSeason) {
        if (a == null) return;
        for (int i = 0; i < a.length(); i++) {
            JSONObject e = a.optJSONObject(i);
            if (e == null) continue;
            String id = str(e, "id");
            if (id.isEmpty()) continue;
            String ext = str(e, "container_extension");
            if (ext.isEmpty()) ext = "mp4";
            int season = e.optInt("season", fallbackSeason);
            if (season <= 0) season = fallbackSeason;
            int num = e.optInt("episode_num", i + 1);
            JSONObject info = e.optJSONObject("info");
            String pic = info == null ? "" : str(info, "movie_image");
            d.episodes.add(new Episode(season, num, str(e, "title"), prefix + id + "." + ext, plotOf(info), pic.startsWith("http") ? pic : ""));
        }
    }
}
