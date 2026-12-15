package io.freemytv.iptv;

import android.content.Context;
import android.graphics.Typeface;

/** Sizes are written for a 1920-wide screen (1080p, as tvOS's) and scaled to the real one. */
final class Ui {
    static float k = 1f;

    /** Inter (SIL Open Font License, app/src/main/assets/fonts), as the mockups; the system font if the files can't be read. */
    static Typeface regular = Typeface.create("sans-serif", Typeface.NORMAL);
    static Typeface medium = Typeface.create("sans-serif-medium", Typeface.NORMAL);
    static Typeface bold = Typeface.create("sans-serif-medium", Typeface.BOLD);
    private static boolean fonts;

    private Ui() {}

    static void init(Context c) {
        int w = c.getResources().getDisplayMetrics().widthPixels;
        int h = c.getResources().getDisplayMetrics().heightPixels;
        k = Math.max(w, h) / 1920f;
        if (!fonts) {
            fonts = true;
            try {
                regular = Typeface.createFromAsset(c.getAssets(), "iptv/fonts/Inter-Regular.otf");
                medium = Typeface.createFromAsset(c.getAssets(), "iptv/fonts/Inter-Medium.otf");
                bold = Typeface.createFromAsset(c.getAssets(), "iptv/fonts/Inter-Bold.otf");
            } catch (RuntimeException e) {
                // keeps the system font
            }
        }
    }

    static int px(float v) {
        return Math.round(v * k);
    }

    static float pf(float v) {
        return v * k;
    }
}
