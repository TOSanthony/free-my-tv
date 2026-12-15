package io.freemytv.iptv;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.text.TextPaint;
import android.text.TextUtils;
import android.view.View;

/**
 * Over the video. A live channel: a card at the bottom. A movie or an episode (or the controls, on any of them), as
 * tvOS's player: title, progress bar and round buttons over a shade, and the popup of a button's choices.
 * Everything is drawn from numbers written for 1920×1080, measured from the bottom.
 */
final class ZapOverlay extends View {
    private static final String[] NONE = new String[0];

    private final Paint bg = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint shade = new Paint();
    private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint tx = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final RectF r = new RectF();
    private final RectF bar = new RectF();
    private final Path speaker = new Path();
    private final Path rew = new Path();
    private final Path tick = new Path();
    private LinearGradient grad;

    private String name = "";
    private String sub = "";
    private String shownName = "";
    private String shownSub = "";
    private String count = "";
    private String center;
    private boolean banner;
    private boolean vod;
    private boolean controls;
    private int focusBtn = -1;
    /** Which round buttons show, left to right: PlayerActivity.AUDIO, SUBS, REPLAY, LIVE. */
    private int[] kinds = {0, 1};
    private long posMs;
    private long durMs;
    private String[] caption = NONE;
    private boolean volOn;
    private float volVal;

    private boolean popup;
    private String pTitle = "";
    private String pRight = "";
    private String[] pItems = NONE;
    private boolean[] pChecked = new boolean[0];
    private int pSel;
    /** When the line with the focus began to show: a long one slides along, as a poster's title does. */
    private long slideFrom;

    ZapOverlay(Context c) {
        super(c);
        setFocusable(false);
        tx.setTypeface(Ui.medium);
        line.setStyle(Paint.Style.STROKE);
        line.setStrokeCap(Paint.Cap.ROUND);
        line.setStrokeJoin(Paint.Join.ROUND);
        // Icons are drawn in a 56-unit square around 0,0, then scaled.
        rew.moveTo(11, -11);
        rew.lineTo(-5, 0);
        rew.lineTo(11, 11);
        rew.close();
        speaker.moveTo(-13, -5);
        speaker.lineTo(-6, -5);
        speaker.lineTo(3, -12);
        speaker.lineTo(3, 12);
        speaker.lineTo(-6, 5);
        speaker.lineTo(-13, 5);
        speaker.close();
        tick.moveTo(0, 0);
        tick.lineTo(9, 11);
        tick.lineTo(28, -14);
    }

    private android.graphics.Bitmap logo;
    private final RectF logoBox = new RectF();
    private final Paint logoPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);

    /** The live channel's logo, drawn left of its name on the card (null: none). */
    void setLogo(android.graphics.Bitmap b) {
        logo = b;
        invalidate();
    }

    void set(String name, String sub, String count) {
        this.name = name;
        this.sub = sub;
        this.count = count;
        tx.setTextSize(Ui.pf(58));
        shownName = TextUtils.ellipsize(name, tx, Ui.pf(1400), TextUtils.TruncateAt.END).toString();
        tx.setTextSize(Ui.pf(30));
        shownSub = TextUtils.ellipsize(sub == null ? "" : sub, tx, Ui.pf(1400), TextUtils.TruncateAt.END).toString();
        invalidate();
    }

    /** A movie or an episode: the banner is tvOS's, with the progress bar. */
    void setVod(boolean v) {
        vod = v;
        posMs = 0;
        durMs = 0;
        invalidate();
    }

    void setProgress(long pos, long dur) {
        posMs = pos;
        durMs = dur;
        if (banner) invalidate();
    }

    /** The round buttons open (they show on a live channel only then); focused is the one chosen, or -1. */
    void setControls(boolean on, int focused) {
        controls = on;
        focusBtn = focused;
        invalidate();
    }

    void setButtons(int[] k) {
        kinds = k;
        invalidate();
    }

    void showPopup(String title, String right, String[] items, boolean[] checked, int sel) {
        popup = true;
        pTitle = title;
        pRight = right == null ? "" : right;
        pItems = items;
        pChecked = checked;
        pSel = sel;
        slideFrom = android.os.SystemClock.uptimeMillis();
        invalidate();
    }

    void hidePopup() {
        popup = false;
        invalidate();
    }

    void setSelected(int sel) {
        pSel = sel;
        invalidate();
    }

    /** The subtitle line(s) of the moment; "" for none. */
    void setCaption(String text) {
        if (text == null || text.trim().isEmpty()) {
            caption = NONE;
        } else {
            caption = text.trim().split("\n");
        }
        invalidate();
    }

    /** The app's own volume: a small bar at the top right. */
    void showVolume(float v) {
        volOn = true;
        volVal = v;
        invalidate();
    }

    void hideVolume() {
        volOn = false;
        invalidate();
    }

    void showBanner(boolean on) {
        banner = on;
        invalidate();
    }

    boolean bannerOn() {
        return banner;
    }

    void setCenter(String s) {
        center = s;
        invalidate();
    }

    @Override protected void onSizeChanged(int w, int h, int ow, int oh) {
        super.onSizeChanged(w, h, ow, oh);
        grad = new LinearGradient(0, h - Ui.pf(520), 0, h, 0x00000000, 0xDD000000, Shader.TileMode.CLAMP);
    }

    private float y(float design) {
        return getHeight() - Ui.pf(1080 - design);
    }

    @Override protected void onDraw(Canvas c) {
        float w = getWidth();
        float h = getHeight();
        boolean tv = banner && (vod || controls);
        drawCaption(c, w, h, tv);
        if (banner) {
            if (tv) drawControls(c, w, h);
            else drawCard(c, w, h);
        }
        if (popup && tv) drawPopup(c, w);
        if (volOn) drawVolume(c, w);
        if (center != null) {
            tx.setTextAlign(Paint.Align.CENTER);
            tx.setTextSize(Ui.pf(40));
            tx.setStyle(Paint.Style.FILL);
            float tw = tx.measureText(center);
            r.set((w - tw) / 2f - Ui.pf(48), h / 2f - Ui.pf(60), (w + tw) / 2f + Ui.pf(48), h / 2f + Ui.pf(60));
            bg.setColor(0xDD1C1C1E);
            c.drawRoundRect(r, Ui.pf(60), Ui.pf(60), bg);
            tx.setColor(0xFFFFFFFF);
            c.drawText(center, w / 2f, h / 2f - (tx.descent() + tx.ascent()) / 2f, tx);
        }
    }

    /** The live channel's card. */
    private void drawCard(Canvas c, float w, float h) {
        r.set(Ui.pf(90), h - Ui.pf(260), w - Ui.pf(90), h - Ui.pf(90));
        bg.setColor(0xDD1C1C1E);
        c.drawRoundRect(r, Ui.pf(44), Ui.pf(44), bg);
        tx.setStyle(Paint.Style.FILL);
        tx.setTextAlign(Paint.Align.LEFT);
        tx.setColor(0xFFFFFFFF);
        tx.setTextSize(Ui.pf(50));
        float textLeft = r.left + Ui.pf(44);
        if (logo != null) {
            // Fitted in a box on the title's line (never stretched); the title and the line under it move right.
            float bw = logo.getWidth(), bh = logo.getHeight();
            float s = Math.min(Ui.pf(150) / bw, Ui.pf(84) / bh);
            float dw = bw * s, dh = bh * s;
            float cy = r.top + Ui.pf(64);
            logoBox.set(textLeft, cy - dh / 2f, textLeft + dw, cy + dh / 2f);
            c.drawBitmap(logo, null, logoBox, logoPaint);
            textLeft += dw + Ui.pf(28);
        }
        c.drawText(name, textLeft, r.top + Ui.pf(84), tx);
        tx.setColor(0xFF98989D);
        tx.setTextSize(Ui.pf(30));
        c.drawText(sub, textLeft, r.top + Ui.pf(132), tx);
        tx.setTextAlign(Paint.Align.RIGHT);
        c.drawText(count, r.right - Ui.pf(44), r.top + Ui.pf(84), tx);
    }

    /** tvOS's: what it is, a title, the round buttons on the right, the bar and its times. */
    private void drawControls(Canvas c, float w, float h) {
        shade.setShader(grad);
        c.drawRect(0, h - Ui.pf(520), w, h, shade);
        float left = Ui.pf(85);
        float right = w - Ui.pf(80);
        tx.setStyle(Paint.Style.FILL);
        tx.setTextAlign(Paint.Align.LEFT);
        tx.setColor(0xE6FFFFFF);
        tx.setTextSize(Ui.pf(30));
        c.drawText(shownSub, left, y(815), tx);
        tx.setColor(0xFFFFFFFF);
        tx.setTextSize(Ui.pf(58));
        c.drawText(shownName, left, y(890), tx);
        if (count.length() > 0) {
            tx.setTextAlign(Paint.Align.RIGHT);
            tx.setTextSize(Ui.pf(30));
            tx.setColor(0xE6FFFFFF);
            c.drawText(count, right, y(815), tx);
        }

        for (int i = 0; i < kinds.length; i++) {
            float cx = right - Ui.pf(28) - (kinds.length - 1 - i) * Ui.pf(89);
            drawButton(c, kinds[i], cx, y(875), i == focusBtn);
        }

        if (durMs > 0) {
            bar.set(left, y(930), right, y(944));
            bg.setColor(0x66FFFFFF);
            c.drawRoundRect(bar, Ui.pf(7), Ui.pf(7), bg);
            float f = Math.max(0f, Math.min(1f, posMs / (float) durMs));
            float kx = left + (right - left) * f;
            bar.set(left, y(930), kx, y(944));
            bg.setColor(0xDDFFFFFF);
            c.drawRoundRect(bar, Ui.pf(7), Ui.pf(7), bg);
            bar.set(kx - Ui.pf(2), y(924), kx + Ui.pf(2), y(950));
            bg.setColor(0xFFFFFFFF);
            c.drawRoundRect(bar, Ui.pf(2), Ui.pf(2), bg);
            tx.setTextSize(Ui.pf(28));
            tx.setColor(0xFFFFFFFF);
            tx.setTextAlign(Paint.Align.CENTER);
            float tx0 = Math.max(left + Ui.pf(50), Math.min(right - Ui.pf(190), kx));
            c.drawText(Resume.clock(posMs), tx0, y(978), tx);
            tx.setTextAlign(Paint.Align.RIGHT);
            c.drawText("-" + Resume.clock(Math.max(0, durMs - posMs)), right, y(978), tx);
        }
    }

    /** A round button; 0 is the audio track, 1 the subtitles. White with a dark icon when it has the focus. */
    private void drawButton(Canvas c, int i, float cx, float cy, boolean focused) {
        float rad = Ui.pf(focused ? 34 : 28);
        bg.setColor(focused ? 0xFFFFFFFF : 0x44FFFFFF);
        c.drawCircle(cx, cy, rad, bg);
        int ink = focused ? 0xFF1C1C1E : 0xFFFFFFFF;
        c.save();
        c.translate(cx, cy);
        c.scale(Ui.k, Ui.k);
        line.setColor(ink);
        line.setStrokeWidth(3.2f);
        if (i == PlayerActivity.RESTART) {
            // Back to the start of the programme: a bar and a triangle pointing at it.
            c.drawLine(-12, -11, -12, 11, line);
            bg.setColor(ink);
            c.drawPath(rew, bg);
        } else if (i == PlayerActivity.REPLAY) {
            // A circular arrow going back.
            r.set(-13, -13, 13, 13);
            c.drawArc(r, -60, -280, false, line);
            c.drawLine(-14, -9, -6, -11, line);
            c.drawLine(-14, -9, -16, -1, line);
            c.drawLine(0, -5, 0, 1, line);
            c.drawLine(0, 1, 5, 4, line);
        } else if (i == PlayerActivity.LIVE) {
            // A dot with waves: the live broadcast.
            bg.setColor(ink);
            c.drawCircle(0, 0, 4.5f, bg);
            r.set(-9, -9, 9, 9);
            c.drawArc(r, -45, 90, false, line);
            c.drawArc(r, 135, 90, false, line);
            r.set(-15, -15, 15, 15);
            c.drawArc(r, -45, 90, false, line);
            c.drawArc(r, 135, 90, false, line);
        } else if (i == 0) {
            bg.setColor(ink);
            c.drawPath(speaker, bg);
            r.set(-2, -8, 10, 8);
            c.drawArc(r, -50, 100, false, line);
            r.set(-4, -14, 16, 14);
            c.drawArc(r, -50, 100, false, line);
        } else {
            r.set(-15, -11, 15, 11);
            c.drawRoundRect(r, 5, 5, line);
            c.drawLine(-9, -2, -2, -2, line);
            c.drawLine(3, -2, 9, -2, line);
            c.drawLine(-9, 4, 1, 4, line);
        }
        c.restore();
    }

    /** The choices of a button, as tvOS's panel: a title, then the lines, a tick on the one in use. */
    private void drawPopup(Canvas c, float w) {
        int n = pItems.length;
        int shown = Math.min(n, 7);
        int first = Math.max(0, Math.min(pSel - 3, n - shown));
        float pw = Ui.pf(460);
        float right = w - Ui.pf(80);
        float bottom = y(815);
        float top = bottom - Ui.pf(76 + 74 * shown + 22);
        r.set(right - pw, top, right, bottom);
        // The dock's glass, as the theme has it: light and milky, or dark.
        boolean dark = Look.dark;
        int ink = dark ? 0xFFFFFFFF : 0xFF1C1C1E;
        int soft = dark ? 0xFFAEAEB2 : 0xFF48484A;
        bg.setColor(dark ? 0xE6323235 : 0xF0E4E7E1);
        c.drawRoundRect(r, Ui.pf(40), Ui.pf(40), bg);
        float x0 = right - pw + Ui.pf(26);
        float x1 = right - Ui.pf(26);
        tx.setStyle(Paint.Style.FILL);
        tx.setTextSize(Ui.pf(34));
        tx.setColor(ink);
        tx.setTextAlign(Paint.Align.LEFT);
        c.drawText(pTitle, x0, top + Ui.pf(52), tx);
        tx.setTextAlign(Paint.Align.RIGHT);
        tx.setTextSize(Ui.pf(30));
        tx.setColor(soft);
        c.drawText(TextUtils.ellipsize(pRight, tx, Ui.pf(230), TextUtils.TruncateAt.END).toString(), x1, top + Ui.pf(52), tx);
        for (int k = 0; k < shown; k++) {
            int i = first + k;
            float rowTop = top + Ui.pf(76 + 74 * k);
            boolean on = i == pSel;
            if (on) {
                // Inside the panel, with a margin all round: the selector never goes past its edge.
                r.set(right - pw + Ui.pf(12), rowTop + Ui.pf(2), right - Ui.pf(12), rowTop + Ui.pf(72));
                bg.setColor(0xFFFFFFFF);
                c.drawRoundRect(r, Ui.pf(34), Ui.pf(34), bg);
            }
            tx.setTextAlign(Paint.Align.LEFT);
            tx.setTextSize(Ui.pf(34));
            // The line with the focus is white in both themes, so its text is dark.
            int rowInk = on ? 0xFF1C1C1E : ink;
            tx.setColor(rowInk);
            float room = pw - Ui.pf(120);
            float whole = tx.measureText(pItems[i]);
            if (on && whole > room) {
                // Waits, slides to the end, waits, starts again (as the posters' titles).
                float travel = whole - room + Ui.pf(8);
                long dur = (long) (travel / Ui.pf(60) * 1000);
                long t = (android.os.SystemClock.uptimeMillis() - slideFrom) % (700 + dur + 900);
                float off = t < 700 ? 0f : t < 700 + dur ? travel * (t - 700) / (float) Math.max(1, dur) : travel;
                c.save();
                c.clipRect(x0, rowTop, x0 + room, rowTop + Ui.pf(74));
                c.drawText(pItems[i], x0 - off, rowTop + Ui.pf(48), tx);
                c.restore();
                postInvalidateOnAnimation();
            } else {
                String label = TextUtils.ellipsize(pItems[i], tx, room, TextUtils.TruncateAt.END).toString();
                c.drawText(label, x0, rowTop + Ui.pf(48), tx);
            }
            if (pChecked[i]) {
                c.save();
                c.translate(x1 - Ui.pf(34), rowTop + Ui.pf(38));
                c.scale(Ui.k, Ui.k);
                line.setColor(rowInk);
                line.setStrokeWidth(5f);
                c.drawPath(tick, line);
                c.restore();
            }
        }
    }

    private void drawVolume(Canvas c, float w) {
        float right = w - Ui.pf(80);
        r.set(right - Ui.pf(430), Ui.pf(70), right, Ui.pf(150));
        bg.setColor(0xCC1C1C1E);
        c.drawRoundRect(r, Ui.pf(40), Ui.pf(40), bg);
        float cy = (r.top + r.bottom) / 2f;
        c.save();
        c.translate(r.left + Ui.pf(56), cy);
        c.scale(Ui.k * 1.2f, Ui.k * 1.2f);
        bg.setColor(0xFFFFFFFF);
        c.drawPath(speaker, bg);
        c.restore();
        float x0 = r.left + Ui.pf(110);
        float x1 = r.right - Ui.pf(40);
        bar.set(x0, cy - Ui.pf(6), x1, cy + Ui.pf(6));
        bg.setColor(0x55FFFFFF);
        c.drawRoundRect(bar, Ui.pf(6), Ui.pf(6), bg);
        bar.set(x0, cy - Ui.pf(6), x0 + (x1 - x0) * Math.max(0f, Math.min(1f, volVal)), cy + Ui.pf(6));
        bg.setColor(0xFFFFFFFF);
        c.drawRoundRect(bar, Ui.pf(6), Ui.pf(6), bg);
    }

    private void drawCaption(Canvas c, float w, float h, boolean controlsUp) {
        if (caption.length == 0) return;
        float base = h - Ui.pf(controlsUp ? 330 : 110);
        tx.setTextAlign(Paint.Align.CENTER);
        tx.setTextSize(Ui.pf(40));
        for (int i = caption.length - 1; i >= 0; i--) {
            float yy = base - (caption.length - 1 - i) * Ui.pf(50);
            tx.setStyle(Paint.Style.STROKE);
            tx.setStrokeWidth(Ui.pf(7));
            tx.setColor(0xFF000000);
            c.drawText(caption[i], w / 2f, yy, tx);
            tx.setStyle(Paint.Style.FILL);
            tx.setColor(0xFFFFFFFF);
            c.drawText(caption[i], w / 2f, yy, tx);
        }
    }
}
