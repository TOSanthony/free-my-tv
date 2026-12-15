package io.freemytv.iptv;

import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;

/** The home screen: the tab capsule at the top, and the tab's pane below. */
final class HomeScreen extends FrameLayout implements MainActivity.Back {
    private static final String[] NAMES = {"Accueil", "TV", "Films", "Séries", "Rechercher", "Réglages"};

    private final MainActivity act;
    private final LinearLayout bar;
    private final PillView[] tabs = new PillView[NAMES.length];
    private final Pane[] panes = new Pane[NAMES.length];
    private final FrameLayout content;
    private int tab = -1;

    HomeScreen(MainActivity a, int start) {
        super(a);
        act = a;
        setClipChildren(false);

        bar = new LinearLayout(a);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setClipChildren(false);
        GradientDrawable cap = new GradientDrawable();
        cap.setCornerRadius(Ui.pf(40));
        cap.setColor(Look.capsule());
        bar.setBackground(cap);
        int pad = Ui.px(6);
        bar.setPadding(pad, pad, pad, pad);
        for (int i = 0; i < NAMES.length; i++) {
            final int idx = i;
            PillView p = new PillView(a, NAMES[i], 29);
            p.setId(View.generateViewId());
            p.zoom = false;
            p.focusListener = new PillView.FocusListener() {
                @Override public void focused(PillView v) {
                    show(idx);
                }
            };
            p.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    show(idx);
                    panes[idx].enter();
                }
            });
            tabs[i] = p;
            bar.addView(p, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, Ui.px(64)));
        }
        LayoutParams bp = new LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        bp.topMargin = Ui.px(32);
        addView(bar, bp);

        content = new FrameLayout(a);
        content.setClipChildren(false);
        LayoutParams cp = new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
        cp.topMargin = Ui.px(140);
        addView(content, cp);

        show(start);
        final int first = start;
        post(new Runnable() {
            @Override public void run() {
                tabs[first].requestFocus();
            }
        });
    }

    private Click click;
    /** The launcher's soft click each time the focus moves. */
    private final android.view.ViewTreeObserver.OnGlobalFocusChangeListener tick =
            new android.view.ViewTreeObserver.OnGlobalFocusChangeListener() {
                @Override public void onGlobalFocusChanged(View oldFocus, View newFocus) {
                    if (oldFocus != null && newFocus != null && oldFocus != newFocus && click != null) click.move();
                }
            };

    @Override public boolean dispatchKeyEvent(android.view.KeyEvent e) {
        int code = e.getKeyCode();
        if (click != null && e.getAction() == android.view.KeyEvent.ACTION_DOWN && e.getRepeatCount() == 0
                && (code == android.view.KeyEvent.KEYCODE_DPAD_CENTER || code == android.view.KeyEvent.KEYCODE_ENTER)) click.open();
        return super.dispatchKeyEvent(e);
    }

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        click = new Click(getContext());
        getViewTreeObserver().addOnGlobalFocusChangeListener(tick);
        Library.changed = new Runnable() {
            @Override public void run() {
                if (tab >= 0 && panes[tab] != null) panes[tab].onShow();
            }
        };
    }

    @Override protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        getViewTreeObserver().removeOnGlobalFocusChangeListener(tick);
        if (click != null) click.release();
        click = null;
        Library.changed = null;
    }

    /** Back from the player: the Accueil tab shows what was just watched (the other tabs keep their place). */
    void refreshHome() {
        if (tab >= 0 && panes[tab] instanceof HomePane) panes[tab].onShow();
    }

    private Pane pane(int i) {
        if (panes[i] == null) {
            if (i == 0) panes[i] = new HomePane(act);
            else if (i == 1) panes[i] = new LiveScreen(act);
            else if (i == 2) panes[i] = new VodPane(act, 1);
            else if (i == 3) panes[i] = new VodPane(act, 2);
            else if (i == 4) panes[i] = new SearchPane(act);
            else panes[i] = new SettingsScreen(act);
        }
        return panes[i];
    }

    private void show(int i) {
        if (i == tab) return;
        tab = i;
        for (int j = 0; j < tabs.length; j++) tabs[j].setOn(j == i);
        content.removeAllViews();
        Pane p = pane(i);
        content.addView(p, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        p.onShow();
    }

    /**
     * Up from the content goes back to the tab that's showing, not the nearest one, and also when nothing is above:
     * the top of a grid or of Réglages is the way back to the tabs.
     */
    @Override public View focusSearch(View focused, int direction) {
        if (direction == View.FOCUS_DOWN && focused != null && tab >= 0 && focused.getParent() == bar && panes[tab] != null) {
            View t = panes[tab].downTarget();
            if (t != null) return t;
        }
        View next = super.focusSearch(focused, direction);
        if (direction == View.FOCUS_UP && focused != null && tab >= 0 && focused.getParent() != bar) {
            boolean inContent = next != null && isIn(content, next);
            if (!inContent || (panes[tab] != null && panes[tab].topEdge(focused))) return tabs[tab];
        }
        return next;
    }

    private static boolean isIn(View parent, View v) {
        for (android.view.ViewParent p = v.getParent(); p != null; p = p.getParent()) if (p == parent) return true;
        return false;
    }

    @Override public boolean onBack() {
        Pane p = panes[tab];
        if (p != null && p.onBack()) return true;
        View f = findFocus();
        if (f != null && f.getParent() != bar) {
            tabs[tab].requestFocus();
            return true;
        }
        return false;
    }
}
