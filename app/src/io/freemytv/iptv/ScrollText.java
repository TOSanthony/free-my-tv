package io.freemytv.iptv;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Typeface;
import android.os.SystemClock;
import android.text.Layout;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.view.View;

/** A paragraph in a box of fixed height: what doesn't fit slides up slowly, waits at the end, and starts again. */
final class ScrollText extends View {
    private final TextPaint tp = new TextPaint(TextPaint.ANTI_ALIAS_FLAG);
    private final float spacing;
    private String text = "";
    private StaticLayout layout;
    private long from = SystemClock.uptimeMillis();

    ScrollText(Context c, float sizeDesignPx, int color, float spacingDesignPx) {
        super(c);
        tp.setTextSize(Ui.pf(sizeDesignPx));
        tp.setColor(color);
        tp.setTypeface(Ui.regular);
        spacing = Ui.pf(spacingDesignPx);
        setFocusable(false);
    }

    void setText(String s) {
        text = s == null ? "" : s;
        layout = null;
        from = SystemClock.uptimeMillis();
        requestLayout();
        invalidate();
    }

    CharSequence getText() {
        return text;
    }

    private void build(int w) {
        if (w <= 0) return;
        layout = new StaticLayout(text, tp, w, Layout.Alignment.ALIGN_NORMAL, 1f, spacing, false);
    }

    @Override protected void onSizeChanged(int w, int h, int ow, int oh) {
        super.onSizeChanged(w, h, ow, oh);
        layout = null;
    }

    @Override protected void onDraw(Canvas c) {
        if (layout == null) build(getWidth());
        if (layout == null) return;
        int over = layout.getHeight() - getHeight();
        c.save();
        c.clipRect(0, 0, getWidth(), getHeight());
        float off = 0f;
        if (over > 0) {
            // Waits, slides to the end, waits, starts again.
            long dur = (long) (over / Ui.pf(24) * 1000);
            long t = (SystemClock.uptimeMillis() - from) % (2000 + dur + 2000);
            off = t < 2000 ? 0f : t < 2000 + dur ? over * (t - 2000) / (float) Math.max(1, dur) : over;
            postInvalidateOnAnimation();
        }
        c.translate(0, -off);
        layout.draw(c);
        c.restore();
    }
}
