package io.freemytv.iptv;

import io.freemytv.R;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.os.SystemClock;
import android.view.View;

/** The start screen (as tvOS's): the logo in white on pure black, and an endless bar at the bottom while the playlist is read. */
final class SplashView extends View {
    private static final long PERIOD_MS = 1400;

    private final Bitmap logo;
    private final Paint pic = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Paint bar = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF box = new RectF();
    private final RectF track = new RectF();
    private final RectF seg = new RectF();
    private final Path clip = new Path();
    private final long start = SystemClock.uptimeMillis();

    SplashView(Context c) {
        super(c);
        logo = BitmapFactory.decodeResource(c.getResources(), R.drawable.iptv_logo_white);
        setSoundEffectsEnabled(false);
    }

    @Override protected void onSizeChanged(int w, int h, int ow, int oh) {
        super.onSizeChanged(w, h, ow, oh);
        float bw = Ui.pf(240);
        float bh = Ui.pf(8);
        float cx = w / 2f;
        float y = h * 0.898f;   // near the bottom, as on tvOS's start screen
        track.set(cx - bw / 2f, y - bh / 2f, cx + bw / 2f, y + bh / 2f);
        clip.reset();
        clip.addRoundRect(track, bh / 2f, bh / 2f, Path.Direction.CW);
    }

    @Override protected void onDraw(Canvas c) {
        c.drawColor(0xFF000000);
        float w = getWidth();
        float h = getHeight();
        if (logo != null) {
            float lw = Ui.pf(326);
            float lh = lw * logo.getHeight() / logo.getWidth();
            box.set((w - lw) / 2f, h * 0.493f - lh / 2f, (w + lw) / 2f, h * 0.493f + lh / 2f);
            c.drawBitmap(logo, null, box, pic);
        }
        bar.setColor(0xFF262626);
        c.drawRoundRect(track, track.height() / 2f, track.height() / 2f, bar);
        // A light stretch slides across and starts again, for as long as the screen is up.
        float t = ((SystemClock.uptimeMillis() - start) % PERIOD_MS) / (float) PERIOD_MS;
        float sw = track.width() * 0.4f;
        float x = track.left - sw + t * (track.width() + sw);
        seg.set(x, track.top, x + sw, track.bottom);
        c.save();
        c.clipPath(clip);
        bar.setColor(0xFFD2D2D2);
        c.drawRect(seg, bar);
        c.restore();
        postInvalidateOnAnimation();
    }
}
