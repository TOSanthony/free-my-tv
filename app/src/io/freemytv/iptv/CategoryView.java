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

/** A line of the category list on the left (Films, Séries): white when focused, grey when it's the one shown. */
final class CategoryView extends View {
    private final Paint bg = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint tx = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final RectF r = new RectF();
    private String name = "";
    private String shown = "";
    private boolean on;
    private static final java.util.regex.Pattern PREFIX = java.util.regex.Pattern.compile(
            "^\\s*(?:FR\\s*[·•∙●|:\\-–.]\\s*|S[ée]ries?(?:\\s*[·•∙●|:\\-–.]\\s*|\\s+))", java.util.regex.Pattern.CASE_INSENSITIVE);

    CategoryView(Context c) {
        super(c);
        setFocusable(true);
        setSoundEffectsEnabled(false);   // only the launcher-style click (Click), never Android's
        setClickable(true);
        tx.setTextSize(Ui.pf(34));
        tx.setTypeface(Ui.medium);
    }

    void set(String s, boolean selected) {
        name = s;
        on = selected;
        fit();
        invalidate();
    }

    void setOn(boolean v) {
        if (on != v) {
            on = v;
            invalidate();
        }
    }

    /** The name is cut to the width here, not while drawing. */
    private void fit() {
        // The provider's prefix ("FR · Action", "Séries · Drame") is left out of the line; the real name stays for the filter.
        shown = PREFIX.matcher(name).replaceFirst("");
        if (shown.isEmpty()) shown = name;
        int w = getWidth();
        if (w <= 0) return;
        float room = w - 2 * Ui.pf(28);
        if (room > 0) shown = TextUtils.ellipsize(shown, tx, room, TextUtils.TruncateAt.END).toString();
    }

    @Override protected void onSizeChanged(int w, int h, int ow, int oh) {
        super.onSizeChanged(w, h, ow, oh);
        fit();
    }

    @Override protected void onFocusChanged(boolean gained, int direction, Rect previous) {
        super.onFocusChanged(gained, direction, previous);
        invalidate();
    }

    @Override protected void onDraw(Canvas c) {
        float rad = Ui.pf(24);
        r.set(0, 0, getWidth(), getHeight());
        boolean f = isFocused();
        if (f) {
            bg.setColor(Look.focusFill());
            c.drawRoundRect(r, rad, rad, bg);
            tx.setColor(Look.focusText());
        } else if (on) {
            bg.setColor(Look.shown());
            c.drawRoundRect(r, rad, rad, bg);
            tx.setColor(Look.pillText());
        } else {
            tx.setColor(Look.text());
        }
        float y = getHeight() / 2f - (tx.descent() + tx.ascent()) / 2f;
        c.drawText(shown, Ui.pf(28), y, tx);
    }
}
