package io.freemytv;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.ColorDrawable;
import android.os.Bundle;
import android.os.SystemClock;
import android.provider.Settings;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityNodeProvider;
import android.widget.Toast;

import java.util.List;

/**
 * The Control Center (the home screen's top button): a tvOS-style gray card at the top right, over the home
 * screen, with no panel behind them. A big Turn off tile, pills for Network, Sound, Inputs and the Sleep Timer, and a
 * row of round buttons for Display, Accessibility, Bluetooth and Free My TV's own Settings. The focused one grows and turns bright.
 * Turn off and the Sleep Timer go through the TV's own ADB (Free My TV mode); the others open the TV's own screens.
 * Back closes it.
 */
public class ControlCenterActivity extends Activity {
    private static final String TV_SETTINGS = "com.android.tv.settings";
    private static final int POWER = 0, NETWORK = 1, SOUND = 2, INPUTS = 3, SLEEP = 4, SLOT0 = 5, COUNT = 9;
    /** What each round button does (Settings > Control Center picks them): the key of each slot, null for an empty one. */
    private final String[] slotKeys = new String[COUNT];
    /** The window in a 1920×1080 space (top right); the buttons are placed inside it. */
    private static final float S = 0.85f;
    /** Where the buttons sit in the window (room around them for the glass screen behind), and the glass's margin. */
    private static final float OX = 1380, OY = 180, BW = 480;
    /** The card's right edge and top in the 1920×1080 space: under the home screen's mini dock (its right edge, its bottom + 16: 103 + 33.4 + 16). */
    private static final float PANEL_RIGHT = 1840, PANEL_TOP = 152;
    // Each button's box in the window: x, y, width, height (a round one is square).
    private static final float[][] BOX = {
        {14, 20, 224, 224}, {252, 26, 212, 96}, {252, 142, 212, 96}, {20, 259, 212, 94}, {252, 259, 212, 94},
        {20, 375, 94, 94}, {136, 375, 94, 94}, {252, 375, 94, 94}, {368, 375, 94, 94},
    };

    /** The home screen's glass (same process): the card is drawn with the dock's own glass, over the same frosted background. */
    static volatile Scene scene;
    /** Whether the home screen looked dark when this opened (full-screen picks are always dark). */
    static volatile boolean darkLook;
    static volatile boolean lookSet;
    private ControlView view;
    private Click click;

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Ui.init(this);
        click = new Click(this);
        DisplayMetrics dm = getResources().getDisplayMetrics();
        float k = dm.widthPixels / 1920f;
        WindowManager.LayoutParams lp = getWindow().getAttributes();
        lp.gravity = Gravity.TOP | Gravity.START;
        lp.width = WindowManager.LayoutParams.MATCH_PARENT;   // the glass behind covers the whole screen
        lp.height = WindowManager.LayoutParams.MATCH_PARENT;
        getWindow().setAttributes(lp);
        getWindow().setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        overridePendingTransition(0, 0);
        view = new ControlView(this, k);
        setContentView(view);
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        view.close();
    }

    @Override protected void onStop() {
        super.onStop();
        if (!isFinishing()) finish();
    }

    @Override public void finish() {
        super.finish();
        overridePendingTransition(0, 0);
    }

    @Override protected void onDestroy() {
        scene = null;
        lookSet = false;
        click.release();
        super.onDestroy();
    }

    @Override public boolean dispatchKeyEvent(KeyEvent event) {
        if (view.onKey(event)) return true;
        return super.dispatchKeyEvent(event);
    }

    private boolean open(Intent... intents) {
        HomeMode.holdHome(this, 6_000);   // Fire TV: TV Settings is the launcher's own window
        for (Intent intent : intents) {
            try {
                startActivity(new Intent(intent).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                return true;
            } catch (ActivityNotFoundException | SecurityException e) {
                AppLog.w("control center: couldn't open " + intent + ": " + e.getMessage());
            }
        }
        return false;
    }

    /** What OK does on a button; true closes the Control Center. */
    private boolean act(int id) {
        switch (id) {
            case POWER:
                if (!Capabilities.adb(this)) return needsMode();
                SleepTimer.turnOffNow(this);
                return true;
            case SLEEP:
                if (!Capabilities.adb(this)) return needsMode();
                SleepTimer.next(this);
                return false;   // stays open: each press is the next time, and the pill shows it
            case NETWORK:
                return open(network());
            case SOUND:
                return open(new Intent("com.android.tv.action.VIEW_SOUND_SETTINGS").setPackage(TV_SETTINGS),
                        new Intent(Settings.ACTION_SOUND_SETTINGS));
            case INPUTS:
                return open(new Intent(this, HomeActivity.class).putExtra(HomeActivity.EXTRA_INPUTS, true));
            default:
                return slot(slotKeys[id]);
        }
    }

    /** The name and symbol of a round button's key. */
    private static String[] meta(String key) {
        switch (key) {
            case HomeApps.TOP_LIVE: return new String[] {Ui.tr("light|Live TV"), "tv"};
            case HomeApps.TOP_INPUTS: return new String[] {Ui.tr("HDMI Inputs"), "hdmi"};
            case HomeApps.TOP_RECENTS: return new String[] {Ui.tr("Recent Apps"), "recents"};
            case HomeApps.TOP_STORE: return new String[] {Ui.tr("App Store"), "store"};
            case HomeApps.TOP_BLUETOOTH: return new String[] {Ui.tr("Bluetooth"), "bluetooth"};
            case HomeApps.TOP_DISPLAY: return new String[] {Ui.tr("Display"), "tv_settings"};
            case HomeApps.TOP_ACCESS: return new String[] {Ui.tr("Accessibility"), "accessibility"};
            default: return new String[] {Ui.tr("light|Settings"), "settings"};
        }
    }

    /** A round button's action, by the key it holds (HomeApps.TOP_*). */
    private boolean slot(String key) {
        if (key == null) return false;
        switch (key) {
            case HomeApps.TOP_LIVE:   // as the Live TV button of the home screen
                return HomeApps.open(this, HomeApps.liveButton(this), null);
            case HomeApps.TOP_INPUTS:
                return open(new Intent(this, HomeActivity.class).putExtra(HomeActivity.EXTRA_INPUTS, true));
            case HomeApps.TOP_RECENTS:
                if (!Capabilities.adb(this)) return needsMode();
                return open(new Intent(this, HomeActivity.class).putExtra(HomeActivity.EXTRA_RECENTS, true));
            case HomeApps.TOP_STORE: {
                String pkg = HomeApps.storePackage(this);
                Intent launch = pkg == null ? null : getPackageManager().getLaunchIntentForPackage(pkg);
                if (launch == null) {
                    Toast.makeText(this, Ui.trf("Couldn't open {app}.", "app", Ui.tr("App Store")), Toast.LENGTH_LONG).show();
                    return false;
                }
                return open(launch);
            }
            case HomeApps.TOP_BLUETOOTH:
                return open(HomeApps.bluetoothScreens());
            case HomeApps.TOP_DISPLAY:
                return open(new Intent(Settings.ACTION_DISPLAY_SETTINGS).setPackage(TV_SETTINGS),
                        new Intent(Settings.ACTION_DISPLAY_SETTINGS));
            case HomeApps.TOP_ACCESS:
                return open(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
            default:   // Free My TV's own settings (on Fire TV they are reached only this way)
                return open(new Intent().setComponent(new ComponentName(this, SettingsActivity.class))
                        .putExtra(SettingsActivity.EXTRA_SETTINGS, true));
        }
    }

    private boolean needsMode() {
        Toast.makeText(this, Ui.tr("Needs Free My TV mode: turn it on in Home Screen."), Toast.LENGTH_LONG).show();
        return false;
    }

    /** As the quick panel: Philips' WIFI_SETTINGS opens the whole settings, so there Android's network page goes first. */
    private static Intent[] network() {
        Intent wifi = new Intent(Settings.ACTION_WIFI_SETTINGS);
        if (!RemoteKeys.PHILIPS_GTV) return new Intent[] {wifi};
        return new Intent[] {new Intent().setClassName(TV_SETTINGS, TV_SETTINGS + ".connectivity.NetworkActivity"), wifi};
    }

    private final class ControlView extends View {
        private final float k, u;   // u: k for sizes inside a button, which are a little smaller than the layout
        private final float[][] b = new float[COUNT][4];
        private final boolean adb;
        private final String[] name = new String[COUNT], symbol = new String[COUNT];
        private final String[][] lines = new String[COUNT][];
        private final float[] cx = new float[COUNT], cy = new float[COUNT];
        private final Spring[] grow = new Spring[COUNT];
        private final Spring show = new Spring(0.5f, 0.78f, 0), press = new Spring(0.22f, 0.6f, 0);
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG), rim = new Paint(Paint.ANTI_ALIAS_FLAG),
                shade = new Paint(Paint.ANTI_ALIAS_FLAG), text, big = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF rect = new RectF(), all = new RectF();
        private final Spoken spoken;
        private final boolean night;
        private final RectF panel = new RectF();
        private int focus;
        private boolean closing;
        private long lastFrame;
        private final Runnable frame = new Runnable() {
            @Override public void run() {
                invalidate();
            }
        };

        ControlView(Context c, float k) {
            super(c);
            this.k = k;
            this.u = k * S;
            for (int i = 0; i < COUNT; i++) {   // shrunk toward the top right corner
                b[i][0] = OX + BW - (BW - BOX[i][0]) * S;
                b[i][1] = OY + BOX[i][1] * S;
                b[i][2] = BOX[i][2] * S;
                b[i][3] = BOX[i][3] * S;
            }
            adb = Capabilities.adb(c);
            night = lookSet ? darkLook : HomeData.get(c).isNight(System.currentTimeMillis());
            name[POWER] = Ui.tr("Turn off");
            name[NETWORK] = Ui.tr("Network");
            name[SOUND] = Ui.tr("Sound");
            name[INPUTS] = Ui.tr("Inputs");
            name[SLEEP] = Ui.tr("Sleep Timer");
            List<String> keys = HomeApps.controlKeys(c);
            for (int s = 0; s < HomeApps.CONTROL_SLOTS; s++) {
                int i = SLOT0 + s;
                slotKeys[i] = s < keys.size() ? keys.get(s) : null;
                if (slotKeys[i] == null) continue;
                String[] meta = meta(slotKeys[i]);
                name[i] = meta[0];
                symbol[i] = meta[1];
            }
            symbol[NETWORK] = "wifi";
            symbol[SOUND] = "speaker";
            symbol[INPUTS] = "hdmi";
            symbol[SLEEP] = "bedtime";
            text = Ui.text(Ui.semibold, 27 * u, Color.WHITE);
            big.setStyle(Paint.Style.STROKE);
            big.setStrokeCap(Paint.Cap.ROUND);
            rim.setStyle(Paint.Style.STROKE);
            for (int i = 0; i < COUNT; i++) {
                grow[i] = new Spring(0.34f, 0.7f, 0);
                if (symbol[i] != null) Symbols.warm(c, symbol[i], 36 * u);
            }
            focus = adb ? POWER : NETWORK;
            grow[focus].snap(1);
            setFocusable(true);
            spoken = new Spoken(this, new Spoken.Source() {
                @Override public void items(List<Integer> out) {
                    for (int i = 0; i < COUNT; i++) if (shown(i)) out.add(i + 1);
                }
                @Override public String text(int id) { return name[id - 1]; }
                @Override public boolean bounds(int id, Rect out) {
                    float[] r = b[id - 1];
                    out.set(Math.round(r[0] * k), Math.round(r[1] * k), Math.round((r[0] + r[2]) * k), Math.round((r[1] + r[3]) * k));
                    return true;
                }
                @Override public int focused() { return focus + 1; }
                @Override public void focus(int id) {
                    setFocus(id - 1);
                }
                @Override public void click(int id) { select(); }
            });
            show.target = 1;
            refresh();
        }

        @Override public AccessibilityNodeProvider getAccessibilityNodeProvider() {
            return spoken;
        }

        @Override protected void onSizeChanged(int w, int h, int oldw, int oldh) {
            all.set(0, 0, w, h);
            // The card goes just under the home screen's mini dock, its right edge on the dock's.
            float pad = 22 * u, r0 = 0, t0 = 1e9f;
            for (int i = 0; i < COUNT; i++) {
                r0 = Math.max(r0, (b[i][0] + b[i][2]) * k);
                t0 = Math.min(t0, b[i][1] * k);
            }
            float dx = (PANEL_RIGHT * k - (r0 + pad)) / k, dy = (PANEL_TOP * k - (t0 - pad)) / k;
            for (int i = 0; i < COUNT; i++) {
                b[i][0] += dx;
                b[i][1] += dy;
            }
            float l = 1e9f, t = 1e9f, r = 0, bt = 0;
            for (int i = 0; i < COUNT; i++) {
                cx[i] = (b[i][0] + b[i][2] / 2) * k;
                cy[i] = (b[i][1] + b[i][3] / 2) * k;
                l = Math.min(l, b[i][0] * k);
                t = Math.min(t, b[i][1] * k);
                r = Math.max(r, (b[i][0] + b[i][2]) * k);
                bt = Math.max(bt, (b[i][1] + b[i][3]) * k);
            }
            panel.set(l - pad, t - pad, r + pad, bt + pad);
            refresh();
        }

        @Override protected void onAttachedToWindow() {
            super.onAttachedToWindow();
            spoken.readAgain();
        }

        @Override protected void onDetachedFromWindow() {
            removeCallbacks(frame);
            super.onDetachedFromWindow();
        }

        void close() {
            if (closing) return;
            closing = true;
            show.target = 0;
            invalidate();
        }

        /** The texts: long names split over two lines; the timer's second line is what's left. Not while drawing. */
        private void refresh() {
            for (int i = 0; i < COUNT; i++) {
                if (i == POWER || i >= SLOT0) {
                    lines[i] = new String[] {name[i]};
                    continue;
                }
                float room = (b[i][2] - 112 * S) * k;
                String first = name[i];
                String second = null;
                int minutes = i == SLEEP && adb ? SleepTimer.minutesLeft(getContext()) : 0;
                int space = first.indexOf(' ');
                if (i == SLEEP) {
                    second = minutes > 0 ? SleepTimer.duration(minutes) : null;
                    if (second != null && space > 0) first = first.substring(0, space);
                    else if (space > 0) {
                        second = first.substring(space + 1);
                        first = first.substring(0, space);
                    }
                } else if (space > 0 && text.measureText(first) > room) {
                    second = first.substring(space + 1);
                    first = first.substring(0, space);
                }
                lines[i] = second == null ? new String[] {first} : new String[] {first, second};
            }
        }

        private void setFocus(int i) {
            if (i == focus) return;
            grow[focus].target = 0;
            focus = i;
            grow[focus].target = 1;
            invalidate();
        }

        /** An empty round slot (fewer buttons chosen in Settings) draws and takes nothing. */
        private boolean shown(int i) {
            return i < SLOT0 || slotKeys[i] != null;
        }

        private int neighbour(int dx, int dy) {
            int best = -1;
            float bestScore = Float.MAX_VALUE;
            for (int i = 0; i < COUNT; i++) {
                if (i == focus || !shown(i)) continue;
                float ox = cx[i] - cx[focus], oy = cy[i] - cy[focus];
                float along = dx != 0 ? ox * dx : oy * dy;
                if (along <= 8 * k) continue;
                float score = along + 2 * (dx != 0 ? Math.abs(oy) : Math.abs(ox));
                if (score < bestScore) {
                    bestScore = score;
                    best = i;
                }
            }
            return best;
        }

        boolean onKey(KeyEvent e) {
            if (closing) return true;
            boolean down = e.getAction() == KeyEvent.ACTION_DOWN;
            switch (e.getKeyCode()) {
                case KeyEvent.KEYCODE_BACK:
                case KeyEvent.KEYCODE_NOTIFICATION:
                    if (!down) close();
                    return true;
                case KeyEvent.KEYCODE_DPAD_UP:
                case KeyEvent.KEYCODE_DPAD_DOWN:
                case KeyEvent.KEYCODE_DPAD_LEFT:
                case KeyEvent.KEYCODE_DPAD_RIGHT:
                    if (down) {
                        int code = e.getKeyCode();
                        int n = neighbour(code == KeyEvent.KEYCODE_DPAD_RIGHT ? 1 : code == KeyEvent.KEYCODE_DPAD_LEFT ? -1 : 0,
                                code == KeyEvent.KEYCODE_DPAD_DOWN ? 1 : code == KeyEvent.KEYCODE_DPAD_UP ? -1 : 0);
                        if (n >= 0) {
                            click.move();
                            setFocus(n);
                            spoken.focusMoved();
                        }
                    }
                    return true;
                case KeyEvent.KEYCODE_DPAD_CENTER:
                case KeyEvent.KEYCODE_ENTER:
                    if (down && e.getRepeatCount() == 0) {
                        press.target = 1;
                        invalidate();
                    } else if (!down) {
                        press.target = 0;
                        invalidate();
                        if (spoken.keyClick()) select();
                    }
                    return true;
                default:
                    return false;
            }
        }

        private void select() {
            click.open();
            if (act(focus)) {
                closing = true;
                finish();
                return;
            }
            refresh();
            invalidate();
        }

        @Override protected void onDraw(Canvas c) {
            long now = SystemClock.uptimeMillis();
            float dt = lastFrame == 0 ? 0.016f : Math.min(0.05f, (now - lastFrame) / 1000f);
            lastFrame = now;
            boolean moving = show.step(dt) | press.step(dt);
            for (int i = 0; i < COUNT; i++) moving |= grow[i].step(dt);
            if (closing && show.value < 0.03f) {
                finish();
                return;
            }
            float s = Math.max(0, show.value);
            c.save();
            c.scale(0.92f + 0.08f * s, 0.92f + 0.08f * s, panel.right, panel.top);
            drawPanel(c, Math.min(1, s * 1.3f));
            c.saveLayerAlpha(all, Math.round(255 * Math.min(1, s * 1.5f)));
            for (int i = 0; i < COUNT; i++) if (i != focus && shown(i)) drawButton(c, i);
            drawButton(c, focus);   // the focused one on top: it grows over its neighbours
            c.restore();
            c.restore();
            if (moving) {
                postOnAnimation(frame);
            } else {
                lastFrame = 0;
            }
        }

        /** The card behind the buttons: the dock's glass (blurred background, smoked at night, white by day). */
        private void drawPanel(Canvas c, float a) {
            float r = 60 * u;
            Scene sc = scene;
            if (sc != null) {
                sc.liquid(c, panel, r, night ? 0xFF111113 : 0xFFFFFFFF, night ? 0.12f : 0.03f, night ? 0.08f : 0.02f,
                        (night ? 34 : 30) * k, (night ? 28 : 22) * k, night ? 0.95f : 0.65f, a);
                return;
            }
            fill.setColor(night ? 0xFF303033 : 0xFFD8D8DA);   // no glass to borrow: a plain card
            fill.setAlpha(Math.round(255 * a));
            c.drawRoundRect(panel, r, r, fill);
            fill.setAlpha(255);
        }

        private void drawButton(Canvas c, int i) {
            float f = Math.max(0, Math.min(1, grow[i].value));
            float w = b[i][2] * k, h = b[i][3] * k;
            float r = Math.min(w, h) * (i == POWER ? 0.21f : 0.5f);
            float scale = 1;   // no zoom: only the colour tells which one is selected
            boolean off = (i == POWER || i == SLEEP) && !adb;
            c.save();
            c.scale(scale, scale, cx[i], cy[i]);
            rect.set(cx[i] - w / 2, cy[i] - h / 2, cx[i] + w / 2, cy[i] + h / 2);
            fill.setColor(blend(night ? 0x8C0A0A0C : 0x66FFFFFF, night ? 0xFFF7F7FA : 0xB00A0A0C, f));
            c.drawRoundRect(rect, r, r, fill);
            int ink = night ? blend(0xFFFFFFFF, 0xFF1D1D1F, f) : blend(0xFF2A2A2C, 0xFFFFFFFF, f);   // dark: white tile, dark ink; light: dark tile, white ink
            if (off) ink = Color.argb(120, Color.red(ink), Color.green(ink), Color.blue(ink));
            if (i == POWER) {
                drawPowerSymbol(c, cx[i], cy[i] - 22 * u, 34 * u, ink);
                text.setColor(ink);
                text.setTextAlign(Paint.Align.CENTER);
                c.drawText(name[i], cx[i], cy[i] + 74 * u, text);
                text.setTextAlign(Paint.Align.LEFT);
            } else if (i >= SLOT0) {
                Symbols.draw(getContext(), c, symbol[i], cx[i], cy[i], 36 * u, ink);
            } else {
                float left = cx[i] - w / 2;
                Symbols.draw(getContext(), c, symbol[i], left + 48 * u, cy[i], 36 * u, i == SLEEP && off ? ink : ink);
                text.setColor(ink);
                String[] l = lines[i];
                float line = 30 * u;
                float y = cy[i] + Ui.halfCap(text) - (l.length - 1) * line / 2;
                for (String t : l) {
                    c.drawText(t, left + 88 * u, y, text);
                    y += line;
                }
            }
            c.restore();
        }

        /** The power symbol: an open ring with a short bar through its gap. */
        private void drawPowerSymbol(Canvas c, float x, float y, float radius, int color) {
            big.setColor(color);
            big.setStrokeWidth(7 * u);
            rect.set(x - radius, y - radius, x + radius, y + radius);
            c.drawArc(rect, -60, 300, false, big);
            c.drawLine(x, y - radius * 1.15f, x, y - radius * 0.1f, big);
        }

        private int blend(int a, int b, float f) {
            return Color.argb(
                    Math.round(Color.alpha(a) + (Color.alpha(b) - Color.alpha(a)) * f),
                    Math.round(Color.red(a) + (Color.red(b) - Color.red(a)) * f),
                    Math.round(Color.green(a) + (Color.green(b) - Color.green(a)) * f),
                    Math.round(Color.blue(a) + (Color.blue(b) - Color.blue(a)) * f));
        }
    }
}
