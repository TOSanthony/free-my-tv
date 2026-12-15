package io.freemytv.iptv;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.text.TextPaint;
import android.text.TextUtils;
import android.view.View;

/** What has been typed in the search, big, after a magnifying glass; a hint while it is empty. */
final class QueryView extends View {
    private final TextPaint tx = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final Paint icon = new Paint(Paint.ANTI_ALIAS_FLAG);
    private String text = "";
    private String shown = "";

    QueryView(Context c) {
        super(c);
        tx.setTextSize(Ui.pf(58));
        tx.setTypeface(Ui.medium);
        icon.setStyle(Paint.Style.STROKE);
        icon.setStrokeCap(Paint.Cap.ROUND);
        icon.setStrokeWidth(Ui.pf(5));
    }

    void set(String s) {
        text = s;
        fit();
        invalidate();
    }

    private void fit() {
        String t = text.isEmpty() ? "Films et séries" : text;
        int w = getWidth();
        shown = w > 0 ? TextUtils.ellipsize(t, tx, w - Ui.pf(110), TextUtils.TruncateAt.START).toString() : t;
    }

    @Override protected void onSizeChanged(int w, int h, int ow, int oh) {
        super.onSizeChanged(w, h, ow, oh);
        fit();
    }

    @Override protected void onDraw(Canvas c) {
        int ink = text.isEmpty() ? Look.sub() : Look.text();
        icon.setColor(Look.text());
        float cy = getHeight() / 2f;
        float r = Ui.pf(19);
        float cx = Ui.pf(36);
        c.drawCircle(cx, cy - Ui.pf(4), r, icon);
        c.drawLine(cx + r * 0.7f, cy - Ui.pf(4) + r * 0.7f, cx + r * 1.7f, cy - Ui.pf(4) + r * 1.7f, icon);
        tx.setColor(ink);
        c.drawText(shown, Ui.pf(84), cy - (tx.descent() + tx.ascent()) / 2f, tx);
    }
}
