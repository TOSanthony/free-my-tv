package io.freemytv;

import android.app.Activity;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.os.Bundle;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;

/**
 * The forecast in a popup, opened by the Weather tile on the shelf: now, the next hours or days, sunrise and sunset.
 * What the old weather card of the bottom drawer showed. OK or Back closes it. Plain drawing, no images or animations.
 */
public final class WeatherActivity extends Activity {
    private WeatherView view;
    private HomeData data;
    private final HomeData.Listener listener = () -> {
        if (view != null) view.postInvalidate();
    };

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        Ui.init(this);
        Window w = getWindow();
        w.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
        w.setDimAmount(0.3f);
        w.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(Color.TRANSPARENT));
        w.setGravity(Gravity.CENTER);
        setFinishOnTouchOutside(true);
        DisplayMetrics dm = getResources().getDisplayMetrics();
        float k = dm.widthPixels / 1920f;
        view = new WeatherView(this, k);
        setContentView(view);
        w.setLayout(Math.round(WeatherView.W * k), Math.round(WeatherView.H * k));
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
        /** The popup in a 1920×1080 space. */
        static final float W = 1180, H = 780;
        private static final int INK = 0xFFF2F5FA, DIM = 0xB3F2F5FA, FAINT = 0x80F2F5FA, PANEL = 0xF2141A24;
        private final float k;
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private android.graphics.Shader tint, sheen, rimShader;
        private final Paint title, big, body, dim, small, right;

        WeatherView(Context c, float k) {
            super(c);
            this.k = k;
            setFocusable(true);
            title = Ui.text(Ui.medium, 40 * k, INK);
            big = Ui.numbers(Ui.semibold, 120 * k, INK);
            body = Ui.text(Ui.medium, 38 * k, INK);
            dim = Ui.numbers(Ui.regular, 34 * k, DIM);
            small = Ui.numbers(Ui.regular, 30 * k, DIM);
            right = Ui.text(Ui.medium, 30 * k, FAINT);
            right.setTextAlign(Paint.Align.RIGHT);
            small.setTextAlign(Paint.Align.CENTER);
        }

        @Override protected void onSizeChanged(int w, int h, int oldw, int oldh) {
            // Smoked glass, as the home screen's panels: tinted, a sheen at the top and a bright rim.
            tint = new android.graphics.LinearGradient(0, 0, 0, h, 0xE62C3340, 0xEB151A24, android.graphics.Shader.TileMode.CLAMP);
            sheen = new android.graphics.LinearGradient(0, 0, 0, h * 0.42f, 0x2EFFFFFF, 0x00FFFFFF, android.graphics.Shader.TileMode.CLAMP);
            rimShader = new android.graphics.LinearGradient(0, 0, w, h, new int[] {0xB3FFFFFF, 0x1AFFFFFF, 0x14FFFFFF, 0x66FFFFFF},
                    new float[] {0, 0.35f, 0.65f, 1}, android.graphics.Shader.TileMode.CLAMP);
        }

        @Override protected void onDraw(Canvas c) {
            float w = getWidth(), h = getHeight();
            fill.setStyle(Paint.Style.FILL);
            fill.setShader(tint);
            c.drawRoundRect(0, 0, w, h, 40 * k, 40 * k, fill);
            fill.setShader(sheen);
            c.drawRoundRect(0, 0, w, h, 40 * k, 40 * k, fill);
            fill.setShader(null);
            fill.setStyle(Paint.Style.STROKE);
            fill.setStrokeWidth(1.8f * k);
            fill.setShader(rimShader);
            c.drawRoundRect(k, k, w - k, h - k, 40 * k, 40 * k, fill);
            fill.setShader(null);
            fill.setStyle(Paint.Style.FILL);

            HomeData.Weather wx = HomeData.get(getContext()).weather;
            float x = 64 * k;
            c.drawText(Prefs.city().isEmpty() ? Ui.tr("Weather") : Prefs.city(), x, 100 * k, title);
            if (Double.isNaN(wx.temp)) {
                c.drawText(Ui.tr("No weather data right now."), x, 190 * k, dim);
                return;
            }
            int rain = HomeData.rainInHours(wx, System.currentTimeMillis());
            if (rain >= 0) {
                c.drawText(rain == 0 ? Ui.tr("Rain now") : Ui.trf("Rain in {hours} h", "hours", rain), w - x, 100 * k, right);
            }
            String symbol = Symbols.weather(wx.code, wx.isDay);
            float size = 120 * k, sw = Symbols.width(getContext(), symbol, size);
            Symbols.draw(getContext(), c, symbol, x + sw / 2, 230 * k, size, INK);
            c.drawText(HomeData.degrees(wx.temp), x + sw + 30 * k - Ui.leftBearing(big, HomeData.degrees(wx.temp)), 270 * k, big);
            c.drawText(HomeData.condition(wx.code, wx.isDay), x, 350 * k, body);
            c.drawText(HomeData.highLow(wx, "   "), x, 402 * k, dim);

            fill.setColor(0x24FFFFFF);
            c.drawRoundRect(x, 442 * k, w - x, 444 * k, k, k, fill);

            boolean days = Prefs.forecast().equals("days") && !wx.days.isEmpty();
            int n = days ? Math.min(5, wx.days.size()) : Math.min(6, wx.hours.size());
            float colW = (w - 2 * x) / Math.max(1, n);
            for (int i = 0; i < n; i++) {
                float cx = x + colW * (i + 0.5f);
                String label = days ? HomeData.weekday(wx.days.get(i)) : HomeData.hour(wx.hours.get(i));
                String code = days ? Symbols.weather(wx.dayCode.get(i), true) : Symbols.weather(wx.hourCode.get(i), wx.hourDay.get(i));
                c.drawText(label, cx, 510 * k, small);
                Symbols.draw(getContext(), c, code, cx, 576 * k, 56 * k, INK);
                if (days) {
                    String max = HomeData.degrees(wx.dayMax.get(i)), min = HomeData.degrees(wx.dayMin.get(i));
                    float maxW = body.measureText(max), minW = dim.measureText(min), gap = 8 * k, left = cx - (maxW + gap + minW) / 2;
                    c.drawText(max, left, 650 * k, body);
                    c.drawText(min, left + maxW + gap, 650 * k, dim);
                } else {
                    String t = HomeData.degrees(wx.hourTemp.get(i));
                    c.drawText(t, cx - body.measureText(t) / 2, 650 * k, body);
                }
            }

            float sx = x, base = 726 * k;
            if (wx.sunrise != 0) sx = sun(c, "sunrise", Ui.trf("Sunrise {time}", "time", Ui.time(wx.sunrise)), sx, base) + 44 * k;
            if (wx.sunset != 0) sun(c, "sunset", Ui.trf("Sunset {time}", "time", Ui.time(wx.sunset)), sx, base);
        }

        private float sun(Canvas c, String symbol, String label, float x, float base) {
            float size = 28 * k, sw = Symbols.width(getContext(), symbol, size);
            Symbols.draw(getContext(), c, symbol, x + sw / 2, base - Ui.halfCap(dim), size, DIM);
            Paint left = Ui.text(Ui.regular, 30 * k, DIM);
            c.drawText(label, x + sw + 12 * k, base, left);
            return x + sw + 12 * k + left.measureText(label);
        }
    }
}
