package io.freemytv.iptv;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.text.TextPaint;
import android.text.TextUtils;
import android.view.View;
import android.view.ViewOutlineProvider;

/** A channel: its logo on a card, its name underneath. It lifts when focused, as tvOS's do. */
final class ChannelCard extends View {
    static final int W = 309;
    static final int H = 174;
    /** The room under the card: the name, and with the guide on, the programme too (set at start and when the guide is turned on or off). */
    static int T = 46;

    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint logoPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final TextPaint title = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final Paint initials = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF card = new RectF();
    private final RectF dst = new RectF();
    private String name = "";
    private String shown = "";
    private String letters = "";
    private String url;
    private Bitmap logo;
    private String prog = "";
    private float progress;
    private final Paint barPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint progText = new TextPaint(Paint.ANTI_ALIAS_FLAG);

    ChannelCard(Context c) {
        super(c);
        setFocusable(true);
        setSoundEffectsEnabled(false);   // only the launcher-style click (Click), never Android's
        setClickable(true);
        title.setTextSize(Ui.pf(27));
        title.setTextAlign(Paint.Align.CENTER);
        title.setTypeface(Ui.medium);
        initials.setTextSize(Ui.pf(64));
        initials.setTextAlign(Paint.Align.CENTER);
        initials.setTypeface(Ui.medium);
        initials.setColor(0xFFB0B0B5);
        progText.setTextSize(Ui.pf(22));
        progText.setTextAlign(Paint.Align.CENTER);
        setElevation(Ui.pf(2));
        setOutlineProvider(new ViewOutlineProvider() {
            @Override public void getOutline(View v, Outline o) {
                o.setRoundRect(0, 0, v.getWidth(), Ui.px(H), Ui.pf(24));
            }
        });
    }

    void bind(Channel ch) {
        name = ch.name == null ? "" : ch.name;
        letters = initialsOf(name);
        shown = TextUtils.ellipsize(name, title, Ui.pf(W) - Ui.pf(8), TextUtils.TruncateAt.END).toString();
        prog = "";
        progress = 0f;
        Epg.Prog now = Epg.on() ? Epg.now(ch.epgId) : null;
        if (now != null) {
            prog = TextUtils.ellipsize(now.title, progText, Ui.pf(W) - Ui.pf(8), TextUtils.TruncateAt.END).toString();
            progress = Math.max(0f, Math.min(1f, (System.currentTimeMillis() - now.start) / (float) Math.max(1L, now.stop - now.start)));
        }
        url = ch.logo;
        logo = null;
        if (!isFocused()) {
            setScaleX(1f);
            setScaleY(1f);
            setTranslationZ(0f);
        }
        if (url != null && url.startsWith("http")) {
            Bitmap b = Images.peek(url);
            if (b != null) {
                logo = b;
            } else {
                Images.load(url, Ui.px(W), Ui.px(H), new Images.Got() {
                    @Override public void got(String u, Bitmap bmp) {
                        if (u.equals(url)) {
                            logo = bmp;
                            invalidate();
                        }
                    }
                });
            }
        }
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

    @Override protected void onFocusChanged(boolean gained, int direction, Rect previous) {
        super.onFocusChanged(gained, direction, previous);
        animate().scaleX(gained ? 1.12f : 1f).scaleY(gained ? 1.12f : 1f).translationZ(gained ? Ui.pf(24) : 0f)
                .setDuration(150).start();
        invalidate();
    }

    @Override protected void onDraw(Canvas c) {
        float w = getWidth();
        float h = Ui.pf(H);
        float rad = Ui.pf(24);
        card.set(0, 0, w, h);
        fill.setColor(Look.card());
        c.drawRoundRect(card, rad, rad, fill);
        if (logo != null) {
            float pad = Ui.pf(26);
            float bw = logo.getWidth();
            float bh = logo.getHeight();
            float s = Math.min((w - 2 * pad) / bw, (h - 2 * pad) / bh);
            float dw = bw * s;
            float dh = bh * s;
            dst.set((w - dw) / 2f, (h - dh) / 2f, (w + dw) / 2f, (h + dh) / 2f);
            c.drawBitmap(logo, null, dst, logoPaint);
        } else {
            c.drawText(letters, w / 2f, h / 2f - (initials.descent() + initials.ascent()) / 2f, initials);
        }
        if (progress > 0.01f) {
            float m = Ui.pf(18);
            float bh = Ui.pf(5);
            barPaint.setColor(0x33808080);
            dst.set(m, h - Ui.pf(12) - bh, w - m, h - Ui.pf(12));
            c.drawRoundRect(dst, bh / 2f, bh / 2f, barPaint);
            barPaint.setColor(0xFFE0453A);
            dst.right = m + (w - 2f * m) * progress;
            c.drawRoundRect(dst, bh / 2f, bh / 2f, barPaint);
        }
        title.setColor(isFocused() ? Look.text() : Look.sub());
        if (prog.isEmpty()) {
            c.drawText(shown, w / 2f, h + Ui.pf(46) - Ui.pf(12), title);
        } else {
            c.drawText(shown, w / 2f, h + Ui.pf(36), title);
            progText.setColor(isFocused() ? Look.sub() : Look.sub() & 0xB0FFFFFF);
            c.drawText(prog, w / 2f, h + Ui.pf(68), progText);
        }
    }
}
