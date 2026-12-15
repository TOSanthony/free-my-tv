package io.freemytv.iptv;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.text.TextPaint;
import android.text.TextUtils;
import android.view.View;

/** A line of a settings list: a title, and a value on the right. White when focused. */
final class RowView extends View {
    private final Paint bg = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint tx = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final RectF r = new RectF();
    private String title = "";
    private String value = "";
    private String shown = "";
    private boolean launcher;

    RowView(Context c) {
        super(c);
        setFocusable(true);
        setSoundEffectsEnabled(false);   // only the launcher-style click (Click), never Android's
        setClickable(true);
        tx.setTextSize(Ui.pf(34));
        tx.setTypeface(Ui.medium);
    }

    /** The look of tvOS launcher's lists: small corners, smaller text, and the focused row grows (as a tvOS row does). */
    RowView launcherStyle() {
        launcher = true;
        tx.setTextSize(Ui.pf(30));
        return this;
    }

    void set(String title, String value) {
        this.title = title;
        this.value = value;
        fit();
        invalidate();
    }

    /** A long title is cut to leave room for the value: done here, not while drawing. */
    private void fit() {
        shown = title;
        int w = getWidth();
        if (w <= 0) return;
        float room = w - 2 * Ui.pf(36) - tx.measureText(value) - Ui.pf(30);
        if (room > 0) shown = TextUtils.ellipsize(title, tx, room, TextUtils.TruncateAt.END).toString();
    }

    @Override protected void onSizeChanged(int w, int h, int ow, int oh) {
        super.onSizeChanged(w, h, ow, oh);
        fit();
    }

    @Override protected void onFocusChanged(boolean gained, int direction, Rect previous) {
        super.onFocusChanged(gained, direction, previous);
        if (launcher) animate().scaleX(gained ? 1.04f : 1f).scaleY(gained ? 1.06f : 1f).setDuration(120).start();
        invalidate();
    }

    @Override protected void onDraw(Canvas c) {
        float rad = Ui.pf(launcher ? 10 : 30);
        r.set(0, 0, getWidth(), getHeight());
        boolean f = isFocused();
        bg.setColor(f ? Look.focusFill() : Look.row());
        c.drawRoundRect(r, rad, rad, bg);
        float y = getHeight() / 2f - (tx.descent() + tx.ascent()) / 2f;
        float pad = Ui.pf(launcher ? 22 : 36);
        tx.setTextAlign(Paint.Align.LEFT);
        tx.setColor(f ? Look.focusText() : Look.text());
        c.drawText(shown, pad, y, tx);
        tx.setTextAlign(Paint.Align.RIGHT);
        tx.setColor(f ? 0xFF6C6C70 : Look.sub());
        c.drawText(value, getWidth() - pad, y, tx);
    }
}
