package io.freemytv.iptv;

import android.app.Activity;
import android.os.Bundle;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;

public class MainActivity extends Activity {
    /** Free My TV's IPTV row opens the app on this tab (5 = Réglages). */
    public static final String EXTRA_TAB = "tab";

    /** A screen that uses the Back key itself. */
    interface Back {
        boolean onBack();
    }

    private FrameLayout root;
    private View screen;
    private int themeSeen = -1;   // the theme the screens were built with: tvOS's settings can change it meanwhile

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        Prefs.init(this);
        Ui.init(this);
        Look.apply(this);
        Library.init(this);
        ChannelCard.T = Epg.on() ? 78 : 46;
        root = new FrameLayout(this);
        root.setClipChildren(false);
        setContentView(root);
        getWindow().getDecorView().setSoundEffectsEnabled(false);   // no Android navigation sounds
        if (!Prefs.hasSource()) {
            showLogin();
        } else {
            // The start screen stays at least a moment; the saved playlist is read off the UI thread meanwhile.
            root.setBackgroundColor(0xFF000000);
            root.addView(new SplashView(this), new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            final long t0 = android.os.SystemClock.uptimeMillis();
            final MainActivity me = this;
            Library.background(new Runnable() {
                @Override public void run() {
                    if (!Library.ready) Library.load(me);
                    long wait = 1300 - (android.os.SystemClock.uptimeMillis() - t0);
                    if (wait > 0) {
                        try {
                            Thread.sleep(wait);
                        } catch (InterruptedException e) {
                            // Goes on.
                        }
                    }
                    Library.ui(new Runnable() {
                        @Override public void run() {
                            if (!isDestroyed() && screen == null) showHome(getIntent().getIntExtra(EXTRA_TAB, 0));
                        }
                    });
                }
            });
        }
    }

    @Override protected void onNewIntent(android.content.Intent i) {
        super.onNewIntent(i);
        setIntent(i);
        if (screen instanceof HomeScreen) showHome(i.getIntExtra(EXTRA_TAB, 0));
    }

    @Override protected void onStart() {
        super.onStart();
        Epg.start(this);
        Epg.freshen(this);
        if (screen instanceof HomeScreen && themeSeen != Prefs.themeMode()) showHome(0);
        else if (screen instanceof HomeScreen) ((HomeScreen) screen).refreshHome();
    }

    void showHome(int tab) {
        Look.apply(this);
        themeSeen = Prefs.themeMode();
        setScreen(new HomeScreen(this, tab));
    }

    void showLogin() {
        Look.apply(this);
        setScreen(new LoginScreen(this));
    }

    private void setScreen(View v) {
        root.removeAllViews();
        root.setBackgroundColor(Look.bg());
        screen = v;
        root.addView(v, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
    }

    @Override public void onBackPressed() {
        if (screen instanceof Back && ((Back) screen).onBack()) return;
        super.onBackPressed();
    }

    @Override public boolean dispatchKeyEvent(android.view.KeyEvent e) {
        return super.dispatchKeyEvent(e) || Quiet.nav(this, e);
    }
}
