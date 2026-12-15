package io.freemytv;

import android.app.Activity;
import android.app.ActivityOptions;
import android.content.ActivityNotFoundException;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.AdaptiveIconDrawable;
import android.graphics.drawable.Drawable;
import android.media.tv.TvContract;
import android.media.tv.TvInputInfo;
import android.media.tv.TvInputManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.text.TextPaint;
import android.text.TextUtils;
import android.util.DisplayMetrics;
import android.view.View;
import android.widget.Toast;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * What shows up on the home screen and in the "All Apps" sheet, and how to open each thing.
 *
 * On the home shelf, each app is its colored logo on a dark card: the official logo in assets/logos/<key>.png
 * (downloaded from Wikimedia Commons by tools/logos.py) or, without one, the logo lifted from the app's TV art (the
 * Android TV "banner"), saved to disk after the first time. In "All Apps", 16:9 cards with the whole TV art (or the
 * icon on a dark card). Shortcuts (live TV, inputs, All Apps, settings) are icon buttons.
 */
final class HomeApps {
    private HomeApps() {}

    static final int APP = 0, LIVE_TV = 1, INPUT = 2, ALL_APPS = 3, SETTINGS = 4, ANDROID_SETTINGS = 5, DEVICE = 6;
    /** The "HDMI Inputs" button: opens the bottom drawer on the inputs (the home screen handles it). */
    static final int INPUTS = 7;
    /** The Recent Apps switcher (the home screen opens it). */
    static final int RECENTS = 8;
    /** A Home Assistant entity in the drawer (HomeAssistant): OK calls its service, nothing opens. */
    static final int HOME_ASSISTANT = 9;
    /** A paired Bluetooth speaker or headphones in the drawer (BluetoothAudio): OK connects or disconnects it. */
    static final int BLUETOOTH = 10;
    /** A folder in All Apps: `children` are its apps. */
    static final int FOLDER = 12;
    /** The Weather tile on the shelf: opens the forecast in a popup (WeatherActivity), like an app of its own. */
    static final int WEATHER = 13;
    /** The Control Center button (top right): opens the glass panel (QuickPanelActivity) over the home screen. */
    static final int CONTROL = 14;
    static final String WEATHER_KEY = "weather", TV_SETTINGS_KEY = "tv-settings", IPTV_KEY = "iptv";
    /** Tiles the shelf holds by key, like an input: Weather and TV Settings (ShelfKeys). Home Settings is the top button. */
    private static final List<String> BUILTIN_KEYS = java.util.Collections.unmodifiableList(
            java.util.Arrays.asList(WEATHER_KEY, TV_SETTINGS_KEY, IPTV_KEY));
    /** Image size of each card (16:9; on screen it shows up to ~330 px wide). */
    static final int TILE_W = 384, TILE_H = 216;

    static final class Item {
        int kind;
        String key, label, pkg, inputId, number;
        String uri;         // opens this address in the app instead of the app's home (a title's page)
        Intent intent;      // DEVICE: the TV maker's own screen it opens
        String symbol;      // icon for the shortcuts and special cards
        Bitmap tile;        // 16:9 card (apps and specials): set with setTile
        BitmapShader tileShader;   // the card's, for its rounded corners (made with the card, never while drawing)
        Bitmap logo;        // colored logo with no background (shelf); null = use the card
        Bitmap logoDark;    // version for a light background (YouTube's white icon), if any
        float logoInk;      // fraction of the logo with ink (thin logos are drawn larger, with the same "weight")
        float logoScale = 1; // size tweak by eye (compact logos need more)
        boolean connected = true;
        HomeAssistant.Control control;   // HOME_ASSISTANT: the entity it shows and calls
        String address;     // BLUETOOTH: the device's address; `connected` says whether it is
        List<Item> children;   // FOLDER: the apps in it

        void setTile(Bitmap b) {
            tile = b;
            tileShader = b == null ? null : new BitmapShader(b, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
        }
    }

    /**
     * Apps on the home shelf, in this order, when installed (the first MAX_FAVORITES minus the Weather and TV Settings tiles): key, name, package, brand color (for
     * its logo on glass) and how to lift the logo from the app's TV art: "tint" = a white logo takes the art's
     * background color (Prime Video, Globoplay); "play" = the white triangle inside the red button stays white
     * (YouTube); "white" = only the white of the art, for a white logo over a busy gradient (Kinopoisk); empty = the
     * art's colors as they are. Last, a visual size tweak for the logo. Edit freely.
     */
    private static final String[][] SHELF = {
        {"netflix", "Netflix", "com.netflix.ninja", "E50914", "", "1"},
        {"youtube", "YouTube", "com.google.android.youtube.tv", "FF0033", "play", "1"},
        {"youtube", "YouTube", "com.amazon.firetv.youtube", "FF0033", "play", "1"},
        {"youtube", "YouTube", "com.yandex.tv.ytplayer", "FF0033", "play", "1"},     // Yandex TV's own build ("YouTube.com"): no banner, a wide icon
        {"prime", "Prime Video", "com.amazon.amazonvideo.livingroom", "1A98FF", "tint", "0.96"},
        {"prime", "Prime Video", "com.amazon.firebat", "1A98FF", "tint", "0.96"},
        {"prime", "Prime Video", "com.amazon.avod", "1A98FF", "tint", "0.96"},
        {"disney", "Disney+", "com.disney.disneyplus", "1838C8", "", "1"},
        {"max", "Max", "com.wbd.stream", "6C3BE0", "", "1.32"},
        {"max", "HBO Max", "com.hbo.hbonow", "6C3BE0", "", "1.32"},
        {"appletv", "Apple TV", "com.apple.atve.androidtv.appletv", "B8BCC6", "", "1.1"},
        {"appletv", "Apple TV", "com.apple.atve.sony.appletv", "B8BCC6", "", "1.1"},   // Sony's own build
        {"appletv", "Apple TV", "com.apple.atve.amazon.appletv", "B8BCC6", "", "1.1"},
        {"hulu", "Hulu", "com.hulu.livingroomplus", "1CE783", "", "1"},
        {"hulu", "Hulu", "com.hulu.plus", "1CE783", "", "1"},
        {"paramount", "Paramount+", "com.cbs.ott", "0064FF", "", "1"},
        {"paramount", "Paramount+", "com.cbs.ca", "0064FF", "", "1"},          // Paramount+ outside the US (a Sony in the UK; Canada)
        {"now", "NOW", "com.bskyb.nowtv.beta", "1B9C8E", "", "1"},              // UK: Sky's NOW
        {"peacock", "Peacock", "com.peacocktv.peacockandroid", "6E55DC", "", "1"},
        {"peacock", "Peacock", "com.peacock.peacockfiretv", "6E55DC", "", "1"},
        {"globoplay", "Globoplay", "com.globo.globotv", "FF5A1F", "tint", "1"},
        {"kinopoisk", "Кинопоиск", "ru.kinopoisk.tv", "FF5500", "white", "1"},
        {"kinopoisk", "Кинопоиск", "ru.kinopoisk.yandex.tv", "FF5500", "white", "1"},   // Yandex TV's build
        {"okko", "Okko", "ru.more.play", "6D43FF", "", "1"},
        {"premier", "Premier", "gpm.tnt_premier", "FF2D55", "", "1"},
        {"amediateka", "Амедиатека", "ru.amediateka", "E31E24", "", "1"},
        {"wink", "Wink", "ru.rt.video.app.tv", "FF5A1F", "", "1"},
        // Russia's other big services, not in Recs.SERVICES: the picks find one only by its name (Recs.byName).
        {"ivi", "Иви", "ru.ivi.client", "EA1B1B", "", "1"},
        {"start", "START", "ru.start.androidtv", "E4002B", "", "1"},
        {"start", "START", "ru.start.androidmobile", "E4002B", "", "1"},       // the same app for phones and TVs (RuStore's)
        {"kion", "KION", "ru.mts.mtstv", "8B2FD6", "", "1"},
        {"vkvideo", "VK Видео", "com.vk.tv", "0077FF", "", "1"},
        {"vklive", "VK Видео Live", "live.vkplay.app", "FF3347", "", "1"},
        {"rutube", "RUTUBE", "ru.rutube.app", "5B2A86", "", "1"},
        {"okvideo", "OK Видео", "ru.ok.androidtv", "EE8208", "tint", "1"},
        {"spotify", "Spotify", "com.spotify.tv.android", "1DB954", "", "1"},
        {"rtlplus", "RTL+", "hu.telekomnewmedia.android.rtlmost", "0F2BFF", "", "1"},   // Hungary: RTL+ Magyarország
        {"tv2play", "TV2 Play", "tv2.play.tv", "E0B04F", "", "1"},                    // Hungary: TV2 Csoport
        {"yettel", "Yettel TV", "com.yettel.ytv", "B2FF00", "", "1"},                 // Hungary: Yettel TV HU, for those who ordered after 2026-10-19
        {"yettel", "Yettel TV", "com.yettel.xtv", "B2FF00", "", "1"},                 // Hungary: Yettel TV Hungary, the earlier app
    };
    /**
     * Apps the shelf shows at once (it scrolls for the rest): 8, today's smallest tiles (178 wide in HomeView's 1760 of
     * content), so a shelf of up to 8 looks as it always did. The built-in list keeps 8, and low-memory TVs hold 8 at
     * most, without scrolling: every app on the shelf keeps its logo in memory, at two sizes.
     */
    private static final int SHELF_VISIBLE = 8, FEW_APPS = 8;
    /** Most favorites the shelf holds (apps, inputs and the Weather and TV Settings tiles together). */
    static final int MAX_FAVORITES = 6;

    /** Low memory (TCL's 1 GB models): every MB counts. */
    static boolean lowRam(Context c) {
        return c.getSystemService(android.app.ActivityManager.class).isLowRamDevice();
    }

    static int shelfVisible(Context c) {
        return lowRam(c) ? FEW_APPS : SHELF_VISIBLE;
    }

    static int maxShelf(Context c) {
        return MAX_FAVORITES;
    }

    /** An app All Apps leaves out (the TV's own helpers: Safety Guard, T-Solo…): Recent Apps leaves it out too. */
    static boolean isHidden(String pkg) {
        return HIDDEN.contains(pkg);
    }

    /** Live TV apps of some brands (the antenna's channels open through the standard Android request first). */
    static final String[] LIVE_TV_APPS = {"com.tcl.tv", "com.google.android.tv", "com.mediatek.wwtv.tvcenter", "com.sony.dtv.tvx",
            "com.smartdevice.livetv", "com.mediatek.tv.oneworld.tvcenter", "com.amazon.tv.livetv", "com.amazon.mediatek.livetv"};
    /** Kept out of "All Apps" (only hidden, still installed). Add the ones your TV shows that you never use. */
    private static final Set<String> HIDDEN = new HashSet<>(java.util.Arrays.asList(
            "com.google.android.play.games",        // Google Play Games
            "com.tcl.t_solo",                       // TCL: T-Solo
            "com.tcl.waterfall.overseas",           // TCL Channel
            "com.tcl.dashboard",                    // TCL Home
            "com.tcl.ocean.instructions",           // TCL: User Guide
            "com.tcl.guard",                        // TCL: Safety Guard
            "com.homwee.factory",                   // Philco: factory menu
            "com.mstar.android.tv.disclaimercustomization",   // Philco: disclaimer
            "com.homwee.chtvmanager",               // Philco: TV Manager (cleaner)
            "com.homwee.multiscreenshare",          // Philco: Midiacast (Chromecast still works)
            "com.xiaomi.mitv.manualhelp",           // Xiaomi: user manual
            "com.Smartdevice.emanual",              // Skyworth: user manual
            "com.google.android.videos",            // Google Play Movies (discontinued)
            "com.disney.starplus",                  // Star+ (merged into Disney+)
            "com.tcl.exhibit"));                    // TCL: T-Exhibition

    /**
     * System apps with only a phone launcher entry that still belong in "All Apps". Fire TV's Appstore has no TV banner
     * (no LEANBACK_LAUNCHER entry), so without this a Fire TV had no way to its app store from this home screen.
     */
    private static final Set<String> SYSTEM_SHOWN = new HashSet<>(java.util.Arrays.asList(
            "com.amazon.venezia"));                 // Amazon Appstore

    private static final Map<String, Bitmap> TILES = new HashMap<>();   // key → ready card
    private static final Map<String, Bitmap> INPUT_TILES = new HashMap<>();   // input key → its card on the shelf
    private static final Map<String, String> INPUT_DRAWN = new HashMap<>();   // input key → the icon and name on that card
    /** The TV's inputs as the shelf last read them (each one's key, icon and name); null while the saved shelf names none. */
    private static volatile String shelfInputs;
    private static final Map<String, Bitmap> LOGOS = new HashMap<>();   // key → colored logo with no background

    /**
     * Home screen apps. `extract`: also lifts the logos that are not on disk yet (slow: background only); without it,
     * those apps keep their TV art until the next load.
     */
    static List<Item> shelf(Context c, boolean extract) {
        List<Item> items = new ArrayList<>();
        PackageManager pm = c.getPackageManager();
        List<String> keys = shelfPackages(c);
        Map<String, Intent> launches = new HashMap<>();
        for (String pkg : keys) {
            Intent launch = launchIntent(pm, pkg);
            if (launch != null) launches.put(pkg, launch);
        }
        // A key without a launch intent may be an input picked in Settings > Shelf (see ShelfKeys): the TV's inputs
        // are read only then, never for a shelf of apps.
        boolean wanted = false;
        for (String key : keys) wanted |= !launches.containsKey(key) && ShelfKeys.mayBeInput(key);
        List<Item> listed = wanted ? allInputs(c) : new ArrayList<>();
        for (String key : BUILTIN_KEYS) if (keys.contains(key)) listed.add(builtinItem(key));
        shelfInputs = wanted ? inputsRead(listed) : null;
        Map<String, Item> inputs = new HashMap<>();
        for (Item it : listed) inputs.put(it.key, it);
        for (String pkg : ShelfKeys.resolve(keys, launches.keySet(), inputs.keySet(), maxShelf(c))) {
            Item input = inputs.get(pkg);
            if (input != null) {
                // The input as the drawer has it: its icon in white and its name, on a dark card.
                input.setTile(TV_SETTINGS_KEY.equals(input.key) ? tvSettingsTile(c)
                        : WEATHER_KEY.equals(input.key) ? weatherTile(c) : IPTV_KEY.equals(input.key) ? iptvTile(c, input) : inputTile(c, input));
                items.add(input);
                continue;
            }
            Intent launch = launches.get(pkg);
            ResolveInfo ri = pm.resolveActivity(launch, 0);
            String[] d = known(pkg);
            Item it = new Item();
            it.kind = APP;
            it.pkg = pkg;
            if (d == null) {
                // An app picked in Settings > Shelf that isn't in SHELF: its own name and TV art.
                it.key = pkg;
                it.label = ri != null ? String.valueOf(ri.loadLabel(pm)) : pkg;
                if (isSettingsApp(c, pkg)) {
                    it.label = Ui.tr("Settings");   // opens tvOS's settings (see open)
                    it.setTile(tvSettingsTile(c));
                } else if (isTizenTube(it.label)) {
                    it.label = "YouTube";
                    it.setTile(youtubeTile(c, pkg));
                } else {
                    it.setTile(appTile(c, null, pkg, 0));
                }
            } else {
                it.key = d[0];
                it.label = d[1];
                it.setTile(appTile(c, null, d[2], 0));   // the TV's own banner, as All Apps shows it
            }
            items.add(it);
        }
        // The card of an input that left the shelf isn't kept (every MB counts on a 1 GB TV).
        Set<String> cards = new HashSet<>();
        for (Item it : items) if (it.kind != APP) cards.add(it.key);
        synchronized (HomeApps.class) {
            INPUT_TILES.keySet().retainAll(cards);
            INPUT_DRAWN.keySet().retainAll(cards);
        }
        return Prefs.shelfRecent() ? Recent.order(c, items) : items;
    }

    /**
     * Off the UI thread: the shelf holds an input (Settings > Shelf) and the TV's inputs aren't as it last read them, so
     * it's read again. A console that was turned on gives its port a name and an icon, usually while another app or
     * that very input was in front, when the home screen wasn't listening.
     */
    static boolean shelfInputsChanged(Context c) {
        String read = shelfInputs;
        return read != null && !read.equals(inputsRead(allInputs(c)));
    }

    private static String inputsRead(List<Item> inputs) {
        StringBuilder sb = new StringBuilder();
        for (Item it : inputs) sb.append(it.key).append('\n').append(it.symbol).append('\n').append(it.label).append('\n');
        return sb.toString();
    }

    private static String[] known(String pkg) {
        for (String[] d : SHELF) if (d[2].equals(pkg)) return d;
        return null;
    }

    /** The YouTube apps this TV has, as {package, name}: YouTube's own, and TizenTube (shown as YouTube). */
    static List<String[]> youtubeApps(Context c) {
        List<String[]> out = new ArrayList<>();
        PackageManager pm = c.getPackageManager();
        Set<String> seen = new HashSet<>();
        for (String[] d : SHELF) {
            if (d[0].equals("youtube") && seen.add(d[2]) && launchIntent(pm, d[2]) != null) out.add(new String[] {d[2], d[1]});
        }
        for (String[] a : launchable(c)) if (isTizenTube(a[1]) && seen.add(a[0])) out.add(new String[] {a[0], a[1]});
        return out;
    }

    /** The YouTube apps left out of the shelf and All Apps: every one but the one picked in Settings (if installed). */
    private static Set<String> youtubeHidden(Context c) {
        Set<String> out = new HashSet<>();
        String pick = Prefs.youtubeApp();
        if (pick.isEmpty()) return out;
        List<String[]> apps = youtubeApps(c);
        boolean installed = false;
        for (String[] a : apps) installed |= a[0].equals(pick);
        if (!installed) return out;
        for (String[] a : apps) if (!a[0].equals(pick)) out.add(a[0]);
        return out;
    }

    /** A hidden YouTube app on the shelf gives its place to the one picked. */
    private static List<String> youtubeSwap(Context c, List<String> list) {
        if (Prefs.youtubeApp().isEmpty()) return list;
        Set<String> hidden = youtubeHidden(c);
        if (hidden.isEmpty()) return list;
        String pick = Prefs.youtubeApp();
        List<String> out = new ArrayList<>();
        boolean placed = list.contains(pick);
        for (String k : list) {
            if (hidden.contains(k)) {
                if (!placed) {
                    out.add(pick);
                    placed = true;
                }
            } else {
                out.add(k);
            }
        }
        return out;
    }

    static List<String> shelfPackages(Context c) {
        return filled(c, youtubeSwap(c, shelfPackagesRaw(c)));
    }

    /**
     * The shelf always holds MAX_FAVORITES: when fewer than that show (a short list, an app uninstalled), other
     * installed apps fill the rest, TV apps first. Nothing is saved here; the next edit saves the filled list.
     */
    private static List<String> filled(Context c, List<String> list) {
        PackageManager pm = c.getPackageManager();
        Set<String> launchable = new HashSet<>();
        boolean inputs = false;
        for (String p : list) {
            if (launchIntent(pm, p) != null) launchable.add(p);
            else inputs |= ShelfKeys.mayBeInput(p);
        }
        Set<String> listed = inputs ? inputKeys(c) : Collections.<String>emptySet();
        int need = maxShelf(c) - ShelfKeys.resolve(list, launchable, listed, maxShelf(c)).size();
        if (need <= 0) return list;
        Set<String> skip = new HashSet<>(list);
        skip.addAll(java.util.Arrays.asList(LIVE_TV_APPS));
        skip.add(c.getPackageName());
        skip.addAll(HIDDEN);
        skip.addAll(youtubeHidden(c));
        List<String> out = new ArrayList<>(list);
        for (String[] app : launchable(c)) {
            if (need <= 0) break;
            if (skip.contains(app[0])) continue;
            out.add(app[0]);
            need--;
        }
        return out;
    }

    /** The shelf's packages in order: the user's list (Settings > Shelf), or the built-in one. */
    private static List<String> shelfPackagesRaw(Context c) {
        List<String> custom = Prefs.shelf();
        // Each of these tiles is offered once to a shelf the person already edited; after that the shelf is theirs.
        boolean offerWeather = !Prefs.weatherTile(), offerSettings = !Prefs.settingsTiles();
        if (offerWeather) Prefs.setWeatherTile(true);
        if (offerSettings) Prefs.setSettingsTiles(true);
        if (custom != null) {
            List<String> add = new ArrayList<>();
            if (offerWeather && Prefs.weather()) add.add(WEATHER_KEY);
            if (offerSettings) add.add(TV_SETTINGS_KEY);
            add.removeAll(custom);
            if (!add.isEmpty()) {
                custom = new ArrayList<>(custom);
                custom.addAll(add);
                Prefs.setShelf(custom);
            }
            return custom;
        }
        List<String> out = new ArrayList<>();
        Set<String> keys = new HashSet<>();
        PackageManager pm = c.getPackageManager();
        for (String[] d : SHELF) {
            if (out.size() < MAX_FAVORITES - 1 - (Prefs.weather() ? 1 : 0) && !keys.contains(d[0]) && launchIntent(pm, d[2]) != null) {
                keys.add(d[0]);
                out.add(d[2]);
            }
        }
        if (Prefs.weather()) out.add(WEATHER_KEY);
        out.add(TV_SETTINGS_KEY);
        return out;
    }

    /** Weather and TV Settings as shelf tiles: not inputs, but the shelf keeps them by key like one. */
    private static Item builtinItem(String key) {
        switch (key) {
            case TV_SETTINGS_KEY: return shortcut(SETTINGS, key, Ui.tr("Settings"), "tv_settings");   // the gear card opens tvOS's own settings; the TV's are in the Control Center
            case IPTV_KEY: {   // IPTV, merged into this app: opens its own screens
                Item it = shortcut(DEVICE, key, "IPTV", "tv_settings");
                it.intent = new Intent().setClassName("io.freemytv", "io.freemytv.iptv.MainActivity");
                return it;
            }
            default: return shortcut(WEATHER, key, Ui.tr("Weather"), "partly_cloudy_day");
        }
    }

    /** Every app the shelf could hold, as {package, name}: the ones from SHELF first, then the other TV apps by name. */
    static List<String[]> shelfCandidates(Context c) {
        PackageManager pm = c.getPackageManager();
        List<String[]> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        final Set<String> hiddenYoutube = youtubeHidden(c);
        for (String[] d : SHELF) {
            if (!hiddenYoutube.contains(d[2]) && launchIntent(pm, d[2]) != null && seen.add(d[2])) out.add(new String[] {d[2], d[1]});
        }
        List<String[]> more = new ArrayList<>();
        for (String[] app : launchable(c)) {
            if (app[0].equals(c.getPackageName()) || HIDDEN.contains(app[0]) || hiddenYoutube.contains(app[0]) || !seen.add(app[0])) continue;
            more.add(app);
        }
        // A system app put on the shelf while "Android apps" was on keeps its row after it's turned off, so it can come
        // off again (and doesn't hold a place toward the limit with no row).
        for (String pkg : shelfPackages(c)) {
            Intent launch = launchIntent(pm, pkg);
            if (launch == null || pkg.equals(c.getPackageName()) || !seen.add(pkg)) continue;
            ResolveInfo ri = pm.resolveActivity(launch, 0);
            more.add(new String[] {pkg, ri != null ? String.valueOf(ri.loadLabel(pm)) : pkg});
        }
        Collections.sort(more, (a, b) -> a[1].toLowerCase(Locale.ROOT).compareTo(b[1].toLowerCase(Locale.ROOT)));
        out.addAll(more);
        // Inputs (an HDMI port, Live TV) last: rows like any app's, off until picked in Settings > Shelf.
        for (Item it : allInputs(c)) if (seen.add(it.key)) out.add(new String[] {it.key, it.label});
        for (String key : BUILTIN_KEYS) if (seen.add(key)) out.add(new String[] {key, builtinItem(key).label});
        return out;
    }

    // MARK: - Top buttons (the round ones at the top right)

    static final String TOP_LIVE = "live", TOP_INPUTS = "inputs", TOP_SETTINGS = "settings", TOP_RECENTS = "recents", TOP_STORE = "store",
            TOP_BLUETOOTH = "bluetooth", TOP_CONTROL = "control", TOP_DISPLAY = "display", TOP_ACCESS = "access";
    static final List<String> TOP_DEFAULT = Collections.unmodifiableList(java.util.Arrays.asList(TOP_LIVE, TOP_RECENTS, TOP_STORE));
    /** What can be a top button: the default three, and Recent Apps, App Store and Bluetooth for whoever adds them. */
    static final List<String> TOP_ALL = Collections.unmodifiableList(java.util.Arrays.asList(TOP_LIVE, TOP_INPUTS, TOP_RECENTS, TOP_STORE,
            TOP_BLUETOOTH, TOP_DISPLAY, TOP_ACCESS));
    /** The Control Center's round buttons are the "top buttons" of Settings now: at the top right only the Control Center stays. */
    static final int CONTROL_SLOTS = 4;
    static final int MAX_TOP = TOP_ALL.size();

    /** The keys of the top buttons, in order (Settings > Top Buttons; by default Live TV, HDMI Inputs, Control Center: its last button opens the TV's settings). */
    static List<String> topButtonKeys() {
        List<String> saved = Prefs.topButtons();
        if (saved == null) return TOP_DEFAULT;
        List<String> keys = new ArrayList<>();
        for (String key : saved) {
            if (TOP_ALL.contains(key) && !keys.contains(key)) keys.add(key);
        }
        return keys;
    }

    /** The top buttons, ready to draw. A null context skips the store and Bluetooth until the background app load checks them. */
    static List<Item> topButtons(Context c) {
        List<Item> items = new ArrayList<>();
        items.add(topButton(TOP_CONTROL));   // the home screen's top right: the Control Center, always
        return items;
    }

    /** The Control Center's round buttons (Settings > Control Center): up to three chosen ones the TV can answer, then Settings, which is always there. */
    static List<String> controlKeys(Context c) {
        List<String> out = new ArrayList<>();
        for (String key : topButtonKeys()) {
            if (TOP_STORE.equals(key) && storePackage(c) == null) continue;
            if (TOP_BLUETOOTH.equals(key) && bluetoothScreen(c) == null) continue;
            if (out.size() < CONTROL_SLOTS - 1) out.add(key);
        }
        out.add(TOP_SETTINGS);   // always the last one, and never removable: it opens the TV's own settings (tvOS's are the gear card in All Apps)
        return out;
    }

    /** The Live TV button: Live TV, or the HDMI input Home Settings > Live TV button picked, under its own name. */
    static Item liveButton(Context c) {
        String app = liveButtonApp(c);
        if (app != null) {   // any app, picked in Home Settings > Live TV button
            String label = appLabel(c, app);
            Item item = action(APP, TOP_LIVE, isTizenTube(label) ? "YouTube" : label, "live_tv");
            item.pkg = app;
            return item;
        }
        Item box = liveButtonInput(c);
        if (box == null) return topButton(TOP_LIVE);
        Item item = action(INPUT, TOP_LIVE, box.label, "live_tv");
        item.inputId = box.inputId;
        item.number = box.number;
        return item;
    }

    /** The app Live TV button was set to open ("app:<package>"), while it is installed; else null. */
    static String liveButtonApp(Context c) {
        String v = Prefs.liveButton();
        if (!v.startsWith("app:")) return null;
        String pkg = v.substring(4);
        return launchIntent(c.getPackageManager(), pkg) != null ? pkg : null;
    }

    private static String appLabel(Context c, String pkg) {
        try {
            PackageManager pm = c.getPackageManager();
            return String.valueOf(pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)));
        } catch (PackageManager.NameNotFoundException | RuntimeException e) {
            return pkg;
        }
    }

    /** Home Settings > Live TV button: the input it opens instead of Live TV, while the TV still lists it; else null. */
    static Item liveButtonInput(Context c) {
        String id = Prefs.liveButton();
        if (id.isEmpty()) return null;
        for (Item it : allInputs(c)) if (id.equals(it.inputId)) return it;
        return null;
    }

    /**
     * Stores without Google Play or Amazon's: Yandex TV's own (built in), then RuStore (Russia's, which people install
     * there). The first one the TV has opens.
     */
    private static final String[] OTHER_STORES = {"com.yandex.devices.appstore", "ru.vk.store.tv"};

    /** Only native stores with a launcher entry; no browser fallback or package installation. */
    static String storePackage(Context c) {
        PackageManager pm = c.getPackageManager();
        String first = HomeMode.AMAZON ? "com.amazon.venezia" : "com.android.vending";
        String second = HomeMode.AMAZON ? "com.android.vending" : "com.amazon.venezia";
        if (launchIntent(pm, first) != null) return first;
        if (launchIntent(pm, second) != null) return second;
        for (String pkg : OTHER_STORES) if (launchIntent(pm, pkg) != null) return pkg;
        return null;
    }

    /** The screens that can answer the Bluetooth button, the first one the TV has wins (as the quick panel's tile). */
    static Intent[] bluetoothScreens() {
        return new Intent[] {
            new Intent("com.android.tv.settings.DEVICES").setPackage("com.android.tv.settings"),
            new Intent(Settings.ACTION_BLUETOOTH_SETTINGS),
            // The 2023 onn (Amlogic, Google TV 14) answers neither: its Remotes & Accessories screen.
            new Intent("com.android.tv.settings.CONNECTED_DEVICES")};
    }

    /** The TV's own Bluetooth screen, by name, or null: only a system app's, so no other app can answer the button. */
    static Intent bluetoothScreen(Context c) {
        PackageManager pm = c.getPackageManager();
        for (Intent intent : bluetoothScreens()) {
            for (ResolveInfo r : pm.queryIntentActivities(intent, PackageManager.MATCH_DEFAULT_ONLY | PackageManager.MATCH_SYSTEM_ONLY)) {
                ActivityInfo a = r.activityInfo;
                if (a == null || !a.exported) continue;
                if (a.permission != null && c.checkSelfPermission(a.permission) != PackageManager.PERMISSION_GRANTED) continue;
                return new Intent(intent).setComponent(new ComponentName(a.packageName, a.name));
            }
        }
        return null;
    }

    private static Item topButton(String key) {
        switch (key) {
            case TOP_LIVE: return action(LIVE_TV, TOP_LIVE, Ui.tr("light|Live TV"), "live_tv");
            case TOP_INPUTS: return action(INPUTS, TOP_INPUTS, Ui.tr("HDMI Inputs"), "hdmi");
            case TOP_RECENTS: return action(RECENTS, TOP_RECENTS, Ui.tr("Recent Apps"), "recents");
            case TOP_STORE: return action(APP, TOP_STORE, Ui.tr("App Store"), "store");
            case TOP_BLUETOOTH: return action(DEVICE, TOP_BLUETOOTH, Ui.tr("Bluetooth"), "bluetooth");
            case TOP_DISPLAY: return action(DEVICE, TOP_DISPLAY, Ui.tr("Display"), "tv_settings");
            case TOP_ACCESS: return action(DEVICE, TOP_ACCESS, Ui.tr("Accessibility"), "accessibility");
            case TOP_CONTROL: return action(CONTROL, TOP_CONTROL, Ui.tr("Control Center"), "toggle");
            default: return action(ANDROID_SETTINGS, TOP_SETTINGS, Ui.tr("TV Settings"), "settings");
        }
    }

    /** What can go in the top buttons, as {key, name}. */
    static List<String[]> topCandidates() {
        List<String[]> out = new ArrayList<>();
        for (String key : TOP_ALL) {
            out.add(new String[] {key, topButton(key).label});
        }
        return out;
    }

    /** Live TV, the HDMI inputs with a device sending a signal, and All Apps. */
    static List<Item> shortcuts(Context c) {
        List<Item> items = new ArrayList<>();
        if (liveTv(c) != null) {
            items.add(shortcut(LIVE_TV, "live", Ui.tr("Live TV"), "tv"));
        }
        items.addAll(inputs(c));
        items.add(shortcut(ALL_APPS, "all", Ui.tr("All Apps"), "apps"));
        return items;
    }

    private static Item shortcut(int kind, String key, String label, String symbol) {
        Item it = new Item();
        it.kind = kind;
        it.key = key;
        it.label = label;
        it.symbol = symbol;
        return it;
    }

    /** A Home Assistant tile in the drawer, named by the server (HomeAssistant.items). */
    static Item homeAssistant(HomeAssistant.Control ctl, String symbol) {
        Item it = shortcut(HOME_ASSISTANT, "ha:" + ctl.entity, ctl.name, symbol);
        it.control = ctl;
        return it;
    }

    /** A paired Bluetooth audio device in the drawer (BluetoothAudio.items). */
    static Item bluetooth(String address, String name, boolean connected) {
        Item it = shortcut(BLUETOOTH, "bt:" + address, name, "speaker");
        it.address = address;
        it.connected = connected;
        return it;
    }

    /** Icon button (the ones in the corner of the home screen). */
    static Item action(int kind, String key, String label, String symbol) {
        return shortcut(kind, key, label, symbol);
    }

    /** tvOS settings, in the corner of the home screen. */
    /** The TV's own settings (android.settings.SETTINGS; where nothing answers it, Android TV's settings app). */
    static Item tvSettings() {
        return shortcut(ANDROID_SETTINGS, "tv-settings", Ui.tr("TV Settings"), "tv_settings");
    }

    static Item settings() {
        return shortcut(SETTINGS, "settings", Ui.tr("Settings"), "settings");
    }

    /** Shortcuts in the bottom drawer. */
    static List<Item> drawerShortcuts(Context c) {
        List<Item> items = new ArrayList<>();
        items.add(shortcut(ALL_APPS, "all", Ui.tr("All Apps"), "apps"));
        // Home Settings and TV Settings are shelf tiles now (builtinItem), not drawer shortcuts.
        // Android's list of apps (force stop, clear data, uninstall), where TV Settings opens the maker's own menu: a
        // Philips TPM171E (Android 8) has no Apps there, and its stock home screen was the way to an app's page (#452).
        String tvSettings = answers(c, new Intent(Settings.ACTION_SETTINGS));
        Intent apps = new Intent(Settings.ACTION_MANAGE_APPLICATIONS_SETTINGS);
        if (tvSettings != null && !tvSettings.equals(answers(c, apps))) device(c, items, "app-settings", Ui.tr("App Settings"), "apps", apps);
        if (!Prefs.recents().equals("off")) items.add(shortcut(RECENTS, "recents", Ui.tr("Recent Apps"), "recents"));   // opt-in (Home Settings)
        // HY300 projectors (Hotack, Allwinner H713): keystone and focus live in the maker's settings app, and the
        // stock home screen was the only way to its Miracast receiver. Each shows only where the TV has it.
        // The Amlogic ones (txhd2) carry the HTC app too, but its keystone crashes there (SurfaceFlinger refuses code
        // 1050): their own is com.softwinner.tcorrection, so that one wins where it's installed.
        Intent tcorrection = new Intent().setComponent(new ComponentName("com.softwinner.tcorrection",
                "com.softwinner.tcorrection.projection.ProjectionSettingActivity"));
        device(c, items, "keystone", Ui.tr("Keystone"), "keystone",
                c.getPackageManager().resolveActivity(tcorrection, 0) != null ? tcorrection : new Intent("action.htcsettings.prjsettings"));
        device(c, items, "mirroring", Ui.tr("Screen Mirroring"), "cast",
                new Intent().setComponent(new ComponentName("com.softwinner.miracastReceiver", "com.softwinner.miracastReceiver.Miracast")));
        return items;
    }

    private static void device(Context c, List<Item> items, String key, String label, String symbol, Intent intent) {
        if (c.getPackageManager().resolveActivity(intent, 0) == null) return;
        Item it = shortcut(DEVICE, key, label, symbol);
        it.intent = intent;
        items.add(it);
    }

    /** The package whose activity answers `intent`, or null. */
    /** The app that opens the TV's settings (Android TV's own, or the maker's): its card wears our icon. */
    static boolean isSettingsApp(Context c, String pkg) {
        if (pkg == null) return false;
        if (pkg.equals("com.android.tv.settings")) return true;
        String maker = answers(c, new Intent(Settings.ACTION_SETTINGS));
        return pkg.equals(maker);
    }

    private static String answers(Context c, Intent intent) {
        ResolveInfo r = c.getPackageManager().resolveActivity(intent, 0);
        return r != null ? r.activityInfo.packageName : null;
    }

    /** A streaming service's app (the "Watch" button of the featured pick). */
    static Item app(String pkg, String label, String uri) {
        Item it = app(pkg, label);
        it.uri = uri;
        return it;
    }

    static Item app(String pkg, String label) {
        Item it = new Item();
        it.kind = APP;
        it.key = pkg;
        it.pkg = pkg;
        it.label = label;
        return it;
    }

    /** An open app as a card of the Recent Apps switcher: its TV art, like All Apps. */
    static Item recentItem(Context c, String pkg, String label) {
        Item it = app(pkg, label);
        it.tile = recentTile(c, pkg, label);
        return it;
    }

    /** For the bottom drawer: live TV and every HDMI input (the ones with no device are shown dimmed). */
    static List<Item> allInputs(Context c) {
        List<Item> items = new ArrayList<>();
        if (liveTv(c) != null) items.add(shortcut(LIVE_TV, "live", Ui.tr("Live TV"), "tv"));
        items.addAll(inputs(c, true));
        return items;
    }

    /** The drawer's inputs in the person's order (Settings > Inputs): the saved order first, an input the TV no
     *  longer lists keeping its place, then the ones never ordered in the TV's order; the hidden ones stay out. */
    static List<Item> orderedInputs(Context c) {
        List<Item> inputs = allInputs(c);
        List<String> order = Prefs.inputsOrder(), hidden = Prefs.inputsHidden();
        if (order == null && hidden.isEmpty()) return inputs;
        List<String> keys = new ArrayList<>();
        for (Item it : inputs) keys.add(it.key);
        List<Item> out = new ArrayList<>();
        for (String key : VisibleOrder.arrange(order, hidden, keys)) {
            for (Item it : inputs) if (it.key.equals(key)) { out.add(it); break; }
        }
        return out;
    }

    /** Every input the TV lists, for the editor, shown or not. */
    static List<String[]> inputCandidates(Context c) {
        List<String[]> out = new ArrayList<>();
        for (Item it : allInputs(c)) out.add(new String[] {it.key, it.label});
        return out;
    }

    /** The keys of every input the TV lists, shown or not: an input picked on the shelf keeps its place by key. */
    static Set<String> inputKeys(Context c) {
        Set<String> out = new HashSet<>();
        for (Item it : allInputs(c)) out.add(it.key);
        out.addAll(BUILTIN_KEYS);
        return out;
    }

    private static List<Item> inputs(Context c) {
        return inputs(c, false);
    }

    // MARK: - CVTE boards (#577): no TvInputService at all, so the ports come from the firmware's own list

    /** The TV's own source menu, where its firmware lists TV, AV and HDMI (#577). */
    private static final ComponentName SOURCE_MENU =
            new ComponentName("com.cvte.tv.globalui", "com.cvte.tv.globalui.InputSourceActivity");

    /** What answers MAIN + TV_HOME on these boards: the firmware's own activity, which draws the source (#577). */
    private static final String CATEGORY_TV_HOME = "android.intent.category.TV_HOME";

    private static volatile List<CvteSources.Source> cvte; // the firmware's rows, once read
    private static volatile boolean cvteReading;
    private static long cvteAt;
    private static int cvteRetries;   // reads asked again by themselves after a TV that didn't answer (main thread)
    /** Bumped when the firmware's rows arrive: a screen compares it with the generation its lists were built from,
     *  so an arrival that happened while the screen was away still gets drawn. */
    private static volatile int cvteGeneration;
    /** Android's own list has a port or a tuner: once seen it stays (inputs register after boot, and never leave). */
    private static volatile boolean tifHardware;

    static int cvteGeneration() {
        return cvteGeneration;
    }

    /**
     * Whether this TV's inputs come from the CVTE TV API: the library is there and Android's own list (TIF) has no
     * hardware input at all, no port and no tuner. A CVTE board that registers them (the Amlogic ones do) stays on
     * the standard path for everything, as before: the rows, Live TV and how each opens. Another app's channel
     * source (an input that isn't hardware) doesn't count.
     */
    static boolean cvteInputs(Context c) {
        if (!CvteApi.available() || tifHardware) return false;
        TvInputManager tim = (TvInputManager) c.getSystemService(Context.TV_INPUT_SERVICE);
        if (tim == null) return true;
        try {
            for (TvInputInfo info : tim.getTvInputList()) {
                // Android names hardware inputs "…/HW<id>"; an HDMI-CEC device's input is TYPE_HDMI too.
                if (info.getType() == TvInputInfo.TYPE_HDMI || info.getId().contains("/HW")) {
                    tifHardware = true;
                    return false;
                }
            }
        } catch (RuntimeException e) {
            return false;   // the list didn't answer: inputs() shows nothing then either
        }
        return true;
    }

    /** What to run when the CVTE sources arrive: every screen that asked, each through the very runnable it
     *  registered, so a screen that went away can take itself out. Run on the read's thread. */
    private static final List<Runnable> cvteArrived = new CopyOnWriteArrayList<>();

    static void whenCvteArrives(Runnable r) {
        if (r != null && !cvteArrived.contains(r)) cvteArrived.add(r);
    }

    /** A screen leaving stops being told; pass the same runnable it registered. */
    static void forgetCvteArrives(Runnable r) {
        cvteArrived.remove(r);
    }

    /**
     * The rows a CVTE board's firmware offers, or null while they are still being read. The read binds the TV API
     * and waits for it, so it runs on its own thread and whoever asks first starts it: one at a time, and at most
     * every 10 seconds. A TV that doesn't answer (its service can be slow right after boot) is asked again by
     * itself, three times, instead of being taken for one with no inputs until the home screen is opened again.
     */
    static List<CvteSources.Source> cvteRows(Context c) {
        List<CvteSources.Source> rows = cvte;
        if (rows != null || !CvteApi.available()) return rows;
        long now = SystemClock.uptimeMillis();
        synchronized (HomeApps.class) {
            if (cvteReading || now - cvteAt < 10_000) return null;
            cvteReading = true;
            cvteAt = now;
        }
        final Context app = c.getApplicationContext();
        new Thread(() -> {
            boolean answered = false;
            try {
                List<CvteSources.Source> answer = CvteApi.sources(app);
                if (answer != null) {
                    answered = true;
                    cvte = CvteSources.rows(answer);
                    cvteGeneration++;
                    for (Runnable arrived : cvteArrived) arrived.run();
                }
            } catch (Throwable t) {
                // Nothing may escape this thread: in :home the watchdog would count it as a home screen crash.
                AppLog.w("CVTE sources: " + t);
            } finally {
                synchronized (HomeApps.class) {
                    cvteReading = false;
                }
            }
            if (!answered) {
                new Handler(Looper.getMainLooper()).postDelayed(() -> {
                    if (cvte == null && cvteRetries++ < 3) cvteRows(app);
                }, 10_500);
            }
        }, "cvte-sources").start();
        return null;
    }

    /** The ports of a CVTE board (#577), as its own list names them; a source without a name cannot be a row. */
    private static void cvtePorts(Context c, List<Item> out, boolean all) {
        List<CvteSources.Source> rows = cvteRows(c);
        if (rows == null) return;
        for (CvteSources.Source s : rows) {
            if (!s.isPort() || s.name == null || s.name.isEmpty()) continue;
            if (!all && !s.connected()) continue;
            Item it = shortcut(INPUT, s.key(), s.name, s.connected() ? deviceSymbol(s.name) : "hdmi");
            it.inputId = String.valueOf(s.id);
            it.number = s.port() > 0 ? String.valueOf(s.port()) : String.valueOf(s.id);
            it.connected = s.connected();
            out.add(it);
        }
    }

    /**
     * A CVTE board (#577): the firmware switches sources itself, through the same API its own source menu calls, so
     * the row starts no activity. The call binds the TV API and waits, so it runs on its own thread; the row answers
     * at once, and a refusal shows the same "Couldn't open" text the other rows show.
     */
    private static boolean cvteSwitch(Context c, Item it) {
        if (!cvteInputs(c)) return false;
        // The drawer's rows carry the firmware's key; the top button carries the chosen input's inputId under its
        // own key, TOP_LIVE ("live"), which is the tuner's key as well: the id has to decide.
        CvteSources.Source found = CvteSources.resolve(cvteRows(c), it.kind == LIVE_TV, it.key, it.inputId);
        if (found == null) return false;
        final int id = found.id;
        final String label = it.label;
        final Context app = c.getApplicationContext();
        new Thread(() -> {
            boolean shown = false;
            try {
                if (CvteApi.select(app, id)) {
                    // The switch alone changes the state: the panel stays on the Android layer until the firmware's
                    // own TV activity is in front, which is what its source menu opens right after selecting.
                    app.startActivity(new Intent(Intent.ACTION_MAIN).addCategory(CATEGORY_TV_HOME)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                    shown = true;
                }
            } catch (Throwable t) {   // nothing may escape this thread either (the watchdog, as above)
                AppLog.w("CVTE source " + id + ": " + t);
            }
            if (shown) return;
            AppLog.w("CVTE source " + id + " did not open");
            new Handler(Looper.getMainLooper()).post(() -> {
                try {
                    Toast.makeText(app, Ui.trf("Couldn't open {app}.", "app", label), Toast.LENGTH_LONG).show();
                } catch (RuntimeException ignored) {
                }
            });
        }, "cvte-select").start();
        return true;
    }

    /**
     * HDMI inputs: only the ones with a device sending a signal (or all of them, with `all`). A name you gave the input
     * in the TV's settings is used as the label; without one, the name the device reports over HDMI-CEC ("PlayStation 5").
     * The icon follows what that name says the device is (see deviceSymbol).
     */
    private static List<Item> inputs(Context c, boolean all) {
        List<Item> out = new ArrayList<>();
        TvInputManager tim = (TvInputManager) c.getSystemService(Context.TV_INPUT_SERVICE);
        if (tim == null) {
            cvtePorts(c, out, all);   // a board with no TV input service at all is the CVTE case (#577)
            return out;
        }
        List<TvInputInfo> list = new ArrayList<>();
        // A device that talks HDMI-CEC gets its own input, a child of the port's, named after the device: port input id
        // -> that name.
        Map<String, String> devices = new HashMap<>();
        try {
            for (TvInputInfo info : tim.getTvInputList()) {
                if (info.getType() != TvInputInfo.TYPE_HDMI) continue;
                if (info.getParentId() == null) {
                    list.add(info);
                } else {
                    devices.put(info.getParentId(), String.valueOf(info.loadLabel(c)).trim());
                }
            }
        } catch (RuntimeException e) {
            return out;
        }
        Collections.sort(list, (a, b) -> a.getId().compareTo(b.getId()));
        // Allwinner's live TV player (HY300 and HY320 projectors) is the only way to the HDMI input on those boards.
        boolean allwinner = allwinnerInputs(c);
        Pattern digit = Pattern.compile("(\\d)");
        for (int i = 0; i < list.size(); i++) {
            TvInputInfo info = list.get(i);
            int number = i + 1;
            Matcher m = digit.matcher(String.valueOf(info.loadLabel(c)));
            if (m.find()) number = Integer.parseInt(m.group(1));
            // TCL TVs report "connected standby" for every port, with or without a device; only truly "connected"
            // (a device that is on and sending a signal) makes the input show up.
            int state = TvInputManager.INPUT_STATE_DISCONNECTED;
            try {
                state = tim.getInputState(info.getId());
            } catch (RuntimeException ignored) {
            }
            // An Allwinner projector stays in "connected standby" even with a source on (HY320), and its single port
            // always works: standby counts as connected there.
            boolean connected = state == TvInputManager.INPUT_STATE_CONNECTED
                    || (allwinner && state == TvInputManager.INPUT_STATE_CONNECTED_STANDBY);
            if (!all && !connected) continue;
            CharSequence custom = null;
            try {
                custom = info.loadCustomLabel(c);
            } catch (RuntimeException ignored) {
            }
            String reported = devices.containsKey(info.getId()) ? devices.get(info.getId()) : "";
            String label = custom != null && custom.length() > 0 ? custom.toString()
                    : !reported.isEmpty() && connected ? reported : "HDMI " + number;
            String symbol = connected || custom != null ? deviceSymbol(label) : "hdmi";
            Item it = shortcut(INPUT, "hdmi" + number, label, symbol);
            it.inputId = info.getId();
            it.number = String.valueOf(number);
            it.connected = connected;
            out.add(it);
        }
        Collections.sort(out, (a, b) -> a.number.compareTo(b.number));
        // Allwinner's player opens only HDMI 1 (HY300 and HY320: one port, though the board lists three)
        if (allwinner) out.removeIf(it -> !"1".equals(it.number));
        // MIUI TV knows three HDMI ports; a board reporting a fourth leaves it with no way to be opened (a Redmi TV
        // lists HDMI 4 and answers no number for it), so it isn't shown.
        else if (xiaomiInputs(c)) out.removeIf(it -> !xiaomiPort(it));
        // CVTE boards that register no input with Android (#577): the ports come from the firmware's own list, read
        // off the UI thread and kept. After the sort and the brand filters above, so the firmware's own order is
        // what the drawer shows and no rule for the standard list touches them.
        if (list.isEmpty() && cvteInputs(c)) cvtePorts(c, out, all);
        return out;
    }

    /** Allwinner's live TV player (HY300 and HY320 projectors), the stock home screen's way to HDMI. */
    private static final ComponentName ALLWINNER_TV = new ComponentName("com.softwinner.awlivetv", "com.softwinner.awlivetv.MainActivity");
    /** Xiaomi's own source player (MIUI TV, the Chinese firmware): it takes the port as a number of its own. */
    private static final ComponentName XIAOMI_SOURCES = new ComponentName("com.xiaomi.mitv.tvplayer", "com.xiaomi.mitv.tvplayer.ExternalSourceActivity");
    private static final String XIAOMI_SOURCES_ACTION = "com.xiaomi.mitv.tvplayer.EXTSRC_PLAY";
    /** MIUI TV's numbers for HDMI 1 to 3 (VGA is 0 and AV 2). A number it doesn't know drops the TV to no source at all. */
    private static final int[] XIAOMI_HDMI = {23, 24, 25};

    /** Whether the activity is really there: Intent.resolveActivity hands an explicit component back without looking. */
    private static boolean exists(Context c, ComponentName component) {
        return new Intent().setComponent(component).resolveActivityInfo(c.getPackageManager(), 0) != null;
    }

    /** No app opens a passthrough input, so only the maker's own player can reach the TV's inputs. */
    private static boolean noPassthrough(Context c) {
        Intent view = new Intent(Intent.ACTION_VIEW, TvContract.buildChannelUriForPassthroughInput("x"));
        return view.resolveActivity(c.getPackageManager()) == null;
    }

    /** No app opens a passthrough input, but Allwinner's player is there. */
    private static boolean allwinnerInputs(Context c) {
        return noPassthrough(c) && exists(c, ALLWINNER_TV);
    }

    /** No app opens a passthrough input, but Xiaomi's source player is there (MIUI TV, a Redmi TV on Android 9 tested). */
    private static boolean xiaomiInputs(Context c) {
        return noPassthrough(c) && exists(c, XIAOMI_SOURCES);
    }

    /** The port's number, from the digit in its name, or 0 when it had none. */
    private static int port(Item it) {
        try {
            return Integer.parseInt(it.number);
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    /** A port MIUI TV has a number for: the others can't be opened at all, so they aren't shown. */
    private static boolean xiaomiPort(Item it) {
        return port(it) >= 1 && port(it) <= XIAOMI_HDMI.length;
    }

    /**
     * How to open an HDMI input: the standard passthrough request, or, where no app answers it, the maker's own
     * player. Allwinner's takes the port in "input_source" ("HDMI1"); Xiaomi's takes it as its own "input" number.
     */
    private static Intent inputIntent(Context c, Item it) {
        if (allwinnerInputs(c)) {
            // Its own player switches the port when the intent names it ("HDMI1"), as its source picker does. The
            // HY320 needs it; the HY300 ignores it and opens its only port anyway.
            return new Intent().setComponent(ALLWINNER_TV).putExtra("input_source", "HDMI" + it.number);
        }
        if (xiaomiInputs(c) && xiaomiPort(it)) {
            return new Intent(XIAOMI_SOURCES_ACTION).setComponent(XIAOMI_SOURCES)
                    .putExtra("input", XIAOMI_HDMI[port(it) - 1]);
        }
        if (exists(c, YANDEX_SOURCES)) {
            // Yandex TV (YNDX-00092, Amlogic, Android 11): the standard request lands on Yandex's channel player
            // (com.yandex.devices.player), which plays the antenna whatever port it names. Its own input picker sends
            // the passthrough address under the live-tv scheme to com.yandex.tv.live instead.
            android.net.Uri uri = TvContract.buildChannelUriForPassthroughInput(it.inputId).buildUpon().scheme("live-tv").build();
            return new Intent(Intent.ACTION_VIEW, uri).setComponent(YANDEX_SOURCES);
        }
        return new Intent(Intent.ACTION_VIEW, TvContract.buildChannelUriForPassthroughInput(it.inputId));
    }

    /** Yandex TV's source player: needs yandex.tv.permission.ACCESS_TV_SOURCE (in the manifest). */
    private static final ComponentName YANDEX_SOURCES = new ComponentName("com.yandex.tv.live", "com.yandex.tv.live.playback.SourcePlaybackActivity");
    /** Yandex TV's channel player in the same app. */
    private static final ComponentName YANDEX_CHANNELS = new ComponentName("com.yandex.tv.live", "com.yandex.tv.live.playback.ChannelPlaybackActivity");

    /** Words in a device's name, by the icon they pick: a game console, a streaming box, a sound system, a TV box. */
    private static final String[][] DEVICE_WORDS = {
        {"gamepad", "playstation", "ps5", "ps4", "ps3", "xbox", "nintendo", "switch", "steam deck", "console", "game"},
        {"play", "apple tv", "chromecast", "fire tv", "firetv", "roku", "shield", "mi box", "tv box", "tvbox", "stick", "streaming", "google tv", "android tv"},
        {"speaker", "soundbar", "sound bar", "receiver", "denon", "yamaha", "marantz", "onkyo", "bose", "sonos", "jbl", "audio", "home theater"},
        {"tv", "cable", "set-top", "decoder", "decodificador", "tuner", "sky", "claro", "vivo"},
    };

    /** The icon for an HDMI device, from the words in its name; a name that says nothing (or a plain port) is the HDMI plug. */
    static String deviceSymbol(String name) {
        String n = name == null ? "" : name.toLowerCase(Locale.ROOT);
        for (String[] group : DEVICE_WORDS) {
            for (int i = 1; i < group.length; i++) if (n.contains(group[i])) return group[0];
        }
        return "hdmi";
    }

    /**
     * All Apps with the folders (Home Settings' *Folders in All Apps*; off, the list as it is): each folder that has
     * an app on this TV first, in the order they were made, then the apps that are in none.
     */
    static List<Item> groupFolders(List<Item> all) {
        if (!Prefs.appFolders()) return all;
        List<Item> out = new ArrayList<>();
        Set<String> inFolder = new HashSet<>();
        for (Folders.Folder f : Prefs.folders()) {
            Item folder = new Item();
            folder.kind = FOLDER;
            folder.key = "folder:" + f.name;
            folder.label = f.name;
            folder.children = new ArrayList<>();
            for (String pkg : f.pkgs) {
                for (Item it : all) if (it.kind == APP && pkg.equals(it.pkg) && inFolder.add(pkg)) folder.children.add(it);
            }
            if (!folder.children.isEmpty()) out.add(folder);
        }
        for (Item it : all) if (it.kind != APP || !inFolder.contains(it.pkg)) out.add(it);
        return out;
    }

    /**
     * Whether the app shows on the shelf: in its list, installed and within the limit, as in Settings > Shelf. An input
     * picked for the shelf takes a place too (ShelfKeys), as HomeView's toggleShelf counts them: the menu must say what
     * holding OK there will do.
     */
    static boolean onShelf(Context c, String pkg) {
        PackageManager pm = c.getPackageManager();
        List<String> keys = shelfPackages(c);
        Set<String> launchable = new HashSet<>();
        boolean inputs = false;
        for (String p : keys) {
            if (launchIntent(pm, p) != null) launchable.add(p);
            else inputs |= ShelfKeys.mayBeInput(p);
        }
        Set<String> listed = inputs ? inputKeys(c) : Collections.<String>emptySet();
        return ShelfKeys.resolve(keys, launchable, listed, maxShelf(c)).contains(pkg);
    }

    /** Installed, enabled TV apps that are not on the home screen (the TV's Settings is among them), plus our own. */
    static List<Item> others(Context c) {
        PackageManager pm = c.getPackageManager();
        Set<String> skip = new HashSet<>();
        // An app is listed once: on the shelf it is not here, and one the person took off comes back to this list.
        List<String> onShelf = shelfPackages(c);
        Set<String> launchable = new HashSet<>();
        boolean inputs = false;
        for (String p : onShelf) {
            if (launchIntent(pm, p) != null) launchable.add(p);
            else inputs |= ShelfKeys.mayBeInput(p);
        }
        Set<String> listed = inputs ? inputKeys(c) : Collections.<String>emptySet();
        skip.addAll(ShelfKeys.resolve(onShelf, launchable, listed, maxShelf(c)));
        skip.addAll(java.util.Arrays.asList(LIVE_TV_APPS));
        skip.add(c.getPackageName());
        skip.addAll(HIDDEN);
        skip.addAll(youtubeHidden(c));
        List<Item> items = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        boolean hasSettings = false;
        for (String[] app : launchable(c)) {
            String pkg = app[0];
            if (skip.contains(pkg) || !seen.add(pkg)) continue;
            Item it = new Item();
            it.kind = APP;
            it.pkg = pkg;
            it.key = pkg;
            it.label = app[1];
            if (isSettingsApp(c, pkg)) {   // the TV's own Settings app: our card instead of its icon
                if (skip.contains(TV_SETTINGS_KEY)) continue;   // our card is on the shelf: not listed twice
                it.label = Ui.tr("Settings");   // opens tvOS's settings (see open)
                it.setTile(tvSettingsTile(c));
                hasSettings = true;
            } else if (isTizenTube(app[1])) {
                it.label = "YouTube";
                it.setTile(youtubeTile(c, pkg));
            } else {
                it.setTile(appTile(c, null, pkg, 0));
            }
            items.add(it);
        }
        // No Settings app in the list (and the tile isn't on the shelf): ours, so it is never lost.
        // The Settings app itself on the shelf counts too: it is not listed again here as our card.
        boolean settingsOnShelf = false;
        for (String p : skip) if (isSettingsApp(c, p)) settingsOnShelf = true;
        if (!hasSettings && !settingsOnShelf && !skip.contains(TV_SETTINGS_KEY)) {
            Item st = builtinItem(TV_SETTINGS_KEY);
            st.setTile(tvSettingsTile(c));
            items.add(st);
        }
        if (!skip.contains(IPTV_KEY)) {   // IPTV, merged into this app: its own card in All Apps
            Item iptv = builtinItem(IPTV_KEY);
            iptv.setTile(iptvTile(c, iptv));
            items.add(iptv);
        }
        if (Prefs.weather() && !skip.contains(WEATHER_KEY)) {   // off the shelf, the weather card waits here
            Item w = builtinItem(WEATHER_KEY);
            w.setTile(weatherTile(c));
            items.add(w);
        }
        Collections.sort(items, (a, b) -> a.label.toLowerCase(Locale.ROOT).compareTo(b.label.toLowerCase(Locale.ROOT)));
        synchronized (HomeApps.class) {
            TILES.keySet().removeIf(k -> k.contains(".") && !seen.contains(k));
        }
        return inSavedOrder(items, Prefs.allAppsOrder());
    }

    /** The order the person gave by moving tiles in All Apps first; whatever is new (or never moved) follows, as it was. */
    static List<Item> inSavedOrder(List<Item> items, List<String> saved) {
        if (saved == null || saved.isEmpty()) return items;
        List<Item> out = new ArrayList<>(), rest = new ArrayList<>(items);
        for (String key : saved) {
            for (int i = 0; i < rest.size(); i++) {
                if (rest.get(i).key.equals(key)) {
                    out.add(rest.remove(i));
                    break;
                }
            }
        }
        out.addAll(rest);
        return out;
    }

    private static Item special(Context c, int kind, String key, String label, String symbol) {
        Item it = shortcut(kind, key, label, symbol);
        it.setTile(symbolTile(c, key, symbol));
        return it;
    }

    /** Opens the item with the system zoom transition growing out of the card (the app starts opening right away). */
    static boolean open(Activity a, Item it, View from, int x, int y, int w, int h) {
        return open(a, it, ActivityOptions.makeScaleUpAnimation(from, x, y, Math.max(w, 1), Math.max(h, 1)).toBundle());
    }

    /** Opens the item; `options` for the transition, or null (the screensaver has no card to grow out of). */
    static boolean open(Context a, Item it, android.os.Bundle options) {
        // The TV's Settings card in the grid and on the shelf opens tvOS's settings; the TV's own are the Control Center's last button.
        if (it.kind == APP && isSettingsApp(a, it.pkg)) it = settings();
        // plain: tried when `intent` finds nothing (the app's own home, when it won't take the title's address)
        Intent intent, plain = null;
        switch (it.kind) {
            case APP:
                intent = launchIntent(a.getPackageManager(), it.pkg);
                plain = intent;
                if (plain != null) plain.addFlags(Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
                if (intent != null && it.uri != null) {
                    intent = new Intent(Intent.ACTION_VIEW, android.net.Uri.parse(it.uri)).addCategory(Intent.CATEGORY_BROWSABLE).setPackage(it.pkg);
                    // Netflix ignores the title's address when it is already open or when no source is named: it opens its own home.
                    // Like the TV launchers do, name its activity and the source (30) and start it in a fresh task.
                    if ("com.netflix.ninja".equals(it.pkg) && plain != null && plain.getComponent() != null) {
                        intent.setComponent(plain.getComponent()).putExtra("source", "30").addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK);
                    }
                }
                break;
            case LIVE_TV:
                if (cvteSwitch(a, it)) return true;
                intent = liveTv(a);
                // Yandex's live app refused: the plain channels request, which lets Android ask
                if (intent != null && YANDEX_CHANNELS.equals(intent.getComponent())) plain = new Intent(intent).setComponent(null);
                break;
            case INPUT:
                if (HomeMode.AMAZON && fireInput(a, it)) return true;
                if (cvteSwitch(a, it)) return true;
                intent = inputIntent(a, it);
                // Yandex's source player refused (no permission): the standard request, as before
                if (YANDEX_SOURCES.equals(intent.getComponent())) {
                    plain = new Intent(Intent.ACTION_VIEW, TvContract.buildChannelUriForPassthroughInput(it.inputId));
                }
                break;
            case SETTINGS:
                // On Fire TV the settings are reached only this way: any other launch of SettingsActivity opens Home.
                intent = new Intent().setComponent(new ComponentName(a, SettingsActivity.class))
                        .putExtra(SettingsActivity.EXTRA_SETTINGS, true);
                break;
            case ANDROID_SETTINGS:
                HomeMode.holdHome(a, 6_000);   // Fire TV: its settings are the launcher's own window
                intent = new Intent(Settings.ACTION_SETTINGS);
                // Where nothing answers it, Android TV's own settings by name: on the HY300 Pro+ the stock home
                // (com.htc.magcubicos) is the one that does, and tvOS mode turns it off (#379).
                plain = new Intent().setComponent(new ComponentName("com.android.tv.settings", "com.android.tv.settings.MainSettings"));
                break;
            case WEATHER:
                intent = new Intent(a, WeatherActivity.class);
                break;
            case CONTROL:
                intent = new Intent(a, ControlCenterActivity.class);
                break;
            case DEVICE:
                // A fresh task: else Back walks through whatever the maker's settings app had open before
                intent = new Intent(it.intent);
                if (!IPTV_KEY.equals(it.key)) intent.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK);   // IPTV keeps its place
                break;
            default:
                return false;
        }
        if (intent == null) return false;
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            a.startActivity(intent, options);
            if (it.kind == APP) Recent.note(a, it.pkg);
            if (it.kind == INPUT) HomeMode.inputOpened(a);   // Amlogic: the Signal Source picker, cec_wake, cec_unmute
            return true;
        } catch (ActivityNotFoundException | SecurityException e) {
            AppLog.w("couldn't open " + it.label + ": " + e.getMessage());
            if (plain == null || plain == intent) return false;
            plain.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            try {
                a.startActivity(plain);
                Recent.note(a, it.pkg);
                return true;
            } catch (ActivityNotFoundException | SecurityException e2) {
                return false;
            }
        }
    }

    /**
     * Fire TV (a TV with Fire OS built in): an HDMI input through Amazon's own input switch, as its home screen does.
     * The standard request goes to Vewd's HbbTV player or to Amazon's Live TV, which both play the antenna's last
     * channel (an app's, like RaiPlay's) instead, and Amazon's input player wants a permission only Amazon's apps have.
     * The switch usually takes the port's hardware number: HW2 is HDMI 1. On the TCL AFTDEC012E, HDMI 4 is
     * HW5 but Amazon's own menu sends inputType 10; 5 waits for input data and times out.
     */
    private static final Pattern HW = Pattern.compile("/HW(\\d+)$");

    private static boolean fireInput(Context c, Item it) {
        Matcher m = HW.matcher(it.inputId);
        if (!m.find()) return false;
        Intent sw = new Intent().setComponent(new ComponentName("com.amazon.tv.inputpreference.service",
                "com.amazon.tv.inputpreference.service.KaminoInputSwitchService"));
        if (c.getPackageManager().resolveService(sw, 0) == null) return false;
        try {
            int hardware = Integer.parseInt(m.group(1));
            int inputType = "AFTDEC012E".equalsIgnoreCase(Build.MODEL) && hardware == 5 ? 10 : hardware;
            if (c.startService(sw.putExtra("inputType", inputType)) == null) return false;
            AppLog.w("Fire TV input: HW" + hardware + " (type " + inputType + ") for " + it.label);
            return true;
        } catch (RuntimeException e) {
            AppLog.w("Amazon's input switch: " + e.getMessage());
            return false;
        }
    }

    /**
     * Live TV: tune the antenna input directly. MediaTek TV Center otherwise restores the last source used, which can
     * be HDMI, so its explicit activity receives the tuner URI. Other TV apps keep the standard channel-list request.
     */
    static Intent liveTv(Context c) {
        PackageManager pm = c.getPackageManager();
        // CVTE boards that register no input with Android (#577): there is no tuner input to ask for, and the
        // firmware's own list has the tuner. open() switches through cvteSwitch() before starting anything, so this
        // is the non-null answer NEED_LIVE_TV and allInputs() look at, never an intent that gets launched; the TV's
        // own source menu is what a caller would land on if it ever did.
        if (cvteInputs(c)) {
            List<CvteSources.Source> rows = cvteRows(c);
            if (rows == null || CvteSources.forRow(rows, true, "live") == null) return null;
            return new Intent().setComponent(SOURCE_MENU);
        }
        // Fire TV: the antenna (digital terrestrial) entry of Amazon's Live TV, which plays the antenna's channels or
        // opens the channel scan when there are none yet. The channels request would also offer Vewd's HbbTV player,
        // and Live TV on its own plays the last channel, which can be an app's (RaiPlay's).
        if (HomeMode.AMAZON) {
            ComponentName dtt = new ComponentName("com.amazon.tv.livetv", "com.amazon.tv.livetv.DttIconWrapperActivity");
            // exists(), not resolveActivity: that hands an explicit component back without looking (the sticks have none)
            if (exists(c, dtt)) return new Intent().setComponent(dtt);
        }
        // Sony: its TV app (the launcher tile's) knows the last input and channel. A tuner's channel list can be an empty
        // one: a BRAVIA lists DvbOpv1 (the CI+ operator input) beside the satellite and antenna ones (#340).
        if (RemoteKeys.SONY) {
            Intent sony = launchIntent(pm, "com.sony.dtv.tvx");
            if (sony != null) return sony;
        }
        // MediaTek OneWorld TV Center (KTC/NextStar) has one input per tuner mode (antenna, cable, satellite): tuning one
        // switches the TV to that mode and hides the other channel lists, so it opens as it is, on its own last channel.
        Intent oneWorld = launchIntent(pm, "com.mediatek.tv.oneworld.tvcenter");
        if (oneWorld != null) return oneWorld;
        String tuner = tunerInput(c);
        Intent mediaTek = launchIntent(pm, "com.mediatek.wwtv.tvcenter");
        if (mediaTek != null && tuner != null) {
            return new Intent(Intent.ACTION_VIEW, TvContract.buildChannelUriForPassthroughInput(tuner))
                    .setComponent(mediaTek.getComponent());
        }
        // Yandex TV: both Yandex's live app and its channel player answer the channels request, so Android asked
        // which one every time; its live app is the one that also opens the HDMI ports.
        if (tuner != null && exists(c, YANDEX_CHANNELS)) {
            return new Intent(Intent.ACTION_VIEW, TvContract.buildChannelsUriForInput(tuner)).setComponent(YANDEX_CHANNELS);
        }
        if (tuner != null) {
            Intent channels = new Intent(Intent.ACTION_VIEW, TvContract.buildChannelsUriForInput(tuner));
            if (channels.resolveActivity(pm) != null) return channels;
        }
        if (mediaTek != null) return mediaTek;
        for (String pkg : LIVE_TV_APPS) {
            Intent app = launchIntent(pm, pkg);
            if (app != null) return app;
        }
        return null;
    }

    /**
     * The TV's antenna (tuner) input, or null. The TV maker's hardware tuner comes first: system apps also declare
     * tuner inputs (TCL: AirPlay), and Android names the hardware ones "…/HW<id>".
     */
    static String tunerInput(Context c) {
        TvInputManager tim = (TvInputManager) c.getSystemService(Context.TV_INPUT_SERVICE);
        if (tim == null) return null;
        String hardware = null, system = null, fallback = null;
        try {
            for (TvInputInfo info : tim.getTvInputList()) {
                if (info.getType() != TvInputInfo.TYPE_TUNER || info.isPassthroughInput()) continue;
                if (info.getServiceInfo() != null && info.getServiceInfo().applicationInfo != null
                        && (info.getServiceInfo().applicationInfo.flags & android.content.pm.ApplicationInfo.FLAG_SYSTEM) != 0) {
                    // Several hardware tuners (MediaTek: Tuner, Cable, Analog): digital antenna first, analog last.
                    // Haier H32S80EFX lists AnalogInputService/HW1 first, which opens on no channels in DVB-T2 countries;
                    // a Cecotec lists two TunerInputService ones, HW1 (analog) first.
                    if (info.getId().contains("/HW") && (hardware == null || tunerRank(info.getId()) < tunerRank(hardware))) {
                        hardware = info.getId();
                    }
                    if (system == null) system = info.getId();
                }
                if (fallback == null) fallback = info.getId();
            }
        } catch (RuntimeException ignored) {
        }
        return hardware != null ? hardware : system != null ? system : fallback;
    }

    /**
     * Live TV's tuner: the digital antenna first, then cable, then analog, by the input's name (Haier H32S80EFX's
     * Tuner/Cable/AnalogInputService, #254); between inputs of one name, the lowest hardware number (a Cecotec on a
     * Vestel base: TunerInputService/HW0 is the antenna and HW1 analog, listed first, #312). "atv" only in the
     * service's class name (Amlogic's ATVInputService), so a package with it in its name doesn't count as analog.
     */
    private static int tunerRank(String id) {
        String s = id.toLowerCase(Locale.ROOT), cls = s.substring(Math.max(0, s.indexOf('/')));   // the service's class
        int kind = s.contains("analog") || cls.contains(".atv") ? 2 : s.contains("cable") ? 1 : 0;
        Matcher m = HW.matcher(id);
        int hw = m.find() && m.group(1).length() <= 3 ? Integer.parseInt(m.group(1)) : 999;
        return kind * 1000 + hw;
    }

    /**
     * The apps a TV can start: its TV apps (Leanback) first, then the phone ones (projectors and AOSP boxes). The
     * system apps only come with "Android apps" on; off keeps the list as it always was, with the few system apps a TV
     * needs there (SYSTEM_SHOWN).
     */
    static List<String[]> launchable(Context c) {
        PackageManager pm = c.getPackageManager();
        List<String[]> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        Intent tv = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER);
        for (ResolveInfo ri : pm.queryIntentActivities(tv, 0)) {
            String pkg = ri.activityInfo.packageName;
            if (seen.add(pkg)) out.add(new String[] {pkg, String.valueOf(ri.loadLabel(pm))});
        }
        boolean androidApps = Prefs.androidApps();
        Intent phone = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        for (ResolveInfo ri : pm.queryIntentActivities(phone, 0)) {
            String pkg = ri.activityInfo.packageName;
            boolean systemApp = (ri.activityInfo.applicationInfo.flags & ApplicationInfo.FLAG_SYSTEM) != 0;
            // Even with "Android apps" on, never a factory or service menu (one OK there can reset the TV).
            if (systemApp && !SYSTEM_SHOWN.contains(pkg) && (!androidApps || HomeMode.factoryMenu(pkg))) continue;
            if (!seen.add(pkg)) continue;
            out.add(new String[] {pkg, String.valueOf(ri.loadLabel(pm))});
        }
        return out;
    }

    static Intent launchIntent(PackageManager pm, String pkg) {
        Intent intent = pm.getLeanbackLaunchIntentForPackage(pkg);
        return intent != null ? intent : pm.getLaunchIntentForPackage(pkg);
    }

    // MARK: - Colored logos (shelf)

    /** Bump when the way logos are lifted changes (the ones saved on disk are redone). */
    private static final int LOGO_VERSION = 3;

    private static Bitmap shelfLogo(Context c, String key, String pkg, String mode, boolean extract) {
        synchronized (LOGOS) {
            if (LOGOS.containsKey(key)) return LOGOS.get(key);
        }
        Bitmap logo = ownLogo(c, key);
        File file = logoFile(c, key, pkg), none = new File(file.getPath() + ".none");
        if (logo == null && file.exists()) logo = BitmapFactory.decodeFile(file.getPath());
        if (logo == null) {
            if (none.exists()) {
                logo = null;
            } else if (!extract) {
                return null;
            } else {
                logo = bannerLogo(c, pkg, mode.equals("tint"), mode.equals("play"), mode.equals("white"));
                saveLogo(logo, file, none);
            }
        }
        if (logo != null) logo.setHasMipMap(true);
        synchronized (LOGOS) {
            LOGOS.put(key, logo);
        }
        return logo;
    }

    /** File for the logo lifted from the TV art: it changes when the app is updated (the art may have changed). */
    private static File logoFile(Context c, String key, String pkg) {
        long updated = 0;
        try {
            updated = c.getPackageManager().getPackageInfo(pkg, 0).lastUpdateTime;
        } catch (PackageManager.NameNotFoundException ignored) {
        }
        return new File(new File(c.getCacheDir(), "logos"), key + "-" + updated + "-v" + LOGO_VERSION + ".png");
    }

    private static void saveLogo(Bitmap logo, File file, File none) {
        File dir = file.getParentFile();
        //noinspection ResultOfMethodCallIgnored
        dir.mkdirs();
        String key = file.getName().substring(0, file.getName().lastIndexOf('-', file.getName().lastIndexOf("-v") - 1));
        File[] old = dir.listFiles((d, name) -> name.matches(java.util.regex.Pattern.quote(key) + "-\\d+-v\\d+\\.png(\\.none)?"));
        if (old != null) {
            for (File f : old) {
                //noinspection ResultOfMethodCallIgnored
                f.delete();
            }
        }
        try (FileOutputStream out = new FileOutputStream(logo != null ? file : none)) {
            if (logo != null) logo.compress(Bitmap.CompressFormat.PNG, 100, out);
        } catch (IOException e) {
            AppLog.w("logo not saved: " + e.getMessage());
        }
    }

    /** Fraction (0 to 1) of the logo's pixels that have ink, by sampling. */
    private static float ink(Bitmap logo) {
        int w = logo.getWidth(), h = logo.getHeight(), hits = 0, total = 0;
        for (int y = 0; y < h; y += Math.max(1, h / 48)) {
            for (int x = 0; x < w; x += Math.max(1, w / 96)) {
                if ((logo.getPixel(x, y) >>> 24) > 128) hits++;
                total++;
            }
        }
        return total == 0 ? 0.4f : Math.max(0.08f, (float) hits / total);
    }

    /**
     * Logo lifted from the app's TV art: the background is removed (estimated from the edges, gradients are fine), the
     * brand colors stay and black turns white (the card is dark). With `tint`, a white logo on a colored background
     * takes the background's color; with `holes`, holes inside colored shapes (the play triangle) turn white; with
     * `white`, only what is white is kept (anything colored or dark is background). The edges are "decontaminated" (no
     * halo from the background).
     */
    private static Bitmap bannerLogo(Context c, String pkg, boolean tint, boolean holes, boolean white) {
        Drawable d = bannerDrawable(c, pkg);
        if (d == null) return null;
        final int w = 768, h = 432;
        // The art at its own resolution, then filtered down: the lifting below works at 768×432.
        float k = detail(d, w, h);
        Bitmap big = Bitmap.createBitmap(Math.round(w * k), Math.round(h * k), Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(big);
        canvas.drawColor(0xFF15161C);
        d.setBounds(0, 0, big.getWidth(), big.getHeight());
        d.draw(canvas);
        Bitmap src = shrink(big, w, h);
        int[] px = new int[w * h];
        src.getPixels(px, 0, w, 0, 0, w, h);
        src.recycle();
        // Edge profiles (a 3% band), smoothed: the background at any point is the "patch" spanning the four sides.
        int band = Math.round(h * 0.03f);
        float[][] left = new float[h][3], right = new float[h][3], top = new float[w][3], bottom = new float[w][3];
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < band; x++) {
                add(left[y], px[y * w + x], 1f / band);
                add(right[y], px[y * w + w - 1 - x], 1f / band);
            }
        }
        for (int x = 0; x < w; x++) {
            for (int y = 0; y < band; y++) {
                add(top[x], px[y * w + x], 1f / band);
                add(bottom[x], px[(h - 1 - y) * w + x], 1f / band);
            }
        }
        smooth(left, 25);
        smooth(right, 25);
        smooth(top, 41);
        smooth(bottom, 41);
        float[] p00 = top[0], p10 = top[w - 1], p01 = bottom[0], p11 = bottom[w - 1];
        float[] mean = new float[3];
        for (int i = 0; i < 3; i++) mean[i] = (p00[i] + p10[i] + p01[i] + p11[i] + top[w / 2][i] + bottom[w / 2][i] + left[h / 2][i] + right[h / 2][i]) / 8;
        float bgLum = lum(mean), bgSat = sat(mean);
        // Distance of each pixel from the background, then the largest one within 2 px: the ink beside an edge pixel.
        float[] dist = new float[w * h], near = new float[w * h], tmp = new float[w * h];
        float[] bg = new float[3], col = new float[3];
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                background(bg, x, y, w, h, top, bottom, left, right);
                dist[y * w + x] = distance(px[y * w + x], bg);
            }
        }
        maxFilter(dist, tmp, w, h, 2, true);
        maxFilter(tmp, near, w, h, 2, false);
        int[] out = new int[w * h];
        int opaque = 0;
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int idx = y * w + x;
                int p = px[idx];
                col[0] = ((p >> 16) & 255) / 255f;
                col[1] = ((p >> 8) & 255) / 255f;
                col[2] = (p & 255) / 255f;
                float a;
                if (white) {
                    // Only what is white is ink: on a busy gradient the distance from the background says nothing.
                    a = smoothstep(0.55f, 0.85f, lum(col)) * (1 - smoothstep(0.12f, 0.3f, sat(col)));
                    if (a <= 0.004f) continue;
                    col[0] = col[1] = col[2] = 1f;
                } else {
                    // Is there ink here (the old thresholds, on the nearby ink), and how much of this pixel it covers
                    // (its distance against that ink's): solid parts stay opaque, edges keep their anti-aliasing.
                    float gate = smoothstep(0.07f, 0.22f, near[idx]);
                    if (gate <= 0.004f) continue;
                    a = gate * clamp((dist[idx] - 0.04f) / (0.85f * (near[idx] - 0.04f)));
                    if (a <= 0.004f) continue;
                    background(bg, x, y, w, h, top, bottom, left, right);
                    for (int i = 0; i < 3; i++) col[i] = clamp((col[i] - (1 - a) * bg[i]) / a);   // no background halo
                    float l = lum(col), s = sat(col);
                    if (bgLum > 0.6f && l < 0.42f && s < 0.3f) {
                        col[0] = col[1] = col[2] = 1f;                  // black text on a light background → white
                    } else if (tint && bgLum <= 0.6f && bgLum > 0.1f && bgSat > 0.35f && l > 0.7f && s < 0.25f) {
                        vivid(bg, col);                                 // white logo on brand color → that color, vivid
                    }
                }
                out[idx] = (Math.round(a * 255) << 24) | (Math.round(col[0] * 255) << 16) | (Math.round(col[1] * 255) << 8) | Math.round(col[2] * 255);
                if (a > 0.5f) opaque++;
            }
        }
        float area = (float) opaque / (w * h);
        if (area < 0.01f || area > 0.6f) return null;    // couldn't split the logo from the background: keep the card
        if (holes) fillHoles(out, w, h);
        Bitmap logo = Bitmap.createBitmap(out, w, h, Bitmap.Config.ARGB_8888);
        return trimLogo(logo);
    }

    private static Drawable bannerDrawable(Context c, String pkg) {
        PackageManager pm = c.getPackageManager();
        try {
            Intent launch = launchIntent(pm, pkg);
            if (launch != null && launch.getComponent() != null) {
                ActivityInfo ai = pm.getActivityInfo(launch.getComponent(), 0);
                int res = ai.getBannerResource();
                if (res != 0) {
                    android.content.res.Resources r = pm.getResourcesForApplication(ai.applicationInfo);
                    android.util.TypedValue value = new android.util.TypedValue();
                    r.getValue(res, value, true);
                    Drawable d = r.getDrawableForDensity(res, DisplayMetrics.DENSITY_XXXHIGH, null);
                    if (d != null) AppLog.w("TV banner for " + pkg + ": " + value.string + " (" + d.getIntrinsicWidth() + "×" + d.getIntrinsicHeight() + ")");
                    return d;
                }
            }
            Drawable banner = pm.getApplicationBanner(pkg);
            if (banner != null) return banner;
            // No banner, but a banner-shaped icon (Yandex TV's YouTube, 360×200): the logo comes from that.
            Drawable icon = launch != null && launch.getComponent() != null ? pm.getActivityIcon(launch.getComponent()) : null;
            if (icon != null && icon.getIntrinsicHeight() > 0 && icon.getIntrinsicWidth() >= 1.5f * icon.getIntrinsicHeight()) return icon;
            return null;
        } catch (PackageManager.NameNotFoundException | RuntimeException e) {
            return null;
        }
    }

    /** The background at (x, y): the patch spanning the four smoothed edge profiles (gradients are fine). */
    private static void background(float[] bg, int x, int y, int w, int h, float[][] top, float[][] bottom,
                                   float[][] left, float[][] right) {
        float u = (float) x / (w - 1), v = (float) y / (h - 1);
        float[] p00 = top[0], p10 = top[w - 1], p01 = bottom[0], p11 = bottom[w - 1];
        for (int i = 0; i < 3; i++) {
            bg[i] = (1 - v) * top[x][i] + v * bottom[x][i] + (1 - u) * left[y][i] + u * right[y][i]
                    - ((1 - u) * (1 - v) * p00[i] + u * (1 - v) * p10[i] + (1 - u) * v * p01[i] + u * v * p11[i]);
        }
    }

    /** Color distance (0 to 1, RMS of the channels) between a pixel and the background. */
    private static float distance(int p, float[] bg) {
        float r = ((p >> 16) & 255) / 255f - bg[0], g = ((p >> 8) & 255) / 255f - bg[1], b = (p & 255) / 255f - bg[2];
        return (float) Math.sqrt((r * r + g * g + b * b) / 3);
    }

    /** Largest value within r in one direction. */
    private static void maxFilter(float[] in, float[] out, int w, int h, int r, boolean horizontal) {
        int n = horizontal ? w : h, lines = horizontal ? h : w, step = horizontal ? 1 : w, lineStep = horizontal ? w : 1;
        for (int line = 0; line < lines; line++) {
            int base = line * lineStep;
            for (int i = 0; i < n; i++) {
                float m = 0;
                for (int j = Math.max(0, i - r); j <= Math.min(n - 1, i + r); j++) m = Math.max(m, in[base + j * step]);
                out[base + i * step] = m;
            }
        }
    }

    /** Closed holes inside colored shapes (the play triangle) turn white; the ones in letters don't. */
    private static void fillHoles(int[] px, int w, int h) {
        byte[] mark = new byte[w * h];   // 1 = outside (reached from the border), 2 = hole already visited
        int[] queue = new int[w * h];
        int head = 0, tail = 0;
        for (int x = 0; x < w; x++) {
            for (int y : new int[] {0, h - 1}) {
                int i = y * w + x;
                if (mark[i] == 0 && (px[i] >>> 24) < 128) { mark[i] = 1; queue[tail++] = i; }
            }
        }
        for (int y = 0; y < h; y++) {
            for (int x : new int[] {0, w - 1}) {
                int i = y * w + x;
                if (mark[i] == 0 && (px[i] >>> 24) < 128) { mark[i] = 1; queue[tail++] = i; }
            }
        }
        while (head < tail) {
            int i = queue[head++], x = i % w, y = i / w;
            int[] next = {x > 0 ? i - 1 : -1, x < w - 1 ? i + 1 : -1, y > 0 ? i - w : -1, y < h - 1 ? i + w : -1};
            for (int n : next) {
                if (n >= 0 && mark[n] == 0 && (px[n] >>> 24) < 128) { mark[n] = 1; queue[tail++] = n; }
            }
        }
        for (int start = 0; start < w * h; start++) {
            if (mark[start] != 0 || (px[start] >>> 24) >= 128) continue;
            head = 0;
            tail = 0;
            queue[tail++] = start;
            mark[start] = 2;
            float satSum = 0;
            int border = 0;
            while (head < tail) {
                int i = queue[head++], x = i % w, y = i / w;
                int[] next = {x > 0 ? i - 1 : -1, x < w - 1 ? i + 1 : -1, y > 0 ? i - w : -1, y < h - 1 ? i + w : -1};
                for (int n : next) {
                    if (n < 0) continue;
                    if ((px[n] >>> 24) >= 128) {
                        float[] c = {((px[n] >> 16) & 255) / 255f, ((px[n] >> 8) & 255) / 255f, (px[n] & 255) / 255f};
                        satSum += sat(c);
                        border++;
                    } else if (mark[n] == 0) {
                        mark[n] = 2;
                        queue[tail++] = n;
                    }
                }
            }
            if (border > 0 && satSum / border > 0.45f && tail < w * h / 20) {
                for (int k = 0; k < tail; k++) px[queue[k]] = 0xFFFFFFFF;
            }
        }
    }

    private static Bitmap trimLogo(Bitmap b) {
        Bitmap t = trim(b);
        int pad = Math.max(2, Math.round(Math.max(t.getWidth(), t.getHeight()) * 0.02f));
        Bitmap out = Bitmap.createBitmap(t.getWidth() + 2 * pad, t.getHeight() + 2 * pad, Bitmap.Config.ARGB_8888);
        new Canvas(out).drawBitmap(t, pad, pad, null);
        return out;
    }

    private static void add(float[] acc, int p, float k) {
        acc[0] += ((p >> 16) & 255) / 255f * k;
        acc[1] += ((p >> 8) & 255) / 255f * k;
        acc[2] += (p & 255) / 255f * k;
    }

    /** Moving average (odd window) on each channel of the profile. */
    private static void smooth(float[][] profile, int window) {
        int n = profile.length, r = window / 2;
        float[][] copy = new float[n][];
        for (int i = 0; i < n; i++) copy[i] = profile[i].clone();
        for (int i = 0; i < n; i++) {
            float[] sum = new float[3];
            int count = 0;
            for (int j = Math.max(0, i - r); j <= Math.min(n - 1, i + r); j++) {
                for (int k = 0; k < 3; k++) sum[k] += copy[j][k];
                count++;
            }
            for (int k = 0; k < 3; k++) profile[i][k] = sum[k] / count;
        }
    }

    private static float lum(float[] c) {
        return 0.2126f * c[0] + 0.7152f * c[1] + 0.0722f * c[2];
    }

    private static float sat(float[] c) {
        float max = Math.max(c[0], Math.max(c[1], c[2])), min = Math.min(c[0], Math.min(c[1], c[2]));
        return max <= 0 ? 0 : (max - min) / max;
    }

    /** The local background color (gradients included), vivid and bright: the logo stands out on the dark card. */
    private static void vivid(float[] bg, float[] out) {
        float[] hsv = new float[3];
        android.graphics.Color.RGBToHSV(Math.round(bg[0] * 255), Math.round(bg[1] * 255), Math.round(bg[2] * 255), hsv);
        hsv[1] = Math.max(hsv[1], 0.55f);
        hsv[2] = 1f;
        int c = android.graphics.Color.HSVToColor(hsv);
        out[0] = ((c >> 16) & 255) / 255f;
        out[1] = ((c >> 8) & 255) / 255f;
        out[2] = (c & 255) / 255f;
    }

    private static float smoothstep(float e0, float e1, float x) {
        float t = clamp((x - e0) / (e1 - e0));
        return t * t * (3 - 2 * t);
    }

    private static float clamp(float v) {
        return Math.max(0, Math.min(1, v));
    }

    // MARK: - Cards

    /** Apps whose card is a picture of your own, app/assets/tiles/<name>.png: package → file name. */
    private static final Map<String, String> OWN_TILES = new HashMap<>();
    private static final Map<String, String> OWN_TILE_LABELS = new HashMap<>();
    static {
        OWN_TILES.put("com.android.vending", "play-store");
        OWN_TILES.put("org.jellyfin.androidtv", "jellyfin");
        OWN_TILES.put("org.jellyfin.mobile", "jellyfin");
        OWN_TILES.put("com.plexapp.android", "plex");
        OWN_TILES.put("com.plexapp.mediaserver.smb", "plex");   // Plex Media Server for Android (Shield)
        OWN_TILES.put("com.spotify.tv.android", "spotify");
        OWN_TILES.put("com.spotify.music", "spotify");
        OWN_TILES.put("tv.twitch.android.app", "twitch");
        OWN_TILES.put("tv.twitch.android.viewer", "twitch");
        OWN_TILES.put("org.videolan.vlc", "vlc");
        String[][] more = {
            {"adguard", "com.adguard.android", "com.adguard.android.contentblocker"},
            {"chrome", "com.android.chrome", "com.chrome.beta", "com.google.android.apps.chrome"},
            {"crunchyroll", "com.crunchyroll.crunchyroid", "com.crunchyroll.crunchyrollmobile"},
            {"disney-plus", "com.disney.disneyplus"},
            {"emby", "tv.emby.embyatv", "com.mb.android"},
            {"fcast", "org.fcast.android.receiver", "org.fcast.android.sender"},
            {"hbo-max", "com.wbd.stream", "com.hbo.hbonow", "com.hbo.hbomax"},
            {"kodi", "org.xbmc.kodi"},
            {"nord-vpn", "com.nordvpn.android"},
            {"nvidia", "com.nvidia.tegrazone3", "com.nvidia.geforcenow"},
            {"paramount", "com.cbs.ott", "com.cbs.app"},
            {"playstation", "com.playstation.remoteplay", "com.scee.psxandroid"},
            {"sky-showtime", "com.skyshowtime.skyshowtime.androidtv", "com.skyshowtime.skyshowtime"},
            {"sling", "com.sling"},
            {"steam", "com.valvesoftware.steamlink", "com.valvesoftware.android.steam.community"},
            {"stremio", "com.stremio.one", "com.stremio.tv"},
            {"tf1-plus", "fr.tf1.mytf1", "com.tf1.tf1plus"},
            {"youtube-kids", "com.google.android.youtube.tvkids", "com.google.android.apps.youtube.kids"},
            {"youtube-music", "com.google.android.youtube.tvmusic", "com.google.android.apps.youtube.music"},
        };
        for (String[] row : more) for (int i = 1; i < row.length; i++) OWN_TILES.put(row[i], row[0]);
        // Apps whose package isn't known here: matched by the name the TV shows for them.
        OWN_TILE_LABELS.put("nuvio", "nuvio");
        OWN_TILE_LABELS.put("disney+", "disney-plus");
        OWN_TILE_LABELS.put("fcast", "fcast");
        OWN_TILE_LABELS.put("fcast receiver", "fcast");
        OWN_TILE_LABELS.put("tf1+", "tf1-plus");
        OWN_TILE_LABELS.put("tf1 +", "tf1-plus");
        OWN_TILE_LABELS.put("skyshowtime", "sky-showtime");
        OWN_TILE_LABELS.put("sky showtime", "sky-showtime");
        OWN_TILE_LABELS.put("max", "hbo-max");
        OWN_TILE_LABELS.put("hbo max", "hbo-max");
        OWN_TILE_LABELS.put("emby", "emby");
        OWN_TILE_LABELS.put("kodi", "kodi");
        OWN_TILE_LABELS.put("stremio", "stremio");
    }

    private static Set<String> tileFiles;

    /** The names of the pictures in app/assets/tiles (without ".png"), read once. */
    private static synchronized Set<String> tileFiles(Context c) {
        if (tileFiles == null) {
            Set<String> names = new HashSet<>();
            try {
                String[] list = c.getAssets().list("tiles");
                if (list != null) for (String f : list) if (f.endsWith(".png")) names.add(f.substring(0, f.length() - 4));
            } catch (java.io.IOException | RuntimeException e) {
                // no folder: no pictures
            }
            tileFiles = names;
        }
        return tileFiles;
    }

    /** "Disney+" → "disney-plus", "Sky Showtime" → "sky-showtime": the file name an app's name stands for. */
    static String tileSlug(String label) {
        String s = label.trim().toLowerCase(Locale.ROOT).replace("+", " plus ").replaceAll("[^a-z0-9]+", "-");
        return s.replaceAll("^-+|-+$", "");
    }

    /**
     * The picture for this package: the lists above, else a file named after the package (tiles/com.foo.bar.png), else
     * one named after the app's name (tiles/disney-plus.png): dropping a new picture in the folder is all it takes.
     */
    private static String ownTileName(Context c, String pkg) {
        if (pkg == null) return null;
        String name = OWN_TILES.get(pkg);
        if (name != null) return name;
        Set<String> files = tileFiles(c);
        if (files.contains(pkg)) return pkg;
        try {
            PackageManager pm = c.getPackageManager();
            CharSequence label = pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0));
            if (label == null) return null;
            String byLabel = OWN_TILE_LABELS.get(label.toString().trim().toLowerCase(Locale.ROOT));
            if (byLabel != null) return byLabel;
            String slug = tileSlug(label.toString());
            return !slug.isEmpty() && files.contains(slug) ? slug : null;
        } catch (PackageManager.NameNotFoundException | RuntimeException e) {
            return null;
        }
    }

    /** A card picture of your own: app/assets/tiles/<name>.png, 16:9, scaled to the card. Null when it isn't there. */
    private static Bitmap assetTile(Context c, String name) {
        return assetTile(c, name, TILE_H);
    }

    private static Bitmap assetTile(Context c, String name, int height) {
        try (java.io.InputStream in = c.getAssets().open("tiles/" + name + ".png")) {
            Bitmap src = android.graphics.BitmapFactory.decodeStream(in);
            if (src == null) return null;
            // Keeps the picture's own shape (the dock's icons are 251:150, a little narrower than 16:9): the card crops, never stretches.
            int h = Math.min(height, src.getHeight());   // never enlarged
            int w = Math.max(1, Math.round(h * (float) src.getWidth() / src.getHeight()));
            Bitmap b = h == src.getHeight() ? src : Ui.downscale(src, w, h);
            if (b != src) src.recycle();
            b.setHasMipMap(true);
            return b;
        } catch (java.io.IOException | RuntimeException e) {
            return null;
        }
    }

    private static synchronized Bitmap appTile(Context c, String key, String pkg, int brand) {
        String cacheKey = key != null ? key : pkg;
        if (TILES.containsKey(cacheKey)) return TILES.get(cacheKey);
        String ownName = ownTileName(c, pkg);   // your own picture for this app, when app/assets/tiles/<name>.png is there
        if (ownName != null) {
            Bitmap own = assetTile(c, ownName);
            if (own != null) {
                TILES.put(cacheKey, own);
                return own;
            }
        }
        Bitmap logo = key == null ? null : ownLogo(c, key);
        Bitmap tile = logo != null ? logoTile(logo, brand) : bannerTile(c, pkg);
        if (tile == null) tile = iconTile(c, pkg);
        tile.setHasMipMap(true);
        TILES.put(cacheKey, tile);
        return tile;
    }

    /** The app's official TV art (the Android TV banner), at the highest density the app has. */
    private static Bitmap bannerTile(Context c, String pkg) {
        return bannerTile(c, pkg, TILE_W, TILE_H);
    }

    private static Bitmap bannerTile(Context c, String pkg, int tileW, int tileH) {
        PackageManager pm = c.getPackageManager();
        Drawable d = null;
        try {
            Intent launch = launchIntent(pm, pkg);
            if (launch != null && launch.getComponent() != null) {
                ActivityInfo ai = pm.getActivityInfo(launch.getComponent(), 0);
                int res = ai.getBannerResource();
                if (res != 0) d = pm.getResourcesForApplication(ai.applicationInfo).getDrawableForDensity(res, DisplayMetrics.DENSITY_XXXHIGH, null);
            }
            if (d == null) d = pm.getApplicationBanner(pkg);
        } catch (PackageManager.NameNotFoundException | RuntimeException ignored) {
        }
        if (d == null) return null;
        float k = detail(d, tileW, tileH);
        int w = Math.round(tileW * k), h = Math.round(tileH * k);
        Bitmap b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(b);
        canvas.drawColor(0xFF15161C);   // banners with transparency sit on a dark background
        d.setBounds(0, 0, w, h);
        d.draw(canvas);
        return shrink(b, tileW, tileH);
    }

    /** No banner: the app's icon (in its proper shape, with some margin) on a dark card. */
    private static Bitmap iconTile(Context c, String pkg) {
        return iconTile(c, pkg, TILE_W, TILE_H);
    }

    private static Bitmap iconTile(Context c, String pkg, int tileW, int tileH) {
        Drawable icon = null;
        try {
            PackageManager pm = c.getPackageManager();
            ApplicationInfo ai = pm.getApplicationInfo(pkg, 0);
            if (ai.icon != 0) {
                try {
                    icon = pm.getResourcesForApplication(ai).getDrawableForDensity(ai.icon, DisplayMetrics.DENSITY_XXXHIGH, null);
                } catch (PackageManager.NameNotFoundException | RuntimeException ignored) {
                }
            }
            if (icon == null) icon = pm.getApplicationIcon(ai);
        } catch (PackageManager.NameNotFoundException ignored) {
        }
        if (icon == null) return darkTile(tileW, tileH);
        boolean adaptive = icon instanceof AdaptiveIconDrawable;
        // Drawn at the icon's own resolution (the whole tile, so the squircle's edge is smooth too), then filtered down.
        float drawn = tileH * (adaptive ? 0.56f * 1.5f : 0.46f);
        float k = detail(icon, drawn, drawn);
        int tw = Math.round(tileW * k), th = Math.round(tileH * k);
        Bitmap b = darkTile(tw, th);
        Canvas canvas = new Canvas(b);
        int size = Math.round(th * 0.56f);
        float left = (tw - size) / 2f, top = (th - size) / 2f;
        if (adaptive) {
            // Adaptive icon: the layers in a squircle, like an Apple icon. Drawn apart, then filling an anti-aliased
            // rounded rectangle (clipPath leaves stair-stepped corners).
            AdaptiveIconDrawable a = (AdaptiveIconDrawable) icon;
            Bitmap layers = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
            Canvas lc = new Canvas(layers);
            int pad = size / 4;
            for (Drawable layer : new Drawable[] {a.getBackground(), a.getForeground()}) {
                if (layer == null) continue;
                layer.setBounds(-pad, -pad, size + pad, size + pad);
                layer.draw(lc);
            }
            int x = Math.round(left), y = Math.round(top);
            BitmapShader shader = new BitmapShader(layers, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
            Matrix m = new Matrix();
            m.setTranslate(x, y);
            shader.setLocalMatrix(m);
            Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
            p.setShader(shader);
            canvas.drawRoundRect(x, y, x + size, y + size, size * 0.2237f, size * 0.2237f, p);
        } else {
            // Legacy icon (a free-form drawing with transparency): smaller, no frame.
            int s = Math.round(th * 0.46f);
            icon.setBounds((tw - s) / 2, (th - s) / 2, (tw + s) / 2, (th + s) / 2);
            icon.draw(canvas);
        }
        return shrink(b, tileW, tileH);
    }

    /**
     * How much bigger than w × h to draw d so it's near its own resolution (vectors: 2×), at most 2×: after an update
     * every tile is made again, some on the UI thread.
     */
    private static float detail(Drawable d, float w, float h) {
        int iw = d.getIntrinsicWidth(), ih = d.getIntrinsicHeight();
        float k = iw > 0 && ih > 0 ? Math.max(iw / w, ih / h) : 2f;
        return Math.max(1f, Math.min(2f, k));
    }

    /** Filtered down to w × h (Ui.downscale); the big one is recycled. */
    private static Bitmap shrink(Bitmap big, int w, int h) {
        Bitmap out = Ui.downscale(big, w, h);
        if (out != big) big.recycle();
        return out;
    }

    /** Settings and the like: the icon in white on a dark card. */
    private static synchronized Bitmap symbolTile(Context c, String key, String symbol) {
        if (TILES.containsKey(key)) return TILES.get(key);
        Bitmap b = darkTile(TILE_W, TILE_H);
        Symbols.warm(c, symbol, TILE_H * 0.36f);
        Symbols.draw(c, new Canvas(b), symbol, TILE_W / 2f, TILE_H / 2f, TILE_H * 0.36f, 0xF2FFFFFF);
        b.setHasMipMap(true);
        TILES.put(key, b);
        return b;
    }

    /**
     * An input on the shelf: its icon in white with its name under it, on a dark card. The shelf writes no names, and
     * two ports' plugs would look the same. Made again when the icon or the name changes (a console that was turned
     * on gives the port its name), one card per input.
     */
    private static synchronized Bitmap inputTile(Context c, Item it) {
        String label = it.label == null ? "" : it.label, drawn = it.symbol + "\n" + label;
        Bitmap cached = INPUT_TILES.get(it.key);
        if (cached != null && drawn.equals(INPUT_DRAWN.get(it.key))) return cached;
        Bitmap b = darkTile(TILE_W, TILE_H);
        Canvas canvas = new Canvas(b);
        float size = TILE_H * 0.3f;
        Symbols.warm(c, it.symbol, size);
        Symbols.draw(c, canvas, it.symbol, TILE_W / 2f, TILE_H * 0.37f, size, 0xF2FFFFFF);
        TextPaint name = new TextPaint(Ui.text(Ui.medium, 40, 0xF2FFFFFF));
        name.setTextAlign(Paint.Align.CENTER);
        // A long name (an input renamed in the TV's settings) shrinks a little before it gets cut, as in the drawer.
        float room = TILE_W - 48, wide = name.measureText(label);
        if (wide > room) name.setTextSize(Math.max(30, 40 * room / wide));
        canvas.drawText(TextUtils.ellipsize(label, name, room, TextUtils.TruncateAt.END).toString(), TILE_W / 2f, TILE_H * 0.8f, name);
        b.setHasMipMap(true);
        INPUT_TILES.put(it.key, b);
        INPUT_DRAWN.put(it.key, drawn);
        return b;
    }

    /** TizenTube, the YouTube client: shown as YouTube, on a white card with its own logo, as on Apple TV. */
    static boolean isTizenTube(String label) {
        return label != null && label.replaceAll("[^A-Za-z0-9]", "").toLowerCase(Locale.ROOT).startsWith("tizentube");   // also "TizenTube Cobalt"
    }

    /** IPTV's card: app/assets/tiles/iptv-tv.png, else its icon on a dark card like an input's. */
    private static Bitmap iptvTile(Context c, Item it) {
        Bitmap own = assetTile(c, "iptv-tv");
        return own != null ? own : inputTile(c, it);
    }

    /** TizenTube's card: your own tiles/youtube.png (even where YouTube isn't installed), else YouTube's banner. */
    private static Bitmap youtubeTile(Context c, String own) {
        Bitmap mine = assetTile(c, "youtube");
        return mine != null ? mine : appTile(c, null, youtubePackage(c, own), 0);
    }

    /** The banner TizenTube wears: YouTube's own, where YouTube is installed (else its own). */
    private static String youtubePackage(Context c, String own) {
        for (String[] d : SHELF) {
            if (d[0].equals("youtube") && launchIntent(c.getPackageManager(), d[2]) != null) return d[2];
        }
        return own;
    }

    /**
     * The card of Recent Apps, which is drawn about 670 px wide: the same art as the shelf and All Apps (your own
     * pictures, TV Settings, YouTube for TizenTube), but made twice as big so it isn't enlarged and blurred. Not kept:
     * the cards live only while Recent Apps is open.
     */
    static Bitmap recentTile(Context c, String pkg, String label) {
        int h = Ui.LEGACY ? TILE_H : TILE_H * 2, w = Ui.LEGACY ? TILE_W : TILE_W * 2;
        if (isSettingsApp(c, pkg)) {
            Bitmap own = assetTile(c, "settings", h);
            return own != null ? own : tvSettingsTile(c);
        }
        if (isTizenTube(label)) {
            Bitmap mine = assetTile(c, "youtube", h);
            if (mine != null) return mine;
            pkg = youtubePackage(c, pkg);
        }
        String ownName = ownTileName(c, pkg);
        if (ownName != null) {
            Bitmap own = assetTile(c, ownName, h);
            if (own != null) return own;
        }
        Bitmap tile = bannerTile(c, pkg, w, h);
        return tile != null ? tile : iconTile(c, pkg, w, h);
    }

    private static Bitmap weatherTile;

    /** Weather: a sky-blue card with a sun behind a white cloud. Drawn once, in the card's 16:9. */
    private static synchronized Bitmap weatherTile(Context c) {
        if (weatherTile != null) return weatherTile;
        Bitmap own = assetTile(c, "weather");   // app/assets/tiles/weather.png, when it's there: change it as you like
        if (own != null) return weatherTile = own;
        Bitmap b = Bitmap.createBitmap(TILE_W, TILE_H, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(b);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setShader(new LinearGradient(0, 0, 0, TILE_H, 0xFF4BA6F5, 0xFF2A63D6, Shader.TileMode.CLAMP));
        canvas.drawRect(0, 0, TILE_W, TILE_H, p);
        float u = TILE_H, cx = TILE_W / 2f, cy = TILE_H / 2f;
        float sx = cx - 0.27f * u, sy = cy - 0.12f * u, sr = 0.24f * u;
        p.setShader(new RadialGradient(sx, sy, sr * 2.1f, 0x55FFE27A, 0x00FFE27A, Shader.TileMode.CLAMP));
        canvas.drawCircle(sx, sy, sr * 2.1f, p);                      // its glow
        p.setShader(new LinearGradient(0, sy - sr, 0, sy + sr, 0xFFFFE066, 0xFFFFB02E, Shader.TileMode.CLAMP));
        canvas.drawCircle(sx, sy, sr, p);
        p.setShader(null);
        float[][] puffs = {{-0.12f, 0.06f, 0.19f}, {0.16f, -0.03f, 0.26f}, {0.39f, 0.10f, 0.17f}};
        for (int pass = 0; pass < 2; pass++) {   // a soft shadow under the cloud, then the cloud
            p.setColor(pass == 0 ? 0x2A0B2E7A : 0xFFFFFFFF);
            float dy = pass == 0 ? 0.035f * u : 0;
            canvas.drawRoundRect(cx - 0.36f * u, cy + 0.04f * u + dy, cx + 0.56f * u, cy + 0.30f * u + dy, 0.13f * u, 0.13f * u, p);
            for (float[] puff : puffs) canvas.drawCircle(cx + puff[0] * u, cy + puff[1] * u + dy, puff[2] * u, p);
        }
        b.setHasMipMap(true);
        weatherTile = b;
        return b;
    }

    private static Bitmap tvSettingsTile;

    /**
     * TV Settings: a gear card like Apple TV's Preferences (after marcreichel/apple-tv, MIT): a light gray gradient, a
     * dark disc, a ring with three spokes and a smaller ring inside. Drawn once; sizes follow the card's height.
     */
    private static synchronized Bitmap tvSettingsTile(Context c) {
        if (tvSettingsTile != null) return tvSettingsTile;
        Bitmap own = assetTile(c, "settings");   // your own picture, app/assets/tiles/settings.png
        if (own != null) return tvSettingsTile = own;
        Bitmap b = Bitmap.createBitmap(TILE_W, TILE_H, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(b);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setShader(new LinearGradient(0, 0, 0, TILE_H, 0xFFCCCCCC, 0xFF888888, Shader.TileMode.CLAMP));
        canvas.drawRect(0, 0, TILE_W, TILE_H, p);
        p.setShader(null);
        float cx = TILE_W / 2f, cy = TILE_H / 2f, em = TILE_H * 0.49f, line = 0.1f * em;
        final int dark = 0xFF555656, light = 0xFFB4B6B8;
        p.setColor(dark);
        canvas.drawCircle(cx, cy, 0.75f * em, p);                    // the disc
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(line);
        p.setColor(light);
        canvas.drawCircle(cx, cy, 0.625f * em - line / 2, p);       // the ring
        canvas.drawCircle(cx, cy, 0.4f * em - line / 2, p);         // the smaller one inside
        p.setStyle(Paint.Style.FILL);
        float spoke = 0.075f * em, length = 0.575f * em;
        for (int angle = 0; angle > -360; angle -= 120) {            // three spokes, 120° apart
            canvas.save();
            canvas.rotate(angle, cx, cy);
            canvas.drawRect(cx, cy - spoke / 2, cx + length, cy + spoke / 2, p);
            canvas.restore();
        }
        p.setColor(dark);
        canvas.drawCircle(cx, cy, 0.025f * em, p);                   // the hub
        b.setHasMipMap(true);
        tvSettingsTile = b;
        return b;
    }

    /** The official logo (no background) on dark glass with a faint brand tint coming from below. */
    private static Bitmap logoTile(Bitmap logo, int brand) {
        Bitmap b = darkTile(TILE_W, TILE_H);
        Canvas canvas = new Canvas(b);
        Paint glow = new Paint();
        glow.setShader(new RadialGradient(TILE_W / 2f, TILE_H * 1.15f, TILE_W * 0.75f, Ui.alpha(brand, 0.38f), 0x00000000, Shader.TileMode.CLAMP));
        canvas.drawRect(0, 0, TILE_W, TILE_H, glow);
        boolean wide = logo.getWidth() > logo.getHeight() * 1.35f;
        float maxW = TILE_W * (wide ? 0.62f : 0.4f), maxH = TILE_H * (wide ? 0.42f : 0.56f);
        float scale = Math.min(maxW / logo.getWidth(), maxH / logo.getHeight());
        // Filtered down to the exact size first, then drawn pixel for pixel.
        Bitmap small = Ui.downscale(logo, Math.round(logo.getWidth() * scale), Math.round(logo.getHeight() * scale));
        canvas.drawBitmap(small, Math.round((TILE_W - small.getWidth()) / 2f), Math.round((TILE_H - small.getHeight()) / 2f),
                new Paint(Paint.FILTER_BITMAP_FLAG));
        if (small != logo) small.recycle();
        return b;
    }

    private static Bitmap darkTile(int w, int h) {
        Bitmap b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Paint bg = new Paint();
        bg.setShader(new LinearGradient(0, 0, 0, h, 0xFF2B2E3A, 0xFF17191F, Shader.TileMode.CLAMP));
        new Canvas(b).drawRect(0, 0, w, h, bg);
        return b;
    }

    /** Official logo (tools/logos.py): trims the transparent margins and scales it down to at most 512 px. */
    /** The bundled logo, read once per process: reading it again on every load made a new image and filled caches. */
    private static Bitmap ownLogoCached(Context c, String key) {
        synchronized (LOGOS) {
            if (LOGOS.containsKey("own:" + key)) return LOGOS.get("own:" + key);
        }
        Bitmap b = ownLogo(c, key);
        synchronized (LOGOS) {
            LOGOS.put("own:" + key, b);
        }
        return b;
    }

    private static Bitmap ownLogo(Context c, String key) {
        try {
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            try (InputStream in = c.getAssets().open("logos/" + key + ".png")) {
                BitmapFactory.decodeStream(in, null, bounds);
            }
            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inSampleSize = 1;
            int largest = Math.max(bounds.outWidth, bounds.outHeight);
            while (largest / (opts.inSampleSize * 2) >= 640) opts.inSampleSize *= 2;
            Bitmap b;
            try (InputStream in = c.getAssets().open("logos/" + key + ".png")) {
                b = BitmapFactory.decodeStream(in, null, opts);
            }
            if (b == null) return null;
            b = trim(b);
            float scale = Math.min(1f, 512f / Math.max(b.getWidth(), b.getHeight()));
            if (scale < 1f) b = Bitmap.createScaledBitmap(b, Math.max(1, Math.round(b.getWidth() * scale)), Math.max(1, Math.round(b.getHeight() * scale)), true);
            return b;
        } catch (IOException e) {
            return null;
        }
    }

    private static Bitmap trim(Bitmap b) {
        int w = b.getWidth(), h = b.getHeight();
        int[] row = new int[w];
        int top = h, bottom = -1, left = w, right = -1;
        for (int y = 0; y < h; y++) {
            b.getPixels(row, 0, w, 0, y, w, 1);
            for (int x = 0; x < w; x++) {
                if ((row[x] >>> 24) > 10) {
                    if (y < top) top = y;
                    bottom = y;
                    if (x < left) left = x;
                    if (x > right) right = x;
                }
            }
        }
        if (bottom < 0) return b;
        return Bitmap.createBitmap(b, left, top, right - left + 1, bottom - top + 1);
    }
}
