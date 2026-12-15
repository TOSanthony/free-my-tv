package io.freemytv.iptv;

import android.content.Context;
import android.view.View;
import android.widget.FrameLayout;

/** What a tab shows. */
abstract class Pane extends FrameLayout {
    Pane(Context c) {
        super(c);
        setClipChildren(false);
        setClipToPadding(false);
    }

    /** True when the pane used the Back key (it closed something). */
    boolean onBack() {
        return false;
    }

    /** Each time the tab comes up. */
    void onShow() {}

    /** OK on the tab in the top menu: the focus goes into the pane. */
    void enter() {
        requestFocus(View.FOCUS_DOWN);
    }

    /** Where Down from the tab goes; null leaves it to Android's focus search. */
    View downTarget() {
        return null;
    }

    /** True when Up from this view goes to the tabs (the top of the pane), whatever the focus search would find. */
    boolean topEdge(View focused) {
        return false;
    }
}
