package io.freemytv.iptv;

import android.app.Activity;
import android.view.KeyEvent;
import android.view.View;

/**
 * Moves the focus with the remote's arrows ourselves. When no view takes an arrow key, Android moves the focus itself
 * and plays its own navigation sound (nothing in the app can switch that one off); doing the same move here makes none.
 */
final class Quiet {
    private Quiet() {}

    /** True when the key was an arrow pressed down (the move, if there is one, is made). */
    static boolean nav(Activity a, KeyEvent e) {
        if (e.getAction() != KeyEvent.ACTION_DOWN) return false;
        int dir;
        switch (e.getKeyCode()) {
            case KeyEvent.KEYCODE_DPAD_UP: dir = View.FOCUS_UP; break;
            case KeyEvent.KEYCODE_DPAD_DOWN: dir = View.FOCUS_DOWN; break;
            case KeyEvent.KEYCODE_DPAD_LEFT: dir = View.FOCUS_LEFT; break;
            case KeyEvent.KEYCODE_DPAD_RIGHT: dir = View.FOCUS_RIGHT; break;
            default: return false;
        }
        View f = a.getCurrentFocus();
        if (f == null) return false;
        View n = f.focusSearch(dir);
        if (n != null && n != f) n.requestFocus(dir);
        return true;
    }
}
