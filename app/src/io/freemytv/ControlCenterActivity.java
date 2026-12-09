package io.freemytv;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.LinearGradient;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.graphics.drawable.ColorDrawable;
import android.os.Build;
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
 * The Control Center (the home screen's top button): a few separate glass buttons at the top right, over the home
 * screen, with no panel behind them. A big Turn off tile, pills for Network, Sound, Inputs and the Sleep Timer, and a
 * row of round buttons for Display, Accessibility, Bluetooth and Free My TV's own Settings. The focused one grows and turns bright.
 * Turn off and the Sleep Timer go through the TV's own ADB (Free My TV mode); the others open the TV's own screens.
 * Back closes it.
 */
public class ControlCenterActivity extends Activity {
    private static final String TV_SETTINGS = "com.android.tv.settings";
    private static final int POWER = 0, NETWORK = 1, SOUND = 2, INPUTS = 3, SLEEP = 4, DISPLAY = 5, ACCESS = 6, BLUETOOTH = 7,
            SETTINGS = 8, COUNT = 9;
    /** The window in a 1920×1080 space (top right); the buttons are placed inside it. */
    private static final float S = 0.85f;
    /** Where the buttons sit in the window (room around them for the glass screen behind), and the glass's margin. */
    private static final float OX = 1380, OY = 180, BW = 480;
    // Each button's box in the window: x, y, width, height (a round one is square).
    private static final float[][] BOX = {
        {14, 20, 224, 224}, {252, 26, 212, 96}, {252, 142, 212, 96}, {20, 259, 212, 94}, {252, 259, 212, 94},
        {20, 375, 94, 94}, {136, 375, 94, 94}, {252, 375, 94, 94}, {368, 375, 94, 94},
    };

    /** The home screen blurred (ScreenBlur), set by the home screen just before this opens; both run in :home. */
    static volatile Bitmap backdrop;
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
        if (Build.VERSION.SDK_INT >= 31) {   // real blur where the TV allows it; elsewhere the veil alone holds
            try {
                getWindow().setBackgroundBlurRadius(60);
            } catch (RuntimeException e) {
                AppLog.w("control center: no window blur");
            }
        }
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
        backdrop = null;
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
            case DISPLAY:
                return open(new Intent(Settings.ACTION_DISPLAY_SETTINGS).setPackage(TV_SETTINGS),
                        new Intent(Settings.ACTION_DISPLAY_SETTINGS));
            case ACCESS:
                return open(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
            case BLUETOOTH:
                return open(HomeApps.bluetoothScreens());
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
        private final Bitmap frost = backdrop;   // taken once: the next opening gets its own
        private final Paint photo = new Paint(Paint.FILTER_BITMAP_FLAG);
        private LinearGradient tint, sheen;
        private RadialGradient[] glows;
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
            night = HomeData.get(c).isNight(System.currentTimeMillis());
            name[POWER] = Ui.tr("Turn off");
            name[NETWORK] = Ui.tr("Network");
            name[SOUND] = Ui.tr("Sound");
            name[INPUTS] = Ui.tr("Inputs");
            name[SLEEP] = Ui.tr("Sleep Timer");
            name[DISPLAY] = Ui.tr("Display");
            name[ACCESS] = Ui.tr("Accessibility");
            name[BLUETOOTH] = Ui.tr("Bluetooth");
            name[SETTINGS] = Ui.tr("Settings");
            symbol[NETWORK] = "wifi";
            symbol[SOUND] = "speaker";
            symbol[INPUTS] = "hdmi";
            symbol[SLEEP] = "bedtime";
            symbol[DISPLAY] = "tv_settings";
            symbol[ACCESS] = "accessibility";
            symbol[BLUETOOTH] = "bluetooth";
            symbol[SETTINGS] = "settings";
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
                    for (int i = 0; i < COUNT; i++) out.add(i + 1);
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
            // The glass screen: a veil over everything (white by day, smoked at night) with faint colored light in it.
            tint = night ? new LinearGradient(0, 0, 0, h, 0xCC15151A, 0xE60A0A0D, Shader.TileMode.CLAMP)
                    : new LinearGradient(0, 0, 0, h, 0xB8F4F4F8, 0xD6E4E4EC, Shader.TileMode.CLAMP);
            sheen = new LinearGradient(0, 0, 0, h * 0.5f, night ? 0x1AFFFFFF : 0x55FFFFFF, 0x00FFFFFF, Shader.TileMode.CLAMP);
            float gr = Math.max(w, h) * 0.55f;
            glows = new RadialGradient[] {
                new RadialGradient(w * 0.85f, h * 0.15f, gr, 0x337A4DFF, 0x007A4DFF, Shader.TileMode.CLAMP),
                new RadialGradient(w * 0.15f, h * 0.85f, gr, 0x2622C4FF, 0x0022C4FF, Shader.TileMode.CLAMP),
            };
            for (int i = 0; i < COUNT; i++) {
                cx[i] = (b[i][0] + b[i][2] / 2) * k;
                cy[i] = (b[i][1] + b[i][3] / 2) * k;
            }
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
                if (i == POWER || i >= DISPLAY) {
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

        private int neighbour(int dx, int dy) {
            int best = -1;
            float bestScore = Float.MAX_VALUE;
            for (int i = 0; i < COUNT; i++) {
                if (i == focus) continue;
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
            drawGlass(c, Math.min(1, s * 1.3f));
            c.save();
            c.scale(0.92f + 0.08f * s, 0.92f + 0.08f * s, getWidth() * (OX + BW) / 1920f, getHeight() * OY / 1080f);
            c.saveLayerAlpha(all, Math.round(255 * Math.min(1, s * 1.5f)));
            for (int i = 0; i < COUNT; i++) if (i != focus) drawButton(c, i);
            drawButton(c, focus);   // the focused one on top: it grows over its neighbours
            c.restore();
            c.restore();
            if (moving) {
                postOnAnimation(frame);
            } else {
                lastFrame = 0;
            }
        }

        /** The glass screen over the whole home screen, under the buttons; `a` fades it in. */
        private void drawGlass(Canvas c, float a) {
            if (frost != null) {   // frosted: the home screen blurred, then a lighter tint (the blur does most of the work)
                photo.setAlpha(Math.round(255 * a));
                c.drawBitmap(frost, null, all, photo);
                fill.setColor(night ? 0x66000000 : 0x59FFFFFF);
                fill.setAlpha(Math.round(Color.alpha(night ? 0x66000000 : 0x59FFFFFF) * a));
                c.drawRect(all, fill);
            } else {
                fill.setAlpha(Math.round(255 * a));
                fill.setShader(tint);
                c.drawRect(all, fill);
                fill.setShader(null);
            }
            for (int i = 0; i < glows.length; i++) {
                fill.setShader(glows[i]);
                fill.setAlpha(Math.round(255 * a));
                c.drawRect(all, fill);
            }
            fill.setShader(sheen);
            fill.setAlpha(Math.round(255 * a));
            c.drawRect(all, fill);
            fill.setShader(null);
            fill.setAlpha(255);
        }

        private void drawButton(Canvas c, int i) {
            float f = Math.max(0, Math.min(1, grow[i].value));
            float w = b[i][2] * k, h = b[i][3] * k;
            float r = Math.min(w, h) * (i == POWER ? 0.21f : 0.5f);
            float scale = 1 + 0.07f * f - (i == focus ? 0.03f * press.value : 0);
            boolean off = (i == POWER || i == SLEEP) && !adb;
            c.save();
            c.scale(scale, scale, cx[i], cy[i]);
            rect.set(cx[i] - w / 2, cy[i] - h / 2, cx[i] + w / 2, cy[i] + h / 2);
            // A soft shadow under it, then the glass: smoked gray at rest, bright when focused.
            for (int g = 3; g >= 1; g--) {
                shade.setColor(Color.argb(Math.round(14 + 14 * f), 0, 0, 0));
                c.drawRoundRect(rect.left - g * 3 * u, rect.top - g * 2 * u + 6 * u, rect.right + g * 3 * u,
                        rect.bottom + g * 4 * u + 6 * u, r + g * 4 * u, r + g * 4 * u, shade);
            }
            fill.setColor(blend(night ? 0xD2505056 : 0xE0404046, night ? 0xF4EDEDF2 : 0xFFFFFFFF, f));
            c.drawRoundRect(rect, r, r, fill);
            rim.setStrokeWidth(1.8f * u);
            rim.setColor(Color.argb(Math.round(70 + 100 * f), 255, 255, 255));
            rect.inset(0.9f * u, 0.9f * u);
            c.drawRoundRect(rect, r - 0.9f * u, r - 0.9f * u, rim);
            int ink = blend(0xFFFFFFFF, 0xFF1D1D1F, f);
            if (off) ink = Color.argb(120, Color.red(ink), Color.green(ink), Color.blue(ink));
            if (i == POWER) {
                drawPowerSymbol(c, cx[i], cy[i] - 22 * u, 34 * u, ink);
                text.setColor(ink);
                text.setTextAlign(Paint.Align.CENTER);
                c.drawText(name[i], cx[i], cy[i] + 74 * u, text);
                text.setTextAlign(Paint.Align.LEFT);
            } else if (i >= DISPLAY) {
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
