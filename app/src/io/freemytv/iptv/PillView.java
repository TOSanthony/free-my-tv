package io.freemytv.iptv;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.Rect;
import android.view.View;

/** A tab, a group chip or a button: text in a capsule. White when focused, grey when it's the one chosen. */
final class PillView extends View {
    interface FocusListener {
        void focused(PillView v);
    }

    FocusListener focusListener;
    /** The focused pill grows a little, except in the tab bar. */
    boolean zoom = true;
    /** Over a picture: the idle pill gets this fill and text colour (0: none, as in the lists). */
    int idleFill, idleInk;

    private final Paint bg = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint tx = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF r = new RectF();
    private String label;
    private boolean on;
    private int minW;
    private final float textPx;

    PillView(Context c, String label, float textDesignPx) {
        super(c);
        this.label = label;
        this.textPx = Ui.pf(textDesignPx);
        tx.setTextSize(textPx);
        tx.setTextAlign(Paint.Align.CENTER);
        tx.setTypeface(Ui.medium);
        setFocusable(true);
        setSoundEffectsEnabled(false);   // only the launcher-style click (Click), never Android's
        setClickable(true);
    }

    String label() { return label; }

    void setLabel(String s) {
        label = s;
        requestLayout();
        invalidate();
    }

    void setOn(boolean v) {
        if (on != v) {
            on = v;
            invalidate();
        }
    }

    void setMinWidth(int px) {
        minW = px;
        requestLayout();
    }

    @Override protected void onMeasure(int wSpec, int hSpec) {
        int w = Math.max(minW, (int) tx.measureText(label) + 2 * Ui.px(40));
        setMeasuredDimension(w, Ui.px(64));
    }

    @Override protected void onFocusChanged(boolean gained, int direction, Rect previous) {
        super.onFocusChanged(gained, direction, previous);
        if (zoom) animate().scaleX(gained ? 1.06f : 1f).scaleY(gained ? 1.06f : 1f).setDuration(120).start();
        invalidate();
        if (gained && focusListener != null) focusListener.focused(this);
    }

    @Override protected void onDraw(Canvas c) {
        float rad = getHeight() / 2f;
        r.set(0, 0, getWidth(), getHeight());
        if (isFocused()) {
            bg.setColor(Look.focusFill());
            c.drawRoundRect(r, rad, rad, bg);
            tx.setColor(Look.focusText());
        } else if (on) {
            bg.setColor(Look.pill());
            c.drawRoundRect(r, rad, rad, bg);
            tx.setColor(Look.pillText());
        } else if (idleFill != 0) {
            bg.setColor(idleFill);
            c.drawRoundRect(r, rad, rad, bg);
            tx.setColor(idleInk);
        } else {
            tx.setColor(Look.text());
        }
        float y = getHeight() / 2f - (tx.descent() + tx.ascent()) / 2f;
        c.drawText(label, getWidth() / 2f, y, tx);
    }
}
