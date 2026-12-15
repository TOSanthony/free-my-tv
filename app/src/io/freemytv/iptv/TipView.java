package io.freemytv.iptv;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Typeface;
import android.view.View;

/** "Appuyez sur (play/pause) pour changer de clavier": the remote's button drawn as tvOS shows it, a round badge. */
final class TipView extends View {
    private static final String A = "Appuyez sur";
    private static final String B = "pour changer de clavier";

    private final Paint tx = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint badge = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint glyph = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path play = new Path();

    TipView(Context c) {
        super(c);
        tx.setTextSize(Ui.pf(30));
        tx.setTypeface(Ui.medium);
    }

    private float gap() {
        return Ui.pf(12);
    }

    private float icon() {
        return Ui.pf(32);
    }

    @Override protected void onMeasure(int w, int h) {
        int width = (int) (tx.measureText(A) + gap() + icon() + gap() + tx.measureText(B)) + 2;
        setMeasuredDimension(width, Ui.px(40));
    }

    @Override protected void onDraw(Canvas c) {
        tx.setColor(Look.text());
        float y = getHeight() / 2f - (tx.descent() + tx.ascent()) / 2f;
        c.drawText(A, 0, y, tx);
        float x = tx.measureText(A) + gap();
        float r = icon() / 2f;
        float cx = x + r;
        float cy = getHeight() / 2f;
        badge.setColor(Look.text());
        c.drawCircle(cx, cy, r, badge);
        // A triangle and two bars, cut out of the badge in the background's colour.
        glyph.setColor(Look.bg());
        play.reset();
        play.moveTo(cx - r * 0.55f, cy - r * 0.42f);
        play.lineTo(cx - r * 0.55f, cy + r * 0.42f);
        play.lineTo(cx + r * 0.02f, cy);
        play.close();
        c.drawPath(play, glyph);
        float bw = r * 0.14f;
        c.drawRect(cx + r * 0.2f, cy - r * 0.4f, cx + r * 0.2f + bw, cy + r * 0.4f, glyph);
        c.drawRect(cx + r * 0.2f + bw * 1.9f, cy - r * 0.4f, cx + r * 0.2f + bw * 2.9f, cy + r * 0.4f, glyph);
        c.drawText(B, x + icon() + gap(), y, tx);
    }
}
