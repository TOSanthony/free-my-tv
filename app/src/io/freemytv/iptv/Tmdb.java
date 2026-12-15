package io.freemytv.iptv;

import org.json.JSONArray;
import org.json.JSONObject;

import java.net.URLEncoder;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.LinkedBlockingDeque;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The poster and the summary of a film or series that the playlist doesn't give (or gives with a picture that won't load),
 * from TMDB, with the person's own free key (Réglages > Clé TMDB, kept only in the app's private preferences). Asked off the
 * UI thread, one search per title, and the answer kept on the TV for 30 days (`Http.cached`): the provider is never involved.
 * The key and the addresses that hold it are never logged or shown (`Http` errors carry no address).
 */
final class Tmdb {
    interface Cb {
        /** On the UI thread. */
        void got(String posterUrl, String overview);
    }

    private static final String API = "https://api.tmdb.org/3";
    private static final String IMG = "https://image.tmdb.org/t/p/w342";
    private static final long MONTH = 30L * 24 * 3600 * 1000;

    private static final ConcurrentHashMap<String, String[]> MEMO = new ConcurrentHashMap<String, String[]>();
    private static final String[] NONE = {"", ""};
    /** The key was refused (401): nothing more is asked until it changes. */
    private static volatile boolean refused;
    private static final ExecutorService POOL = new ThreadPoolExecutor(2, 2, 30, TimeUnit.SECONDS,
            new LinkedBlockingDeque<Runnable>() {
                @Override public boolean offer(Runnable r) {
                    return offerFirst(r);
                }
            });

    private static final Pattern YEAR = Pattern.compile("[\\s(\\[]((?:19|20)\\d{2})[)\\]]?\\s*$");
    private static final Pattern LANG = Pattern.compile("^[\\s|\\[(]*[A-Z]{2,3}[\\s|\\])]*(?:[-:|]\\s*|\\s*\\|\\s*)");
    private static final Pattern BRACKETS = Pattern.compile("\\[[^\\]]*\\]|\\([^)]*\\)");
    private static final Pattern TAGS = Pattern.compile("(?i)\\b(4K|UHD|FHD|HD|SD|HDR|MULTI|VOSTFR|VOST|VFF|VFQ|VF|VO|TRUEFRENCH|FRENCH"
            + "|1080p|720p|2160p|x264|x265|HEVC|BluRay|WEB-?DL|WEBRIP|DVDRIP)\\b");
    private static final Pattern EPISODE = Pattern.compile("(?i)\\s+S\\d{1,3}(?:\\s*E\\d{1,4})?\\b.*$");

    private Tmdb() {}

    static String key() {
        String own = Prefs.get("tmdb", "").trim();
        return own.isEmpty() ? Launcher.tmdbKey() : own;   // the key of Home Settings > TMDB key serves IPTV too
    }

    static boolean on() {
        return !key().isEmpty() && !refused;
    }

    static void setKey(String k) {
        Prefs.put("tmdb", k.trim());
        refused = false;
        MEMO.clear();
    }

    /** True when TMDB accepts the key. Blocks: off the UI thread. */
    static boolean check(String k) {
        try {
            return new JSONObject(Http.string(API + "/configuration?api_key=" + URLEncoder.encode(k.trim(), "UTF-8")))
                    .has("images");
        } catch (Exception e) {
            return false;
        }
    }

    /** What is left of a playlist title once the language tag, the quality words and the year are taken off. */
    static String clean(String raw) {
        String s = raw == null ? "" : raw;
        s = LANG.matcher(s).replaceFirst("");
        s = s.replace('.', ' ').replace('_', ' ');
        Matcher y = YEAR.matcher(s);
        if (y.find()) s = s.substring(0, y.start());
        s = BRACKETS.matcher(s).replaceAll(" ");
        s = EPISODE.matcher(s).replaceAll("");
        s = TAGS.matcher(s).replaceAll(" ");
        return s.replaceAll("\\s+", " ").replaceAll("^[\\s\\-:|]+|[\\s\\-:|]+$", "");
    }

    private static String yearOf(String raw) {
        if (raw == null) return "";
        Matcher y = YEAR.matcher(LANG.matcher(raw).replaceFirst("").replace('.', ' ').replace('_', ' '));
        return y.find() ? y.group(1) : "";
    }

    /** Looks the title up; the answer comes on the UI thread, with empty strings when there is nothing. */
    static void find(final Channel ch, final Cb cb) {
        if (!on() || ch == null || ch.kind == 0) return;
        final String memoKey = ch.kind + "|" + ch.name;
        String[] m = MEMO.get(memoKey);
        if (m != null) {
            deliver(cb, m);
            return;
        }
        POOL.execute(new Runnable() {
            @Override public void run() {
                String[] r = NONE;
                try {
                    r = search(ch);
                } catch (Exception e) {
                    // Not found, no network, key refused: the card keeps its letters.
                }
                if (r != null) MEMO.put(memoKey, r);
                else r = NONE;
                deliver(cb, r);
            }
        });
    }

    private static void deliver(final Cb cb, final String[] r) {
        if (r[0].isEmpty() && r[1].isEmpty()) return;
        Library.ui(new Runnable() {
            @Override public void run() {
                cb.got(r[0], r[1]);
            }
        });
    }

    private static String[] search(Channel ch) throws Exception {
        String title = clean(ch.name);
        if (title.length() < 2) return NONE;
        String year = yearOf(ch.name);
        boolean tv = ch.kind == 2;
        String url = API + "/search/" + (tv ? "tv" : "movie") + "?api_key=" + URLEncoder.encode(key(), "UTF-8")
                + "&language=fr-FR&include_adult=false&query=" + URLEncoder.encode(title, "UTF-8")
                + (year.isEmpty() ? "" : (tv ? "&first_air_date_year=" : "&year=") + year);
        String body;
        try {
            body = Http.cached(url, MONTH);
        } catch (java.io.IOException e) {
            if (String.valueOf(e.getMessage()).contains("401")) refused = true;
            return null;
        }
        JSONArray list = new JSONObject(body).optJSONArray("results");
        if (list == null || list.length() == 0) return NONE;
        JSONObject o = list.getJSONObject(0);
        String poster = o.optString("poster_path", "");
        if ("null".equals(poster)) poster = "";
        String plot = o.optString("overview", "");
        return new String[]{poster.isEmpty() ? "" : IMG + poster, plot};
    }
}
