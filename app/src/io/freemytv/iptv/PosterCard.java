package io.freemytv.iptv;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.text.TextPaint;
import android.text.TextUtils;
import android.view.View;
import android.view.ViewOutlineProvider;

/** A movie's or series' poster, its title underneath. In a row it lifts when focused; on a page it only shows. */
final class PosterCard extends View {
    static final int W = 210;
    static final int H = 315;
    static final int T = 50;

    private final int w;
    private final int h;
    private final boolean titled;
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pic = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final TextPaint title = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final Paint initials = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF card = new RectF();
    private final Rect src = new Rect();
    private final Path clip = new Path();
    private String shown = "";
    /** The whole title: scrolls under the poster while focused when it doesn't fit. */
    private String whole = "";
    private float wholeWidth;
    private long scrollFrom;
    private String letters = "";
    private String url;
    /** The entry this card shows now (cards are reused: an answer for another one is dropped). */
    private Channel cur;
    private Bitmap bmp;
    /** How far the person is in the film or episode, 0 to 1 (0: no bar). */
    private float progress;
    private final Paint track = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint done = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF bar = new RectF();

    PosterCard(Context c, int w, int h, boolean titled) {
        super(c);
        this.w = w;
        this.h = h;
        this.titled = titled;
        setFocusable(titled);
        setSoundEffectsEnabled(false);   // only the launcher-style click (Click), never Android's
        setClickable(titled);
        title.setTextSize(Ui.pf(26));
        title.setTextAlign(Paint.Align.LEFT);
        title.setTypeface(Ui.medium);
        initials.setTextSize(Ui.pf(w / 3f));
        initials.setTextAlign(Paint.Align.CENTER);
        initials.setTypeface(Ui.medium);
        initials.setColor(0xFFB0B0B5);
        setElevation(Ui.pf(2));
        setOutlineProvider(new ViewOutlineProvider() {
            @Override public void getOutline(View v, Outline o) {
                o.setRoundRect(0, 0, v.getWidth(), Ui.px(PosterCard.this.h), Ui.pf(18));
            }
        });
    }

    void bind(Channel ch) {
        String name = ch.name == null ? "" : ch.name;
        letters = initialsOf(name);
        whole = titled ? name : "";
        wholeWidth = titled ? title.measureText(name) : 0f;
        scrollFrom = 0;
        shown = titled ? TextUtils.ellipsize(name, title, Ui.pf(w) - Ui.pf(4), TextUtils.TruncateAt.END).toString() : "";
        url = ch.logo;
        cur = ch;
        progress = 0f;
        bmp = null;
        if (!isFocused()) {
            setScaleX(1f);
            setScaleY(1f);
            setTranslationZ(0f);
        }
        final Channel mine = ch;
        if (url != null && url.startsWith("http")) {
            Bitmap b = Images.peek(url);
            if (b != null) {
                bmp = b;
            } else {
                Images.load(url, Ui.px(w), Ui.px(h), new Images.Got() {
                    @Override public void got(String u, Bitmap b2) {
                        if (u.equals(url)) {
                            bmp = b2;
                            invalidate();
                        }
                    }
                }, new Runnable() {
                    @Override public void run() {
                        if (cur == mine) fromTmdb(mine);
                    }
                });
            }
        } else if (ch.kind != 0) {
            fromTmdb(ch);
        }
        invalidate();
    }

    /** No picture from the playlist: the poster TMDB knows for this title, if the person gave a key. */
    private void fromTmdb(final Channel ch) {
        if (!Tmdb.on()) return;
        Tmdb.find(ch, new Tmdb.Cb() {
            @Override public void got(final String poster, String overview) {
                if (poster.isEmpty()) return;
                Images.load(poster, Ui.px(w), Ui.px(h), new Images.Got() {
                    @Override public void got(String u, Bitmap b2) {
                        // Still the same card: a recycled one shows another title now.
                        if (cur == ch) {
                            bmp = b2;
                            invalidate();
                        }
                    }
                });
            }
        });
    }

    /** A thin bar at the bottom of the poster (Accueil: films and series being watched). */
    void setProgress(float p) {
        progress = p;
        invalidate();
    }

    private static String initialsOf(String s) {
        StringBuilder b = new StringBuilder();
        for (String w : s.split("[^\\p{L}\\p{N}]+")) {
            if (w.isEmpty()) continue;
            b.append(Character.toUpperCase(w.charAt(0)));
            if (b.length() == 2) break;
        }
        return b.toString();
    }

    @Override protected void onSizeChanged(int nw, int nh, int ow, int oh) {
        super.onSizeChanged(nw, nh, ow, oh);
        float rad = Ui.pf(18);
        clip.reset();
        clip.addRoundRect(0, 0, nw, Ui.pf(h), rad, rad, Path.Direction.CW);
    }

    @Override protected void onFocusChanged(boolean gained, int direction, Rect previous) {
        super.onFocusChanged(gained, direction, previous);
        if (!titled) return;
        animate().scaleX(gained ? 1.1f : 1f).scaleY(gained ? 1.1f : 1f).translationZ(gained ? Ui.pf(24) : 0f)
                .setDuration(150).start();
        if (gained) scrollFrom = android.os.SystemClock.uptimeMillis();
        invalidate();
    }

    /** How far the long title has slid left (px): waits, slides to its end, waits, starts again. */
    private float slide(float room) {
        float travel = wholeWidth - room + Ui.pf(8);
        long dur = (long) (travel / Ui.pf(60) * 1000);
        long t = (android.os.SystemClock.uptimeMillis() - scrollFrom) % (700 + dur + 900);
        if (t < 700) return 0f;
        if (t < 700 + dur) return travel * (t - 700) / (float) Math.max(1, dur);
        return travel;
    }

    @Override protected void onDraw(Canvas c) {
        float cw = getWidth();
        float ch = Ui.pf(h);
        float rad = Ui.pf(18);
        card.set(0, 0, cw, ch);
        fill.setColor(Look.card());
        c.drawRoundRect(card, rad, rad, fill);
        if (bmp != null) {
            // Fill the card and cut what overflows: posters are not all 2:3.
            float bw = bmp.getWidth();
            float bh = bmp.getHeight();
            float s = Math.max(cw / bw, ch / bh);
            int sw = Math.round(cw / s);
            int sh = Math.round(ch / s);
            int sx = Math.max(0, (int) ((bw - sw) / 2f));
            int sy = Math.max(0, (int) ((bh - sh) / 2f));
            src.set(sx, sy, Math.min((int) bw, sx + sw), Math.min((int) bh, sy + sh));
            c.save();
            c.clipPath(clip);
            c.drawBitmap(bmp, src, card, pic);
            c.restore();
        } else {
            c.drawText(letters, cw / 2f, ch / 2f - (initials.descent() + initials.ascent()) / 2f, initials);
        }
        if (progress > 0.01f && progress < 0.97f) {
            float m = Ui.pf(14);
            float bh = Ui.pf(8);
            track.setColor(0x99000000);
            done.setColor(0xFFFFFFFF);
            bar.set(m, ch - m - bh, cw - m, ch - m);
            c.drawRoundRect(bar, bh / 2f, bh / 2f, track);
            bar.right = m + (cw - 2f * m) * progress;
            c.drawRoundRect(bar, bh / 2f, bh / 2f, done);
        }
        if (titled) {
            title.setColor(isFocused() ? Look.text() : Look.sub());
            float base = ch + Ui.pf(T) - Ui.pf(14);
            if (isFocused() && wholeWidth > cw - Ui.pf(4)) {
                c.save();
                c.clipRect(0, ch, cw, getHeight());
                c.drawText(whole, -slide(cw), base, title);
                c.restore();
                postInvalidateOnAnimation();
            } else {
                c.drawText(shown, 0, base, title);
            }
        }
    }
}
