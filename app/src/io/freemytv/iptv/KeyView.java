package io.freemytv.iptv;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.CornerPathEffect;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.view.View;

/** A key of the on-screen keyboard: a letter in the open, or a small grey key (123, ESPACE, delete). White when focused. */
final class KeyView extends View {
    static final int LETTER = 0;
    static final int WORD = 1;
    static final int DELETE = 2;

    private final Paint bg = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint tx = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF r = new RectF();
    private final Path shape = new Path();
    private CornerPathEffect round;
    String label;
    final int type;

    KeyView(Context c, String label, int type) {
        super(c);
        this.label = label;
        this.type = type;
        setFocusable(true);
        setSoundEffectsEnabled(false);   // only the launcher-style click (Click), never Android's
        setClickable(true);
        tx.setTextAlign(Paint.Align.CENTER);
        tx.setTypeface(Ui.medium);
        tx.setTextSize(Ui.pf(type == LETTER ? 46 : 22));
        line.setStyle(Paint.Style.STROKE);
        line.setStrokeCap(Paint.Cap.ROUND);
        line.setStrokeWidth(Ui.pf(5));
    }

    void setLabel(String s) {
        if (s.equals(label)) return;
        label = s;
        requestLayout();
        invalidate();
    }

    /** Sizes taken from tvOS's keyboard at 1920×1080: letters 51.5 wide, the small keys 36 to 40 high. */
    @Override protected void onMeasure(int w, int h) {
        float width = type == LETTER ? 51.5f : type == DELETE ? 80 : label.length() > 3 ? 92 : 65;
        setMeasuredDimension(Ui.px(width), Ui.px(66));
    }

    @Override protected void onSizeChanged(int w, int h, int ow, int oh) {
        super.onSizeChanged(w, h, ow, oh);
        // Made here, not while drawing: the rounding of the delete key's corners.
        if (type == DELETE) round = new CornerPathEffect(14 * Ui.pf(46) / 192f);
    }

    @Override protected void onFocusChanged(boolean gained, int direction, Rect previous) {
        super.onFocusChanged(gained, direction, previous);
        invalidate();
    }

    @Override protected void onDraw(Canvas c) {
        boolean f = isFocused();
        float w = getWidth();
        float h = getHeight();
        float rad = Ui.pf(type == WORD ? 8 : 22);
        int ink = f ? Look.focusText() : Look.text();
        // The small keys are a grey plate; focused, any key becomes a white pill.
        float plate = Ui.pf(type == DELETE ? 40 : 36);
        if (f) {
            bg.setColor(Look.focusFill());
            r.set(0, type == WORD ? (h - Ui.pf(50)) / 2f : 0, w, type == WORD ? (h + Ui.pf(50)) / 2f : h);
            c.drawRoundRect(r, rad, rad, bg);
        } else if (type == WORD) {
            bg.setColor(Look.pill());
            r.set(0, (h - plate) / 2f, w, (h + plate) / 2f);
            c.drawRoundRect(r, rad, rad, bg);
        }
        if (type == DELETE) {
            drawDelete(c, w, h, f);
            return;
        }
        tx.setColor(f ? ink : type == LETTER ? Look.sub() : Look.pillText());
        c.drawText(label, w / 2f, h / 2f - (tx.descent() + tx.ascent()) / 2f, tx);
    }

    /** tvOS's delete key: a pentagon pointing left, rounded, with a cross cut out (its picture is 192×165 units). */
    private void drawDelete(Canvas c, float w, float h, boolean f) {
        float k = Ui.pf(46) / 192f;
        float ox = (w - 192f * k) / 2f - 3f * k;
        float oy = (h - 165f * k) / 2f - 38f * k;
        shape.reset();
        shape.moveTo(ox + 3 * k, oy + 120.5f * k);
        shape.lineTo(ox + 78 * k, oy + 38 * k);
        shape.lineTo(ox + 195 * k, oy + 38 * k);
        shape.lineTo(ox + 195 * k, oy + 203 * k);
        shape.lineTo(ox + 78 * k, oy + 203 * k);
        shape.close();
        bg.setColor(f ? Look.focusText() : Look.sub());
        bg.setPathEffect(round);
        c.drawPath(shape, bg);
        bg.setPathEffect(null);
        line.setColor(f ? Look.focusFill() : Look.bg());
        line.setStrokeWidth(13 * k);
        c.drawLine(ox + 85 * k, oy + 90 * k, ox + 145 * k, oy + 152 * k, line);
        c.drawLine(ox + 145 * k, oy + 90 * k, ox + 85 * k, oy + 152 * k, line);
    }
}
