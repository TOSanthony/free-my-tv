package io.freemytv.iptv;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.text.TextPaint;
import android.text.TextUtils;
import android.view.View;

/**
 * An episode in the band at the foot of a series' page, from tvOS's template: 300 x 180 at rest, 352 x 211 with the focus,
 * a 30 radius both times, and its title centred under it ("S01E01 - Title", sliding when it is too long).
 */
final class EpisodeCard extends View {
    static final int W = 300, PIC_H = 180, H = 250;
    /** What the picture gains with the focus, in design px: 26 each side (352), 20 up and 11 down (211). */
    private static final float GROW_X = 26f, GROW_UP = 20f, GROW_DOWN = 11f;

    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pic = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint tx = new TextPaint(TextPaint.ANTI_ALIAS_FLAG);
    private final TextPaint chipTx = new TextPaint(TextPaint.ANTI_ALIAS_FLAG);
    private final RectF box = new RectF();
    private final RectF chip = new RectF();
    private final Matrix m = new Matrix();
    private BitmapShader shader;
    private Bitmap bmp;
    private String title = "", badge = "";
    private CharSequence shown = "";
    private float wholeWidth;
    private long scrollFrom;
    private float grow;   // 0 at rest, 1 focused
    private ValueAnimator anim;
    /** The address of the picture this card is waiting for (a recycled card ignores a late answer). */
    String wants = "";

    EpisodeCard(Context c) {
        super(c);
        fill.setColor(0xFF3A3A3C);
        tx.setTextSize(Ui.pf(28));
        tx.setTypeface(Ui.medium);
        chipTx.setTextSize(Ui.pf(20));
        chipTx.setColor(0xFFFFFFFF);
        chipTx.setTypeface(Ui.medium);
        setFocusable(true);
        setClickable(true);
        setSoundEffectsEnabled(false);
    }

    void set(String title, String badge) {
        this.title = title;
        this.badge = badge;
        wholeWidth = tx.measureText(title);
        shown = TextUtils.ellipsize(title, tx, Ui.px(W), TextUtils.TruncateAt.END);
        scrollFrom = android.os.SystemClock.uptimeMillis();
        invalidate();
    }

    void setPicture(Bitmap b) {
        bmp = b;
        shader = b == null ? null : new BitmapShader(b, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
        pic.setShader(shader);
        invalidate();
    }

    @Override protected void onMeasure(int w, int h) {
        setMeasuredDimension(Ui.px(W), Ui.px(H));
    }

    @Override protected void onFocusChanged(boolean gained, int direction, Rect previous) {
        super.onFocusChanged(gained, direction, previous);
        if (anim != null) anim.cancel();
        anim = ValueAnimator.ofFloat(grow, gained ? 1f : 0f);
        anim.setDuration(130);
        anim.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            @Override public void onAnimationUpdate(ValueAnimator a) {
                grow = (Float) a.getAnimatedValue();
                invalidate();
            }
        });
        anim.start();
        if (gained) scrollFrom = android.os.SystemClock.uptimeMillis();
        invalidate();
    }

    @Override protected void onDraw(Canvas c) {
        float w = Ui.px(W), ph = Ui.px(PIC_H);
        float rad = Ui.pf(30);
        box.set(-GROW_X * Ui.k * grow, -GROW_UP * Ui.k * grow, w + GROW_X * Ui.k * grow, ph + GROW_DOWN * Ui.k * grow);
        if (shader != null) {   // centre-crop into the picture's rectangle, whatever size it has now
            float bw = box.width(), bh = box.height();
            float k = Math.max(bw / bmp.getWidth(), bh / bmp.getHeight());
            m.setScale(k, k);
            m.postTranslate(box.left + (bw - bmp.getWidth() * k) / 2f, box.top + (bh - bmp.getHeight() * k) / 2f);
            shader.setLocalMatrix(m);
            c.drawRoundRect(box, rad, rad, pic);
        } else {
            c.drawRoundRect(box, rad, rad, fill);
        }
        if (!badge.isEmpty()) {
            float pad = Ui.pf(12), cw = chipTx.measureText(badge) + 2 * pad, h = Ui.pf(36);
            chip.set(box.left + Ui.pf(18), box.bottom - Ui.pf(18) - h, box.left + Ui.pf(18) + cw, box.bottom - Ui.pf(18));
            fill.setColor(0xCC000000);
            c.drawRoundRect(chip, h / 2f, h / 2f, fill);
            fill.setColor(0xFF3A3A3C);
            c.drawText(badge, chip.left + pad, chip.centerY() - (chipTx.descent() + chipTx.ascent()) / 2f, chipTx);
        }
        // The title is centred under the picture: low at rest (28 under it), and 11 higher once focused, as the picture grows down by 11 (the mockup).
        boolean on = isFocused();
        tx.setColor(on ? 0xFFFFFFFF : 0xFFB0B0B4);
        float base = ph + Ui.pf(28) - GROW_DOWN * Ui.k * grow + (-tx.ascent());
        if (on && wholeWidth > w - Ui.pf(4)) {   // too long: slides left while focused, waits, starts again
            c.save();
            c.clipRect(0, ph + Ui.pf(8), w, getHeight());
            c.drawText(title, 0, title.length(), -slide(w), base, tx);
            c.restore();
            postInvalidateOnAnimation();
        } else {
            float tw = tx.measureText(shown, 0, shown.length());
            c.drawText(shown, 0, shown.length(), (w - tw) / 2f, base, tx);
        }
    }

    private float slide(float room) {
        float travel = wholeWidth - room + Ui.pf(8);
        long dur = (long) (travel / Ui.pf(60) * 1000);
        long t = (android.os.SystemClock.uptimeMillis() - scrollFrom) % (700 + dur + 900);
        if (t < 700) return 0f;
        if (t < 700 + dur) return travel * (t - 700) / (float) Math.max(1, dur);
        return travel;
    }
}
