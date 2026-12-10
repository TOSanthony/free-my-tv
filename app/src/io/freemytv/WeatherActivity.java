package io.freemytv;

import android.app.Activity;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.os.Bundle;
import android.util.DisplayMetrics;
import android.view.KeyEvent;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;

/**
 * The forecast, opened by the Weather tile: the folder's design (a glass panel with the name in a plate above it), light
 * or dark as the home screen is. Now, the next hours or days, sunrise and sunset. OK or Back closes it.
 */
public final class WeatherActivity extends Activity {
    /** The home screen's glass (same process, as the Control Center's) and whether it looked dark when this opened. */
    static volatile Scene scene;
    static volatile boolean darkLook;
    static volatile boolean lookSet;
    /** The home screen blurred, as behind a folder (it arrives a moment after the activity opens), and the view to redraw. */
    static volatile android.graphics.Bitmap backdrop;
    static volatile View live;
    private WeatherView view;
    private HomeData data;
    private final HomeData.Listener listener = () -> {
        if (view != null) view.postInvalidate();
    };

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        Ui.init(this);
        Window w = getWindow();
        w.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(Color.TRANSPARENT));
        w.setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT);   // the glass is drawn over the whole screen
        DisplayMetrics dm = getResources().getDisplayMetrics();
        float k = dm.widthPixels / 1920f;
        view = new WeatherView(this, k);
        live = view;
        setContentView(view);
        data = HomeData.get(this);
        data.addListener(listener);
        data.refreshIfStale();
    }

    @Override protected void onStart() {
        super.onStart();
        if (data != null) data.refreshIfStale();
    }

    /** Leaving for another app or the home screen closes it. */
    @Override protected void onStop() {
        super.onStop();
        if (!isFinishing()) finish();
    }

    @Override protected void onDestroy() {
        scene = null;
        lookSet = false;
        backdrop = null;
        live = null;
        if (data != null) data.removeListener(listener);
        super.onDestroy();
    }

    @Override public boolean dispatchKeyEvent(KeyEvent e) {
        if (e.getAction() == KeyEvent.ACTION_UP && (e.getKeyCode() == KeyEvent.KEYCODE_DPAD_CENTER
                || e.getKeyCode() == KeyEvent.KEYCODE_ENTER || e.getKeyCode() == KeyEvent.KEYCODE_NUMPAD_ENTER)) {
            finish();
            return true;
        }
        return super.dispatchKeyEvent(e);
    }

    private static final class WeatherView extends View {
        private static final int SMOKE = 0xFF111113;
        private final float k;
        private final boolean night;
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF panel = new RectF(), plate = new RectF();
        private final Paint title, big, body, dim, small, right, plateText;

        WeatherView(Context c, float k) {
            super(c);
            this.k = k;
            night = lookSet ? darkLook : HomeData.get(c).isNight(System.currentTimeMillis());
            setFocusable(true);
            int ink = night ? 0xFFF2F5FA : 0xFF1D1D1F;
            title = Ui.text(Ui.medium, 44 * k, ink);
            big = Ui.numbers(Ui.semibold, 150 * k, ink);
            body = Ui.text(Ui.medium, 44 * k, ink);
            dim = Ui.numbers(Ui.regular, 40 * k, dim(ink, 0.7f));
            small = Ui.numbers(Ui.regular, 36 * k, dim(ink, 0.7f));
            right = Ui.text(Ui.medium, 36 * k, dim(ink, 0.55f));
            right.setTextAlign(Paint.Align.RIGHT);
            small.setTextAlign(Paint.Align.CENTER);
            plateText = Ui.text(Ui.displaySemibold, 46 * k, night ? 0xFFB9B9BD : 0xFF4A4946);
            plateText.setTextAlign(Paint.Align.CENTER);
        }

        private int ink() {
            return night ? 0xFFF2F5FA : 0xFF1D1D1F;
        }

        private static int dim(int color, float a) {
            return (color & 0x00FFFFFF) | (Math.round(255 * a) << 24);
        }

        @Override protected void onDraw(Canvas c) {
            float w = getWidth(), h = getHeight();
            fill.setStyle(Paint.Style.FILL);
            android.graphics.Bitmap back = backdrop;
            if (back != null) {   // frosted: the screen blurred, then a light or smoked veil, as behind a folder
                plate.set(0, 0, w, h);
                fill.setColor(0xFFFFFFFF);
                c.drawBitmap(back, null, plate, fill);
                fill.setColor(night ? 0x66000000 : 0x59FFFFFF);
            } else {
                fill.setColor(night ? 0xCC101014 : 0xB8F4F4F8);
            }
            c.drawRect(0, 0, w, h, fill);
            // The folder's panel: 1424 x 904 at (248, 126), with its name's plate 20 above it.
            panel.set(248 * k, 126 * k, 1672 * k, 1030 * k);
            Scene sc = scene;
            if (sc != null) {
                sc.glass(c, panel, 70 * k, night ? SMOKE : 0xFFFFFFFF, 0.5f, 0, 0, 0.03f, 1);
            } else {
                fill.setColor(night ? 0xFF303033 : 0xFFD8D8DA);
                c.drawRoundRect(panel, 70 * k, 70 * k, fill);
            }
            HomeData.Weather wx = HomeData.get(getContext()).weather;
            String name = Prefs.city().isEmpty() ? Ui.tr("Weather") : Prefs.city();
            float pw = plateText.measureText(name) + 63 * k, ph = 78 * k, cx = panel.centerX(), bottom = panel.top - 20 * k;
            plate.set(cx - pw / 2, bottom - ph, cx + pw / 2, bottom);
            fill.setColor(night ? 0xCC3A3A3C : 0xE6D9D5CA);
            c.drawRoundRect(plate, 16 * k, 16 * k, fill);
            c.drawText(name, cx, plate.centerY() + Ui.halfCap(plateText), plateText);

            float x = panel.left + 96 * k, x2 = panel.right - 96 * k, top = panel.top;
            if (Double.isNaN(wx.temp)) {
                c.drawText(Ui.tr("No weather data right now."), x, top + 150 * k, dim);
                return;
            }
            int rain = HomeData.rainInHours(wx, System.currentTimeMillis());
            if (rain >= 0) {
                c.drawText(rain == 0 ? Ui.tr("Rain now") : Ui.trf("Rain in {hours} h", "hours", rain), x2, top + 110 * k, right);
            }
            String symbol = Symbols.weather(wx.code, wx.isDay);
            float size = 150 * k, sw = Symbols.width(getContext(), symbol, size);
            Symbols.draw(getContext(), c, symbol, x + sw / 2, top + 215 * k, size, ink());
            String deg = HomeData.degrees(wx.temp);
            c.drawText(deg, x + sw + 36 * k - Ui.leftBearing(big, deg), top + 265 * k, big);
            c.drawText(HomeData.condition(wx.code, wx.isDay), x, top + 360 * k, body);
            c.drawText(HomeData.highLow(wx, "   "), x, top + 418 * k, dim);

            fill.setColor(dim(ink(), 0.14f));
            c.drawRoundRect(x, top + 468 * k, x2, top + 470 * k, k, k, fill);

            boolean days = Prefs.forecast().equals("days") && !wx.days.isEmpty();
            int n = days ? Math.min(5, wx.days.size()) : Math.min(6, wx.hours.size());
            float colW = (x2 - x) / Math.max(1, n);
            for (int i = 0; i < n; i++) {
                float mx = x + colW * (i + 0.5f);
                String label = days ? HomeData.weekday(wx.days.get(i)) : HomeData.hour(wx.hours.get(i));
                String code = days ? Symbols.weather(wx.dayCode.get(i), true) : Symbols.weather(wx.hourCode.get(i), wx.hourDay.get(i));
                c.drawText(label, mx, top + 545 * k, small);
                Symbols.draw(getContext(), c, code, mx, top + 625 * k, 68 * k, ink());
                if (days) {
                    String max = HomeData.degrees(wx.dayMax.get(i)), min = HomeData.degrees(wx.dayMin.get(i));
                    float maxW = body.measureText(max), minW = dim.measureText(min), gap = 8 * k, left = mx - (maxW + gap + minW) / 2;
                    c.drawText(max, left, top + 715 * k, body);
                    c.drawText(min, left + maxW + gap, top + 715 * k, dim);
                } else {
                    String t = HomeData.degrees(wx.hourTemp.get(i));
                    c.drawText(t, mx - body.measureText(t) / 2, top + 715 * k, body);
                }
            }

            float sx = x, base = top + 810 * k;
            if (wx.sunrise != 0) sx = sun(c, "sunrise", Ui.trf("Sunrise {time}", "time", Ui.time(wx.sunrise)), sx, base) + 48 * k;
            if (wx.sunset != 0) sun(c, "sunset", Ui.trf("Sunset {time}", "time", Ui.time(wx.sunset)), sx, base);
        }

        private float sun(Canvas c, String symbol, String label, float x, float base) {
            float size = 32 * k, sw = Symbols.width(getContext(), symbol, size);
            Symbols.draw(getContext(), c, symbol, x + sw / 2, base - Ui.halfCap(dim), size, dim(ink(), 0.7f));
            Paint left = Ui.text(Ui.regular, 34 * k, dim(ink(), 0.7f));
            c.drawText(label, x + sw + 12 * k, base, left);
            return x + sw + 12 * k + left.measureText(label);
        }
    }
}
