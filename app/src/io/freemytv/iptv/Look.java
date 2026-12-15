package io.freemytv.iptv;

import android.content.Context;
import android.content.res.Configuration;

/** The light and dark looks. */
final class Look {
    static boolean dark = true;

    private Look() {}

    static void apply(Context c) {
        // Free My TV's own theme setting (Display) is IPTV's too.
        String m = Launcher.theme();
        if ("light".equals(m)) {
            dark = false;
        } else if ("dark".equals(m)) {
            dark = true;
        } else if ("schedule".equals(m)) {
            dark = Launcher.darkNow();
        } else {
            int ui = c.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK;
            dark = ui != Configuration.UI_MODE_NIGHT_NO;
        }
    }

    static int bg() { return dark ? 0xFF000000 : 0xFFEAF5F7; }
    static int card() { return dark ? 0xFF3A3A3C : 0xFF48484C; }
    static int text() { return dark ? 0xFFFFFFFF : 0xFF1C1C1E; }
    static int sub() { return dark ? 0xFF98989D : 0xFF6C6C70; }
    static int capsule() { return dark ? 0xFF2C2C2E : 0xFFD6E4E7; }
    static int pill() { return dark ? 0xFF6E6E73 : 0xFFFFFFFF; }
    static int pillText() { return dark ? 0xFFFFFFFF : 0xFF1C1C1E; }
    /** The line shown in a list when the focus is elsewhere: grey in the light theme, so white stays the focus. */
    static int shown() { return dark ? 0xFF6E6E73 : 0xFFBDCED2; }
    /** What tvOS draws under the focused item: a white pill with dark text. */
    static int focusFill() { return 0xFFFFFFFF; }
    static int focusText() { return 0xFF1C1C1E; }
    static int row() { return dark ? 0xFF2C2C2E : 0xFFDCE9EC; }
    static int field() { return dark ? 0xFF2C2C2E : 0xFFFFFFFF; }
}
