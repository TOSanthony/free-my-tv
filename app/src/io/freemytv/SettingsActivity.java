package io.freemytv;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Bitmap;
import android.graphics.BlurMaskFilter;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.InputType;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.text.TextUtils;
import android.view.Choreographer;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityNodeProvider;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.net.InetAddress;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * tvOS's settings (the app's icon, "All Apps", or the gear on the home screen), in the style of Apple TV's
 * settings: the big symbol and title on the left, the list on the right with the focused row in white. "Home screen"
 * opens the tvOS / Original choice (with a check on the current one); the switch runs in the main process
 * (HomeMode) and this screen only asks for it and follows the state file.
 */
public class SettingsActivity extends Activity {
    /**
     * Opens these settings on Fire TV: the app's icon and Launcher Manager start the home screen there, so only this
     * extra (the gear on the home screen) keeps the settings themselves open.
     */
    static final String EXTRA_SETTINGS = "io.freemytv.SETTINGS";

    private SettingsView view;
    private DreamView preview;   // "Screensaver": the screensaver right here, without changing the system setting

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (openFireHome(getIntent())) return;
        Watchdog.install(this);
        Updates.schedule(this);   // the week's update check, once (a fresh install has had no boot or update yet)
        Ui.init(this);
        SleepTimer.listen(this);   // :home may start here, from the launcher icon
        SleepTimer.check(this);
        view = new SettingsView(this);
        setContentView(view);
    }

    /**
     * Fire TV: Amazon keeps the Home button, so the app's icon and Launcher Manager open the home screen
     * (FireHomeActivity) directly. Launcher Manager may start this activity by name, without a launcher category, so
     * every launch goes to the home screen unless it comes from our gear (EXTRA_SETTINGS) or asks for the preview.
     */
    private boolean openFireHome(Intent intent) {
        if (!HomeMode.AMAZON || intent == null) return false;
        if (intent.getBooleanExtra("screensaver", false) || intent.getBooleanExtra(EXTRA_SETTINGS, false)) return false;
        startActivity(new Intent(this, FireHomeActivity.class));
        finish();
        return true;
    }

    /** The CVTE sources arriving (#577), told on the read's thread: judge the rows again and draw them. */
    private final Runnable cvteArrived = () -> { if (view != null) view.post(view::sourcesArrived); };

    @Override protected void onResume() {
        super.onResume();
        if (view == null) return;
        view.resume();
        HomeApps.whenCvteArrives(cvteArrived);
        // From ADB: am start -n io.freemytv/.SettingsActivity --ez screensaver true (straight to the preview).
        if (preview == null && getIntent().getBooleanExtra("screensaver", false)) {
            getIntent().removeExtra("screensaver");
            view.pause();
            showPreview();
        }
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        if (openFireHome(intent)) return;
        setIntent(intent);
    }

    @Override protected void onPause() {
        HomeApps.forgetCvteArrives(cvteArrived);
        closePreview();     // before pausing the view: closing the preview resumes it (view.resume)
        if (view != null) view.pause();
        super.onPause();
    }

    @Override protected void onDestroy() {
        if (view != null) view.stopKeyPage();
        super.onDestroy();
    }

    @Override public boolean dispatchKeyEvent(KeyEvent event) {
        if (preview != null) {
            // Like the real screensaver: arrows, OK or Back close it (other keys go on to the system); with Watch from the
            // screensaver on, OK opens the title first.
            switch (event.getKeyCode()) {
                case KeyEvent.KEYCODE_DPAD_UP:
                case KeyEvent.KEYCODE_DPAD_DOWN:
                case KeyEvent.KEYCODE_DPAD_LEFT:
                case KeyEvent.KEYCODE_DPAD_RIGHT:
                case KeyEvent.KEYCODE_DPAD_CENTER:
                case KeyEvent.KEYCODE_ENTER:
                case KeyEvent.KEYCODE_BACK:
                    if (event.getAction() == KeyEvent.ACTION_UP) {
                        boolean ok = event.getKeyCode() == KeyEvent.KEYCODE_DPAD_CENTER || event.getKeyCode() == KeyEvent.KEYCODE_ENTER;
                        if (ok && Prefs.saverWatch()) preview.watch();
                        closePreview();
                    }
                    return true;
                default:
                    return super.dispatchKeyEvent(event);
            }
        }
        if (view.onKey(event)) return true;
        return super.dispatchKeyEvent(event);
    }

    void showPreview() {
        preview = new DreamView(this);
        setContentView(preview);
        preview.start();
    }

    private void closePreview() {
        if (preview == null) return;
        preview.stop();
        preview = null;
        setContentView(view);
        view.resume();
    }

    static final class SettingsView extends View implements Choreographer.FrameCallback {
        private static final int MAIN = 0, HOME_CHOICE = 1, HOME_SETTINGS = 2, REMOTE_KEYS = 3, PICKER = 4, SHELF_EDIT = 5,
                POWER = 6, TMDB_KEY = 7, PICKS = 8, PICK_FROM = 9, WATCH_APPS = 10, IPTV_MENU = 11, IPTV_LIST = 12;
        private static final float LIST_ROW_H = 66, LIST_ROW_GAP = 14;
        private static final int PICK_VISIBLE = 9;
        private static final float LIST_X = 1060, LIST_R = 1820, LIST_TOP = 160, ROW_GAP = 8, CHOICE_H = 104;
        private static final int AMBER = 0xFFFFC266, INK = 0xFF1C1C1E;

        private final SettingsActivity activity;
        private final Scene scene = new Scene();
        private final Handler handler = new Handler(Looper.getMainLooper());
        private final Spring[] pop = new Spring[16];
        private final List<String> appPkgs = new ArrayList<>(), appLabels = new ArrayList<>();
        // The list picker (the app of a remote button): what it shows, which one is in use, where we are.
        private final List<String> pickLabels = new ArrayList<>();
        // The shelf editor (also the top buttons' one, with editingTop): what it can hold (selected ones first, in
        // order) and the selection.
        private final List<String[]> shelfRows = new ArrayList<>();
        private boolean someServicesOff;   // is a streaming service on the TV switched off in Picks from (counted when the screen opens)
        private final List<String[]> services = new ArrayList<>();   // {key, name} of the streaming services on the TV (Picks from)
        private final List<String> shelfOrder = new ArrayList<>();
        private boolean editingTop;
        private String swapKey;      // the shelf editor: the app picked to be replaced (shelf of six)
        private boolean needPick;    // OK on an app with a full shelf and nothing picked: the hint says what to do
        private boolean editingInputs;   // the editor edits the drawer's inputs instead of the shelf or top buttons
        /** The shelf editor's first row: the order set here or the last one opened first (Prefs.shelfRecent). */
        private static final String ORDER_ROW = "#order";
        private int pickFor, pickCurrent, pickScroll;   // pickFor: the remote button (index + 1)
        private float touchX, touchY;
        private static final int PICK_CITY = 0, PICK_LANGUAGE = -1, PICK_SLEEP = -2, PICK_PLACE = -3, PICK_PHOTOS = -4,
                PICK_ALBUM = -5, PICK_YOUTUBE = -6, PICK_LIVE = -7;
        /**
         * The pickers from PICK_SLEEP down (Sleep Timer's, then My Photos' with Immich): their choices as {value, name},
         * and the value now.
         */
        private final List<String[]> choices = new ArrayList<>();
        private String choiceNow = "";
        private final List<String[]> cities = new ArrayList<>();
        private String cityStatus = "";
        private JSONObject updates = new JSONObject();   // Updates' file (the main process writes it), read in poll
        private long checkAskedAt, installAskedAt;       // OK on Updates, on the wall clock as the file's "at"
        private String installed = "";                   // this app's version (an update starts a new process)
        // TMDB key: the page a phone opens (KeyPage), its QR code and what the screen says, all made when they change,
        // never while drawing.
        private KeyPage keyPage;
        private boolean keyWatchmode;   // the screen is the Watchmode key's, else TMDB's
        private Bitmap keyQr;
        private boolean keyChecking;
        private int[] keyRowIds = new int[0];
        private StaticLayout keyPurpose, keySteps, keyStatus;
        private String keyHelp;   // the purpose and the steps, for TalkBack
        private Paint keyHeading, keyUrl, qrPaint, qrSlot;
        // Continue Watching apps: {package, name}, null until the background scan is done; hidden items when opened.
        private List<String[]> watchApps;
        private int watchScan, watchHiddenCount;
        private final RectF tmp = new RectF(), rowRect = new RectF(), focusBox = new RectF();
        private JSONObject state = new JSONObject(), recs = new JSONObject();
        private boolean hasKey;
        private int screen = MAIN, focus;
        private boolean running, okDown, backDown, wasBusy, framePending;
        private String pollStamp = "";
        private StaticLayout errorLayout;   // the last error, wrapped (rebuilt only when it changes)
        private StaticLayout fireLayout;    // Fire TV: where to turn the service on (rebuilt with the size or language)
        private String fireShown;
        private Toast whyToast;   // why the focused option is unavailable
        private String[] whyRows;  // each row's reason, worked out once per screen (null: again on the next frame)
        private int whyScreen = -1, whyScroll = -1;
        private boolean whyDollar;
        private String liveButtonText;   // Home Settings > Live TV button's value (liveButtonValue)
        private int liveButtonAt;
        private int sleepLeft;     // the sleep timer's minutes left, read with the state, not on every frame
        private int whyState = -1;
        private String errorShown;
        private final Spoken spoken;
        private long startedAt, lastNanos, pendingAt, lastSky;
        // The aurora's own clock, which runs only in the frames drawn: it rests with the screen, and the next key or the
        // minute's redraw doesn't jump it ahead (at this speed, a minute moves it a whole noise cell).
        private float skySeconds;
        private long requestedAt;   // the switch asked for: its stamp, to tell whether its job ever started
        private boolean stalled;    // it didn't: a TV maker's background blocker (stalledText says what to do)
        private boolean homeTaken;  // tvOS mode, but Home opens a launcher they installed (read when Home Screen opens)
        private boolean fireService;   // Fire TV: RemoteKeyService is on, so Home brings tvOS back
        private final boolean phone;   // installed on a phone: the settings say where it goes (HomeMode.phone)
        private int w, h;
        private float k = 1;
        // Burn-in: where the text and rows are drawn this minute (BurnIn); the background stays.
        private int burnX, burnY;
        private Paint bgPaint, iconPaint, card, title, subtitle, version, rowLabel, rowValue, rowSub, header, cellLabel, cellValue, warn, spinner, white, shadow;
        private TextPaint notice, rowValueFit;

        private final Runnable poll = new Runnable() {
            @Override public void run() {
                if (!running) return;
                clampHomeScroll();
                state = HomeMode.state(getContext());
                checkDebugging();
                fireService = HomeMode.fireServiceOn(getContext());
                sleepLeft = SleepTimer.minutesLeft(getContext());
                if (screen == IPTV_LIST) loadIptv();   // its guide and its playlist change on their own
                hasKey = Recs.hasKey(getContext());
                recs = Recs.status(getContext());
                String updatesWas = updatesValue();
                updates = Updates.state(getContext());
                if (screen == HOME_SETTINGS && hs(pickScroll + focus) == updatesRow() && !updatesWas.equals(updatesValue())) {
                    spoken.focusMoved();   // TalkBack reads the Updates row's new value
                }
                boolean nowBusy = !busyText().isEmpty();
                if (nowBusy) {
                    pendingAt = 0;
                    stalled = false;
                } else if (pendingAt != 0 && SystemClock.uptimeMillis() - pendingAt >= 10_000) {
                    // Asked 10 s ago and its job never ran: say why, rather than quietly showing Original again (#364).
                    pendingAt = 0;
                    if (!ModeJob.started(getContext(), requestedAt)) {
                        stalled = true;
                        AppLog.w("the switch's job didn't start" + (RemoteKeys.TCL ? " (TCL's AUTO_START not allowed?)" : ""));
                        announceForAccessibility(stalledText());
                    }
                }
                // What can change the reasons away from a key: a switch (or the watchdog's revert), the overlay's and the
                // listener's checks, and on Home Settings the Dollar row coming or going with a price fetch (only there:
                // the other screens don't load HomeData for it).
                int whyNow = (freeActive() ? 1 : 0) | (Capabilities.refused(getContext(), Capabilities.OVERLAY) ? 2 : 0)
                        | (Capabilities.refused(getContext(), Capabilities.LISTENER) ? 4 : 0)
                        | (screen == HOME_SETTINGS && dollar() ? 8 : 0);
                if (whyNow != whyState) whyRows = null;
                whyState = whyNow;
                // A switch just ended: TalkBack reads how it went (the newest notice).
                JSONArray notices = state.optJSONArray("notices");
                if (wasBusy && !nowBusy && notices != null && notices.length() > 0) {
                    JSONObject newest = notices.optJSONObject(0);
                    if (newest != null) announceForAccessibility(newest.optString("text"));
                }
                wasBusy = nowBusy;
                // Redrawn only when something shown changed: also My Photos' count (Immich's arrive while it shows) and
                // the minute (the notices' "{n} min ago").
                String stamp = state.toString() + recs.toString() + updates.toString() + ":" + sleepLeft + ":" + whyNow
                        + ":" + hasKey + ":" + pendingAt + ":" + stalled + ":" + busy() + ":" + updatesValue()
                        + ":" + (Trakt.available() ? traktValue() : "") + ":" + (Plex.available() ? watchValue(Plex.PKG) : "")
                        + ":" + System.currentTimeMillis() / 60_000
                        + ":" + (screen == HOME_SETTINGS ? Photos.files(getContext()).size() : 0) + ":" + BurnIn.step() + ":" + fireService + ":" + iptv;
                if (!stamp.equals(pollStamp)) invalidate();
                pollStamp = stamp;
                handler.postDelayed(this, busy() || updating() ? 500 : 2000);
            }
        };

        SettingsView(SettingsActivity a) {
            super(a);
            activity = a;
            for (int i = 0; i < pop.length; i++) pop[i] = new Spring(0.28f, 0.85f, 0);
            Shaders.settings(scene.palette);
            scene.setMotion(0.5f, 0.2f);
            phone = HomeMode.phone(a);
            fireService = HomeMode.fireServiceOn(a);
            scene.applyPalette();
            setFocusable(true);
            setContentDescription("tvOS");
            installed = Updates.installedVersion(a);
            // TalkBack: one item per row, id = row + 1.
            spoken = new Spoken(this, new Spoken.Source() {
                @Override public void items(List<Integer> out) { for (int i = 1; i <= rowCount(); i++) out.add(i); }
                @Override public String text(int id) { return id >= 1 && id <= rowCount() ? rowText(id - 1) : ""; }
                @Override public boolean bounds(int id, Rect out) {
                    if (id < 1 || id > rowCount()) return false;
                    rowBox(id - 1).round(out);
                    return true;
                }
                @Override public int focused() { return focus + 1; }
                @Override public void focus(int id) {
                    if (screen == HOME_SETTINGS && full(hs(pickScroll + focus)) == TOP_ROW && id - 1 != focus) commitWatch();
                    focus = id - 1;
                    invalidate();
                }
                @Override public void click(int id) { activate(); }
            });
        }

        @Override public AccessibilityNodeProvider getAccessibilityNodeProvider() {
            return spoken;
        }

        /** A row as TalkBack reads it: its name and its value, as on screen, and why where it's unavailable. */
        private String rowText(int row) {
            String why = unavailable(row);
            return why == null ? rowValueText(row) : rowValueText(row) + ", " + Ui.tr("Unavailable") + ". " + why;
        }

        private String rowValueText(int row) {
            switch (screen) {
                case MAIN: {
                    row += pickScroll;
                    if (row == 0) {
                        String busyText = busyText();
                        String value = busy() ? (busyText.isEmpty() ? Ui.tr("Starting…") : busyText)
                                : freeActive() ? "tvOS" : Ui.tr("Original");
                        return Ui.trf("Home Screen, {mode}", "mode", value);
                    }
                    String[] names = {Ui.tr("Screensaver, preview"), Ui.tr("Display"), Ui.tr("Weather"),
                            Ui.tr("Content"), Ui.tr("General"), Ui.tr("Maintenance"),
                            Ui.tr("Shelf"), Ui.tr("Control Center"), Ui.tr("Inputs"), Ui.tr("Remote Buttons"),
                            Ui.tr("Sleep Timer"), Ui.tr("TV Settings")};
                    return row - 1 < names.length ? names[row - 1] : "";
                }
                case HOME_CHOICE: {
                    String name = row == 0 ? "tvOS, " + (Capabilities.screensaver(getContext()) && !HomeMode.AMAZON
                            ? Ui.tr("no ads, with the new screensaver") : Ui.tr("no ads"))
                            : "Original, " + Ui.tr("the TV's factory home screen");
                    boolean inUse = row == 0 ? freeActive() && !homeTaken : !freeActive();
                    return name + (inUse ? Ui.tr(". In use") : "") + ", " + Ui.trf("{i} of {n}", "i", row + 1, "n", 2);
                }
                case HOME_SETTINGS:
                case REMOTE_KEYS:
                case PICKS:
                case IPTV_MENU:
                case IPTV_LIST:
                case POWER: {
                    boolean keys = screen == REMOTE_KEYS;
                    String[] labels = listLabels(), values = listValues();
                    int at = keys ? row : pickScroll + row;
                    return at >= labels.length || at >= values.length ? "" : values[at].equals("›") ? labels[at] : labels[at] + ", " + values[at];   // "›" is only drawn
                }
                case PICKER: {
                    int at = pickScroll + row;
                    if (at >= pickLabels.size()) return "";
                    // "›" (Immich albums opens a list) is only drawn, as in Home Settings
                    return pickLabels.get(at).replace("›", "").trim() + (at == pickCurrent ? Ui.tr(", selected") : "")
                            + ", " + Ui.trf("{i} of {n}", "i", at + 1, "n", pickLabels.size());
                }
                case PICK_FROM: {
                    int at = pickScroll + row;
                    if (at >= services.size()) return "";
                    return services.get(at)[1] + ", " + onOff(!Prefs.serviceOff(services.get(at)[0])) + ", " + Ui.trf("{i} of {n}", "i", at + 1, "n", services.size());
                }
                case WATCH_APPS: {
                    int at = pickScroll + row;
                    if (watchApps == null || at >= listSize()) return "";
                    if (at == watchApps.size()) return hiddenLabel();
                    String[] app = watchApps.get(at);
                    return app[1] + ", " + watchValue(app[0]) + ", "
                            + Ui.trf("{i} of {n}", "i", at + 1, "n", watchApps.size());
                }
                case SHELF_EDIT: {
                    int at = pickScroll + row;
                    if (at >= shelfRows.size()) return "";
                    String[] app = shelfRows.get(at);
                    if (app[0].equals(ORDER_ROW)) return app[1] + ", " + shelfOrderValue();
                    int place = shelfOrder.indexOf(app[0]);
                    if (editingTop) {
                        return place >= 0 ? app[1] + ", " + Ui.tr("Control Center") : app[1];
                    }
                    if (editingInputs) {
                        return app[1] + ", " + (place >= 0 ? Ui.trf("in the inputs, place {n}", "n", place + 1)
                                : Ui.tr("not in the inputs"));
                    }
                    return app[1] + ", " + (place >= 0 ? Ui.trf("on the shelf, place {n}", "n", place + 1)
                            : Ui.tr("not on the shelf"));
                }
                case TMDB_KEY:
                    if (row >= keyRowIds.length) return "";
                    // TalkBack can't see the drawn text: the first row also says what the key is for and how to get one.
                    return row == 0 && keyHelp != null ? keyLabel(keyRowIds[0]) + ". " + keyHelp : keyLabel(keyRowIds[row]);
                default:
                    return "";
            }
        }

        private RectF rowBox(int row) {
            float top, height;
            if (screen == HOME_CHOICE) {
                top = LIST_TOP + 20 + row * (CHOICE_H + ROW_GAP);
                height = CHOICE_H;
            } else {
                top = LIST_TOP + 20 + row * (LIST_ROW_H + LIST_ROW_GAP);
                height = LIST_ROW_H;
            }
            focusBox.set(LIST_X * k, top * k, LIST_R * k, (top + height) * k);
            return focusBox;
        }

        private Click click;   // the home screen's soft click, on the settings too (Navigation sounds)

        void resume() {
            if (running) return;
            running = true;
            if (click == null) click = new Click(getContext());
            whyRows = null;
            clampHomeScroll();
            liveButtonText = null;   // the device on the port may have another name by now
            startedAt = SystemClock.uptimeMillis();
            lastNanos = 0;
            handler.post(poll);
            if (watchGrantPending) handler.postDelayed(askWatch, WATCH_GRANT_MS);
            invalidate();
            spoken.readAgain();
            Photos.importInbox(getContext(), this::invalidate);   // photos a computer just sent
        }

        void pause() {
            commitWatch();
            Plex.cancelSignIn();   // leaving Settings ends a sign-in still waiting for its code
            if (running && !busy() && memoryMissing()) {   // measured once the home screen is back in front
                AppLog.w("memory of " + state.optString("mode") + " missing: measuring again");
                ModeJob.schedule(getContext(), ModeJob.MEMORY, state.optString("mode"), 5_000);
            }
            running = false;
            if (click != null) {
                click.release();
                click = null;
            }
            handler.removeCallbacks(poll);
            handler.removeCallbacks(askWatch);
            Choreographer.getInstance().removeFrameCallback(this);
            framePending = false;
            if (keyPage != null) {   // the phone's page answers only while its code shows (not after Home, standby, another app)
                stopKeyPage();
                setKeyStatus(Ui.tr("This code has expired."), false);
                keyRowsChanged();
            }
        }

        @Override public void doFrame(long frameTimeNanos) {
            framePending = false;
            if (!running) return;
            invalidate();
        }

        private android.graphics.Bitmap backgroundImage;

        /**
         * The settings' background: app/assets/settings-background-light.png or settings-background-dark.png by the
         * theme (settings-background.png when the one for the theme isn't there), stretched edge to edge over the
         * screen, with no zoom and no cut; otherwise the home screen's own gradient.
         */
        private void loadBackground() {
            backgroundImage = null;
            if (night) return;   // dark: deep black (the gradient), not the grey picture
            for (String name : new String[] {night ? "settings-background-dark.png" : "settings-background-light.png",
                    "settings-background.png"}) {
                try (java.io.InputStream in = getContext().getAssets().open(name)) {
                    android.graphics.Bitmap src = android.graphics.BitmapFactory.decodeStream(in);
                    if (src == null || w <= 0 || h <= 0) return;
                    android.graphics.Bitmap fit = src.getWidth() == w && src.getHeight() == h ? src
                            : android.graphics.Bitmap.createScaledBitmap(src, w, h, true);
                    if (fit != src) src.recycle();
                    backgroundImage = fit;
                    return;
                } catch (java.io.IOException e) {
                    // not there: the next name
                } catch (RuntimeException | OutOfMemoryError e) {
                    backgroundImage = null;   // the gradient stays
                    return;
                }
            }
        }

        private android.graphics.BitmapShader pictureShader;
        private Paint picturePaint;

        /**
         * The big picture on the left: app/assets/settings-icon-light.png or settings-icon-dark.png by the theme, square, if it's there (replace it as you like);
         * otherwise the drawn gray icon. Scaled to the 540 px square of a 1920 px screen, so it follows the screen's size.
         */
        private void loadPicture() {
            pictureShader = null;
            try (java.io.InputStream in = getContext().getAssets().open(night ? "settings-icon-dark.png" : "settings-icon-light.png")) {
                android.graphics.Bitmap src = android.graphics.BitmapFactory.decodeStream(in);
                if (src == null) return;
                int side = Math.max(1, Math.round(540 * k));
                android.graphics.Bitmap b = android.graphics.Bitmap.createScaledBitmap(src, side, side, true);
                if (b != src) src.recycle();
                pictureShader = new android.graphics.BitmapShader(b, android.graphics.Shader.TileMode.CLAMP, android.graphics.Shader.TileMode.CLAMP);
                picturePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
                picturePaint.setShader(pictureShader);
            } catch (java.io.IOException | RuntimeException e) {
                pictureShader = null;   // no picture there: the drawn icon stays
            }
        }

        @Override protected void onSizeChanged(int width, int height, int oldWidth, int oldHeight) {
            w = width;
            h = height;
            k = w / 1920f;
            night = nightNow();
            themeAt = SystemClock.uptimeMillis();
            scene.setSize(w, h);
            Symbols.warm(getContext(), "sparkles", 230 * k);
            bgPaint = new Paint();
            bgPaint.setShader(Ui.gradient(h, tone(0xFFF5F5F7, 0xFF000000), tone(0xFFE2E2E7, 0xFF000000)));   // the home screen's own
            loadPicture();
            loadBackground();
            iconPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
            iconPaint.setShader(new android.graphics.LinearGradient(0, 270 * k, 0, 810 * k, tone(0xFFA3A3A8, 0xFF5E5E60), tone(0xFF8E8E93, 0xFF565658), android.graphics.Shader.TileMode.CLAMP));
            card = new Paint(Paint.ANTI_ALIAS_FLAG);
            card.setColor(0xFFFFFFFF);
            Symbols.warm(getContext(), "chevron_right", 22 * k);
            Symbols.warm(getContext(), "check", 26 * k);
            title = Ui.text(Ui.displaySemibold, 56 * k, tone(0xFF8A8A8C, 0xFF7A7A7E));
            title.setTextAlign(Paint.Align.CENTER);
            subtitle = Ui.text(Ui.regular, 26 * k, tone(0xFF7C7C7F, 0xFF9A9A9F));
            subtitle.setTextAlign(Paint.Align.CENTER);
            version = Ui.text(Ui.regular, 22 * k, tone(0xFF8C8C8F, 0xFF8A8A8E));
            version.setTextAlign(Paint.Align.CENTER);
            rowLabel = Ui.text(Ui.medium, 34 * k, ink(0xF2000000));
            rowValue = Ui.text(Ui.regular, 31 * k, ink(0x8C000000));
            rowValue.setTextAlign(Paint.Align.RIGHT);
            rowValueFit = new TextPaint(rowValue);
            rowSub = Ui.text(Ui.regular, 23 * k, ink(0x8C000000));
            header = Ui.text(Ui.semibold, 21 * k, ink(0x73000000));
            header.setLetterSpacing(0.06f);
            cellLabel = Ui.text(Ui.regular, 25 * k, ink(0xD9000000));
            cellValue = Ui.numbers(Ui.regular, 25 * k, ink(0xD9000000));
            cellValue.setTextAlign(Paint.Align.RIGHT);
            warn = Ui.text(Ui.regular, 23 * k, AMBER);
            notice = new TextPaint(Ui.text(Ui.regular, 23 * k, ink(0xB3000000)));
            spinner = new Paint(Paint.ANTI_ALIAS_FLAG);
            spinner.setStyle(Paint.Style.STROKE);
            spinner.setStrokeCap(Paint.Cap.ROUND);
            spinner.setStrokeWidth(3.5f * k);
            white = new Paint(Paint.ANTI_ALIAS_FLAG);
            white.setColor(0xFFFFFFFF);
            shadow = new Paint(Paint.ANTI_ALIAS_FLAG);
            shadow.setMaskFilter(new BlurMaskFilter(22 * k, BlurMaskFilter.Blur.NORMAL));
            keyHeading = Ui.text(Ui.displaySemibold, 34 * k, tone(0xFF6E6E73, 0xFFAEAEB2));
            keyUrl = Ui.text(Ui.medium, 27 * k, ink(0xF2000000));
            qrPaint = new Paint();   // no filtering: each module stays a sharp square
            qrPaint.setFilterBitmap(false);
            qrSlot = new Paint(Paint.ANTI_ALIAS_FLAG);
            qrSlot.setColor(0x14FFFFFF);
        }

        /** The home screen's own light or dark look (Home Settings' Theme), so Settings matches it. */
        private boolean night;
        private long themeAt;
        private String pageTitle = "tvOS";   // the title on top: the screen we are in

        private static boolean nightNow() {
            return HomeData.isNight(Prefs.theme(), System.currentTimeMillis(), 0, 0, Prefs.darkFrom(), Prefs.darkUntil());
        }

        /** A text color that is black on the light look and white (same opacity) on the dark one. */
        private int ink(int black) {
            return night ? (black & 0xFF000000) | 0x00FFFFFF : black;
        }

        private int tone(int onLight, int onDark) {
            return night ? onDark : onLight;
        }

        // The main menu's rows (their numbers): the mode, the screensaver, five groups of what Home Settings held,
        // then the editors and TV Settings. A group opens HOME_SETTINGS showing only its own rows (catRows).
        private static final int M_HOME = 0, M_SAVER = 1, M_DISPLAY = 2, M_WEATHER = 3, M_CONTENT = 4, M_GENERAL = 5,
                M_MAINT = 6, M_SHELF = 7, M_TOP = 8, M_INPUTS = 9, M_REMOTE = 10, M_SLEEP = 11, M_IPTV = 12, MAIN_ROWS = 13;   // M_IPTV is "TV Settings": the IPTV settings
        /** A row with no place in the full list (it exists only where the TV has two YouTube apps): its own number. */
        private static final int YOUTUBE_ROW = 1000;
        private List<String[]> youtubeApps = new ArrayList<>();   // read when a group opens, not while drawing
        private int homeCat;   // the group on screen: 0 Display, 1 Weather, 2 Content, 3 General, 4 Maintenance

        private String catName() {
            switch (homeCat) {
                case 0: return Ui.tr("Display");
                case 1: return Ui.tr("Weather");
                case 2: return Ui.tr("Content");
                case 3: return Ui.tr("General");
                default: return Ui.tr("Maintenance");
            }
        }

        /** The shown-list rows (see full/shownRow) of the group on screen, in the order it lists them. */
        private int[] catRows() {
            List<Integer> r = new ArrayList<>();
            switch (homeCat) {
                case 0:
                    r.add(shownRow(2));
                    if (schedule()) {
                        r.add(shownRow(DARK_FROM_ROW));
                        r.add(shownRow(DARK_UNTIL_ROW));
                    }
                    r.add(shownRow(BLUR_ROW));
                    r.add(shownRow(CLOCK_ROW));
                    r.add(smallClockRow());
                    r.add(shownRow(PHOTOS_ROW));
                    r.add(shownRow(STATUS_ICONS_ROW));
                    r.add(shownRow(BURN_IN_ROW));
                    break;
                case 1:
                    r.add(shownRow(WEATHER_ROW));
                    r.add(shownRow(CITY_ROW));
                    r.add(shownRow(FORECAST_ROW));
                    r.add(shownRow(1));
                    break;
                case 2:
                    r.add(shownRow(TOP_ROW));
                    r.add(shownRow(PICKS_ROW));
                    r.add(shownRow(WATCH_ROW));
                    r.add(shownRow(SAVER_ROW));
                    r.add(shownRow(PLAYING_ROW));
                    if (HOME_ROW >= 0) r.add(shownRow(HOME_ROW));
                    r.add(YOUTUBE_ROW);
                    break;
                case 3:
                    r.add(shownRow(0));
                    r.add(shownRow(SOUNDS_ROW));
                    r.add(shownRow(POWER_ON_ROW));
                    r.add(shownRow(LIVE_BUTTON_ROW));
                    r.add(shownRow(RECENTS_ROW));
                    r.add(shownRow(ANDROID_APPS_ROW));
                    r.add(shownRow(FOLDERS_ROW));
                    r.add(shownRow(BLUETOOTH_ROW));
                    break;
                default:
                    r.add(updatesRow());
                    r.add(keyRow());
                    r.add(watchmodeRow());
                    r.add(exportRow());
                    r.add(importRow());
                    break;
            }
            int[] out = new int[r.size()];
            for (int i = 0; i < out.length; i++) out[i] = r.get(i);
            return out;
        }

        /** The shown-list row under a row of the screen: Home Settings shows one group, in its own order. */
        private int hs(int at) {
            if (screen != HOME_SETTINGS) return at;
            int[] m = catRows();
            return at >= 0 && at < m.length ? m[at] : at;
        }

        /** The place of a shown-list row in the group on screen (0 when it is not in it). */
        private int posOf(int shownRow) {
            int[] m = catRows();
            for (int i = 0; i < m.length; i++) if (m[i] == shownRow) return i;
            return 0;
        }

        private String youtubeValue() {
            String pick = Prefs.youtubeApp();
            for (String[] a : youtubeApps) if (a[0].equals(pick)) return a[1];
            return Ui.tr("Automatic");
        }

        /** OK on YouTube App: every YouTube app this TV has; the others are left out of the shelf and All Apps. */
        private void openYoutubeApps() {
            List<String[]> list = new ArrayList<>();
            list.add(new String[] {"", Ui.tr("Automatic")});
            list.addAll(youtubeApps);
            list.add(new String[] {TizenTubeGet.KEY, Ui.tr("Download TizenTube")});   // always there: also to update it
            openChoices(PICK_YOUTUBE, list, Prefs.youtubeApp());
        }

        /** OK on Live TV button: Live TV, an HDMI input, or any app. */
        private void openLiveButton() {
            List<String[]> list = new ArrayList<>();
            list.add(new String[] {"", Ui.tr("Live TV")});
            for (HomeApps.Item it : HomeApps.allInputs(getContext())) if (it.inputId != null) list.add(new String[] {it.inputId, it.label});
            for (String[] app : HomeApps.shelfCandidates(getContext())) list.add(new String[] {"app:" + app[0], app[1]});
            openChoices(PICK_LIVE, list, Prefs.liveButton());
        }

        private void pickLive() {
            Prefs.setLiveButton(choices.get(pickScroll + focus)[0]);
            showSettingsRow(shownRow(LIVE_BUTTON_ROW));
        }

        private void pickYoutube() {
            String key = choices.get(pickScroll + focus)[0];
            if (TizenTubeGet.KEY.equals(key)) {   // not a choice: the download starts and the picker stays
                TizenTubeGet.start(getContext());
                return;
            }
            Prefs.setYoutubeApp(key);
            showSettingsRow(YOUTUBE_ROW);
        }

        private String[] homeLabels() {
            String[] all = settingLabels();
            int[] m = catRows();
            String[] out = new String[m.length];
            for (int i = 0; i < m.length; i++) out[i] = m[i] == YOUTUBE_ROW ? Ui.tr("YouTube App") : all[m[i]];
            return out;
        }

        private String[] homeValues() {
            String[] all = settingValues();
            int[] m = catRows();
            String[] out = new String[m.length];
            for (int i = 0; i < m.length; i++) out[i] = m[i] == YOUTUBE_ROW ? youtubeValue() : m[i] < all.length ? all[m[i]] : "";
            return out;
        }

        private boolean busy() {
            return !busyText().isEmpty() || (pendingAt != 0 && SystemClock.uptimeMillis() - pendingAt < 10_000);
        }

        private String busyText() {
            long at = state.optLong("busyAt"), now = SystemClock.elapsedRealtime();
            boolean stale = now < at || now - at > 10 * 60_000L;
            return stale ? "" : state.optString("busy");
        }

        private boolean freeActive() {
            return HomeMode.FREE.equals(state.optString("mode")) && !state.optBoolean("homeReverted");
        }

        /** Memory is measured two minutes after a switch: until then its cells say it's coming. */
        private boolean memorySoon() {
            return System.currentTimeMillis() - state.optLong("since") < 180_000;
        }

        /**
         * The mode in use was measured at its switch, but its memory wasn't, well after it should have been (the job
         * didn't run, ADB was away, or its home screen wasn't in front then). Only after a switch: before one, asking
         * would bring up the TV's ADB prompt.
         */
        private boolean memoryMissing() {
            String mode = state.optString("mode");
            JSONObject metrics = state.optJSONObject("metrics");
            JSONObject m = metrics == null ? null : metrics.optJSONObject(mode);
            if (m == null || !state.has("since") || memorySoon()) return false;
            if (HomeMode.FREE.equals(mode) ? !freeActive() : state.optString("originalHome").isEmpty()) return false;
            return !m.has("memAvailableMB") || !m.has("homePssMB");
        }

        /**
         * Why a switch never started, and what to do. TCL's TclAppBoot blocks the job until its permission is allowed
         * from a computer, and an uninstall takes that back (#364, #375): the README's command, for both of its names.
         */
        private static String stalledText() {
            return RemoteKeys.TCL
                    ? Ui.trf("TCL blocks tvOS from running in the background, so nothing changed. From a computer, "
                            + "run this, then try again: {command}", "command",
                            "adb shell \"appops set io.freemytv AUTO_START allow || appops set io.freemytv APP_AUTO_START allow\"")
                    : Ui.tr("The TV didn't let tvOS run in the background, so nothing changed. Try again in a minute.");
        }

        // MARK: - IPTV (the merged app's settings: read and written in its own process through IptvSettingsProvider)
        // The theme, the navigation sounds and the TMDB key are this app's own settings: IPTV follows them.

        private static final android.net.Uri IPTV_URI = android.net.Uri.parse("content://io.freemytv.iptv");
        private static final int C_PLAYLIST = 0, C_GROUPS = 1, C_PLAYBACK = 2, C_CONTENT = 3, C_MAINT = 4, C_NAMES = 6;
        private static final int R_TYPE = 0, R_SERVER = 1, R_USER = 2, R_PASS = 3, R_URL = 4, R_GO = 5;
        private Bundle iptv = new Bundle();       // the last answer (never a password or an address: only whether it is set)
        private final Bundle iptvStage = new Bundle();   // what was typed here and not sent yet: type, server, user, pass, url
        private int iptvCat;                      // the group on screen (C_…)
        private int iptvKind;                     // the groups' kind on screen: 0 TV, 1 Movies, 2 Series
        private final List<String> iptvNames = new ArrayList<>();
        private final java.util.Set<String> iptvHidden = new java.util.HashSet<>();
        private boolean iptvLoading, iptvSigning;

        /** Asks IPTV's process for every value, off the UI thread (it may have to start it). */
        private void loadIptv() {
            callIptv("get", null, null);
        }

        private void callIptv(final String method, final String arg, final Bundle extras) {
            final Context c = getContext().getApplicationContext();
            new Thread(() -> {
                Bundle got = null;
                try {
                    got = c.getContentResolver().call(IPTV_URI, method, arg, extras);
                } catch (RuntimeException e) {
                    AppLog.w("IPTV settings unreachable: " + e.getClass().getSimpleName());
                }
                final Bundle b = got;
                post(() -> {
                    if (b == null || b.containsKey("error")) return;
                    iptv = b;
                    if (b.containsKey("names") && iptvCat == C_NAMES) {
                        iptvNames.clear();
                        iptvNames.addAll(b.getStringArrayList("names"));
                        iptvHidden.clear();
                        iptvHidden.addAll(b.getStringArrayList("hidden"));
                    }
                    if (iptvSigning && !b.getBoolean("busy")) {
                        iptvSigning = false;
                        if (b.getString("loadError", "").isEmpty()) iptvStage.clear();   // it worked: nothing left to send
                    }
                    invalidate();
                });
            }, "iptv-call").start();
        }

        private boolean iptvScrolls() {
            return screen == IPTV_LIST && iptvCat == C_NAMES;
        }

        private String iptvType() {
            String t = iptvStage.getString("type");
            if (t == null) t = iptv.getString("type", "");
            return "m3u".equals(t) ? "m3u" : "xtream";
        }

        private int[] playlistRows() {
            return "m3u".equals(iptvType()) ? new int[] {R_TYPE, R_URL, R_GO} : new int[] {R_TYPE, R_SERVER, R_USER, R_PASS, R_GO};
        }

        private String iptvTitle() {
            switch (iptvCat) {
                case C_PLAYLIST: return Ui.tr("Playlist");
                case C_GROUPS: return Ui.tr("Groups");
                case C_PLAYBACK: return Ui.tr("Playback");
                case C_CONTENT: return Ui.tr("Content");
                case C_MAINT: return Ui.tr("Maintenance");
                default: return new String[] {Ui.tr("Live TV"), Ui.tr("Movies"), Ui.tr("Series")}[iptvKind];
            }
        }

        private String[] iptvLabels() {
            if (screen == IPTV_MENU) {
                return new String[] {Ui.tr("Playlist"), Ui.tr("Groups"), Ui.tr("Playback"), Ui.tr("Content"), Ui.tr("Maintenance")};
            }
            switch (iptvCat) {
                case C_PLAYLIST: {
                    int[] ids = playlistRows();
                    String[] out = new String[ids.length];
                    for (int i = 0; i < ids.length; i++) {
                        out[i] = ids[i] == R_TYPE ? Ui.tr("Type") : ids[i] == R_SERVER ? Ui.tr("Server")
                                : ids[i] == R_USER ? Ui.tr("Username") : ids[i] == R_PASS ? Ui.tr("Password")
                                : ids[i] == R_URL ? Ui.tr("Playlist address") : Ui.tr("Sign in");
                    }
                    return out;
                }
                case C_GROUPS: return new String[] {Ui.tr("Live TV"), Ui.tr("Movies"), Ui.tr("Series")};
                case C_PLAYBACK: return new String[] {Ui.tr("Channel format")};
                case C_CONTENT: return new String[] {Ui.tr("TV Guide (EPG)")};
                case C_MAINT: return new String[] {Ui.tr("Update playlist")};
                default: {
                    String[] out = new String[iptvNames.size() + 1];
                    out[0] = Ui.tr("Show all");
                    for (int i = 0; i < iptvNames.size(); i++) out[i + 1] = iptvNames.get(i);
                    return out;
                }
            }
        }

        private boolean iptvSet(String key, String stagedKey) {
            String v = iptvStage.getString(stagedKey);
            return v != null && !v.isEmpty() || iptv.getBoolean(key);
        }

        private String[] iptvValues() {
            if (screen == IPTV_MENU) return new String[] {"›", "›", "›", "›", "›"};
            String none = Ui.tr("Not applicable");
            boolean xtream = iptv.getBoolean("xtream");
            switch (iptvCat) {
                case C_PLAYLIST: {
                    int[] ids = playlistRows();
                    String[] out = new String[ids.length];
                    for (int i = 0; i < ids.length; i++) {
                        switch (ids[i]) {
                            case R_TYPE: out[i] = "m3u".equals(iptvType()) ? "M3U" : "Xtream"; break;
                            case R_SERVER: out[i] = iptvSet("hasServer", "server") ? Ui.tr("Set") : Ui.tr("Not set"); break;
                            case R_USER: out[i] = iptvSet("hasUser", "user") ? Ui.tr("Set") : Ui.tr("Not set"); break;
                            case R_PASS: out[i] = iptvSet("hasPass", "pass") ? Ui.tr("Set") : Ui.tr("Not set"); break;
                            case R_URL: out[i] = iptvSet("hasUrl", "url") ? Ui.tr("Set") : Ui.tr("Not set"); break;
                            default:
                                out[i] = iptv.getBoolean("busy") ? Ui.tr("Signing in…") : iptv.getString("loadError", "").isEmpty() ? "›"
                                        : iptv.getString("loadError", "");
                        }
                    }
                    return out;
                }
                case C_GROUPS: return new String[] {"›", "›", "›"};
                case C_PLAYBACK:
                    return new String[] {xtream ? ("ts".equals(iptv.getString("ext")) ? "TS" : "M3U8 (HLS)") : none};
                case C_CONTENT:
                    return new String[] {!xtream ? none : iptv.getBoolean("epgBusy") ? Ui.tr("Updating…")
                            : iptv.getBoolean("epg") ? Ui.tr("On") : Ui.tr("Off")};
                case C_MAINT: {
                    long at = iptv.getLong("updated");
                    return new String[] {!iptv.getBoolean("signedIn") ? none : iptv.getBoolean("busy") ? Ui.tr("Updating…")
                            : at == 0 ? Ui.tr("Not set")
                            : java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.SHORT, java.text.DateFormat.SHORT, Ui.locale())
                                    .format(new java.util.Date(at))};
                }
                default: {
                    String[] out = new String[iptvNames.size() + 1];
                    out[0] = "";
                    for (int i = 0; i < iptvNames.size(); i++) out[i + 1] = iptvHidden.contains(iptvNames.get(i)) ? Ui.tr("Off") : Ui.tr("On");
                    return out;
                }
            }
        }

        /** OK on an IPTV row: a typed field opens its dialog, the rest changes as the arrows do. */
        private void activateIptv() {
            int row = pickScroll + focus;
            if (iptvCat == C_PLAYLIST) {
                int id = playlistRows()[Math.min(row, playlistRows().length - 1)];
                if (id == R_SERVER) askIptvField("server", Ui.tr("Server"), false);
                else if (id == R_USER) askIptvField("user", Ui.tr("Username"), false);
                else if (id == R_PASS) askIptvField("pass", Ui.tr("Password"), true);
                else if (id == R_URL) askIptvField("url", Ui.tr("Playlist address"), false);
                else adjustIptv(1);
            } else if (iptvCat == C_GROUPS) {
                iptvKind = focus;
                iptvCat = C_NAMES;
                iptvNames.clear();
                iptvHidden.clear();
                focus = 0;
                pickScroll = 0;
                callIptv("groups", String.valueOf(iptvKind), null);
            } else {
                adjustIptv(1);
            }
        }

        /** The on-screen keyboard (an Android dialog, as the TMDB key's): kept here until Sign in sends it. */
        private void askIptvField(final String key, String title, boolean secret) {
            final EditText field = new EditText(activity);
            field.setSingleLine(true);
            field.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
                    | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
            field.setImeOptions(EditorInfo.IME_ACTION_DONE);
            final AlertDialog dialog = new AlertDialog.Builder(activity, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                    .setTitle(title)
                    .setView(field)
                    .setPositiveButton(Ui.tr("Save"), (d, which) -> stageIptv(key, field.getText().toString()))
                    .setNegativeButton(Ui.tr("Cancel"), null)
                    .create();
            field.setOnEditorActionListener((v, action, event) -> {
                dialog.dismiss();
                stageIptv(key, field.getText().toString());
                return true;
            });
            dialog.show();
        }

        private void stageIptv(String key, String text) {
            iptvStage.putString(key, text.trim());
            invalidate();
            spoken.focusMoved();
        }

        /** ← → and OK on a row without typing: the value changes here at once and is written in IPTV's process. */
        private void adjustIptv(int dir) {
            boolean xtream = iptv.getBoolean("xtream");
            Bundle v = new Bundle();
            int row = pickScroll + focus;
            switch (iptvCat) {
                case C_PLAYLIST: {
                    int id = playlistRows()[Math.min(row, playlistRows().length - 1)];
                    if (id == R_TYPE) {
                        iptvStage.putString("type", "m3u".equals(iptvType()) ? "xtream" : "m3u");
                        focus = Math.min(focus, playlistRows().length - 1);
                    } else if (id == R_GO && !iptv.getBoolean("busy")) {
                        Bundle send = new Bundle(iptvStage);
                        send.putString("type", iptvType());
                        iptvSigning = true;
                        callIptv("signin", null, send);
                    }
                    break;
                }
                case C_PLAYBACK: {
                    if (!xtream) return;
                    String ext = "ts".equals(iptv.getString("ext")) ? "m3u8" : "ts";
                    iptv.putString("ext", ext);
                    v.putString("value", ext);
                    callIptv("set", "ext", v);
                    break;
                }
                case C_CONTENT: {
                    if (!xtream || iptv.getBoolean("epgBusy")) return;
                    boolean on = !iptv.getBoolean("epg");
                    iptv.putBoolean("epg", on);
                    if (on) iptv.putBoolean("epgBusy", true);
                    v.putBoolean("value", on);
                    callIptv("set", "epg", v);
                    break;
                }
                case C_MAINT:
                    if (iptv.getBoolean("signedIn") && !iptv.getBoolean("busy")) callIptv("refresh", null, null);
                    break;
                case C_NAMES: {
                    if (row == 0) {
                        iptvHidden.clear();
                        callIptv("toggle", String.valueOf(iptvKind), null);
                    } else if (row - 1 < iptvNames.size()) {
                        String name = iptvNames.get(row - 1);
                        if (!iptvHidden.remove(name)) iptvHidden.add(name);
                        v.putString("name", name);
                        callIptv("toggle", String.valueOf(iptvKind), v);
                    }
                    break;
                }
                default:
                    break;
            }
        }

        private int rowCount() {
            switch (screen) {
                case MAIN: return Math.min(PICK_VISIBLE, MAIN_ROWS);
                case HOME_CHOICE: return 2;
                case HOME_SETTINGS: return Math.min(SETTINGS_VISIBLE, catRows().length);
                case PICKER: return Math.min(PICK_VISIBLE, pickLabels.size());
                case SHELF_EDIT: return Math.min(PICK_VISIBLE, shelfRows.size());
                case POWER: return powerRows().length;
                case IPTV_MENU: return iptvLabels().length;
                case IPTV_LIST: return iptvScrolls() ? Math.min(SETTINGS_VISIBLE, iptvLabels().length) : iptvLabels().length;
                case TMDB_KEY: return keyRowIds.length;
                case PICKS: return picksLabels().length;
                case PICK_FROM: return Math.min(PICK_VISIBLE, services.size());
                case WATCH_APPS: return Math.min(PICK_VISIBLE, listSize());
                default: return Prefs.KEYS.length;
            }
        }

        @Override protected void onDraw(Canvas c) {
            if (w == 0) return;
            long up0 = SystemClock.uptimeMillis();
            long now = System.nanoTime();
            float dt = lastNanos == 0 ? 1 / 60f : Math.min(0.05f, (now - lastNanos) / 1e9f);
            lastNanos = now;
            boolean moving = screen == MAIN && busy(); // Only the main list draws the switch spinner.
            for (int i = 0; i < pop.length; i++) {
                pop[i].target = i == focus && i < rowCount() ? 1 : 0;
                moving |= pop[i].step(dt);
            }
            // Frames only while something moves; whatever changes the screen calls invalidate(), which starts them again.
            if (running && moving && !framePending) {
                framePending = true;
                Choreographer.getInstance().postFrameCallback(this);
            }
            long up = SystemClock.uptimeMillis();
            float seconds = (up - startedAt) / 1000f;   // the spinner's
            skySeconds += dt;
            if (up - lastSky >= 100) {
                lastSky = up;
                scene.advance(skySeconds);
            }
            if (up0 - themeAt > 30_000) {   // day turned into night (or the theme changed): paints again
                themeAt = up0;
                if (nightNow() != night) onSizeChanged(w, h, w, h);
            }
            if (backgroundImage != null) c.drawBitmap(backgroundImage, 0, 0, null);
            else c.drawRect(0, 0, w, h, bgPaint);   // the home screen's light or dark background

            // Burn-in: the title, rows and pictures step a few pixels off their resting place (the background stays).
            int burn = BurnIn.step();
            burnX = BurnIn.x(burn, k);
            burnY = BurnIn.y(burn, k);
            int save = c.save();
            c.translate(burnX, burnY);

            // As on tvOS Settings: the title at the top, a big gray icon on the left, the list on the right.
            pageTitle = "tvOS";
            float cx = 530 * k;
            tmp.set(260 * k, 270 * k, 800 * k, 810 * k);
            if (pictureShader != null) {
                c.save();
                c.translate(tmp.left, tmp.top);
                c.drawRoundRect(0, 0, tmp.width(), tmp.height(), 120 * k, 120 * k, picturePaint);
                c.restore();
            } else {
                c.drawRoundRect(tmp, 120 * k, 120 * k, iconPaint);
                Symbols.draw(getContext(), c, "sparkles", cx, 540 * k, 230 * k, tone(0xFFD6D6DA, 0xFF2A2A2C));
            }
            c.drawText(Ui.tr("Your TV's home screen and screensaver"), cx, 872 * k, subtitle);
            c.drawText(versionName(getContext()), cx, 916 * k, version);

            if (screen == MAIN) drawMain(c, seconds); else if (screen == HOME_CHOICE) drawChoice(c); else if (screen == PICKER) drawPicker(c); else if (screen == SHELF_EDIT) drawShelfEditor(c);
            else if (screen == TMDB_KEY) drawKey(c);
            else if (screen == PICK_FROM) drawServices(c);
            else if (screen == WATCH_APPS) drawWatchApps(c);
            else drawList(c);
            c.drawText(pageTitle, w / 2f, 108 * k, title);   // the menu we are in
            c.restoreToCount(save);
        }

        private void drawMain(Canvas c, float seconds) {
            boolean working = busy();
            String busyText = busyText();
            String mode = freeActive() ? "tvOS" : Ui.tr("Original");
            String[] labels = {Ui.tr("Home Screen"), Ui.tr("Screensaver"),
                    Ui.tr("Display"), Ui.tr("Weather"), Ui.tr("Content"), Ui.tr("General"), Ui.tr("Maintenance"),
                    Ui.tr("Shelf"), Ui.tr("Control Center"), Ui.tr("Inputs"),
                    Ui.tr("Remote Buttons"), Ui.tr("Sleep Timer"), Ui.tr("TV Settings")};
            String[] values = {working ? "" : mode, Ui.tr("Preview"), "", "", "", "", "", "", "", "", "", "", ""};
            int rows = Math.min(rowCount(), labels.length);
            for (int i = 0; i < rows; i++) {
                int a = pickScroll + i;
                float y = (LIST_TOP + 20 + i * (LIST_ROW_H + LIST_ROW_GAP)) * k;
                rowRect.set(LIST_X * k, y, LIST_R * k, y + LIST_ROW_H * k);
                float f = drawRowBackground(c, i);
                boolean off = unavailable(i) != null;
                int ink = off ? blend(ink(0x73000000), 0x731C1C1E, f) : blend(ink(0xF2000000), INK, f);
                rowLabel.setColor(ink);
                float base = rowRect.centerY() + Ui.halfCap(rowLabel);
                c.drawText(labels[a], rowRect.left + 22 * k, base, rowLabel);
                float right = rowRect.right - 30 * k;
                if (off) {
                    rowValue.setColor(blend(ink(0x59000000), 0x591C1C1E, f));
                    c.drawText(Ui.tr("Unavailable"), right, base, rowValue);
                } else if (a >= 2) {
                    float cw = Symbols.width(getContext(), "chevron_right", 22 * k);
                    Symbols.draw(getContext(), c, "chevron_right", right - cw / 2, rowRect.centerY(), 22 * k, blend(ink(0x66000000), 0x991C1C1E, f));
                } else if (a == 0 && working) {
                    // Switching: the current step in place of the value, with the spinning arc.
                    String text = busyText.isEmpty() ? Ui.tr("Starting…") : busyText;
                    rowValue.setColor(blend(ink(0xB3000000), 0xB31C1C1E, f));
                    String shown = TextUtils.ellipsize(text, new TextPaint(rowValue), 470 * k, TextUtils.TruncateAt.END).toString();
                    c.drawText(shown, right, base, rowValue);
                    float sx = right - rowValue.measureText(shown) - 26 * k;
                    spinner.setColor(blend(ink(0xFF000000), INK, f));
                    Ui.spinner(c, sx, rowRect.centerY(), 12 * k, seconds * 1.3f, spinner);
                } else {
                    rowValue.setColor(blend(ink(0x8C000000), 0x8C1C1C1E, f));
                    c.drawText(values[a], right, base, rowValue);
                }
            }

            float y = (LIST_TOP + 20 + rows * (LIST_ROW_H + LIST_ROW_GAP) + 36) * k;
            String error = phone ? HomeMode.phoneText() : stalled ? stalledText() : state.optString("error");
            if (working && busyText.equals(Ui.tr("Accept “Allow USB debugging?” on the TV (tick “Always allow”)."))) {
                c.drawText(Ui.tr("On the TV: tick “Always allow” and press OK."),
                        LIST_X * k + 30 * k, y, warn);
                y += 46 * k;
            } else if (!working && !error.isEmpty()) {
                // The whole message, on up to five lines: some say what to do (the Wi-Fi one, #14). A stalled switch's
                // ends with a command, which must never be cut: eight there.
                int width = Math.round(760 * k);
                if (errorLayout == null || !error.equals(errorShown) || errorLayout.getWidth() != width) {
                    errorShown = error;
                    errorLayout = StaticLayout.Builder.obtain(error, 0, error.length(), new TextPaint(warn), width)
                            .setMaxLines(stalled ? 8 : 5).setEllipsize(TextUtils.TruncateAt.END).build();
                }
                c.save();
                c.translate(LIST_X * k + 30 * k, y - errorLayout.getLineBaseline(0));
                errorLayout.draw(c);
                c.restore();
                y += errorLayout.getLineBaseline(errorLayout.getLineCount() - 1) - errorLayout.getLineBaseline(0) + 46 * k;
            }
        }

        /** Home screen picks: status, and the credit TMDB asks for. */
        private float drawRecs(Canvas c, float y) {
            float x = LIST_X * k + 30 * k;
            c.drawText(Ui.tr("RECOMMENDATIONS"), x, y, header);
            String line;
            String error = recs.optString("error");
            int count = recs.optInt("count");
            if (!hasKey) line = Ui.tr("No TMDB key: add yours in Home Settings > TMDB key.");
            else if (error.equals(Recs.NO_KNOWN_APPS)) line = Ui.tr("None of the TV's streaming apps can give picks.");
            else if (error.equals(Recs.NO_APPS)) line = Ui.trf("TMDB has none of the TV's apps for tmdb_region={region}.", "region", Recs.REGION);
            else if (!error.isEmpty()) line = Ui.trf("Error: {error}.", "error", error);
            else if (count > 0) line = Ui.trf("On · {n} titles from the TV's apps, new ones every hour.", "n", count);
            else line = Ui.tr("Fetching titles…");
            c.drawText(TextUtils.ellipsize(line, notice, 790 * k, TextUtils.TruncateAt.END).toString(), x, y + 42 * k, notice);
            version.setTextAlign(Paint.Align.LEFT);
            c.drawText(Ui.tr("This product uses the TMDB API but is not endorsed or certified by TMDB."), x, y + 78 * k, version);
            if (!Recs.watchmodeKey().isEmpty()) {
                c.drawText(Ui.tr("Links to the titles by Watchmode."), x, y + 108 * k, version);
            }
            version.setTextAlign(Paint.Align.CENTER);
            return y + (Recs.watchmodeKey().isEmpty() ? 78 : 108) * k;
        }

        /** List row: no background; focused, white with a shadow (the Apple TV focus). Returns how focused it is. */
        private float drawRowBackground(Canvas c, int i) {
            float f = Ui.clamp(pop[i].value);
            float r = 10 * k;   // the small corners of the tvOS list
            if (f < 0.99f) {   // the resting row: a translucent pill on the background
                card.setAlpha(Math.round((night ? 0x26 : 0x73) * (1 - f)));
                c.drawRoundRect(rowRect, r, r, card);
            }
            if (f > 0.01f) {
                // The focused row grows 15 px each side and 2 px up and down (as a 1080p tvOS row does).
                float gx = 15 * k * f, gy = 2 * k * f;
                tmp.set(rowRect.left - gx, rowRect.top - gy, rowRect.right + gx, rowRect.bottom + gy);
                float rr = r;
                tmp.offset(0, 8 * k * f);
                shadow.setColor(Ui.alpha(0xFF000000, 0.28f * f));
                c.drawRoundRect(tmp, rr, rr, shadow);
                tmp.offset(0, -8 * k * f);
                white.setAlpha(Math.round(255 * f));
                c.drawRoundRect(tmp, rr, rr, white);
                rowRect.set(tmp);
            }
            return f;
        }

        private float drawComparison(Canvas c, float y) {
            float x = LIST_X * k + 30 * k, colA = LIST_R * k - 220 * k, colB = LIST_R * k - 30 * k;
            c.drawText(Ui.tr("COMPARISON"), x, y, header);
            JSONObject metrics = state.optJSONObject("metrics");
            JSONObject a = metrics == null ? null : metrics.optJSONObject(HomeMode.ORIGINAL);
            JSONObject b = metrics == null ? null : metrics.optJSONObject(HomeMode.FREE);
            if (a == null && b == null) {   // before the first switch: what the table will hold, not six dashes
                String line = Ui.tr("Measured at each switch, for both home screens.");
                c.drawText(TextUtils.ellipsize(line, notice, 790 * k, TextUtils.TruncateAt.END).toString(), x, y + 42 * k, notice);
                return y + 82 * k;
            }
            cellValue.setColor(ink(0x73000000));
            c.drawText(Ui.tr("Original"), colA, y, cellValue);
            c.drawText("tvOS", colB, y, cellValue);
            cellValue.setColor(ink(0xD9000000));
            // The mode just switched to: its memory comes two minutes later, so its cells wait with "…", not "—".
            boolean soon = !busy() && memorySoon();
            JSONObject current = HomeMode.FREE.equals(state.optString("mode")) ? b : a;
            String[][] rows = {{Ui.tr("Home button"), "homeMs"}, {Ui.tr("Free memory"), "memAvailableMB"},
                    {Ui.tr("Home screen memory"), "homePssMB"}};
            for (int i = 0; i < rows.length; i++) {
                float base = y + (46 + 40 * i) * k;
                c.drawText(rows[i][0], x, base, cellLabel);
                boolean waits = soon && i > 0;
                c.drawText(metric(a, rows[i][1], waits && current == a), colA, base, cellValue);
                c.drawText(metric(b, rows[i][1], waits && current == b), colB, base, cellValue);
            }
            return y + (46 + 40 * rows.length) * k;
        }

        private void drawNotices(Canvas c, float y) {
            float x = LIST_X * k + 30 * k;
            c.drawText(Ui.tr("NOTICES"), x, y, header);
            JSONArray notices = state.optJSONArray("notices");
            int shown = 0;
            for (int i = 0; notices != null && i < notices.length() && shown < 2; i++) {
                JSONObject o = notices.optJSONObject(i);
                if (o == null) continue;
                String line = ago(o.optLong("at")) + " · " + o.optString("text");
                c.drawText(TextUtils.ellipsize(line, notice, 790 * k, TextUtils.TruncateAt.END).toString(), x, y + (42 + 38 * shown) * k, notice);
                shown++;
            }
            if (shown == 0) c.drawText(Ui.tr("None yet."), x, y + 42 * k, notice);
        }

        /** Home screen choice: tvOS or the original, with a check on the one in use. */
        private void drawChoice(Canvas c) {
            Paint heading = Ui.text(Ui.displaySemibold, 34 * k, tone(0xFF6E6E73, 0xFFAEAEB2));
            pageTitle = Ui.tr("Home Screen");
            // Fire TV keeps Amazon's screensaver, and its switch measures nothing.
            String free = Capabilities.screensaver(getContext()) && !HomeMode.AMAZON ? Ui.tr("No ads, with the new screensaver") : Ui.tr("No ads");
            String[][] options = {{"tvOS", free},
                    {Ui.tr("Original"), Ui.tr("The TV's factory home screen")}};
            int current = !freeActive() ? 1 : homeTaken ? -1 : 0;   // neither: Home opens a launcher they installed
            for (int i = 0; i < 2; i++) {
                float y = (LIST_TOP + 20 + i * (CHOICE_H + ROW_GAP)) * k;
                rowRect.set(LIST_X * k, y, LIST_R * k, y + CHOICE_H * k);
                float f = drawRowBackground(c, i);
                rowLabel.setColor(blend(ink(0xF2000000), INK, f));
                rowSub.setColor(blend(ink(0x8C000000), 0x991C1C1E, f));
                c.drawText(options[i][0], rowRect.left + 30 * k, rowRect.top + 44 * k, rowLabel);
                c.drawText(options[i][1], rowRect.left + 30 * k, rowRect.top + 80 * k, rowSub);
                if (i == current) {
                    float cw = Symbols.width(getContext(), "check", 26 * k);
                    Symbols.draw(getContext(), c, "check", rowRect.right - 30 * k - cw / 2, rowRect.centerY(), 26 * k, blend(ink(0xFF000000), INK, f));
                }
            }
            float hy = (LIST_TOP + 20 + 2 * (CHOICE_H + ROW_GAP) + 40) * k;
            if (!HomeMode.AMAZON) {
                Paint hint = Ui.text(Ui.regular, 23 * k, ink(0x8C000000));
                c.drawText(Ui.tr("Switching takes a few seconds; the screen blinks while it measures."), LIST_X * k + 30 * k, hy, hint);
            } else if (freeActive() && !fireService) {
                // Fire TV: tvOS mode is only complete with the accessibility service, turned on by hand where the
                // switch has no ADB. Said here, where the choice is made, not only in the notice after the switch.
                String text = Ui.tr("tvOS is on. Turn on tvOS in Settings > Accessibility, so the Home button brings it back.");
                int width = Math.round((LIST_R - LIST_X - 60) * k);
                if (fireLayout == null || !text.equals(fireShown) || fireLayout.getWidth() != width) {
                    fireShown = text;
                    fireLayout = StaticLayout.Builder.obtain(text, 0, text.length(), new TextPaint(warn), width).build();
                }
                c.save();
                c.translate(LIST_X * k + 30 * k, hy - fireLayout.getLineBaseline(0));
                fireLayout.draw(c);
                c.restore();
            }
        }

        private static int blend(int a, int b, float f) {
            int aa = a >>> 24, ar = (a >> 16) & 255, ag = (a >> 8) & 255, ab = a & 255;
            int ba = b >>> 24, br = (b >> 16) & 255, bg = (b >> 8) & 255, bb = b & 255;
            return (Math.round(aa + (ba - aa) * f) << 24) | (Math.round(ar + (br - ar) * f) << 16)
                    | (Math.round(ag + (bg - ag) * f) << 8) | Math.round(ab + (bb - ab) * f);
        }

        private static String metric(JSONObject m, String key, boolean soon) {
            if (m == null || !m.has(key)) return soon ? "…" : "—";
            long v = m.optLong(key);
            if (key.equals("homeMs")) return Ui.trf("{n} ms", "n", v);
            if (key.equals("memAvailableMB") && v >= 1024) return Ui.trf("{n} GB", "n", String.format(Ui.locale(), "%.2f", v / 1024.0));
            return Ui.trf("{n} MB", "n", v);
        }

        private static String ago(long at) {
            long minutes = Math.max(0, (System.currentTimeMillis() - at) / 60_000);
            if (minutes < 1) return Ui.tr("now");
            if (minutes < 60) return Ui.trf("{n} min ago", "n", minutes);
            if (minutes < 48 * 60) return Ui.trf("{n} h ago", "n", minutes / 60);
            return Ui.plural("plural|one:{n} day ago|other:{n} days ago", minutes / 1440);
        }

        private static String versionName(Context c) {
            try {
                return "tvOS " + c.getPackageManager().getPackageInfo(c.getPackageName(), 0).versionName;
            } catch (android.content.pm.PackageManager.NameNotFoundException e) {
                return "tvOS";
            }
        }

        /** A mouse (or a touch screen) clicks a row; the wheel and hover work too. */
        @Override public boolean onTouchEvent(MotionEvent e) {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    touchX = e.getX();
                    touchY = e.getY();
                    return true;
                case MotionEvent.ACTION_UP:
                    if (Math.hypot(e.getX() - touchX, e.getY() - touchY) < 24 * k) {
                        int row = rowAt(e.getX(), e.getY());
                        if (row >= 0) {
                            leaveTopRow(row);
                            focus = row - pickScroll;
                            activate();
                            whyRows = null;   // as after OK
                            invalidate();
                            spoken.focusMoved();
                        }
                    }
                    return true;
                default:
                    return true;
            }
        }

        /** The row the pointer was last over (screen * 1000 + row, -1: none): only a new one moves the focus. */
        private int hoveredRow = -1;

        /** As on the home screen: the focus moves when the pointer comes onto another row, not at every nudge. */
        @Override public boolean onHoverEvent(MotionEvent e) {
            if (e.getActionMasked() == MotionEvent.ACTION_HOVER_MOVE) {
                int row = rowAt(e.getX(), e.getY()), at = row - pickScroll, code = row < 0 ? -1 : screen * 1000 + row;
                boolean entered = code != hoveredRow;
                hoveredRow = code;
                if (entered && row >= 0 && at != focus) {
                    leaveTopRow(row);
                    focus = at;
                    invalidate();
                    spoken.focusMoved();
                }
            }
            return true;
        }

        @Override public boolean onGenericMotionEvent(MotionEvent e) {
            if (e.getActionMasked() == MotionEvent.ACTION_SCROLL) {
                float v = e.getAxisValue(MotionEvent.AXIS_VSCROLL);
                if (v != 0) {
                    wheel(v < 0 ? 1 : -1);
                    return true;
                }
            }
            return super.onGenericMotionEvent(e);
        }

        /** The row under the pointer, counted from the list's first row (pickScroll's offset included). */
        private int rowAt(float x, float y) {
            x -= burnX;   // the rows are drawn that far from their resting places (BurnIn)
            y -= burnY;
            if (x < LIST_X * k || x > LIST_R * k) return -1;
            for (int i = 0; i < rowCount(); i++) {
                RectF r = rowBox(i);
                if (!r.isEmpty() && r.contains(x, y)) return pickScroll + i;
            }
            return -1;
        }

        /** As the arrows and TalkBack do: leaving "Top of the screen" on Continue Watching asks for its permission. */
        private void leaveTopRow(int row) {
            if (screen == HOME_SETTINGS && full(hs(pickScroll + focus)) == TOP_ROW && hs(row) != shownRow(TOP_ROW)) commitWatch();
        }

        private void wheel(int dir) {
            int before = hs(pickScroll + focus);
            if (scrolling()) {
                if (dir > 0 && pickScroll + rowCount() < listSize()) pickScroll++;
                else if (dir < 0 && pickScroll > 0) pickScroll--;
            } else if (dir > 0 && focus < rowCount() - 1) {
                focus++;
            } else if (dir < 0 && focus > 0) {
                focus--;
            }
            if (screen == HOME_SETTINGS && before == shownRow(TOP_ROW) && hs(pickScroll + focus) != shownRow(TOP_ROW)) commitWatch();
            invalidate();
            spoken.focusMoved();
        }

        boolean onKey(KeyEvent e) {
            int before = screen * 1_000_000 + pickScroll * 1000 + focus;
            boolean handled = onKeyInner(e);
            int code = e.getKeyCode();
            boolean arrow = code == KeyEvent.KEYCODE_DPAD_UP || code == KeyEvent.KEYCODE_DPAD_DOWN || code == KeyEvent.KEYCODE_BACK;
            if (click != null && arrow && e.getAction() == KeyEvent.ACTION_DOWN && before != screen * 1_000_000 + pickScroll * 1000 + focus) click.move();
            return handled;
        }

        private boolean onKeyInner(KeyEvent e) {
            boolean down = e.getAction() == KeyEvent.ACTION_DOWN;
            switch (e.getKeyCode()) {
                case KeyEvent.KEYCODE_DPAD_UP:
                    if (down && screen == HOME_SETTINGS && full(hs(pickScroll + focus)) == TOP_ROW) commitWatch();
                    if (down && focus > 0) focus--;
                    else if (down && scrolling() && pickScroll > 0) pickScroll--;
                    invalidate();
                    spoken.focusMoved();
                    return true;
                case KeyEvent.KEYCODE_DPAD_DOWN:
                    if (down && screen == HOME_SETTINGS && full(hs(pickScroll + focus)) == TOP_ROW) commitWatch();
                    if (down && focus < rowCount() - 1) focus++;
                    else if (down && scrolling() && pickScroll + rowCount() < listSize()) pickScroll++;
                    invalidate();
                    spoken.focusMoved();
                    return true;
                case KeyEvent.KEYCODE_DPAD_LEFT:
                case KeyEvent.KEYCODE_DPAD_RIGHT:
                    if (down && screen == SHELF_EDIT) {
                        moveShelfApp(e.getKeyCode() == KeyEvent.KEYCODE_DPAD_RIGHT ? 1 : -1);
                        spoken.focusMoved();   // TalkBack reads the new value or place
                    } else if (down && (screen == HOME_SETTINGS || screen == REMOTE_KEYS || screen == POWER || screen == PICKS || screen == PICK_FROM || screen == IPTV_LIST)) {
                        adjust(e.getKeyCode() == KeyEvent.KEYCODE_DPAD_RIGHT ? 1 : -1);
                    }
                    whyRows = null;   // a value or the rows' order changed: what each row needs may have too
                    invalidate();
                    return true;
                case KeyEvent.KEYCODE_DPAD_CENTER:
                case KeyEvent.KEYCODE_ENTER:
                case KeyEvent.KEYCODE_NUMPAD_ENTER:
                    if (down) {
                        if (e.getRepeatCount() == 0) okDown = true;
                    } else {
                        if (okDown && !e.isCanceled() && spoken.keyClick()) {
                            if (click != null) click.open();
                            activate();
                            whyRows = null;   // the same after OK
                        }
                        okDown = false;
                    }
                    return true;
                case KeyEvent.KEYCODE_BACK:
                    if (screen == MAIN) return false;   // leaves the settings
                    if (down) {
                        if (e.getRepeatCount() == 0) backDown = true;
                    } else {
                        if (backDown && !e.isCanceled()) {
                            if (screen == HOME_SETTINGS) commitWatch();
                            if (screen == PICKER && pickFor == PICK_ALBUM) {
                                openPhotoSources();
                            } else if (screen == PICKER && pickFor == PICK_YOUTUBE) {
                                showSettingsRow(YOUTUBE_ROW);
                            } else if (screen == PICKER && pickFor == PICK_LIVE) {
                                showSettingsRow(shownRow(LIVE_BUTTON_ROW));
                            } else if (screen == PICKER && pickFor == PICK_PHOTOS) {
                                showSettingsRow(shownRow(PHOTOS_ROW));
                            } else if (screen == PICKER && pickFor <= PICK_SLEEP) {
                                focus = powerFocus(pickFor == PICK_SLEEP ? P_SLEEP : P_WHERE);
                                pickScroll = 0;   // the picker's scroll isn't this short list's
                                screen = POWER;
                            } else if (screen == PICKER && (pickFor == PICK_CITY || pickFor == PICK_LANGUAGE)) {
                                showSettingsRow(pickFor == PICK_CITY ? shownRow(CITY_ROW) : 0);
                            } else if (screen == PICKER) {
                                focus = pickFor - 1;
                                screen = REMOTE_KEYS;
                            } else if (screen == TMDB_KEY) {
                                closeKeyScreen();
                            } else if (screen == IPTV_LIST && iptvCat == C_NAMES) {
                                callIptv("reapply", null, null);   // the live lists drop the groups left out
                                iptvCat = C_GROUPS;
                                focus = iptvKind;
                                pickScroll = 0;
                            } else if (screen == IPTV_LIST) {
                                screen = IPTV_MENU;
                                focus = iptvCat;
                            } else if (screen == IPTV_MENU) {
                                screen = MAIN;
                                focusMain(M_IPTV);
                            } else if (screen == PICKS) {
                                showSettingsRow(shownRow(PICKS_ROW));
                            } else if (screen == PICK_FROM) {
                                countServicesOff();
                                pickScroll = 0;   // the Picks screen has a few rows
                                focus = 1;
                                screen = PICKS;
                            } else if (screen == WATCH_APPS) {
                                showSettingsRow(shownRow(WATCH_ROW));
                            } else {
                                int back = screen == HOME_SETTINGS ? M_DISPLAY + homeCat : screen == SHELF_EDIT
                                        ? (editingTop ? M_TOP : editingInputs ? M_INPUTS : M_SHELF)
                                        : screen == REMOTE_KEYS ? M_REMOTE : screen == POWER ? M_SLEEP : 0;
                                screen = MAIN;
                                focusMain(back);
                            }
                        }
                        backDown = false;
                    }
                    invalidate();
                    spoken.focusMoved();
                    return true;
                default:
                    return false;
            }
        }

        // MARK: - Home Settings and Remote Buttons

        private static final String[] UNITS = {"auto", "C", "F"}, THEMES = {"auto", "light", "dark", "schedule"},
                CLOCKS = {"auto", "24", "12"};
        /** Home Settings: language, temperature, theme, its two times (only with the Schedule theme), background blur,
         *  clock, my photos, sounds, top of the screen, picks, Continue Watching's apps, watch from the screensaver,
         *  Android apps, folders in All Apps, status icons, Bluetooth audio, Recent Apps, at power-on, Live TV button,
         *  burn-in protection, weather, city, forecast, now playing, Home Assistant (only on builds with its address),
         *  then the small clock, export and import settings, the TMDB and Watchmode keys and
         *  updates (the last row). These are the full list's numbers: `full` and `shownRow` convert from and to the
         *  rows on screen (the rows after the coins are counted from the end of the list on screen: smallClockRow,
         *  exportRow, keyRow...). */
        private static final int DARK_FROM_ROW = 3, DARK_UNTIL_ROW = 4, BLUR_ROW = 5, CLOCK_ROW = 6, PHOTOS_ROW = 7,
                SOUNDS_ROW = 8, TOP_ROW = 9, PICKS_ROW = 10, WATCH_ROW = 11, SAVER_ROW = 12, ANDROID_APPS_ROW = 13,
                FOLDERS_ROW = 14, STATUS_ICONS_ROW = 15, BLUETOOTH_ROW = 16, RECENTS_ROW = 17, POWER_ON_ROW = 18,
                LIVE_BUTTON_ROW = 19, BURN_IN_ROW = 20, WEATHER_ROW = 21, CITY_ROW = 22, FORECAST_ROW = 23, PLAYING_ROW = 24,
                HOME_ROW = Config.HOME_ASSISTANT ? 25 : -1;
        /** No "home" on Xiaomi TVs: their remote sends one Home press as a burst of presses (HomeView.BURST_MS). */
        private static final String[] RECENTS = RemoteKeys.XIAOMI ? new String[] {"off", "drawer"}
                : new String[] {"off", "drawer", "home"};
        /** Home Settings rows on screen at once (what fits above the hints at 1080p); a longer list scrolls. */
        private static final int SETTINGS_VISIBLE = 10;

        /** The Dollar row is there when the Dollar card can show; HomeData reads that from its cache when it's built. */
        private boolean dollar() {
            return false;   // the quotes widget (and its Dollar row) is gone
        }

        /** Home Settings got shorter under the focus (the Dollar row went): the scroll and the focus stay inside the list. */
        private void clampHomeScroll() {
            if (screen != HOME_SETTINGS) return;
            int rows = catRows().length;
            int maxScroll = Math.max(0, rows - SETTINGS_VISIBLE);
            if (pickScroll > maxScroll) pickScroll = maxScroll;
            int visible = Math.min(SETTINGS_VISIBLE, rows);
            if (focus >= visible) focus = Math.max(0, visible - 1);
        }

        private static boolean schedule() {
            return Prefs.theme().equals("schedule");
        }

        /** Dark from and Dark until are on the list only with the Schedule theme: the number of a shown row, in the full list. */
        private static int full(int shown) {
            return shown >= YOUTUBE_ROW || schedule() || shown < DARK_FROM_ROW ? shown : shown + 2;
        }

        private static int shownRow(int full) {
            return schedule() || full < DARK_FROM_ROW ? full : full - 2;
        }

        /** The values, filled by the full list's numbers, as the rows on screen. */
        private static String[] shown(String[] all) {
            if (schedule()) return all;
            List<String> l = new ArrayList<>(java.util.Arrays.asList(all));
            l.subList(DARK_FROM_ROW, DARK_UNTIL_ROW + 1).clear();
            return l.toArray(new String[0]);
        }

        /** "7:00 PM" or "19:00", as the Clock row says. One fixed instant per time: Ui.time keeps a text for each. */
        private static String minutes(int m) {
            java.util.Calendar c = java.util.Calendar.getInstance();
            c.clear();
            c.set(2000, 0, 1, m / 60, m % 60);
            return Ui.time(c.getTimeInMillis());
        }

        private String[] settingLabels() {
            List<String> l = new ArrayList<>();
            l.add(Ui.tr("Language"));
            l.add(Ui.tr("Temperature"));
            l.add(Ui.tr("Theme"));
            if (schedule()) {
                l.add(Ui.tr("Dark from"));
                l.add(Ui.tr("Dark until"));
            }
            l.add(Ui.tr("Background blur"));
            l.add(Ui.tr("Clock"));
            l.add(Ui.tr("My Photos"));
            l.add(Ui.tr("Navigation sounds"));
            l.add(Ui.tr("Top of the screen"));
            l.add(Ui.tr("Picks"));
            l.add(Ui.tr("Continue Watching apps"));
            l.add(Ui.tr("Watch from the screensaver"));
            l.add(Ui.tr("Android apps"));
            l.add(Ui.tr("Folders in All Apps"));
            l.add(Ui.tr("Status icons"));   // before the weather widget: City and Forecast are the widget's
            l.add(Ui.tr("Bluetooth audio"));
            l.add(Ui.tr("Recent Apps"));
            l.add(Ui.tr("At power-on"));
            l.add(Ui.tr("Live TV button"));
            l.add(Ui.tr("Burn-in protection"));
            l.add(Ui.tr("Weather widget"));
            l.add(Ui.tr("City"));
            l.add(Ui.tr("Forecast"));
            l.add(Ui.tr("Now Playing widget"));
            if (HOME_ROW >= 0) l.add("Home Assistant");
            l.add(Ui.tr("Small clock"));
            l.add(Ui.tr("Export settings"));
            l.add(Ui.tr("Import settings"));
            l.add(Ui.tr("TMDB key"));
            l.add(Ui.tr("Watchmode key"));
            l.add(Ui.tr("Updates"));
            return l.toArray(new String[0]);
        }

        /** The Updates row: the last one, after the keys. */
        private int updatesRow() {
            return settingLabels().length - 1;
        }

        private int keyRow() {
            return updatesRow() - 2;
        }

        /** The two Backup rows, just before the keys: OK writes or reads freemytv-settings.json. */
        private int exportRow() {
            return updatesRow() - 4;
        }

        private int importRow() {
            return updatesRow() - 3;
        }

        private int watchmodeRow() {
            return updatesRow() - 1;
        }

        /** The small clock's row: before the Backup rows. */
        private int smallClockRow() {
            return exportRow() - 1;
        }

        /** A key's row: "Not set", or the key's last 4 characters (all that's ever shown of it). */
        private static String keyValue(String key) {
            return key.length() < 4 ? Ui.tr("Not set") : "•••• " + key.substring(key.length() - 4);
        }

        private String[] picksLabels() {
            return Trakt.available() ? new String[] {Ui.tr("Picks per tab"), Ui.tr("Picks from"), Ui.tr("Cartoons and anime"), Ui.tr("Picks layout"), "Trakt"}
                    : new String[] {Ui.tr("Picks per tab"), Ui.tr("Picks from"), Ui.tr("Cartoons and anime"), Ui.tr("Picks layout")};
        }

        private String[] picksValues() {
            String from = someServicesOff ? Ui.tr("services|Some") : Ui.tr("services|All");
            String animation = onOff(!Prefs.hideAnimation());
            String layout = Prefs.picksFull() ? Ui.tr("layout|Full screen") : Ui.tr("layout|Cards");
            return Trakt.available() ? new String[] {String.valueOf(Prefs.cards()), from, animation, layout, traktValue()}
                    : new String[] {String.valueOf(Prefs.cards()), from, animation, layout};
        }

        /** The Trakt row on the Picks screen (the last one), only with a Trakt API app in config.properties; else -1. */
        private static int traktRow() {
            return Trakt.available() ? 4 : -1;
        }

        private String traktValue() {
            Context c = getContext();
            String code = Trakt.code();
            if (code != null) return Ui.trf("{url}, code {code}", "url", Trakt.url(), "code", code);
            if (Trakt.busy()) return Ui.tr("Connecting…");
            if (Trakt.signedIn(c)) return Trakt.user(c).isEmpty() ? Ui.tr("Signed in") : Trakt.user(c);
            return Trakt.message().isEmpty() ? Ui.tr("Sign in") : Trakt.message();
        }

        /** OK on the Trakt row: shows a code to sign in with, or asks before signing out. */
        private void traktOk() {
            Context c = getContext();
            if (!Trakt.signedIn(c)) {
                // TalkBack reads the row again at each step: the code as it appears, then signed in (or why not).
                Trakt.signIn(c, () -> handler.post(() -> {
                    invalidate();
                    spoken.focusMoved();
                }));
                return;
            }
            String user = Trakt.user(c).isEmpty() ? "Trakt" : Trakt.user(c);
            new AlertDialog.Builder(activity, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                    .setTitle("Trakt")
                    .setMessage(Ui.trf("Sign out of {name}? The picks go back to TMDB's alone.", "name", user))
                    .setPositiveButton(Ui.tr("Sign out"), (d, which) -> { Trakt.signOut(c); invalidate(); })
                    .setNegativeButton(Ui.tr("Cancel"), null)
                    .show();
        }

        private String[] settingValues() {
            String[] v = new String[settingLabels().length + (schedule() ? 0 : 2)];
            String lang = Prefs.language();
            v[0] = lang.equals("auto") ? Ui.tr("Automatic") : Ui.languageName(lang);
            String unit = Prefs.temperature();
            v[1] = unit.equals("C") ? "°C" : unit.equals("F") ? "°F" : Ui.tr("unit|Automatic");
            String theme = Prefs.theme();
            v[2] = theme.equals("light") ? Ui.tr("Light") : theme.equals("dark") ? Ui.tr("Dark")
                    : theme.equals("schedule") ? Ui.tr("Schedule") : Ui.tr("Automatic");
            if (schedule()) {
                v[DARK_FROM_ROW] = minutes(Prefs.darkFrom());
                v[DARK_UNTIL_ROW] = minutes(Prefs.darkUntil());
            }
            int blur = Prefs.blur();
            v[BLUR_ROW] = blur == 0 ? Ui.tr("blur|Low") : blur == 2 ? Ui.tr("blur|High") : Ui.tr("blur|Medium");
            int photos = Photos.files(getContext()).size();
            v[PHOTOS_ROW] = photos == 0 ? Ui.tr("photos|None")
                    : Prefs.photos() ? Ui.plural("plural|one:{n} photo|other:{n} photos", photos) : Ui.tr("Off");
            if (ImmichPhotos.configured(getContext())) v[PHOTOS_ROW] = immichPhotosValue(photos);
            String clock = Prefs.clockFormat();
            v[CLOCK_ROW] = clock.equals("24") ? Ui.tr("24 hours") : clock.equals("12") ? Ui.tr("12 hours") : Ui.tr("Automatic");
            v[SOUNDS_ROW] = onOff(Prefs.sounds());
            v[PICKS_ROW] = "›";   // opens its own screen: Picks per tab and Picks from
            v[SAVER_ROW] = onOff(Prefs.saverWatch());
            String top = Prefs.topContent();
            v[TOP_ROW] = top.equals(Prefs.TOP_CONTINUE) ? Ui.tr("Continue Watching")
                    : top.equals(Prefs.TOP_NONE) ? Ui.tr("Clock")
                    : Ui.tr("Picks");
            v[WATCH_ROW] = watchCount();
            String rec = Prefs.recents();
            v[RECENTS_ROW] = rec.equals("home") ? Ui.tr("recents|Drawer and Home twice") : rec.equals("drawer") ? Ui.tr("recents|In the drawer") : Ui.tr("Off");
            String power = Prefs.powerOn();
            v[POWER_ON_ROW] = power.equals("home") ? Ui.tr("power|Home screen") : power.equals("live") ? liveButtonValue() : Ui.tr("TV's choice");
            v[LIVE_BUTTON_ROW] = liveButtonValue();
            v[ANDROID_APPS_ROW] = onOff(Prefs.androidApps());
            v[FOLDERS_ROW] = onOff(Prefs.appFolders());
            v[STATUS_ICONS_ROW] = onOff(Prefs.statusIcons());
            v[BURN_IN_ROW] = onOff(Prefs.burnIn());
            v[BLUETOOTH_ROW] = onOff(Prefs.bluetoothAudio());
            v[WEATHER_ROW] = onOff(Prefs.weather());
            v[CITY_ROW] = !cityStatus.isEmpty() ? cityStatus : Prefs.city().isEmpty() ? "—" : Prefs.city();
            v[FORECAST_ROW] = Prefs.forecast().equals("days") ? Ui.tr("Next days") : Ui.tr("Next hours");
            v[PLAYING_ROW] = onOff(Prefs.nowPlaying());
            if (HOME_ROW >= 0) v[HOME_ROW] = onOff(HomeAssistant.on(getContext()));
            // v is the full list (shown() takes the two Schedule rows out): the rows counted from the end go through full().
            v[full(smallClockRow())] = !Prefs.cornerClock() ? Ui.tr("Off")
                    : Prefs.cornerWeather() ? Ui.tr("On, with the weather") : Ui.tr("On");
            v[full(exportRow())] = "›";
            v[full(importRow())] = "›";
            v[v.length - 3] = keyValue(Recs.key());
            v[v.length - 2] = keyValue(Recs.watchmodeKey());
            v[v.length - 1] = updatesValue();
            return shown(v);
        }

        /**
         * The Live TV button's row: Live TV, or the input it opens under its name. Naming it asks the TV for its inputs,
         * and the list is drawn at every frame while the focus moves: read again only when a setting changed or the
         * screen came back.
         */
        private String liveButtonValue() {
            if (liveButtonText == null || liveButtonAt != Prefs.version) {
                liveButtonText = HomeApps.liveButton(getContext()).label;
                liveButtonAt = Prefs.version;
            }
            return liveButtonText;
        }

        /** "auto", then English and every language with a catalogue. */
        private static String[] languageChoices() {
            String[] all = Ui.languages();
            String[] v = new String[all.length + 1];
            v[0] = "auto";
            System.arraycopy(all, 0, v, 1, all.length);
            return v;
        }

        /**
         * What the focused screen's row `i` needs from the TV (Capabilities.NEED_…), or null. A new option that needs
         * something adds its line here; drawing, keys and TalkBack then treat it as unavailable where the TV lacks it.
         */
        private String need(int i) {
            switch (screen) {
                case MAIN: {
                    int a = pickScroll + i;
                    return a == 0 ? Capabilities.NEED_SWITCH : a == 1 ? Capabilities.NEED_SCREENSAVER
                            : a == M_INPUTS ? Capabilities.NEED_INPUTS
                            : a == M_REMOTE ? Capabilities.NEED_REMOTE_BUTTONS
                            : a == M_SLEEP ? Capabilities.NEED_ADB : null;
                }
                case HOME_SETTINGS:
                    return full(hs(pickScroll + i)) == PLAYING_ROW ? Capabilities.NEED_LISTENER
                            : full(hs(pickScroll + i)) == HOME_ROW ? Capabilities.NEED_HOME_ASSISTANT
                            : full(hs(pickScroll + i)) == BLUETOOTH_ROW ? Capabilities.NEED_BLUETOOTH
                            : full(hs(pickScroll + i)) == POWER_ON_ROW ? Capabilities.NEED_LIVE_BUTTON
                            : full(hs(pickScroll + i)) == SAVER_ROW ? Capabilities.NEED_SCREENSAVER : null;
                case POWER: {
                    int id = powerRows()[i];
                    return id == P_WHERE ? Capabilities.NEED_OVERLAY : null;
                }
                case SHELF_EDIT: {   // only to add it: one already among the buttons can still move or go
                    String key = shelfRows.get(pickScroll + i)[0];
                    if (editingInputs || !editingTop || shelfOrder.contains(key)) return null;
                    return HomeApps.TOP_LIVE.equals(key) ? Capabilities.NEED_LIVE_BUTTON
                            : HomeApps.TOP_STORE.equals(key) ? Capabilities.NEED_APP_STORE
                            : HomeApps.TOP_BLUETOOTH.equals(key) ? Capabilities.NEED_BLUETOOTH_SCREEN : null;
                }
                default:
                    return null;
            }
        }

        /** The CVTE sources arrived (#577): forget what the rows were judged by, so this frame sees them. */
        void sourcesArrived() {
            whyRows = null;
            liveButtonText = null;
            postInvalidate();
        }

        /** Why row `i` can't be used here, for the person to read; null where it works. */
        private String unavailable(int i) {
            int n = rowCount();
            if (i < 0 || i >= n) return null;
            boolean d = screen == HOME_SETTINGS && dollar();
            if (whyRows == null || whyRows.length != n || whyScreen != screen || whyScroll != pickScroll || whyDollar != d) {
                whyRows = new String[n];
                whyScreen = screen;
                whyScroll = pickScroll;
                whyDollar = d;
                for (int r = 0; r < n; r++) {
                    String need = need(r);
                    whyRows[r] = need == null ? null : Capabilities.missing(getContext(), need);
                }
            }
            return whyRows[i];
        }

        /** OK on Export settings: writes the file and says where it is. */
        private void exportSettings() {
            Context c = getContext().getApplicationContext();
            new Thread(() -> {   // the file is synced to the flash, which can take a moment on a slow TV
                int n = Backup.export(c);
                handler.post(() -> say(n < 0 ? Ui.tr("Couldn't save the settings.")
                        : Ui.trf("Saved {n} settings. Take the file with tools/settings.py.", "n", n)));
            }, "export-settings").start();
        }

        /** OK on Import settings: asks first, since it changes what the screens show right now. */
        private void askImport() {
            File f = Backup.file(getContext());
            if (!f.isFile()) {
                say(Ui.tr("There is no settings file. Export first, or send one with tools/settings.py."));
                return;
            }
            AlertDialog dialog = new AlertDialog.Builder(activity, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                    .setTitle(Ui.tr("Import settings"))
                    .setMessage(Ui.tr("Replace your choices with the ones in the settings file? Keys and photos stay as they are."))
                    .setPositiveButton(Ui.tr("Import"), (d, which) -> importSettings())
                    .setNegativeButton(Ui.tr("Cancel"), null)
                    .show();
            dialog.getButton(AlertDialog.BUTTON_NEGATIVE).requestFocus();   // one stray OK keeps what is there
        }

        /** The file is read on a worker thread; its choices are applied here, followed by what each row does after a change. */
        private void importSettings() {
            Context c = getContext().getApplicationContext();
            new Thread(() -> {
                JSONObject file = Backup.read(Backup.file(c));
                handler.post(() -> {
                    boolean icons = Prefs.statusIcons(), recent = Prefs.shelfRecent();
                    int n = Backup.apply(c, file);
                    if (n >= 0) {
                        HomeData.get(c).settingsChanged();
                        SleepOverlay.update(c);   // the pill's place, glass and language
                        if (Prefs.statusIcons() && !icons) requestBluetooth();
                        if (recent && !Prefs.shelfRecent()) Recent.clear(c);   // back to "My order": the list goes, as from its row
                        watchPickPending = true;   // Continue Watching may have come on: its permission, as from its row
                        commitWatch();
                        whyRows = null;   // the language may have changed
                    }
                    say(n < 0 ? Ui.tr("That isn't a tvOS settings file.") : Ui.trf("Restored {n} settings.", "n", n));
                    invalidate();
                    spoken.focusMoved();
                });
            }, "import-settings").start();
        }

        private void say(String text) {
            if (whyToast != null) whyToast.cancel();
            whyToast = Toast.makeText(getContext(), text, Toast.LENGTH_LONG);
            whyToast.show();
        }

        /** OK on an unavailable row: a toast says why; false if it isn't unavailable. */
        private boolean tellWhy() {
            String why = unavailable(focus);
            if (whyToast != null) whyToast.cancel();
            whyToast = why == null ? null : Toast.makeText(getContext(), why, Toast.LENGTH_LONG);
            if (whyToast != null) whyToast.show();
            return why != null;
        }

        /**
         * Sleep Timer's rows, by what they set: the timer, whether it shows on screen and (where it shows over other
         * apps) where. Values are picked from lists (OK), as on the TV's own settings; ← → step them.
         */
        private static final int P_SLEEP = 0, P_SHOW = 1, P_WHERE = 2;

        private int[] powerRows() {
            return Prefs.sleepShown() ? new int[] {P_SLEEP, P_SHOW, P_WHERE} : new int[] {P_SLEEP, P_SHOW};
        }

        private int powerRow() {
            int[] rows = powerRows();
            return rows[Math.min(focus, rows.length - 1)];
        }

        private int powerFocus(int id) {
            int[] rows = powerRows();
            for (int i = 0; i < rows.length; i++) if (rows[i] == id) return i;
            return 0;
        }

        private String[] powerLabels() {
            int[] rows = powerRows();
            String[] out = new String[rows.length];
            for (int i = 0; i < rows.length; i++) {
                switch (rows[i]) {
                    case P_SLEEP: out[i] = Ui.tr("Sleep Timer"); break;
                    case P_SHOW: out[i] = Ui.tr("Show Time Left"); break;
                    default: out[i] = Ui.tr("Position");
                }
            }
            return out;
        }

        private String[] powerValues() {
            int[] rows = powerRows();
            String[] out = new String[rows.length];
            for (int i = 0; i < rows.length; i++) {
                switch (rows[i]) {
                    case P_SLEEP: out[i] = sleepLeft == 0 ? Ui.tr("Off") : Ui.trf("{time} left", "time", SleepTimer.duration(sleepLeft)); break;
                    case P_SHOW: out[i] = onOff(Prefs.sleepShown()); break;
                    default: out[i] = SleepOverlay.placeName(Prefs.sleepPlace());
                }
            }
            return out;
        }

        /** OK on a Sleep Timer row: its list of choices, or (on a switch) the other value. */
        private void activatePower() {
            Context c = getContext();
            List<String[]> list = new ArrayList<>();
            switch (powerRow()) {
                case P_SLEEP:
                    list.add(new String[] {"0", Ui.tr("Off")});
                    for (int m : new int[] {5, 10, 15, 20, 30, 45, 60, 90, 120, 180, 240}) {
                        list.add(new String[] {String.valueOf(m), SleepTimer.duration(m)});
                    }
                    int left = SleepTimer.minutesLeft(c);
                    openChoices(PICK_SLEEP, list, String.valueOf(left));
                    return;
                case P_WHERE:
                    for (int i = 0; i < SleepOverlay.PLACES; i++) list.add(new String[] {String.valueOf(i), SleepOverlay.placeName(i)});
                    openChoices(PICK_PLACE, list, String.valueOf(Prefs.sleepPlace()));
                    return;
                default:
                    adjust(1);
            }
        }

        private void openChoices(int which, List<String[]> list, String now) {
            choices.clear();
            choices.addAll(list);
            choiceNow = now;
            openPicker(which);
        }

        /** OK in a Sleep Timer picker: applied, and back to its row. */
        private void pickPower() {
            Context c = getContext();
            String[] choice = choices.get(pickScroll + focus);
            int row = pickFor == PICK_SLEEP ? P_SLEEP : P_WHERE;
            if (pickFor == PICK_SLEEP) {
                SleepTimer.set(c, Integer.parseInt(choice[0]));
                sleepLeft = SleepTimer.minutesLeft(c);
            } else {
                Prefs.setSleepPlace(Integer.parseInt(choice[0]));
                SleepOverlay.update(c);
            }
            pickScroll = 0;
            screen = POWER;
            focus = powerFocus(row);
        }

        private String[] listLabels() {
            return screen == IPTV_MENU || screen == IPTV_LIST ? iptvLabels() : screen == REMOTE_KEYS ? keyLabels() : screen == POWER ? powerLabels() : screen == PICKS ? picksLabels() : homeLabels();
        }

        private String[] listValues() {
            return screen == IPTV_MENU || screen == IPTV_LIST ? iptvValues() : screen == REMOTE_KEYS ? keyValues() : screen == POWER ? powerValues() : screen == PICKS ? picksValues() : homeValues();
        }

        private static String onOff(boolean on) {
            return on ? Ui.tr("On") : Ui.tr("Off");
        }

        /** Android 12 and newer only let an app see Bluetooth connections with this permission. */
        private void requestBluetooth() {
            if (android.os.Build.VERSION.SDK_INT >= 31
                    && activity.checkSelfPermission("android.permission.BLUETOOTH_CONNECT") != PackageManager.PERMISSION_GRANTED) {
                activity.requestPermissions(new String[] {"android.permission.BLUETOOTH_CONNECT"}, 1);
            }
        }

        private String[] keyLabels() {
            if (RemoteKeys.CHROMECAST_SABRINA) return new String[] {Ui.tr("YouTube button")};
            if (RemoteKeys.GOOGLE_STREAMER) return new String[] {Ui.tr("YouTube button"), Ui.tr("Netflix button"),
                    Ui.tr("Custom button") + " \u2605"};
            if (RemoteKeys.ONN) return new String[] {Ui.tr("YouTube button"), Ui.tr("Netflix button"),
                    Ui.tr("Disney+ button"), Ui.tr("Paramount+ button"), Ui.tr("Free TV button")};
            if (RemoteKeys.JVC_SKYWORTH) return new String[] {Ui.tr("Inputs"), Ui.tr("Settings button")};
            if (RemoteKeys.PHILIPS_GTV) return new String[] {Ui.tr("Settings button"), Ui.tr("All Apps button"), Ui.tr("TV Guide button"),
                    Ui.tr("Netflix button"), Ui.tr("YouTube button"), Ui.tr("Prime Video button")};
            if (RemoteKeys.HISENSE) return new String[] {Ui.tr("Prime Video button"), Ui.tr("YouTube button"),
                    Ui.tr("Disney+ button"), Ui.tr("All Apps button"), Ui.tr("Settings button"), Ui.tr("Profile button")};
            if (RemoteKeys.VESTEL) return new String[] {Ui.tr("Netflix button"), Ui.tr("YouTube button"),
                    Ui.tr("Prime Video button"), Ui.tr("Google Play button")};
            if (RemoteKeys.STEM_NETFLIX) return new String[] {Ui.tr("Netflix button")};
            if (RemoteKeys.KTC) return new String[] {Ui.tr("Tabii button")};
            if (RemoteKeys.XIAOMI_PATCHWALL_ONLY) return new String[] {Ui.tr("PatchWall button")};
            if (RemoteKeys.XIAOMI_AFKR0) return new String[] {Ui.tr("PatchWall button"), Ui.tr("Netflix button"),
                    Ui.tr("Prime Video button"), Ui.tr("YouTube button")};
            if (RemoteKeys.XIAOMI) return new String[] {Ui.tr("Mi button"), Ui.tr("YouTube button"), Ui.tr("PatchWall button"),
                    Ui.tr("Okko button"), Ui.tr("VK button"), Ui.tr("Rutube button"), Ui.tr("KION button"),
                    Ui.tr("Wink button"), Ui.tr("IVI button")};
            if (RemoteKeys.SONY) return new String[] {Ui.tr("BRAVIA CORE button"),
                    Ui.tr("Netflix button"), Ui.tr("Disney+ button"),
                    Ui.tr("Prime Video button"), Ui.tr("YouTube button"),
                    Ui.tr("Crunchyroll button"), Ui.tr("Google Play button"), Ui.tr("SonyLIV button"),
                    Ui.tr("Settings button")};
            return new String[] {Ui.tr("Netflix button"), Ui.tr("YouTube button"),
                    Ui.tr("Prime Video button"), Ui.tr("TCL Channel button"), Ui.tr("Settings button")};
        }

        private String[] keyValues() {
            String[] v = new String[Prefs.KEYS.length];
            for (int i = 0; i < v.length; i++) {
                int at = appPkgs.indexOf(Prefs.keyApp(Prefs.KEYS[i]));
                v[i] = at >= 0 ? appLabels.get(at) : Ui.tr("Not installed");
            }
            return v;
        }

        /** Installed TV apps, by name, after "Nothing": what a remote button can open. */
        private void loadApps() {
            List<String[]> found = new ArrayList<>();
            for (String[] app : HomeApps.launchable(getContext())) {
                if (!app[0].equals(getContext().getPackageName())) found.add(app);
            }
            Collections.sort(found, (a, b) -> a[1].toLowerCase(Locale.ROOT).compareTo(b[1].toLowerCase(Locale.ROOT)));
            appPkgs.clear();
            appLabels.clear();
            appPkgs.add("");
            // An empty choice leaves the key to the system's receiver.
            appLabels.add(RemoteKeys.GOOGLE_STREAMER ? Ui.tr("Google default") : RemoteKeys.ONN ? Ui.tr("onn default")
                    : RemoteKeys.SONY ? Ui.tr("Sony default") : RemoteKeys.VESTEL ? Ui.tr("Vestel default") : RemoteKeys.XIAOMI || RemoteKeys.XIAOMI_AFKR0
                    ? Ui.tr("Xiaomi default") : RemoteKeys.PHILIPS_GTV ? Ui.tr("Philips default") : Ui.tr("Nothing"));
            if (RemoteKeys.JVC_SKYWORTH) {
                appPkgs.add(Prefs.TV_SHORTCUTS);
                appLabels.add(Ui.tr("Inputs"));
                appPkgs.add(Prefs.QUICK_SETTINGS);
                appLabels.add(Ui.tr("Quick Settings"));
            }
            if (RemoteKeys.TCL || RemoteKeys.PHILIPS_GTV || RemoteKeys.SONY) {
                if (!RemoteKeys.SONY) {
                    appPkgs.add(Prefs.QUICK_PANEL);
                    appLabels.add(Ui.tr("Quick Settings"));
                }
                // The Settings button's default, listed even where TV Settings has no launcher entry.
                boolean listed = false;
                for (String[] f : found) listed |= f[0].equals("com.android.tv.settings");
                if (!listed) {
                    appPkgs.add("com.android.tv.settings");
                    appLabels.add(Ui.tr("TV Settings"));
                }
            }
            // On Xiaomi's MiTV-AFKR0 the Mi TV+ button can open this home screen too, like the Mi button elsewhere; so
            // can onn's buttons.
            if (RemoteKeys.XIAOMI || RemoteKeys.XIAOMI_AFKR0 || RemoteKeys.ONN) {
                appPkgs.add(HomeMode.PKG);
                appLabels.add("tvOS");
            }
            if (RemoteKeys.HISENSE || RemoteKeys.GOOGLE_STREAMER || RemoteKeys.ONN || RemoteKeys.PHILIPS_GTV) {
                appPkgs.add(Prefs.ALL_APPS);
                appLabels.add(Ui.tr("All Apps"));
            }
            // Not a brand's button: any of them can step the sleep timer (SleepSteps: 5 to 90 minutes, then off).
            appPkgs.add(Prefs.SLEEP_TIMER);
            appLabels.add(Ui.tr("Sleep Timer"));
            for (String[] f : found) {
                appPkgs.add(f[0]);
                appLabels.add(f[1]);
            }
        }

        /** Changes the focused row's value one step (OK and → go forward, ← goes back). */
        private void adjust(int dir) {
            // Refused or without tvOS mode, Now Playing can still be turned off (and the refusal is then forgotten).
            boolean turnOff = screen == HOME_SETTINGS && full(hs(pickScroll + focus)) == PLAYING_ROW && Prefs.nowPlaying();
            if (unavailable(focus) != null && !turnOff) return;
            if (screen == PICKS) {
                if (focus == 0) {
                    int n = Prefs.cards() - 3, span = Recs.MAX_CARDS - 3 + 1;
                    Prefs.setCards(3 + (n + dir + span) % span);
                } else if (focus == 2) {
                    Prefs.setHideAnimation(!Prefs.hideAnimation());
                } else if (focus == 3) {
                    Prefs.setPicksFull(!Prefs.picksFull());
                }
                return;
            }
            if (screen == POWER) {
                int row = powerRow();
                if (row == P_SLEEP) {
                    SleepTimer.step(getContext(), dir);
                    sleepLeft = SleepTimer.minutesLeft(getContext());
                } else if (row == P_SHOW) {
                    Prefs.setSleepShown(!Prefs.sleepShown());
                    SleepOverlay.update(getContext());
                } else if (row == P_WHERE) {
                    Prefs.setSleepPlace((Prefs.sleepPlace() + dir + SleepOverlay.PLACES) % SleepOverlay.PLACES);
                    SleepOverlay.update(getContext());
                }
                focus = powerFocus(row);   // rows come and go with the switches above them
                return;
            }
            if (screen == IPTV_LIST) {
                adjustIptv(dir);
                return;
            }
            if (screen == PICK_FROM) {
                toggleService();
                return;
            }
            if (screen == REMOTE_KEYS) {
                int n = appPkgs.size();
                int at = appPkgs.indexOf(Prefs.keyApp(Prefs.KEYS[focus]));
                int next = at < 0 ? (dir > 0 ? 0 : n - 1) : (at + dir + n) % n;
                Prefs.setKeyApp(Prefs.KEYS[focus], appPkgs.get(next));
                HomeMode.ensureRemoteService(getContext(), 3_000);   // all on Nothing: the service goes off
                return;
            }
            int row = full(hs(pickScroll + focus));
            if (hs(pickScroll + focus) == smallClockRow()) {   // before the Backup rows
                // Off, On, On with the weather (the weather beside the time, while the weather widget is on).
                int at = !Prefs.cornerClock() ? 0 : Prefs.cornerWeather() ? 2 : 1, to = (at + dir + 3) % 3;
                Prefs.setCornerClock(to > 0);
                Prefs.setCornerWeather(to == 2);
                spoken.focusMoved();   // TalkBack reads the row's new value
                return;
            }
            switch (row) {
                case 0: break;   // OK opens the language picker.
                case 1: {
                    int at = java.util.Arrays.asList(UNITS).indexOf(Prefs.temperature());
                    Prefs.setTemperature(UNITS[(at + dir + UNITS.length) % UNITS.length]);
                    break;
                }
                case 2: {
                    int at = java.util.Arrays.asList(THEMES).indexOf(Prefs.theme());
                    Prefs.setTheme(THEMES[(at + dir + THEMES.length) % THEMES.length]);
                    SleepOverlay.update(getContext());   // the pill's glass follows
                    themeAt = 0;   // the next frame reads the theme again (and the background with it)
                    whyRows = null;   // the two time rows come or go, so the rows below change places
                    break;
                }
                case PHOTOS_ROW:
                    if (ImmichPhotos.configured(getContext())) return;   // OK opens the choice of source
                    if (Photos.files(getContext()).isEmpty()) return;
                    Prefs.setPhotos(!Prefs.photos());
                    return;
                case DARK_FROM_ROW:
                    Prefs.setDarkFrom((Prefs.darkFrom() + dir * 30 + 1440) % 1440);
                    SleepOverlay.update(getContext());   // the pill has its own copy of the two times
                    break;
                case DARK_UNTIL_ROW:
                    Prefs.setDarkUntil((Prefs.darkUntil() + dir * 30 + 1440) % 1440);
                    SleepOverlay.update(getContext());
                    break;
                case BLUR_ROW: Prefs.setBlur((Prefs.blur() + dir + 3) % 3); break;
                case CLOCK_ROW: {
                    int at = java.util.Arrays.asList(CLOCKS).indexOf(Prefs.clockFormat());
                    Prefs.setClockFormat(CLOCKS[(at + dir + CLOCKS.length) % CLOCKS.length]);
                    break;
                }
                case SOUNDS_ROW: Prefs.setSounds(!Prefs.sounds()); break;
                case PICKS_ROW: return;
                case SAVER_ROW: Prefs.setSaverWatch(!Prefs.saverWatch()); break;
                case TOP_ROW: {
                    int at = java.util.Arrays.asList(Prefs.TOP_CONTENT).indexOf(Prefs.topContent());
                    String next = Prefs.TOP_CONTENT[(at + dir + Prefs.TOP_CONTENT.length) % Prefs.TOP_CONTENT.length];
                    Prefs.setTopContent(next);
                    handler.removeCallbacks(askWatch);
                    watchGrantPending = false;
                    watchPickPending = true;
                    break;
                }
                case WATCH_ROW: return;   // a list of its own (OK)
                case RECENTS_ROW: {
                    int at = java.util.Arrays.asList(RECENTS).indexOf(Prefs.recents());
                    Prefs.setRecents(RECENTS[(at + dir + RECENTS.length) % RECENTS.length]);
                    break;
                }
                case POWER_ON_ROW: {   // read at the next full start (HomeMode.bootCheck, HomeActivity)
                    int at = java.util.Arrays.asList(Prefs.POWER_ON).indexOf(Prefs.powerOn());
                    Prefs.setPowerOn(Prefs.POWER_ON[(at + dir + Prefs.POWER_ON.length) % Prefs.POWER_ON.length]);
                    return;
                }
                case LIVE_BUTTON_ROW: {   // Live TV, then every HDMI input the TV lists (the drawer's, dimmed ones too)
                    List<String> ids = new ArrayList<>();
                    ids.add("");
                    for (HomeApps.Item it : HomeApps.allInputs(getContext())) if (it.inputId != null) ids.add(it.inputId);
                    int at = Math.max(0, ids.indexOf(Prefs.liveButton()));
                    Prefs.setLiveButton(ids.get((at + dir + ids.size()) % ids.size()));
                    return;   // nothing the weather or the prices depend on
                }
                case ANDROID_APPS_ROW: Prefs.setAndroidApps(!Prefs.androidApps()); break;
                case BURN_IN_ROW:
                    Prefs.setBurnIn(!Prefs.burnIn());
                    return;   // nothing the weather or the prices depend on
                case FOLDERS_ROW:   // off: the folders made are kept for when it's on again
                    Prefs.setAppFolders(!Prefs.appFolders());
                    return;   // nothing the weather or the prices depend on
                case STATUS_ICONS_ROW: {
                    boolean on = !Prefs.statusIcons();
                    Prefs.setStatusIcons(on);
                    if (on) requestBluetooth();
                    break;
                }
                case BLUETOOTH_ROW:   // the drawer reads the paired speakers while it's open
                    Prefs.setBluetoothAudio(!Prefs.bluetoothAudio());
                    return;
                case WEATHER_ROW: Prefs.setWeather(!Prefs.weather()); break;
                case CITY_ROW: return;
                case FORECAST_ROW:   // both are in memory: nothing to fetch
                    Prefs.setForecast(Prefs.forecast().equals("days") ? "hours" : "days");
                    return;
                case PLAYING_ROW:   // the listener follows the widget: allowed while it's on, taken back when it goes off
                    Prefs.setNowPlaying(!Prefs.nowPlaying());
                    HomeMode.nowPlayingAccess(getContext());
                    break;
                case HOME_ROW:   // off: what it read is forgotten, and nothing is asked of the server until it's on again
                    Prefs.setHomeAssistant(!Prefs.homeAssistant());
                    if (!Prefs.homeAssistant()) HomeAssistant.forget(getContext());
                    return;
                default:
                    return;   // Backup, the keys and Updates act on OK only
            }
            HomeData.get(getContext()).settingsChanged();
        }

        private void askCity() {
            if (Ui.tr("Searching…").equals(cityStatus)) return;
            EditText field = new EditText(activity);
            field.setSingleLine(true);
            field.setHint(Ui.tr("Type the city's name"));
            field.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
            AlertDialog dialog = new AlertDialog.Builder(activity, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                    .setTitle(Ui.tr("City"))
                    .setView(field)
                    .setPositiveButton(Ui.tr("Search"), (d, which) -> searchCity(field.getText().toString()))
                    .setNegativeButton(Ui.tr("Cancel"), null)
                    .create();
            field.setOnEditorActionListener((v, action, event) -> {
                dialog.dismiss();
                searchCity(field.getText().toString());
                return true;
            });
            dialog.show();
        }

        // MARK: - Updates (GitHub's releases)

        /**
         * OK on Updates: installs one that's ready, else checks now. Both run as jobs in the main process, as the week's
         * check does, so one process writes the state; this screen reads it in poll.
         */
        private void updateNow() {
            Context c = getContext();
            updates = Updates.state(c);
            long now = System.currentTimeMillis();
            if (Updates.ready(updates, installed)) {
                if (now - installAskedAt < 5000) return;   // Android's installer is on its way
                installAskedAt = now;
                ModeJob.schedule(c, ModeJob.INSTALL, "", 0);
            } else {
                if (Updates.busy(updates) || checkAsked()) return;
                checkAskedAt = now;
                ModeJob.schedule(c, ModeJob.UPDATE, "", 0);
            }
            handler.removeCallbacks(poll);
            handler.postDelayed(poll, 500);
            invalidate();
            spoken.focusMoved();
        }

        /** OK asked for a check that hasn't started yet (the job writes "checking" as it starts). */
        private boolean checkAsked() {
            long now = System.currentTimeMillis();
            return now - checkAskedAt < 10_000 && updates.optLong("at") < checkAskedAt;
        }

        /** The Updates row: what the last check found, or "Checking…" from OK until the check starts. */
        private String updatesValue() {
            return checkAsked() ? Ui.tr("Checking…") : Updates.summary(updates, installed);
        }

        /** A check or an install on its way or under way: poll reads the file more often. */
        private boolean updating() {
            return Updates.busy(updates) || System.currentTimeMillis() - Math.max(checkAskedAt, installAskedAt) < 10_000;
        }

        // MARK: - TMDB key (from a phone through KeyPage's QR code, or typed with the remote)

        private static final int K_NEW = 0, K_TYPE = 1, K_REMOVE = 2;
        private static final float QR_SIDE = 300;

        private static String keyLabel(int id) {
            return id == K_NEW ? Ui.tr("New code") : id == K_TYPE ? Ui.tr("Type it with the remote") : Ui.tr("Remove the key");
        }

        private void openKeyScreen(boolean watchmode) {
            keyWatchmode = watchmode;
            screen = TMDB_KEY;
            pickScroll = 0;
            focus = 0;
            keyStatus = null;
            keyRowIds = new int[0];
            // The steps, in the TV's language, beside the code; the phone's page says the same.
            String steps = Ui.tr("Free, and it takes two minutes:") + (watchmode
                    ? "\n1. " + Ui.tr("Create an account at api.watchmode.com.")
                    + "\n2. " + Ui.tr("Copy the API key it gives you.")
                    + "\n3. " + Ui.tr("Scan this code with your phone and paste the key there.")
                    : "\n1. " + Ui.tr("Create an account at themoviedb.org.")
                    + "\n2. " + Ui.tr("Open Settings → API and request a developer key.")
                    + "\n3. " + Ui.tr("Scan this code with your phone and paste the API Read Access Token (or the API Key) there."));
            int width = Math.round((LIST_R - LIST_X - 60 - QR_SIDE - 40) * k);
            keySteps = StaticLayout.Builder.obtain(steps, 0, steps.length(), notice, width).setLineSpacing(6 * k, 1).build();
            String purpose = watchmode ? Ui.tr("The key makes a pick open the title's page in its app, where the app allows it.")
                    : Ui.tr("The key brings the picks: what's trending on your streaming apps, with their photos on the screensaver.");
            keyPurpose = StaticLayout.Builder.obtain(purpose, 0, purpose.length(), notice, Math.round((LIST_R - LIST_X - 60) * k))
                    .setMaxLines(3).setEllipsize(TextUtils.TruncateAt.END).build();
            keyHelp = purpose + " " + steps.replace('\n', ' ');
            startKeyPage();
        }

        private void closeKeyScreen() {
            stopKeyPage();
            showSettingsRow(keyWatchmode ? watchmodeRow() : keyRow());
        }

        /**
         * Back on Home Settings with the focus on `row`, scrolled so it shows: City, past the first screen since Continue
         * Watching's rows, came back with the focus off screen (and the picker's scroll isn't this list's).
         */
        private void showSettingsRow(int row) {
            screen = HOME_SETTINGS;
            int rows = catRows().length, visible = Math.min(SETTINGS_VISIBLE, rows);
            row = posOf(row);   // a row of the full list, as the group on screen has it
            pickScroll = row < visible ? 0 : Math.max(0, Math.min(row - 3, rows - visible));
            focus = row - pickScroll;
        }

        /** A new page and its code (a new port and token); the old one stops. */
        private void startKeyPage() {
            stopKeyPage();
            InetAddress lan = KeyPage.lanAddress(getContext());
            if (lan == null) {
                setKeyStatus(Ui.tr("The TV isn't on a network: connect it, or type the key."), true);
            } else {
                try {
                    keyPage = new KeyPage(lan, keyWatchmode, keyListener);
                    keyQr = qrBitmap(Qr.encode(keyPage.url));
                    // While the code waits (5 minutes at most), the TV's screensaver doesn't cover it.
                    activity.getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                    setKeyStatus(Ui.tr("Waiting for your phone. The code works for 5 minutes."), false);
                } catch (IOException | RuntimeException e) {
                    stopKeyPage();
                    setKeyStatus(Ui.trf("Error: {error}.", "error", e.getMessage()), true);
                }
            }
            keyRowsChanged();
        }

        void stopKeyPage() {
            if (keyPage != null) keyPage.close();
            keyPage = null;
            keyQr = null;
            activity.getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        }

        /** The QR code's modules as a bitmap, one pixel each, with the light margin readers need (4 modules). */
        private static Bitmap qrBitmap(boolean[][] modules) {
            int quiet = 4, n = modules.length + 2 * quiet;
            int[] pixels = new int[n * n];
            java.util.Arrays.fill(pixels, 0xFFFFFFFF);
            for (int y = 0; y < modules.length; y++) {
                for (int x = 0; x < modules.length; x++) if (modules[y][x]) pixels[(y + quiet) * n + x + quiet] = 0xFF000000;
            }
            return Bitmap.createBitmap(pixels, n, n, Bitmap.Config.ARGB_8888);
        }

        private final KeyPage.Listener keyListener = new KeyPage.Listener() {
            @Override public void checking() {
                handler.post(() -> {
                    keyChecking = true;
                    setKeyStatus(keyWatchmode ? Ui.tr("Checking the key with Watchmode…") : Ui.tr("Checking the key with TMDB…"), false);
                    keyRowsChanged();
                });
            }

            @Override public String accept(String key, boolean watchmode) {
                return watchmode ? saveWatchmodeKey(key) : saveKey(key);
            }

            @Override public void closed(KeyPage page, boolean expired) {
                handler.post(() -> {
                    if (page != keyPage) return;   // an older page, or the key came another way
                    stopKeyPage();
                    if (expired) setKeyStatus(Ui.tr("This code has expired."), false);
                    keyRowsChanged();
                });
            }
        };

        /** Off the UI thread: checks the key with TMDB and saves it if it works. Null when it's saved, else why not. */
        private String saveKey(String pasted) {
            String key = Recs.cleanKey(pasted);
            String why = key.isEmpty() ? Ui.tr("That doesn't look like a TMDB key.") : Recs.checkKey(key);
            if (why == null) Prefs.setTmdbKey(key);
            keyChecked(why, false, Ui.tr("Saved. The picks arrive in a moment."));
            return why;
        }

        /** As saveKey, for the Watchmode key. */
        private String saveWatchmodeKey(String pasted) {
            String key = Recs.cleanKey(pasted);
            String why = key.isEmpty() ? Ui.tr("That doesn't look like a Watchmode key.") : Recs.checkWatchmodeKey(key);
            if (why == null) Prefs.setWatchmodeKey(key);
            keyChecked(why, true, Ui.tr("Saved. The picks' pages arrive in a moment."));
            return why;
        }

        private void keyChecked(String why, boolean watchmode, String saved) {
            handler.post(() -> {
                keyChecking = false;
                if (why == null) Recs.get(getContext()).refreshIfStale();
                if (watchmode == keyWatchmode) {   // not if the other key's screen opened meanwhile
                    if (why == null) {
                        stopKeyPage();   // typed: the phone's page has nothing left to do
                        setKeyStatus(saved, false);
                    } else {
                        setKeyStatus(why, true);
                    }
                }
                keyRowsChanged();
            });
        }

        /** The rows for now: a new code once the last one is used up, typing, and removing a key given on the TV. */
        private void keyRowsChanged() {
            int was = focus < keyRowIds.length ? keyRowIds[focus] : K_TYPE;
            int[] ids = new int[3];
            int n = 0;
            if (keyPage == null && !keyChecking) ids[n++] = K_NEW;
            ids[n++] = K_TYPE;
            if (!(keyWatchmode ? Prefs.watchmodeKey() : Prefs.tmdbKey()).isEmpty()) ids[n++] = K_REMOVE;
            boolean added = n > 0 && ids[0] == K_NEW && (keyRowIds.length == 0 || keyRowIds[0] != K_NEW);
            keyRowIds = java.util.Arrays.copyOf(ids, n);
            if (screen != TMDB_KEY) return;
            focus = 0;   // a new code just became possible: there first
            if (!added) for (int i = 0; i < n; i++) if (ids[i] == was) focus = i;
            invalidate();
            spoken.focusMoved();   // the rows changed under TalkBack: it reads the focused one again
        }

        private void setKeyStatus(String text, boolean error) {
            int width = Math.round((LIST_R - LIST_X - 60) * k);
            TextPaint paint = error ? new TextPaint(warn) : notice;
            keyStatus = StaticLayout.Builder.obtain(text, 0, text.length(), paint, width)
                    .setMaxLines(3).setEllipsize(TextUtils.TruncateAt.END).build();
            if (screen == TMDB_KEY && running) announceForAccessibility(text);   // not over another app
            invalidate();
        }

        private void activateKey() {
            if (focus >= keyRowIds.length) return;
            switch (keyRowIds[focus]) {
                case K_NEW: startKeyPage(); break;
                case K_TYPE: askKey(); break;
                default: askRemoveKey();
            }
        }

        /** The fallback: the key typed with the remote (the on-screen keyboard), then checked as a phone's would be. */
        private void askKey() {
            if (keyChecking) return;
            EditText field = new EditText(activity);
            field.setSingleLine(true);
            field.setHint(keyWatchmode ? Ui.tr("Watchmode key") : Ui.tr("API Read Access Token or API Key"));
            field.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
                    | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
            field.setImeOptions(EditorInfo.IME_ACTION_DONE);
            AlertDialog dialog = new AlertDialog.Builder(activity, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                    .setTitle(keyWatchmode ? Ui.tr("Watchmode key") : Ui.tr("TMDB key"))
                    .setView(field)
                    .setPositiveButton(Ui.tr("Save"), (d, which) -> typedKey(field.getText().toString()))
                    .setNegativeButton(Ui.tr("Cancel"), null)
                    .create();
            field.setOnEditorActionListener((v, action, event) -> {
                dialog.dismiss();
                typedKey(field.getText().toString());
                return true;
            });
            dialog.show();
        }

        private void typedKey(String text) {
            if (text.trim().isEmpty() || keyChecking) return;
            keyChecking = true;
            boolean watchmode = keyWatchmode;
            setKeyStatus(watchmode ? Ui.tr("Checking the key with Watchmode…") : Ui.tr("Checking the key with TMDB…"), false);
            keyRowsChanged();
            new Thread(() -> {
                if (watchmode) saveWatchmodeKey(text);
                else saveKey(text);
            }, "Key").start();
        }

        /** Asks, then forgets the key given on the TV (one built in from config.properties is used again). */
        private void askRemoveKey() {
            AlertDialog dialog = new AlertDialog.Builder(activity, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                    .setTitle(keyWatchmode ? Ui.tr("Remove the Watchmode key?") : Ui.tr("Remove the TMDB key?"))
                    .setPositiveButton(Ui.tr("Remove"), (d, which) -> {
                        if (keyWatchmode) Prefs.setWatchmodeKey("");
                        else Prefs.setTmdbKey("");
                        keyStatus = null;   // the row and Home Settings say it
                        keyRowsChanged();
                        spoken.focusMoved();
                    })
                    .setNegativeButton(Ui.tr("Cancel"), null)
                    .show();
            dialog.getButton(AlertDialog.BUTTON_NEGATIVE).requestFocus();   // one stray OK keeps it
        }

        /** The rows, the code with the steps beside it, the address under it for a phone without a camera, and the status. */
        private void drawKey(Canvas c) {
            float x = LIST_X * k + 30 * k, pitch = LIST_ROW_H + LIST_ROW_GAP;
            pageTitle = keyWatchmode ? Ui.tr("Watchmode key") : Ui.tr("TMDB key");
            int rows = rowCount();
            for (int i = 0; i < rows; i++) {
                float y = (LIST_TOP + 20 + i * pitch) * k;
                rowRect.set(LIST_X * k, y, LIST_R * k, y + LIST_ROW_H * k);
                float f = drawRowBackground(c, i);
                rowLabel.setColor(blend(ink(0xF2000000), INK, f));
                c.drawText(keyLabel(keyRowIds[i]), rowRect.left + 22 * k, rowRect.centerY() + Ui.halfCap(rowLabel), rowLabel);
            }
            float top = (LIST_TOP + 20 + rows * pitch + 16) * k;
            if (keyPurpose != null) {   // what the key is for, then how to get one
                c.save();
                c.translate(x, top);
                keyPurpose.draw(c);
                c.restore();
                top += keyPurpose.getHeight() + 26 * k;
            }
            Bitmap qr = keyQr;
            if (qr != null) {
                int n = qr.getWidth();
                float side = Math.max(1, (int) (QR_SIDE * k / n)) * n;   // whole pixels per module
                tmp.set(x, top, x + side, top + side);
                c.drawBitmap(qr, null, tmp, qrPaint);
            } else {   // used up or expired: where the code goes, until New code
                tmp.set(x, top, x + QR_SIDE * k, top + QR_SIDE * k);
                c.drawRoundRect(tmp, 12 * k, 12 * k, qrSlot);
            }
            float below = top + QR_SIDE * k;
            if (keySteps != null) {
                c.save();
                c.translate(x + (QR_SIDE + 40) * k, top);
                keySteps.draw(c);
                c.restore();
                below = Math.max(below, top + keySteps.getHeight());
            }
            below += 44 * k;
            KeyPage page = keyPage;
            if (page != null) {
                c.drawText(Ui.tr("No camera? On a phone on the same network, open:"), x, below, notice);
                c.drawText(page.url, x, below + 38 * k, keyUrl);
                below += 90 * k;
            }
            StaticLayout status = keyStatus;
            if (status != null) {
                c.save();
                c.translate(x, below - status.getLineBaseline(0));
                status.draw(c);
                c.restore();
            }
        }

        // MARK: - My Photos (sent from a computer: tools/photos.py)

        // MARK: - My Photos from an Immich server (ImmichPhotos)

        private boolean albumsAsked;

        /** My Photos with an Immich server: where they come from, and how many came. */
        private String immichPhotosValue(int photos) {
            if (!albumsAsked) {
                albumsAsked = true;
                ImmichPhotos.loadAlbums(getContext(), this::invalidate);
            }
            String source = Prefs.photoSource();
            if ("default".equals(source)) return Ui.tr("photos|Default");
            if (!Prefs.photos()) return Ui.tr("Off");   // nothing syncs: OK on a choice turns it on again
            String from = "album".equals(source) ? Ui.trf("Immich: {album}", "album", Prefs.photoAlbumName()) : Ui.tr("Immich: all");
            return photos == 0 ? from : from + " · " + Ui.plural("plural|one:{n} photo|other:{n} photos", photos);
        }

        /** OK on My Photos with an Immich server: the picks' photos, all of Immich, or one of its albums. */
        private void openPhotoSources() {
            List<String[]> list = new ArrayList<>();
            list.add(new String[] {"default", Ui.tr("photos|Default")});
            list.add(new String[] {"immich", Ui.tr("Immich: all photos")});
            list.add(new String[] {"album", Ui.tr("Immich albums") + "  ›"});
            openChoices(PICK_PHOTOS, list, Prefs.photoSource());
        }

        private void openAlbums() {
            List<String[]> list = new ArrayList<>();
            for (ImmichPhotos.Album a : ImmichPhotos.albums) list.add(new String[] {a.id, a.name});
            openChoices(PICK_ALBUM, list, "album".equals(Prefs.photoSource()) ? Prefs.photoAlbum() : "");
        }

        /** OK in My Photos' lists: applied (the sync starts now), and back to its row. */
        private void pickPhotoSource() {
            String[] choice = choices.get(pickScroll + focus);
            if (pickFor == PICK_PHOTOS && "album".equals(choice[0])) {
                if (!ImmichPhotos.albums.isEmpty()) {
                    openAlbums();
                    return;
                }
                // Not read yet: the list opens when they come
                ImmichPhotos.loadAlbums(getContext(), () -> {
                    if (screen == PICKER && pickFor == PICK_PHOTOS && !ImmichPhotos.albums.isEmpty()) {
                        openAlbums();
                        spoken.focusMoved();
                    }
                    invalidate();
                });
                return;
            }
            boolean album = pickFor == PICK_ALBUM;
            String source = album ? "album" : choice[0], id = album ? choice[0] : "", name = album ? choice[1] : "";
            if (!source.equals(Prefs.photoSource()) || !id.equals(Prefs.photoAlbum())) {
                Prefs.setPhotoSource(source, id, name);
                ImmichPhotos.sourceChanged(getContext());
            }
            // Also when it's the same choice: My Photos turned off earlier (before the key came) is on again
            Prefs.setPhotos(!"default".equals(source));
            ImmichPhotos.syncIfDue(getContext(), null);   // the new source starts coming now, not at the next home screen
            showSettingsRow(shownRow(PHOTOS_ROW));
        }

        private void searchCity(String name) {
            if (name.trim().isEmpty()) return;
            cityStatus = Ui.tr("Searching…");
            invalidate();
            new Thread(() -> {
                List<String[]> found;
                String error;
                try {
                    found = HomeData.findCity(name);
                    error = found.isEmpty() ? Ui.tr("No city with that name.") : "";
                } catch (Exception e) {
                    found = new ArrayList<>();
                    error = Ui.trf("Couldn't search now: {error}", "error", e.getMessage());
                    AppLog.w("city search: " + e.getMessage());
                }
                List<String[]> result = found;
                String message = error;
                handler.post(() -> {
                    cityStatus = message;
                    if (!result.isEmpty() && screen == HOME_SETTINGS) {
                        cities.clear();
                        cities.addAll(result);
                        openPicker(PICK_CITY);
                        spoken.focusMoved();
                    }
                    invalidate();
                    if (!message.isEmpty()) handler.postDelayed(() -> { cityStatus = ""; invalidate(); }, 4000);
                });
            }).start();
        }

        private boolean scrolling() {
            return screen == MAIN || screen == PICKER || screen == SHELF_EDIT || screen == HOME_SETTINGS || screen == PICK_FROM || screen == WATCH_APPS
                    || iptvScrolls();
        }

        private int listSize() {
            if (screen == MAIN) return MAIN_ROWS;
            if (screen == IPTV_LIST) return iptvLabels().length;
            if (screen == WATCH_APPS) return watchApps == null ? 0 : watchApps.size() + (watchHiddenCount > 0 ? 1 : 0);
            return screen == SHELF_EDIT ? shelfRows.size() : screen == HOME_SETTINGS ? catRows().length : screen == PICK_FROM ? services.size() : pickLabels.size();
        }

        // MARK: - Continue Watching apps

        /** How long the ADB grant gets before Android's permission dialog asks instead. */
        private static final long WATCH_GRANT_MS = 10_000;

        private final Runnable askWatch = this::askWatch;
        private boolean watchPickPending, watchGrantPending;

        /** Stepping through the values only saves them: leaving the row with Continue Watching on asks for the permission. */
        private void commitWatch() {
            if (!watchPickPending) return;
            watchPickPending = false;
            handler.removeCallbacks(askWatch);
            if (Prefs.topContent().equals(Prefs.TOP_CONTINUE) && !WatchNext.allowed(getContext())) {
                HomeMode.requestWatchGrant(getContext());
                watchGrantPending = true;
                handler.postDelayed(askWatch, WATCH_GRANT_MS);
            }
        }

        /** The ADB grant didn't come through (yet): Android's own permission dialog asks instead. */
        private void askWatch() {
            if (!running) return;
            watchGrantPending = false;
            if (Prefs.topContent().equals(Prefs.TOP_CONTINUE) && !WatchNext.allowed(getContext())) {
                activity.requestPermissions(new String[] {WatchNext.PERMISSION}, 1);
            }
        }

        private boolean watchLocked() {
            return !Prefs.topContent().equals(Prefs.TOP_CONTINUE);
        }

        /** Looks for the apps that can feed Continue Watching, in the background (only here, never on the home screen). */
        private void scanWatchApps() {
            final int scan = ++watchScan;
            final Context c = getContext().getApplicationContext();
            new Thread(() -> {
                final List<String[]> found = WatchNext.sources(c);
                handler.post(() -> {
                    if (scan != watchScan) return;
                    watchApps = found;
                    if (screen == WATCH_APPS) {
                        pickScroll = 0;
                        focus = 0;
                        spoken.focusMoved();
                    }
                    invalidate();
                });
            }, "watch-apps").start();
        }

        /** "5 of 7": the apps on, of those found. */
        private String watchCount() {
            if (watchApps == null) return "…";
            Set<String> off = Prefs.watchOff();
            int on = 0;
            for (String[] app : watchApps) if (!off.contains(app[0])) on++;
            return Ui.trf("{on} of {total}", "on", on, "total", watchApps.size());
        }

        private String hiddenLabel() {
            return Ui.trf("Show hidden items ({n})", "n", watchHiddenCount);
        }

        /** Plex's row also holds its sign-in (Plex.java), only in :home where the account is. */
        private static boolean isPlex(String pkg) {
            return Plex.PKG.equals(pkg) && Plex.available();
        }

        /**
         * An app row's value: On or Off; Plex's also says who is signed in ("On · chase"), "Sign in" when no one is,
         * and the code while signing in.
         */
        private String watchValue(String pkg) {
            boolean on = !Prefs.watchOff().contains(pkg);
            if (!isPlex(pkg)) return onOff(on);
            Context c = getContext();
            String code = Plex.code();
            if (code != null) return Ui.trf("{url}, code {code}", "url", Plex.url(), "code", code);
            if (Plex.busy()) return Ui.tr("Connecting…");
            if (!Plex.message().isEmpty()) return Plex.message();
            if (!on) return onOff(false);
            String who = Plex.signedIn(c) ? (Plex.user(c).isEmpty() ? Ui.tr("Signed in") : Plex.user(c)) : Ui.tr("Sign in");
            return Ui.trf("{state} · {account}", "state", onOff(true), "account", who);
        }

        /** OK on Plex: sign in (or out), and on or off in Continue Watching, in one small menu. */
        private void plexMenu() {
            Context c = getContext();
            boolean signedIn = Plex.signedIn(c), signingIn = Plex.busy(), on = !Prefs.watchOff().contains(Plex.PKG);
            // Signed in wins: once the code is typed the account is saved, and only Sign out undoes it.
            String first = signedIn ? Ui.tr("Sign out") : signingIn ? Ui.tr("Cancel sign-in") : Ui.tr("Sign in");
            String[] items = {first, on ? Ui.tr("Turn off") : Ui.tr("Turn on")};
            new AlertDialog.Builder(activity, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                    .setTitle("Plex")   // the row behind it already says who is signed in
                    .setItems(items, (d, which) -> {
                        // Each choice does what its label said, if it still applies (a sign-in may have finished
                        // while the menu was open): Sign in never starts a second account, Sign out only signs out.
                        if (which == 0 && signedIn) {
                            if (Plex.signedIn(c)) Plex.signOut(c);
                        } else if (which == 0 && signingIn) {
                            Plex.cancelSignIn();
                        } else if (which == 0) {
                            // TalkBack reads the row again at each step: the code as it appears, then who signed in.
                            if (!Plex.signedIn(c)) Plex.signIn(c, () -> handler.post(() -> {
                                invalidate();
                                spoken.focusMoved();
                            }));
                        } else {
                            Set<String> off = Prefs.watchOff();
                            if (!off.remove(Plex.PKG)) off.add(Plex.PKG);
                            Prefs.setWatchOff(off);
                        }
                        invalidate();
                        spoken.focusMoved();
                    })
                    .setNegativeButton(Ui.tr("Cancel"), null)
                    .show();
        }

        private void openWatchApps() {
            watchHiddenCount = Prefs.watchHidden().size();
            pickScroll = 0;
            focus = 0;
            screen = WATCH_APPS;
        }

        /** OK: an app on or off, or the hidden items back. */
        private void toggleWatchApp() {
            int at = pickScroll + focus;
            if (watchApps == null || at >= listSize()) return;
            if (at == watchApps.size()) {
                Prefs.setWatchHidden(new HashSet<>());
                watchHiddenCount = 0;
                int size = listSize();
                if (pickScroll > 0 && pickScroll + PICK_VISIBLE > size) pickScroll = Math.max(0, size - PICK_VISIBLE);
                focus = Math.max(0, Math.min(size - pickScroll, PICK_VISIBLE) - 1);
                announceForAccessibility(Ui.tr("Hidden items are back"));
                spoken.focusMoved();
                return;
            }
            String pkg = watchApps.get(at)[0];
            if (isPlex(pkg)) {
                plexMenu();
                return;
            }
            Set<String> off = Prefs.watchOff();
            if (!off.remove(pkg)) off.add(pkg);
            Prefs.setWatchOff(off);
            spoken.focusMoved();
        }

        private void drawWatchApps(Canvas c) {
            Paint heading = Ui.text(Ui.displaySemibold, 34 * k, tone(0xFF6E6E73, 0xFFAEAEB2));
            pageTitle = Ui.tr("Continue Watching apps");
            Paint hint = Ui.text(Ui.regular, 23 * k, ink(0x8C000000));
            if (watchApps == null || watchApps.isEmpty() && watchHiddenCount == 0) {
                c.drawText(watchApps == null ? Ui.tr("Looking for the apps…")
                        : Ui.tr("No app on this TV shares what you watch."), LIST_X * k + 30 * k, (LIST_TOP + 56) * k, hint);
                return;
            }
            Set<String> off = Prefs.watchOff();
            int rows = rowCount();
            for (int i = 0; i < rows; i++) {
                int at = pickScroll + i;
                boolean hiddenRow = at == watchApps.size();
                boolean on = hiddenRow || !off.contains(watchApps.get(at)[0]);
                float y = (LIST_TOP + 20 + i * (LIST_ROW_H + LIST_ROW_GAP)) * k;
                rowRect.set(LIST_X * k, y, LIST_R * k, y + LIST_ROW_H * k);
                float f = drawRowBackground(c, i);
                rowLabel.setColor(blend(on ? ink(0xF2000000) : ink(0x80000000), on ? INK : 0x801C1C1E, f));
                rowValue.setColor(blend(ink(0xB3000000), 0xB31C1C1E, f));
                float base = rowRect.centerY() + Ui.halfCap(rowLabel);
                boolean plex = !hiddenRow && isPlex(watchApps.get(at)[0]);
                String label = hiddenRow ? hiddenLabel() : watchApps.get(at)[1];
                c.drawText(TextUtils.ellipsize(label, new TextPaint(rowLabel), plex ? 260 * k : 560 * k, TextUtils.TruncateAt.END).toString(), rowRect.left + 22 * k, base, rowLabel);
                if (!hiddenRow) {
                    String value = watchValue(watchApps.get(at)[0]);
                    c.drawText(TextUtils.ellipsize(value, new TextPaint(rowValue), plex ? 500 * k : 260 * k, TextUtils.TruncateAt.END).toString(),
                            rowRect.right - 30 * k, base, rowValue);
                }
            }
            float hy = (LIST_TOP + 20 + rows * (LIST_ROW_H + LIST_ROW_GAP) + 36) * k;
            c.drawText(Ui.tr("OK turns an app on or off in Continue Watching."), LIST_X * k + 30 * k, hy, hint);
        }

        // MARK: - Shelf editor

        private void openShelfEditor(boolean top) {
            editingTop = top;
            swapKey = null;
            needPick = false;
            editingInputs = false;
            shelfOrder.clear();
            if (top) {
                shelfOrder.addAll(HomeApps.topButtonKeys());
                rebuildShelfRows(HomeApps.topCandidates());
            } else {
                // Only what the shelf shows: one that was uninstalled would hold a place (and count toward the
                // limit) without a row to take it off. An input the TV lists counts as shown too (see ShelfKeys).
                PackageManager pm = getContext().getPackageManager();
                Set<String> inputs = HomeApps.inputKeys(getContext());
                for (String pkg : HomeApps.shelfPackages(getContext())) {
                    if (HomeApps.launchIntent(pm, pkg) != null || inputs.contains(pkg)) shelfOrder.add(pkg);
                }
                rebuildShelfRows(HomeApps.shelfCandidates(getContext()));
            }
            pickScroll = 0;
            focus = 0;
            screen = SHELF_EDIT;
        }

        private void openInputsEditor() {
            editingTop = false;
            editingInputs = true;
            shelfOrder.clear();
            for (HomeApps.Item it : HomeApps.orderedInputs(getContext())) shelfOrder.add(it.key);
            rebuildShelfRows(HomeApps.inputCandidates(getContext()));
            pickScroll = 0;
            focus = 0;
            screen = SHELF_EDIT;
        }

        /** The order row (shelf only), then selected apps, in shelf order, then the rest in the order they came. */
        private void rebuildShelfRows(List<String[]> candidates) {
            shelfRows.clear();
            if (!editingTop && !editingInputs) shelfRows.add(new String[] {ORDER_ROW, Ui.tr("Shelf order")});
            for (String pkg : shelfOrder) {
                for (String[] cand : candidates) if (cand[0].equals(pkg)) { shelfRows.add(cand); break; }
            }
            for (String[] cand : candidates) {
                if (!shelfOrder.contains(cand[0]) && !cand[0].equals(ORDER_ROW)) shelfRows.add(cand);
            }
        }

        /** The shelf puts the last app opened first, so the places set here don't apply (and can't be changed). */
        private boolean shelfOrderLocked() {
            return !editingTop && !editingInputs && Prefs.shelfRecent();
        }

        /** "My order" deletes the list of apps opened: nothing is kept while the shelf doesn't use it. */
        private void switchShelfOrder() {
            boolean on = !Prefs.shelfRecent();
            Prefs.setShelfRecent(on);
            if (!on) Recent.clear(getContext());
        }

        private String shelfOrderValue() {
            return Prefs.shelfRecent() ? Ui.tr("Last opened first") : Ui.tr("My order");
        }

        /** Same rows after a change: keeps the focus on the app that was focused. */
        private void refreshShelfRows(String focusedPkg) {
            List<String[]> all = new ArrayList<>(shelfRows);
            rebuildShelfRows(all);
            for (int i = 0; i < shelfRows.size(); i++) {
                if (!shelfRows.get(i)[0].equals(focusedPkg)) continue;
                int visible = rowCount();
                if (i < pickScroll) pickScroll = i;
                else if (i >= pickScroll + visible) pickScroll = i - visible + 1;
                focus = i - pickScroll;
                break;
            }
            if (editingTop) Prefs.setTopButtons(shelfOrder);
            else if (editingInputs) saveInputsOrder();
            else Prefs.setShelf(shelfOrder);
        }

        /** The order keeps the place of inputs the TV no longer lists; a hidden one stays hidden until it's shown. */
        private void saveInputsOrder() {
            List<String> saved = Prefs.inputsOrder();
            Prefs.setInputsOrder(VisibleOrder.replace(saved == null ? shelfOrder : saved, shelfOrder));
            List<String> hidden = new ArrayList<>(Prefs.inputsHidden());
            hidden.removeAll(shelfOrder);
            for (String[] row : shelfRows) {
                if (!shelfOrder.contains(row[0]) && !hidden.contains(row[0])) hidden.add(row[0]);
            }
            Prefs.setInputsHidden(hidden);
        }

        /** OK: puts the app on the shelf (at the end) or takes it off. */
        private void toggleShelfApp() {
            if (pickScroll + focus >= shelfRows.size()) return;   // an empty list has no row under OK
            String pkg = shelfRows.get(pickScroll + focus)[0];
            if (pkg.equals(ORDER_ROW)) {
                switchShelfOrder();
                return;
            }
            if (!editingTop && !editingInputs) {
                // The shelf always holds six: OK on one of them picks it, OK on another app puts that one in its place.
                if (shelfOrder.contains(pkg)) {
                    swapKey = pkg.equals(swapKey) ? null : pkg;
                } else if (swapKey != null && shelfOrder.contains(swapKey)) {
                    shelfOrder.set(shelfOrder.indexOf(swapKey), pkg);
                    swapKey = null;
                } else if (shelfOrder.size() < HomeApps.maxShelf(getContext())) {
                    shelfOrder.add(pkg);
                } else {
                    swapKey = null;
                    needPick = true;   // the hint says to pick the app to replace first
                    invalidate();
                    return;
                }
                needPick = false;
                refreshShelfRows(pkg);
                return;
            }
            if (shelfOrder.contains(pkg)) shelfOrder.remove(pkg);
            else if (editingTop || editingInputs || shelfOrder.size() < HomeApps.maxShelf(getContext())) shelfOrder.add(pkg);
            else return;
            refreshShelfRows(pkg);
        }

        /** ← → : moves a shelf app one place earlier or later. */
        private void moveShelfApp(int dir) {
            if (pickScroll + focus >= shelfRows.size()) return;
            String pkg = shelfRows.get(pickScroll + focus)[0];
            if (pkg.equals(ORDER_ROW)) {   // two values: either arrow switches
                switchShelfOrder();
                return;
            }
            if (shelfOrderLocked()) return;
            int at = shelfOrder.indexOf(pkg), to = at + dir;
            if (at < 0 || to < 0 || to >= shelfOrder.size()) return;
            shelfOrder.remove(at);
            shelfOrder.add(to, pkg);
            refreshShelfRows(pkg);
        }

        private void drawShelfEditor(Canvas c) {
            Paint heading = Ui.text(Ui.displaySemibold, 34 * k, tone(0xFF6E6E73, 0xFFAEAEB2));
            pageTitle = editingTop ? Ui.tr("Control Center") : editingInputs ? Ui.tr("Inputs") : Ui.tr("Shelf");
            int rows = rowCount();
            boolean locked = shelfOrderLocked();
            for (int i = 0; i < rows; i++) {
                String[] app = shelfRows.get(pickScroll + i);
                int place = shelfOrder.indexOf(app[0]);
                float y = (LIST_TOP + 20 + i * (LIST_ROW_H + LIST_ROW_GAP)) * k;
                rowRect.set(LIST_X * k, y, LIST_R * k, y + LIST_ROW_H * k);
                float f = drawRowBackground(c, i);
                if (app[0].equals(ORDER_ROW)) {
                    rowLabel.setColor(blend(ink(0xF2000000), INK, f));
                    rowValue.setColor(blend(ink(0xB3000000), 0xB31C1C1E, f));
                    float base = rowRect.centerY() + Ui.halfCap(rowLabel);
                    c.drawText(app[1], rowRect.left + 22 * k, base, rowLabel);
                    c.drawText(shelfOrderValue(), rowRect.right - 30 * k, base, rowValue);
                    continue;
                }
                boolean off = unavailable(i) != null;
                rowLabel.setColor(off ? blend(ink(0x73000000), 0x731C1C1E, f)
                        : blend(place >= 0 ? ink(0xF2000000) : ink(0x80000000), place >= 0 ? INK : 0x801C1C1E, f));
                // The places are greyed while the shelf puts the last app opened first: they don't apply then.
                rowValue.setColor(off ? blend(ink(0x59000000), 0x591C1C1E, f)
                        : locked && place >= 0 ? blend(ink(0x4D000000), 0x4D1C1C1E, f) : blend(ink(0xB3000000), 0xB31C1C1E, f));
                float base = rowRect.centerY() + Ui.halfCap(rowLabel);
                c.drawText(TextUtils.ellipsize(app[1], new TextPaint(rowLabel), 520 * k, TextUtils.TruncateAt.END).toString(), rowRect.left + 22 * k, base, rowLabel);
                float right = rowRect.right - 30 * k;
                if (place >= 0 && !off) {
                    // On the shelf: a check, as in the pickers, after its place.
                    float cw = Symbols.width(getContext(), "check", 26 * k);
                    Symbols.draw(getContext(), c, "check", right - cw / 2, rowRect.centerY(), 26 * k, blend(ink(0xFF000000), INK, f));
                    right -= cw + 16 * k;
                }
                c.drawText(off ? Ui.tr("Unavailable") : place >= 0 ? (app[0].equals(swapKey) ? "⇄ " : "") + "#" + (place + 1) : Ui.tr("shelf|Off"), right, base, rowValue);
            }
            Paint hint = Ui.text(Ui.regular, 23 * k, ink(0x8C000000));
            float hy = (LIST_TOP + 20 + rows * (LIST_ROW_H + LIST_ROW_GAP) + 36) * k;
            if (!editingTop && !editingInputs && HomeApps.lowRam(getContext())) {
                c.drawText(Ui.tr("This TV has little memory, so the shelf holds fewer apps."), LIST_X * k + 30 * k, hy + 38 * k, hint);
            }
            int max = HomeApps.maxShelf(getContext());
            c.drawText((swapKey != null || needPick) && !editingTop && !editingInputs ? Ui.tr("Choose the app that takes its place.")
                    : editingTop ? Ui.tr("OK adds or removes a button. ← → change the order.")
                    : editingInputs ? Ui.tr("OK shows or hides an input. ← → change the order.")
                    : locked && max == Integer.MAX_VALUE ? Ui.tr("OK adds or removes an app. The last one opened comes first.")
                    : locked ? Ui.trf("OK adds or removes (up to {n}). The last one opened comes first.", "n", max)
                    : max == Integer.MAX_VALUE ? Ui.tr("OK adds or removes an app. ← → change the order.")
                    : Ui.trf("OK adds or removes (up to {n}). ← → change the order.", "n", max),
                    LIST_X * k + 30 * k, hy, hint);
        }

        private void openPicker(int which) {
            pickFor = which;
            pickLabels.clear();
            if (which == PICK_CITY) {
                for (String[] city : cities) pickLabels.add(city[0]);
                pickCurrent = -1;
            } else if (which == PICK_LANGUAGE) {
                String[] choices = languageChoices();
                for (String code : choices) {
                    pickLabels.add(code.equals("auto") ? Ui.tr("Automatic") : Ui.languageName(code));
                }
                pickCurrent = java.util.Arrays.asList(choices).indexOf(Prefs.language());
            } else if (which <= PICK_SLEEP) {
                pickCurrent = -1;
                for (int i = 0; i < choices.size(); i++) {
                    pickLabels.add(choices.get(i)[1]);
                    if (choices.get(i)[0].equals(choiceNow)) pickCurrent = i;
                }
            } else {
                pickLabels.addAll(appLabels);
                pickCurrent = appPkgs.indexOf(Prefs.keyApp(Prefs.KEYS[which - 1]));
            }
            int visible = Math.min(PICK_VISIBLE, pickLabels.size());
            int at = Math.max(0, pickCurrent);
            pickScroll = Math.max(0, Math.min(at - 3, pickLabels.size() - visible));
            focus = at - pickScroll;
            screen = PICKER;
        }

        /** A long list (the apps): nine rows at a time, the one in use checked. */
        private void drawPicker(Canvas c) {
            Paint heading = Ui.text(Ui.displaySemibold, 34 * k, tone(0xFF6E6E73, 0xFFAEAEB2));
            String title = pickFor == PICK_CITY ? Ui.tr("City")
                    : pickFor == PICK_LANGUAGE ? Ui.tr("Language")
                    : pickFor == PICK_SLEEP ? Ui.tr("Sleep Timer") : pickFor == PICK_PLACE ? Ui.tr("Position")
                    : pickFor == PICK_PHOTOS ? Ui.tr("My Photos") : pickFor == PICK_ALBUM ? Ui.tr("Immich albums")
                    : pickFor == PICK_YOUTUBE ? Ui.tr("YouTube App") : pickFor == PICK_LIVE ? Ui.tr("Live TV button")
                    : keyLabels()[pickFor - 1];
            pageTitle = title;
            int rows = rowCount();
            for (int i = 0; i < rows; i++) {
                int at = pickScroll + i;
                float y = (LIST_TOP + 20 + i * (LIST_ROW_H + LIST_ROW_GAP)) * k;
                rowRect.set(LIST_X * k, y, LIST_R * k, y + LIST_ROW_H * k);
                float f = drawRowBackground(c, i);
                boolean off = unavailable(i) != null;
                rowLabel.setColor(off ? blend(ink(0x73000000), 0x731C1C1E, f) : blend(ink(0xF2000000), INK, f));
                // A long name (an Immich album) stops short of the check mark.
                c.drawText(TextUtils.ellipsize(pickLabels.get(at), new TextPaint(rowLabel), rowRect.width() - 130 * k,
                        TextUtils.TruncateAt.END).toString(), rowRect.left + 22 * k, rowRect.centerY() + Ui.halfCap(rowLabel), rowLabel);
                if (off) {
                    rowValue.setColor(blend(ink(0x59000000), 0x591C1C1E, f));
                    c.drawText(Ui.tr("Unavailable"), rowRect.right - 30 * k, rowRect.centerY() + Ui.halfCap(rowLabel), rowValue);
                } else if (at == pickCurrent) {
                    float cw = Symbols.width(getContext(), "check", 26 * k);
                    Symbols.draw(getContext(), c, "check", rowRect.right - 30 * k - cw / 2, rowRect.centerY(), 26 * k, blend(ink(0xFF000000), INK, f));
                }
            }
            Paint hint = Ui.text(Ui.regular, 23 * k, ink(0x8C000000));
            float hy = (LIST_TOP + 20 + rows * (LIST_ROW_H + LIST_ROW_GAP) + 36) * k;
            c.drawText((pickScroll + focus + 1) + " / " + pickLabels.size() + "  ·  " + Ui.tr("OK picks, Back cancels."),
                    LIST_X * k + 30 * k, hy, hint);
        }

        /** "Some" only when one of the services the TV has is off (one it doesn't have, a typo in hide_services, or one found by name that starts off, doesn't count). */
        private void countServicesOff() {
            someServicesOff = false;
            for (String[] service : Recs.installedServices(getContext())) someServicesOff |= service[0].indexOf('.') < 0 && Prefs.serviceOff(service[0]);
        }

        private void toggleService() {
            int at = pickScroll + focus;
            if (at >= services.size()) return;
            String key = services.get(at)[0];
            Prefs.setServiceOff(key, !Prefs.serviceOff(key));
        }

        /** Picks from: one row per streaming service on the TV, On or Off. */
        private void drawServices(Canvas c) {
            Paint heading = Ui.text(Ui.displaySemibold, 34 * k, tone(0xFF6E6E73, 0xFFAEAEB2));
            pageTitle = Ui.tr("Picks from");
            int rows = Math.min(PICK_VISIBLE, services.size());
            for (int i = 0; i < rows; i++) {
                float y = (LIST_TOP + 20 + i * (LIST_ROW_H + LIST_ROW_GAP)) * k;
                rowRect.set(LIST_X * k, y, LIST_R * k, y + LIST_ROW_H * k);
                float f = drawRowBackground(c, i);
                rowLabel.setColor(blend(ink(0xF2000000), INK, f));
                rowValue.setColor(blend(ink(0xB3000000), 0xB31C1C1E, f));
                float base = rowRect.centerY() + Ui.halfCap(rowLabel);
                String[] service = services.get(pickScroll + i);   // the list scrolls past 9 services, like the pickers
                c.drawText(service[1], rowRect.left + 22 * k, base, rowLabel);
                c.drawText(onOff(!Prefs.serviceOff(service[0])), rowRect.right - 30 * k, base, rowValue);
            }
            Paint hint = Ui.text(Ui.regular, 23 * k, ink(0x8C000000));
            float hy = (LIST_TOP + 20 + rows * (LIST_ROW_H + LIST_ROW_GAP) + 36) * k;
            c.drawText(services.isEmpty() ? Ui.tr("No streaming apps on this TV.")
                    : Ui.tr("Titles from a service that is off are left out of the picks."),
                    LIST_X * k + 30 * k, hy, hint);
        }

        private void drawList(Canvas c) {
            clampHomeScroll();
            boolean keys = screen == REMOTE_KEYS;
            String[] labels = listLabels();
            String[] values = listValues();
            Paint heading = Ui.text(Ui.displaySemibold, 34 * k, tone(0xFF6E6E73, 0xFFAEAEB2));
            pageTitle = screen == IPTV_MENU ? Ui.tr("TV Settings") : screen == IPTV_LIST ? iptvTitle() : keys ? Ui.tr("Remote Buttons") : screen == POWER ? Ui.tr("Sleep Timer") : screen == PICKS ? Ui.tr("Picks") : catName();
            float pitch = LIST_ROW_H + LIST_ROW_GAP;
            int from = keys ? 0 : Math.min(pickScroll, Math.max(0, labels.length - rowCount()));
            int rows = keys ? Math.min(labels.length, values.length)
                    : Math.min(rowCount(), Math.min(labels.length, values.length) - from);
            for (int i = 0; i < rows; i++) {
                float y = (LIST_TOP + 20 + i * pitch) * k;
                rowRect.set(LIST_X * k, y, LIST_R * k, y + LIST_ROW_H * k);
                float f = drawRowBackground(c, i);
                rowLabel.setColor(blend(ink(0xF2000000), INK, f));
                boolean locked = unavailable(i) != null, watchOff = screen == HOME_SETTINGS && !keys && full(hs(from + i)) == WATCH_ROW && watchLocked();
                if (locked) values[from + i] = Ui.tr("Unavailable");
                rowValue.setColor(blend(locked ? ink(0x59000000) : ink(0xB3000000), locked ? 0x591C1C1E : 0xB31C1C1E, f));
                if (watchOff) rowValue.setColor(blend(ink(0x59000000), 0x591C1C1E, f));
                if (locked || watchOff) rowLabel.setColor(blend(ink(0x73000000), 0x731C1C1E, f));
                float base = rowRect.centerY() + Ui.halfCap(rowLabel);
                c.drawText(labels[from + i], rowRect.left + 22 * k, base, rowLabel);
                float right = rowRect.right - 30 * k;
                if (screen == HOME_SETTINGS && !keys && !locked && full(hs(from + i)) == WATCH_ROW) {
                    float cw = Symbols.width(getContext(), "chevron_right", 22 * k);
                    Symbols.draw(getContext(), c, "chevron_right", right - cw / 2, rowRect.centerY(), 22 * k,
                            blend(watchOff ? ink(0x33000000) : ink(0x66000000), watchOff ? 0x331C1C1E : 0x991C1C1E, f));
                    right -= cw + 16 * k;
                }
                // A long value (an update that failed, a city) stops short of its label.
                float room = right - rowRect.left - 70 * k - rowLabel.measureText(labels[from + i]);
                c.drawText(TextUtils.ellipsize(values[from + i], rowValueFit, room, TextUtils.TruncateAt.END).toString(),
                        right, base, rowValue);
            }
            Paint hint = Ui.text(Ui.regular, 23 * k, ink(0x8C000000));
            float hy = (LIST_TOP + 20 + rows * pitch + 36) * k;
            // A list longer than the screen says where we are in it, as the app picker does. Photos say where they come
            // from; on the Sleep Timer screen, the timer and Position open a list on OK.
            String where = rows < labels.length ? (from + focus + 1) + " / " + labels.length + "  ·  " : "";
            c.drawText(where + (screen == HOME_SETTINGS && full(hs(from + focus)) == PHOTOS_ROW ? (ImmichPhotos.configured(getContext())
                    ? Ui.tr("OK chooses where they come from: default, Immich or an album.")
                    : Photos.files(getContext()).isEmpty()
                    ? Ui.tr("Send them from a computer: see “Your own photos” in the README.")
                    : Ui.tr("OK opens them; the arrows turn them on or off."))
                    : screen == POWER && powerRow() != P_SHOW && unavailable(focus) == null ? Ui.tr("OK opens the list. ← → change the value.")
                    : screen == HOME_SETTINGS && full(hs(from + focus)) == POWER_ON_ROW && unavailable(focus) == null
                    ? Ui.tr("Only after a full start, not from standby.")
                    : screen == HOME_SETTINGS && full(hs(from + focus)) == FOLDERS_ROW ? Ui.tr("In All Apps, hold OK on an app or a folder.")
                    : screen == HOME_SETTINGS && full(hs(from + focus)) == BURN_IN_ROW
                    ? Ui.tr("For OLED TVs: the screen shifts a few pixels every 90 seconds.")
                    : screen == HOME_SETTINGS && hs(from + focus) == exportRow() ? Ui.tr("OK saves your choices to a file. No keys go in it.")
                    : screen == HOME_SETTINGS && hs(from + focus) == importRow() ? Ui.tr("OK restores your choices from that file.")
                    : screen == HOME_SETTINGS && (hs(from + focus) == keyRow() || hs(from + focus) == watchmodeRow()) ? Ui.tr("OK: send it from your phone, or type it.")
                    : screen == HOME_SETTINGS && hs(from + focus) == updatesRow() ? (Updates.ready(updates, installed)
                    ? Ui.tr("OK installs it; Android asks first.") : Ui.tr("OK checks for a new version."))
                    : Ui.tr("OK or the arrows change the value.")), LIST_X * k + 30 * k, hy, hint);
            if (keys) {
                c.drawText(RemoteKeys.KTC ? Ui.tr("Netflix, YouTube and Prime Video: the TV itself controls those buttons.")
                        : RemoteKeys.SONY ? Ui.tr("Sony default: the button opens what it always did.")
                        : RemoteKeys.VESTEL ? Ui.tr("Vestel default: the button opens what it always did.")
                        : RemoteKeys.PHILIPS_GTV ? Ui.tr("Philips default: the button opens what it always did.")
                        : RemoteKeys.STEM_NETFLIX || RemoteKeys.JVC_SKYWORTH || RemoteKeys.XIAOMI_AFKR0
                        ? Ui.tr("The other buttons: the TV itself controls them.")
                        : RemoteKeys.XIAOMI ? Ui.tr("Xiaomi default: the button opens what it always did.")
                        : RemoteKeys.HISENSE ? Ui.tr("Netflix: the TV itself controls that button.")
                        : RemoteKeys.GOOGLE_STREAMER ? Ui.tr("The other buttons: the TV itself controls them.")
                        : RemoteKeys.ONN ? Ui.tr("onn default: the button opens what it always did.")
                        : RemoteKeys.supported() ? Ui.tr("Disney and Globoplay: the TV itself controls those buttons.")
                        : Ui.tr("TCL remote buttons: on this TV they work as always."), LIST_X * k + 30 * k, hy + 38 * k, hint);
                // No key service on this TV (RemoteKeys.FILTER_SAFE): inside other apps the buttons do nothing.
                if (!RemoteKeys.FILTER_SAFE) c.drawText(Ui.tr("On this TV they work on tvOS's home screen only."),
                        LIST_X * k + 30 * k, hy + 76 * k, hint);
            }
        }

        /**
         * USB or wireless debugging is on (Developer options); an unreadable setting counts as on, so it never blocks.
         * Wireless alone is enough where `adb tcpip 5555` opened the port (Chromecast with Google TV, #195).
         */
        private static boolean debuggingOn(Context c) {
            android.content.ContentResolver r = c.getContentResolver();
            return android.provider.Settings.Global.getInt(r, android.provider.Settings.Global.ADB_ENABLED, 1) != 0
                    || android.provider.Settings.Global.getInt(r, "adb_wifi_enabled", 0) != 0;
        }

        private boolean probing;   // one look at the port at a time: a second OK meanwhile opens no second dialog

        /**
         * The settings say debugging is off: the dialog only if port 5555 is closed too (firmware whose ADB listens
         * with the setting off still switches, and *Original* must never be held back by a setting). Off the UI thread.
         */
        private void switchOrAsk(String mode) {
            if (probing) return;
            probing = true;
            new Thread(() -> {
                boolean open = Adb.listening();
                post(() -> {
                    probing = false;
                    if (!isAttachedToWindow()) return;   // the screen closed meanwhile: no dialog on a gone window
                    if (!open) askDebugging();
                    else if (screen == HOME_CHOICE && !busy()) startSwitch(mode);
                });
            }, "AdbPort").start();
        }

        private boolean debuggingAsked; // once per Settings screen: Cancel isn't asked again until it opens anew

        /**
         * In tvOS mode with debugging off and port 5555 closed, the boot check, an update's check, *Original*
         * and the watchdog can't reach the TV's ADB: offered here too, not only when a mode is chosen (a Yandex TV
         * updated with it off got only "Couldn't check tvOS").
         */
        private void checkDebugging() {
            Context c = getContext();
            if (debuggingAsked || HomeMode.AMAZON || HomeMode.phone(c) || busy() || debuggingOn(c)) return;
            if (!HomeMode.FREE.equals(state.optString("mode"))) return;
            debuggingAsked = true;
            new Thread(() -> {
                boolean open = Adb.listening();
                post(() -> {
                    if (!open && isAttachedToWindow() && running) askDebugging(Ui.tr("tvOS checks the home screen and brings back the original through the TV's own debugging. Turn on USB debugging in Developer options."));
                });
            }, "AdbPort").start();
        }

        /** The main menu's row `row`, scrolled into view as the other long lists do. */
        private void focusMain(int row) {
            pickScroll = row < PICK_VISIBLE ? 0 : Math.max(0, Math.min(row - 3, MAIN_ROWS - PICK_VISIBLE));
            focus = row - pickScroll;
        }

        private void startSwitch(String mode) {
            requestedAt = HomeMode.request(getContext(), mode);
            pendingAt = SystemClock.uptimeMillis();
            stalled = false;
            screen = MAIN;
            focusMain(0);
            for (Spring s : pop) s.snap(0);
            invalidate();
            spoken.focusMoved();
        }

        /** Debugging is off: offers the TV's Developer options, where it is turned on. */
        private void askDebugging() {
            askDebugging(Ui.tr("tvOS changes the home screen through the TV's own debugging. Turn on USB debugging in Developer options, then come back and choose again."));
        }

        private void askDebugging(String message) {
            new AlertDialog.Builder(activity, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                    .setTitle(Ui.tr("USB debugging is off"))
                    .setMessage(message)
                    .setPositiveButton(Ui.tr("Developer options"), (d, which) -> openDeveloperOptions())
                    .setNegativeButton(Ui.tr("Cancel"), null)
                    .show();
        }

        /**
         * The TV's Developer options. Some hide them in their settings and still open them by the standard request (a
         * Yandex TV, YNDX-00092); where nothing answers, About, where pressing Build seven times shows them.
         */
        private void openDeveloperOptions() {
            Context c = getContext();
            try {
                c.startActivity(new Intent(android.provider.Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                return;
            } catch (android.content.ActivityNotFoundException | SecurityException e) {
                AppLog.w("no Developer options to open: " + e.getMessage());
            }
            try {
                c.startActivity(new Intent(android.provider.Settings.ACTION_DEVICE_INFO_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                Toast.makeText(c, Ui.tr("Press Build seven times to show Developer options."), Toast.LENGTH_LONG).show();
            } catch (android.content.ActivityNotFoundException | SecurityException e) {
                Toast.makeText(c, Ui.tr("This TV doesn't open its Developer options."), Toast.LENGTH_LONG).show();
            }
        }

        private void activate() {
            Context c = getContext();
            if (tellWhy()) return;
            if (screen == IPTV_MENU) {
                iptvCat = focus;
                screen = IPTV_LIST;
                focus = 0;
                for (Spring sp : pop) sp.snap(0);
                invalidate();
                spoken.focusMoved();
                return;
            }
            if (screen == IPTV_LIST) {
                activateIptv();
                invalidate();
                spoken.focusMoved();
                return;
            }
            if (screen == HOME_CHOICE) {
                boolean wantFree = focus == 0;
                // tvOS again while a launcher they installed holds Home: the switch takes it back.
                boolean already = wantFree ? freeActive() && !homeTaken
                        : HomeMode.ORIGINAL.equals(state.optString("mode", HomeMode.ORIGINAL));
                // Fire TV's switch needs no ADB (the key service and the state file, #539): never this dialog there.
                if (!already && !busy() && !HomeMode.AMAZON && !debuggingOn(c)) {
                    // Both ways go through the TV's own debugging: with it off the switch can only fail.
                    switchOrAsk(wantFree ? HomeMode.FREE : HomeMode.ORIGINAL);
                    return;
                }
                if (!already && !busy()) {
                    requestedAt = HomeMode.request(c, wantFree ? HomeMode.FREE : HomeMode.ORIGINAL);
                    pendingAt = SystemClock.uptimeMillis();
                    stalled = false;
                }
                screen = MAIN;
                focusMain(0);
            } else if (screen == PICKER && pickFor == PICK_CITY) {
                String[] city = cities.get(pickScroll + focus);
                Prefs.setCity(city[1], city[2], city[3]);
                HomeData.get(c).settingsChanged();
                showSettingsRow(shownRow(CITY_ROW));
            } else if (screen == PICKER && pickFor == PICK_YOUTUBE) {
                pickYoutube();
            } else if (screen == PICKER && pickFor == PICK_LIVE) {
                pickLive();
            } else if (screen == PICKER && (pickFor == PICK_PHOTOS || pickFor == PICK_ALBUM)) {
                pickPhotoSource();
            } else if (screen == PICKER && pickFor <= PICK_SLEEP) {
                pickPower();
            } else if (screen == PICKER && pickFor == PICK_LANGUAGE) {
                Prefs.setLanguage(languageChoices()[pickScroll + focus]);
                SleepOverlay.update(c);   // the pill speaks it too
                focus = 0;
                pickScroll = 0;
                screen = HOME_SETTINGS;
            } else if (screen == PICKER) {
                int at = pickScroll + focus;
                Prefs.setKeyApp(Prefs.KEYS[pickFor - 1], appPkgs.get(at));
                HomeMode.ensureRemoteService(c, 3_000);
                focus = pickFor - 1;
                screen = REMOTE_KEYS;
            } else if (screen == SHELF_EDIT) {
                toggleShelfApp();
                invalidate();
                spoken.focusMoved();
                return;
            } else if (screen == WATCH_APPS) {
                toggleWatchApp();
                invalidate();
                return;
            } else if (screen == HOME_SETTINGS && full(hs(pickScroll + focus)) == WATCH_ROW) {
                if (watchLocked()) return;
                openWatchApps();
            } else if (screen == REMOTE_KEYS) {
                openPicker(focus + 1);
            } else if (screen == HOME_SETTINGS && hs(pickScroll + focus) == 0) {
                openPicker(PICK_LANGUAGE);
            } else if (screen == HOME_SETTINGS && hs(pickScroll + focus) == YOUTUBE_ROW) {
                openYoutubeApps();
            } else if (screen == HOME_SETTINGS && full(hs(pickScroll + focus)) == LIVE_BUTTON_ROW) {
                openLiveButton();
            } else if (screen == HOME_SETTINGS && full(hs(pickScroll + focus)) == CITY_ROW) {
                askCity();
                return;
            } else if (screen == HOME_SETTINGS && full(hs(pickScroll + focus)) == PHOTOS_ROW && ImmichPhotos.configured(getContext())) {
                openPhotoSources();
            } else if (screen == HOME_SETTINGS && full(hs(pickScroll + focus)) == PHOTOS_ROW) {
                // My Photos: each one, its place, in the screensaver or not, the home screen's (PhotosActivity)
                if (!Photos.files(getContext()).isEmpty()) activity.startActivity(new Intent(activity, PhotosActivity.class));
                return;
            } else if (screen == HOME_SETTINGS && hs(pickScroll + focus) == exportRow()) {
                exportSettings();
                return;
            } else if (screen == HOME_SETTINGS && hs(pickScroll + focus) == importRow()) {
                askImport();
                return;
            } else if (screen == HOME_SETTINGS && hs(pickScroll + focus) == updatesRow()) {
                updateNow();
                return;
            } else if (screen == HOME_SETTINGS && (hs(pickScroll + focus) == keyRow() || hs(pickScroll + focus) == watchmodeRow())) {
                openKeyScreen(hs(pickScroll + focus) == watchmodeRow());
            } else if (screen == TMDB_KEY) {
                activateKey();
                invalidate();
                spoken.focusMoved();
                return;
            } else if (screen == HOME_SETTINGS && full(hs(pickScroll + focus)) == PICKS_ROW) {
                countServicesOff();
                screen = PICKS;
                pickScroll = 0;   // this list is short: it draws from row 0
                focus = 0;
            } else if (screen == PICKS && focus == 1) {
                services.clear();
                services.addAll(Recs.installedServices(c));
                screen = PICK_FROM;
                pickScroll = 0;
                focus = 0;
            } else if (screen == PICK_FROM) {
                toggleService();
                invalidate();
                return;
            } else if (screen == POWER) {
                activatePower();
            } else if (screen == PICKS && focus == traktRow()) {
                traktOk();
                invalidate();
                return;
            } else if (screen == PICKS) {
                adjust(1);
                invalidate();
                return;
            } else if (screen == HOME_SETTINGS) {
                adjust(1);
                invalidate();
                return;
            } else if (pickScroll + focus == 0) {
                if (busy()) return;
                screen = HOME_CHOICE;
                pickScroll = 0;
                focus = freeActive() ? 0 : 1;
                homeTaken = freeActive() && HomeMode.homeIsTheirs(getContext());
            } else if (pickScroll + focus == 1) {
                pause();
                activity.showPreview();
            } else if (pickScroll + focus >= M_DISPLAY && pickScroll + focus <= M_MAINT) {
                homeCat = pickScroll + focus - M_DISPLAY;
                youtubeApps = homeCat == 2 ? HomeApps.youtubeApps(getContext()) : new ArrayList<String[]>();
                screen = HOME_SETTINGS;
                focus = 0;
                pickScroll = 0;
                watchApps = null;
                scanWatchApps();
            } else if (pickScroll + focus == M_SHELF) {
                pickScroll = 0;
                openShelfEditor(false);
            } else if (pickScroll + focus == M_TOP) {
                pickScroll = 0;
                openShelfEditor(true);
            } else if (pickScroll + focus == M_INPUTS) {
                pickScroll = 0;
                openInputsEditor();
            } else if (pickScroll + focus == M_REMOTE) {
                pickScroll = 0;
                HomeMode.ensureRemoteService(c, 0);   // the buttons work from inside other apps through this service
                loadApps();
                screen = REMOTE_KEYS;
                focus = 0;
            } else if (pickScroll + focus == M_SLEEP) {
                pickScroll = 0;
                screen = POWER;
                focus = 0;
            } else if (pickScroll + focus == M_IPTV) {
                pickScroll = 0;
                screen = IPTV_MENU;
                focus = 0;
                loadIptv();
            } else {
                // As the drawer's TV Settings: where nothing answers the standard request (an HY300 Pro+ in tvOS
                // mode, #379), Android TV's own settings, and never a crash.
                HomeApps.open(activity, HomeApps.tvSettings(), null);
            }
            for (Spring s : pop) s.snap(0);
            invalidate();
            spoken.focusMoved();
        }
    }
}
