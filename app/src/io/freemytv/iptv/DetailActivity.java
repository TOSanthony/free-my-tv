package io.freemytv.iptv;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.os.Bundle;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.List;

/**
 * The page of a movie (poster, summary, Lecture / Reprendre) or of a series (poster, summary, seasons, episodes).
 * What it shows is read from the server when it opens, off the UI thread.
 */
public class DetailActivity extends Activity {
    private Channel ch;
    private Source src;
    private boolean series;
    private ScrollText moviePlot;
    private TextView metaView;
    private PanelButton play;
    private PanelButton again;
    private PanelButton trailerBtn;
    private PanelButton favBtn;
    private FrameLayout rootView;
    private String trailer = "";
    private PanelButton seasonBtn;
    private FrameLayout popup;
    private RecyclerView popList;
    private RecyclerView epsRv;
    private final List<Episode> all = new ArrayList<Episode>();
    private final List<Integer> seasonNums = new ArrayList<Integer>();
    private List<Episode> cur = new ArrayList<Episode>();
    private int season = -1;
    private android.widget.ImageView backdropView;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        Prefs.init(this);
        Ui.init(this);
        Look.apply(this);
        ch = Library.detail;
        if (ch == null) {
            finish();
            return;
        }
        src = Source.fromPrefs();
        series = ch.kind == 2;

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Look.bg());
        root.setClipChildren(false);
        rootView = root;
        if (!series) {
            buildMovieScreen(root);
            setContentView(root);
            getWindow().getDecorView().setSoundEffectsEnabled(false);   // no Android navigation sounds
            metaView.setText(ch.info);
            setPlot(ch.plot);
            load();
            return;
        }

        buildSeriesScreen(root);
        setContentView(root);
        getWindow().getDecorView().setSoundEffectsEnabled(false);   // no Android navigation sounds
        // The list already gave a summary and a line of info: shown at once, the server completes them.
        metaView.setText(ch.info);
        setPlot(ch.plot);
        load();
    }

    /** A film's page, as tvOS's info panel: its backdrop full screen, a panel at the bottom (poster, summary, buttons). */
    private void buildMovieScreen(FrameLayout root) {
        root.setBackgroundColor(0xFF000000);
        backdropView = new android.widget.ImageView(this);
        backdropView.setScaleType(android.widget.ImageView.ScaleType.FIT_XY);   // edge to edge, never zoomed or cropped
        root.addView(backdropView, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        View panel = new View(this);
        android.graphics.drawable.GradientDrawable pd = new android.graphics.drawable.GradientDrawable();
        pd.setColor(0xCC101010);
        pd.setCornerRadius(Ui.pf(36));
        panel.setBackground(pd);
        FrameLayout.LayoutParams pl = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.px(440), Gravity.BOTTOM);   // tall enough for the four buttons
        pl.leftMargin = Ui.px(80);
        pl.rightMargin = Ui.px(80);
        pl.bottomMargin = Ui.px(60);
        root.addView(panel, pl);

        // The poster, whole, in a 220 x 330 box, centred in the panel and between its edge (80) and the text (371).
        android.widget.ImageView pic = new android.widget.ImageView(this);
        pic.setScaleType(android.widget.ImageView.ScaleType.FIT_CENTER);
        FrameLayout.LayoutParams ppic = new FrameLayout.LayoutParams(Ui.px(220), Ui.px(330), Gravity.BOTTOM | Gravity.LEFT);
        ppic.leftMargin = Math.round(Ui.pf(115.5f));
        ppic.bottomMargin = Ui.px(115);
        root.addView(pic, ppic);
        if (ch.logo != null && ch.logo.startsWith("http")) {
            android.graphics.Bitmap have = Images.peek(ch.logo);
            if (have != null) {
                pic.setImageBitmap(have);
            } else {
                final android.widget.ImageView target = pic;
                Images.load(ch.logo, 400, 600, new Images.Got() {
                    @Override public void got(String u, android.graphics.Bitmap b) {
                        if (!isDestroyed()) target.setImageBitmap(b);
                    }
                });
            }
        }

        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setClipChildren(false);
        FrameLayout.LayoutParams cp = new FrameLayout.LayoutParams(Ui.px(860), Ui.px(330), Gravity.BOTTOM | Gravity.LEFT);
        cp.leftMargin = Ui.px(371);
        cp.bottomMargin = Ui.px(115);
        root.addView(col, cp);

        TextView title = new TextView(this);
        title.setText(ch.name);
        title.setTextColor(0xFFFFFFFF);
        title.setTextSize(TypedValue.COMPLEX_UNIT_PX, Ui.pf(38));
        title.setTypeface(Ui.bold);
        title.setSingleLine(true);
        title.setEllipsize(TextUtils.TruncateAt.END);
        col.addView(title, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        moviePlot = new ScrollText(this, 29, 0xFFB8B8BC, 1);   // six lines; a longer summary slides by itself
        LinearLayout.LayoutParams pv = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.px(216));
        pv.topMargin = Ui.px(6);
        col.addView(moviePlot, pv);

        metaView = new TextView(this);
        metaView.setTextColor(0xFFFFFFFF);
        metaView.setTextSize(TypedValue.COMPLEX_UNIT_PX, Ui.pf(26));
        metaView.setTypeface(Ui.medium);
        metaView.setMaxLines(2);
        metaView.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams mv = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        mv.topMargin = Ui.px(12);
        col.addView(metaView, mv);

        // The buttons, on the right of the panel: Lecture, and under it Reprendre where the person stopped.
        LinearLayout buttons = new LinearLayout(this);
        buttons.setOrientation(LinearLayout.VERTICAL);
        buttons.setGravity(Gravity.CENTER);
        buttons.setClipChildren(false);
        play = new PanelButton(this, "Lecture");
        again = new PanelButton(this, "Reprendre");
        play.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                Resume.set(ch.url, 0L);
                playMovie();
            }
        });
        again.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                playMovie();
            }
        });
        LinearLayout.LayoutParams b1 = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        b1.bottomMargin = Ui.px(34);
        // Reprendre (where the person stopped) on top when there is one, Lecture under it.
        buttons.addView(again, b1);
        buttons.addView(play, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        trailerBtn = new PanelButton(this, "Bande-annonce");
        trailerBtn.setVisibility(View.GONE);
        trailerBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                openTrailer();
            }
        });
        LinearLayout.LayoutParams b3 = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        b3.topMargin = Ui.px(34);
        buttons.addView(trailerBtn, b3);
        favBtn = new PanelButton(this, Favorites.has(ch) ? "Retirer des favoris" : "Ajouter aux favoris", 360, 66, 32, 14);   // a little smaller text than the others: the words must fit the 360
        favBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                toggleFavorite();
            }
        });
        LinearLayout.LayoutParams b4 = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        b4.topMargin = Ui.px(34);
        buttons.addView(favBtn, b4);
        FrameLayout.LayoutParams bl = new FrameLayout.LayoutParams(Ui.px(400), Ui.px(440), Gravity.BOTTOM | Gravity.RIGHT);
        bl.rightMargin = Ui.px(105);
        bl.bottomMargin = Ui.px(60);
        root.addView(buttons, bl);
        labels();
        play.post(new Runnable() {
            @Override public void run() {
                (again.getVisibility() == View.VISIBLE ? again : play).requestFocus();
            }
        });
    }

    /** A series' page, as tvOS's: its picture blurred behind, title, summary, poster, then trailer and seasons, episodes in a band. */
    private void buildSeriesScreen(FrameLayout root) {
        root.setBackgroundColor(0xFF000000);
        // The page itself holds the focus until the episodes arrive, so no button takes it first (the focus then goes to the episode).
        root.setFocusable(true);
        root.setDefaultFocusHighlightEnabled(false);
        root.setDescendantFocusability(ViewGroup.FOCUS_BEFORE_DESCENDANTS);
        backdropView = new android.widget.ImageView(this);
        backdropView.setScaleType(android.widget.ImageView.ScaleType.CENTER_CROP);
        root.addView(backdropView, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        View veil = new View(this);
        veil.setBackgroundColor(0x70000000);
        root.addView(veil, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // The poster: it is also the picture behind when the server gives no backdrop.
        final android.widget.ImageView pic = new android.widget.ImageView(this);
        pic.setScaleType(android.widget.ImageView.ScaleType.FIT_CENTER);
        FrameLayout.LayoutParams ppic = new FrameLayout.LayoutParams(Ui.px(308), Ui.px(400));
        ppic.leftMargin = Ui.px(1452);
        ppic.topMargin = Ui.px(160);
        root.addView(pic, ppic);
        if (ch.logo != null && ch.logo.startsWith("http")) {
            Images.load(ch.logo, 400, 600, new Images.Got() {
                @Override public void got(String u, android.graphics.Bitmap b) {
                    if (isDestroyed()) return;
                    pic.setImageBitmap(b);
                    if (!backdropSet) setSoft(b);
                    setFallback(b, false);
                }
            });
        }

        TextView title = new TextView(this);
        title.setText(ch.name);
        title.setTextColor(0xFFFFFFFF);
        title.setTextSize(TypedValue.COMPLEX_UNIT_PX, Ui.pf(56));
        title.setTypeface(Ui.medium);
        title.setSingleLine(true);
        title.setEllipsize(TextUtils.TruncateAt.END);
        FrameLayout.LayoutParams tl = new FrameLayout.LayoutParams(Ui.px(960), ViewGroup.LayoutParams.WRAP_CONTENT);
        tl.leftMargin = Ui.px(384);
        tl.topMargin = Ui.px(171);
        root.addView(title, tl);

        metaView = new TextView(this);
        metaView.setTextColor(0xFFD2D2D6);
        metaView.setTextSize(TypedValue.COMPLEX_UNIT_PX, Ui.pf(28));
        metaView.setSingleLine(true);
        metaView.setEllipsize(TextUtils.TruncateAt.END);
        FrameLayout.LayoutParams ml = new FrameLayout.LayoutParams(Ui.px(960), ViewGroup.LayoutParams.WRAP_CONTENT);
        ml.leftMargin = Ui.px(384);
        ml.topMargin = Ui.px(255);
        root.addView(metaView, ml);

        moviePlot = new ScrollText(this, 30, 0xFFFFFFFF, 6);
        FrameLayout.LayoutParams pl = new FrameLayout.LayoutParams(Ui.px(860), Ui.px(279));   // down to 30 px above the seasons, as far as the title is above it
        pl.leftMargin = Ui.px(384);
        pl.topMargin = Ui.px(319);
        root.addView(moviePlot, pl);

        // Bande-annonce, then the seasons, one row.
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setClipChildren(false);
        row.setGravity(Gravity.CENTER_VERTICAL);
        FrameLayout.LayoutParams rl = new FrameLayout.LayoutParams(Ui.px(1920 - 384), Ui.px(136));
        rl.leftMargin = Ui.px(384);   // the trailer button's left edge is the text's
        rl.topMargin = Ui.px(600);   // the row is centred between the poster's foot (560) and the band (776)
        root.addView(row, rl);

        trailerBtn = new PanelButton(this, "Bande-annonce", 270, 80, 30, 10).growBy(12.3f, 6.2f);
        trailerBtn.setVisibility(View.GONE);
        trailerBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                openTrailer();
            }
        });
        trailerBtn.setOnKeyListener(seasonKeys);
        LinearLayout.LayoutParams tb = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tb.rightMargin = Ui.px(16);
        row.addView(trailerBtn, tb);

        // Favoris, in words. Without a trailer it takes the trailer's place and the Saison button follows.
        favBtn = new PanelButton(this, Favorites.has(ch) ? "Retirer des favoris" : "Ajouter aux favoris", 360, 80, 30, 10).growBy(12.3f, 6.2f);
        favBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                toggleFavorite();
            }
        });
        favBtn.setOnKeyListener(seasonKeys);
        LinearLayout.LayoutParams fb = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        fb.rightMargin = Ui.px(16);
        row.addView(favBtn, fb);

        // The season: a button that says which one is shown; OK opens the list to choose another.
        seasonBtn = new PanelButton(this, "Saison", 200, 80, 30, 10).growBy(12.3f, 6.2f);
        seasonBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                openSeasons();
            }
        });
        seasonBtn.setOnKeyListener(seasonKeys);
        row.addView(seasonBtn, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // The band at the foot: the episodes of the season shown.
        View band = new View(this);
        band.setBackgroundColor(0x73000000);
        root.addView(band, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.px(304), Gravity.BOTTOM));
        ClipRecycler eps = new ClipRecycler(this);
        eps.itemW = Ui.px(EpisodeCard.W);   // 5 cards shown whole, the same bit of the next one at each edge
        eps.gap = Ui.px(60);
        eps.whole = 5;
        epsRv = eps;
        epsRv.setLayoutManager(new LinearLayoutManager(this, LinearLayoutManager.HORIZONTAL, false) {
            /** The row is asked about the card alone, not widened by the gap after it (as the seasons'). */
            @Override public boolean requestChildRectangleOnScreen(RecyclerView parent, View child, Rect rect, boolean immediate, boolean focusedChildVisible) {
                rect.set(0, 0, child.getWidth(), child.getHeight());
                return super.requestChildRectangleOnScreen(parent, child, rect, immediate, focusedChildVisible);
            }
        });
        epsRv.setClipToPadding(false);
        epsRv.setClipChildren(false);
        epsRv.setItemAnimator(null);
        epsRv.setFocusable(false);
        epsRv.setPadding(Ui.px(89), Ui.px(62), Ui.px(89), 0);
        epsRv.addItemDecoration(new RecyclerView.ItemDecoration() {
            @Override public void getItemOffsets(Rect out, View v, RecyclerView p, RecyclerView.State s) {
                RecyclerView.Adapter a = p.getAdapter();
                boolean last = a != null && p.getChildAdapterPosition(v) == a.getItemCount() - 1;
                out.set(0, 0, last ? 0 : Ui.px(60), 0);
            }
        });
        epsRv.setAdapter(new EpisodeAdapter());
        FrameLayout.LayoutParams el = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.px(304), Gravity.BOTTOM);
        el.bottomMargin = Ui.px(0);
        root.addView(epsRv, el);
        buildSeasonPopup(root);
    }

    /** Puts the focus on the first episode fully shown; the cards of a season just changed are not laid out yet, so it tries again a few times. */
    private void focusEpisodes(final int tries) {
        if (epsRv == null) return;
        int first = ((LinearLayoutManager) epsRv.getLayoutManager()).findFirstCompletelyVisibleItemPosition();
        RecyclerView.ViewHolder h = epsRv.findViewHolderForAdapterPosition(Math.max(0, first));
        if (h != null) {
            h.itemView.requestFocus();
            return;
        }
        if (tries <= 0 || cur.isEmpty()) return;
        epsRv.postDelayed(new Runnable() {
            @Override public void run() {
                focusEpisodes(tries - 1);
            }
        }, 40);
    }

    /** The row of buttons (trailer, Favoris, Saison): Down goes to the episodes, Up stays, and the ends of the row keep the focus. */
    private final View.OnKeyListener seasonKeys = new View.OnKeyListener() {
        @Override public boolean onKey(View v, int code, android.view.KeyEvent e) {
            if (code == android.view.KeyEvent.KEYCODE_DPAD_UP) return true;
            if (code == android.view.KeyEvent.KEYCODE_DPAD_DOWN) {
                if (e.getAction() == android.view.KeyEvent.ACTION_DOWN) {
                    flushEpisodes();
                    focusEpisodes(8);
                }
                return true;
            }
            boolean left = code == android.view.KeyEvent.KEYCODE_DPAD_LEFT, right = code == android.view.KeyEvent.KEYCODE_DPAD_RIGHT;
            if (!left && !right) return false;
            boolean down = e.getAction() == android.view.KeyEvent.ACTION_DOWN;
            if (!down) return true;
            if (v == trailerBtn) {
                if (right) favBtn.requestFocus();
            } else if (v == favBtn) {
                if (right) seasonBtn.requestFocus();
                else if (trailerBtn.getVisibility() == View.VISIBLE) trailerBtn.requestFocus();
            } else if (v == seasonBtn) {
                if (left) favBtn.requestFocus();
            }
            return true;
        }
    };

    private android.graphics.Bitmap fallback;
    private boolean fallbackIsBackdrop;

    /** What an episode without a picture shows: the series' own picture. */
    private void setFallback(android.graphics.Bitmap b, boolean backdrop) {
        if (b == null || (fallbackIsBackdrop && !backdrop)) return;
        fallback = b;
        fallbackIsBackdrop = backdrop;
        if (epsRv != null && !cur.isEmpty()) epsRv.getAdapter().notifyItemRangeChanged(0, cur.size());
    }

    /** A row that hides what has slid past its left edge, but lets the focus zoom and the shadow spill up, down and right. */
    private static final class ClipRecycler extends RecyclerView {
        /** The buttons that show whole (7) and their size and gap, in pixels: the padding is worked out from the real width so they fit whatever rounding the screen's scale gives. */
        int itemW, gap, whole;

        ClipRecycler(Context c) {
            super(c);
        }

        @Override protected void onSizeChanged(int w, int h, int ow, int oh) {
            super.onSizeChanged(w, h, ow, oh);
            if (itemW <= 0 || w <= 0) return;   // whole == 0: as many as fit (the seasons)
            int n = whole > 0 ? whole : Math.max(1, (w - 2 * Ui.px(45) + gap) / (itemW + gap));   // as many whole buttons as fit with at least 45 on each side
            int room = n * itemW + (n - 1) * gap;
            int left = Math.max(0, (w - room) / 2);
            int right = Math.max(0, w - room - left);
            if (left != getPaddingLeft() || right != getPaddingRight()) {
                setPadding(left, getPaddingTop(), right, getPaddingBottom());
                invalidateItemDecorations();
            }
        }

        @Override protected void dispatchDraw(android.graphics.Canvas c) {
            c.save();
            // At the start the first button sits on the edge and its zoom spills a few pixels left of it.
            c.clipRect(computeHorizontalScrollOffset() == 0 ? -Ui.px(10) : 0, -Ui.px(60), getWidth() + Ui.px(40), getHeight() + Ui.px(60));
            super.dispatchDraw(c);
            c.restore();
        }
    }


    private boolean backdropSet;

    /** The picture behind, softened: a small copy blown up again (no blur library, nothing heavy). */
    private void setSoft(android.graphics.Bitmap b) {
        if (backdropView == null || b == null || b.getWidth() < 2) return;
        int sh = Math.max(2, 40 * b.getHeight() / b.getWidth());
        android.graphics.Bitmap tiny = android.graphics.Bitmap.createScaledBitmap(b, 40, sh, true);
        android.graphics.Bitmap mid = android.graphics.Bitmap.createScaledBitmap(tiny, 320, sh * 8, true);
        backdropView.setImageBitmap(mid);
    }

    /** Reads the summary (and the episodes) from the server, or from the M3U list already read. */
    private void load() {
        if (series) {
            if (ch.url.startsWith("mseries:")) {
                Library.background(new Runnable() {
                    @Override public void run() {
                        final Detail d = new Detail();
                        d.episodes.addAll(Library.episodesOf(ch.url));
                        Library.ui(new Runnable() {
                            @Override public void run() {
                                if (!isDestroyed()) loaded(d, null);
                            }
                        });
                    }
                });
                return;
            }
            final String id = ch.url.startsWith("series:") ? ch.url.substring(7) : "";
            Library.background(new Runnable() {
                @Override public void run() {
                    Detail d = null;
                    String err = null;
                    try {
                        d = Xtream.seriesInfo(src, id);
                    } catch (Exception e) {
                        err = Library.why(e);
                    }
                    final Detail dd = d;
                    final String ee = err;
                    Library.ui(new Runnable() {
                        @Override public void run() {
                            if (!isDestroyed()) loaded(dd, ee);
                        }
                    });
                }
            });
        } else if (Source.XTREAM.equals(src.type)) {
            Library.background(new Runnable() {
                @Override public void run() {
                    Detail d = null;
                    try {
                        d = Xtream.movieInfo(src, Xtream.idOf(ch.url));
                    } catch (Exception e) {
                        // A movie plays without its summary.
                    }
                    final Detail dd = d;
                    Library.ui(new Runnable() {
                        @Override public void run() {
                            if (!isDestroyed() && dd != null) loaded(dd, null);
                        }
                    });
                }
            });
        }
    }

    /** A page with no summary from the provider takes TMDB's, when the person gave a key. */
    /** Opens the trailer in the YouTube app of the TV (the app plays no YouTube video itself). */
    private void openTrailer() {
        String t = trailer.trim();
        String web = t.startsWith("http") ? t : "https://www.youtube.com/watch?v=" + t;
        String id = t;
        int at = t.indexOf("v=");
        if (at >= 0) id = t.substring(at + 2).split("[&#]")[0];
        else if (t.contains("youtu.be/")) id = t.substring(t.indexOf("youtu.be/") + 9).split("[?&#]")[0];
        // The watch address with the video in it: YouTube's TV app plays it straight away (the vnd.youtube: one only opened its home).
        String watch = "https://www.youtube.com/watch?v=" + id;
        String[] apps = {"com.google.android.youtube.tv", "com.google.android.youtube", "com.google.android.youtube.tvunplugged", null};
        for (String pkg : apps) {
            try {
                Intent i = new Intent(Intent.ACTION_VIEW, android.net.Uri.parse(watch));
                if (pkg != null) i.setPackage(pkg);
                startActivity(i);
                return;
            } catch (Exception e) {
                // The next one.
            }
        }
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, android.net.Uri.parse("vnd.youtube:" + id)));
        } catch (Exception e) {
            android.widget.Toast.makeText(this, "YouTube n'est pas installé sur cette TV", android.widget.Toast.LENGTH_LONG).show();
        }
    }

    private void setPlot(CharSequence t) {
        moviePlot.setText(t.toString());
    }

    private CharSequence plotText() {
        return moviePlot.getText();
    }

    private void tmdbPlot() {
        if (!Tmdb.on()) return;
        Tmdb.find(ch, new Tmdb.Cb() {
            @Override public void got(String poster, String overview) {
                if (!isDestroyed() && !overview.isEmpty() && plotText().length() == 0) setPlot(overview);
            }
        });
    }

    private void loaded(Detail d, String err) {
        if (d == null) {
            setPlot("Impossible de lire les épisodes (" + err + ").");
            if (series) focusButtons();
            return;
        }
        // What the server says now, else what the list already gave.
        String plot = d.plot.isEmpty() ? ch.plot : d.plot;
        metaView.setText(d.meta.isEmpty() ? ch.info : d.meta);
        setPlot(plot);
        trailer = d.trailer;
        labels();
        if (backdropView != null && !d.backdrop.isEmpty()) {
            Images.wide(d.backdrop, new Images.Got() {
                @Override public void got(String u, android.graphics.Bitmap b) {
                    if (isDestroyed()) return;
                    if (series) {
                        backdropSet = true;
                        setSoft(b);
                        setFallback(b, true);
                    } else {
                        backdropView.setImageBitmap(b);
                    }
                }
            });
        }
        if (plot.isEmpty()) tmdbPlot();
        if (!series) return;
        all.clear();
        all.addAll(d.episodes);
        if (all.isEmpty()) {
            if (d.plot.isEmpty()) setPlot("Aucun épisode trouvé.");
            focusButtons();
            return;
        }
        seasonNums.clear();
        for (Episode e : all) if (!seasonNums.contains(e.season)) seasonNums.add(e.season);
        Episode start = startEpisode();
        season = start.season;
        syncSeasonButton();
        flushEpisodes();
        final int at = cur.indexOf(start);
        epsRv.scrollToPosition(Math.max(0, at));
        epsRv.postDelayed(new Runnable() {
            @Override public void run() {
                RecyclerView.ViewHolder h = epsRv.findViewHolderForAdapterPosition(Math.max(0, at));
                if (h != null) h.itemView.requestFocus();
                else epsRv.requestFocus();
            }
        }, 200);
    }

    /** No episode to go to: the focus goes to the buttons. */
    private void focusButtons() {
        (trailerBtn.getVisibility() == View.VISIBLE ? trailerBtn : favBtn).requestFocus();
    }

    /** The one begun and not finished, else the first not seen, else the first. */
    private Episode startEpisode() {
        for (Episode e : all) if (Resume.get(e.url) > 0) return e;
        for (Episode e : all) if (Resume.get(e.url) >= 0) return e;
        return all.get(0);
    }

    private void syncSeasonButton() {
        if (seasonBtn != null && season >= 0) seasonBtn.setLabel("Saison " + season);
    }

    /** A season chosen in the list: its episodes show at once, from the first. */
    private void chooseSeason(int s) {
        if (s == season) return;
        season = s;
        syncSeasonButton();
        flushEpisodes();
        epsRv.scrollToPosition(0);
    }

    private final Runnable refreshEpisodes = new Runnable() {
        @Override public void run() {
            cur = new ArrayList<Episode>();
            for (Episode e : all) if (e.season == season) cur.add(e);
            epsRv.getAdapter().notifyDataSetChanged();
        }
    };

    /** Shows the episodes of the season now, without waiting. */
    private void flushEpisodes() {
        epsRv.removeCallbacks(refreshEpisodes);
        refreshEpisodes.run();
    }

    /** On the trailer button no season looks chosen; anywhere else the one shown is white. */
    private TextView notice;
    private final Runnable hideNotice = new Runnable() {
        @Override public void run() {
            if (notice != null) notice.animate().alpha(0f).setDuration(300).start();
        }
    };

    /** The Favoris button: adds the title to the favourites or takes it out, and says so in a small pill at the top. */
    private void toggleFavorite() {
        boolean now = Favorites.toggle(ch);
        syncFavorite();
        showNotice(now ? "Ajouté aux favoris" : "Retiré des favoris");
    }

    private void syncFavorite() {
        if (favBtn == null) return;
        boolean f = Favorites.has(ch);
        favBtn.setLabel(f ? "Retirer des favoris" : "Ajouter aux favoris");
    }

    private void showNotice(String text) {
        if (rootView == null) return;
        if (notice == null) {
            notice = new TextView(this);
            notice.setTextSize(TypedValue.COMPLEX_UNIT_PX, Ui.pf(30));
            notice.setTypeface(Ui.medium);
            notice.setTextColor(0xFFFFFFFF);
            notice.setGravity(Gravity.CENTER);
            notice.setPadding(Ui.px(44), Ui.px(18), Ui.px(44), Ui.px(18));
            android.graphics.drawable.GradientDrawable bg = new android.graphics.drawable.GradientDrawable();
            bg.setColor(0xF02C2C2E);
            bg.setCornerRadius(Ui.pf(40));
            notice.setBackground(bg);
            notice.setAlpha(0f);
            FrameLayout.LayoutParams np = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.CENTER_HORIZONTAL);
            np.topMargin = Ui.px(60);
            rootView.addView(notice, np);
        }
        notice.setText(text);
        notice.bringToFront();
        notice.removeCallbacks(hideNotice);
        notice.animate().cancel();
        notice.animate().alpha(1f).setDuration(150).start();
        notice.postDelayed(hideNotice, 2000);
    }

    /** The list of seasons: a glass panel on the right, over the page. */
    private void buildSeasonPopup(FrameLayout root) {
        popup = new FrameLayout(this);
        popup.setVisibility(View.GONE);
        popup.setBackgroundColor(0x99000000);
        popup.setClickable(true);
        FrameLayout panel = new FrameLayout(this);
        android.graphics.drawable.GradientDrawable bg = new android.graphics.drawable.GradientDrawable();
        bg.setColor(0xEA2A2A2C);
        bg.setCornerRadius(Ui.pf(40));
        panel.setBackground(bg);
        TextView head = new TextView(this);
        head.setText("Saison");
        head.setTextColor(0x73FFFFFF);
        head.setTextSize(TypedValue.COMPLEX_UNIT_PX, Ui.pf(56));
        head.setTypeface(Ui.bold);
        head.setGravity(Gravity.CENTER);
        FrameLayout.LayoutParams hl = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP);
        hl.topMargin = Ui.px(28);
        panel.addView(head, hl);
        popList = new RecyclerView(this);
        popList.setLayoutManager(new LinearLayoutManager(this, LinearLayoutManager.VERTICAL, false) {
            /** Asked about the button alone, not widened by the gap below it (as the rows'). */
            @Override public boolean requestChildRectangleOnScreen(RecyclerView parent, View child, Rect rect, boolean immediate, boolean focusedChildVisible) {
                rect.set(0, 0, child.getWidth(), child.getHeight());
                return super.requestChildRectangleOnScreen(parent, child, rect, immediate, focusedChildVisible);
            }
        });
        popList.setItemAnimator(null);
        popList.setFocusable(false);
        popList.setClipToPadding(false);
        popList.setOverScrollMode(View.OVER_SCROLL_NEVER);
        popList.setPadding(Ui.px(40), Ui.px(33), Ui.px(40), Ui.px(33));
        popList.addItemDecoration(new RecyclerView.ItemDecoration() {
            @Override public void getItemOffsets(Rect out, View v, RecyclerView p, RecyclerView.State st) {
                out.set(0, 0, 0, Ui.px(14));
            }
        });
        popList.setAdapter(new PopAdapter());
        FrameLayout.LayoutParams ll = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.px(620));   // seven lines
        ll.topMargin = Ui.px(120);
        panel.addView(popList, ll);
        FrameLayout.LayoutParams pl = new FrameLayout.LayoutParams(Ui.px(460), Ui.px(740));
        pl.leftMargin = Ui.px(1380);
        pl.topMargin = Ui.px(170);   // centred on the screen: (1080 - 740) / 2
        popup.addView(panel, pl);
        root.addView(popup, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
    }

    private boolean popupOpen() {
        return popup != null && popup.getVisibility() == View.VISIBLE;
    }

    private void openSeasons() {
        if (popup == null || seasonNums.isEmpty()) return;
        popList.getAdapter().notifyDataSetChanged();
        popup.setVisibility(View.VISIBLE);
        int idx = Math.max(0, seasonNums.indexOf(season));
        ((LinearLayoutManager) popList.getLayoutManager()).scrollToPositionWithOffset(idx, Ui.px(240));
        focusChoice(idx, 8);
    }

    private void focusChoice(final int idx, final int tries) {
        RecyclerView.ViewHolder h = popList.findViewHolderForAdapterPosition(idx);
        if (h != null) {
            h.itemView.requestFocus();
            return;
        }
        if (tries <= 0) return;
        popList.postDelayed(new Runnable() {
            @Override public void run() {
                focusChoice(idx, tries - 1);
            }
        }, 40);
    }

    private void closeSeasons() {
        if (!popupOpen()) return;
        popup.setVisibility(View.GONE);
        seasonBtn.requestFocus();
    }

    /** One line of the list: soft at rest, white and a little bigger with the focus. */
    private static final class ChoiceItem extends View {
        private final android.graphics.Paint bg = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        private final android.graphics.Paint tx = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        private final android.graphics.RectF r = new android.graphics.RectF();
        private final android.graphics.RectF shadow = new android.graphics.RectF();
        private String label = "";

        ChoiceItem(Context c) {
            super(c);
            tx.setTextSize(Ui.pf(38));
            tx.setTypeface(Ui.medium);
            setFocusable(true);
            setClickable(true);
            setSoundEffectsEnabled(false);
        }

        void set(String s) {
            label = s;
            invalidate();
        }

        @Override protected void onFocusChanged(boolean gained, int direction, Rect previous) {
            super.onFocusChanged(gained, direction, previous);
            if (getWidth() > 0 && getHeight() > 0) {
                float sx = (getWidth() + Ui.pf(36)) / getWidth(), sy = (getHeight() + Ui.pf(6)) / getHeight();
                animate().scaleX(gained ? sx : 1f).scaleY(gained ? sy : 1f).setDuration(120).start();
            }
            invalidate();
        }

        @Override protected void onDraw(android.graphics.Canvas c) {
            r.set(0, 0, getWidth(), getHeight());
            boolean f = isFocused();
            if (f) {
                for (int i = 4; i >= 1; i--) {
                    bg.setColor(0x22000000);
                    float g = Ui.pf(i * 3f);
                    shadow.set(-g, -g + Ui.pf(7), r.width() + g, r.height() + g + Ui.pf(7));
                    c.drawRoundRect(shadow, Ui.pf(10) + g, Ui.pf(10) + g, bg);
                }
            }
            bg.setColor(f ? 0xFFFFFFFF : 0x22FFFFFF);
            c.drawRoundRect(r, Ui.pf(10), Ui.pf(10), bg);
            tx.setColor(f ? 0xFF000000 : 0xFFFFFFFF);
            c.drawText(label, Ui.pf(30), getHeight() / 2f - (tx.descent() + tx.ascent()) / 2f, tx);
        }
    }

    private final class PopAdapter extends RecyclerView.Adapter<PopAdapter.VH> {
        final class VH extends RecyclerView.ViewHolder {
            final ChoiceItem item;

            VH(ChoiceItem i) {
                super(i);
                item = i;
            }
        }

        @Override public VH onCreateViewHolder(ViewGroup parent, int type) {
            ChoiceItem it = new ChoiceItem(parent.getContext());
            it.setLayoutParams(new RecyclerView.LayoutParams(Ui.px(380), Ui.px(66)));
            final VH h = new VH(it);
            it.setOnKeyListener(new View.OnKeyListener() {
                @Override public boolean onKey(View v, int code, android.view.KeyEvent e) {
                    int at = h.getBindingAdapterPosition();
                    if (code == android.view.KeyEvent.KEYCODE_DPAD_LEFT || code == android.view.KeyEvent.KEYCODE_DPAD_RIGHT) return true;
                    if (code == android.view.KeyEvent.KEYCODE_DPAD_UP) return at <= 0;
                    return code == android.view.KeyEvent.KEYCODE_DPAD_DOWN && at == seasonNums.size() - 1;
                }
            });
            it.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    int at = h.getBindingAdapterPosition();
                    if (at != RecyclerView.NO_POSITION && at < seasonNums.size()) chooseSeason(seasonNums.get(at));
                    closeSeasons();
                }
            });
            return h;
        }

        @Override public void onBindViewHolder(VH h, int pos) {
            h.item.set("Saison " + seasonNums.get(pos));
        }

        @Override public int getItemCount() {
            return seasonNums.size();
        }
    }

    @Override protected void onStart() {
        super.onStart();
        if (ch == null) return;
        syncFavorite();
        // Back from the player: where the person stopped has moved.
        if (series) {
            if (!cur.isEmpty()) epsRv.getAdapter().notifyItemRangeChanged(0, cur.size());
        } else {
            labels();
        }
    }

    private void labels() {
        long r = Resume.get(ch.url);
        if (series) {
            trailerBtn.setVisibility(!trailer.isEmpty() ? View.VISIBLE : View.GONE);
            return;
        }
        if (backdropView != null) {
            // The page of a film: Lecture from the start, and under it Reprendre where the person stopped.
            play.setLabel(r < 0 ? "Revoir" : "Lecture");
            again.setLabel("Reprendre à " + Resume.time(Math.max(0L, r)));
            again.setVisibility(r > 0 ? View.VISIBLE : View.GONE);
            // A film not started yet offers its trailer under Lecture.
            trailerBtn.setVisibility(!trailer.isEmpty() ? View.VISIBLE : View.GONE);
            return;
        }
    }

    private void playMovie() {
        List<Channel> one = new ArrayList<Channel>();
        one.add(ch);
        Library.zapList = one;
        Library.zapPos = 0;
        startActivity(new Intent(this, PlayerActivity.class));
    }

    /** The player goes on to the next episode by itself, so it gets the whole series in order. */
    private void playEpisode(Episode e) {
        List<Channel> z = new ArrayList<Channel>();
        int idx = 0;
        for (int i = 0; i < all.size(); i++) {
            Episode x = all.get(i);
            if (x == e) idx = i;
            z.add(new Channel(x.label(), ch.name, ch.logo, x.url, "", 2));
        }
        Library.zapList = z;
        Library.zapPos = idx;
        startActivity(new Intent(this, PlayerActivity.class));
    }

    /** "S01E01 - Title", or just "S01E01" when the server's title is empty, only repeats the code, the series or "Episode 3". */
    private String episodeName(Episode e) {
        String code = String.format(java.util.Locale.ROOT, "S%02dE%02d", e.season, e.number);
        String t = e.title == null ? "" : e.title.trim();
        // "Show - S01E01 - Title", "S01E01 - Title", "1x01 - Title": what comes after the code.
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("(?i)\\bs\\d{1,2}\\s*[ex]\\s*\\d{1,3}\\b|\\b\\d{1,2}x\\d{1,3}\\b").matcher(t);
        if (m.find()) t = t.substring(m.end());
        t = t.replaceAll("^[\\s\\-–—:.·|]+", "").replaceAll("[\\s\\-–—:.·|]+$", "");
        if (t.toLowerCase(java.util.Locale.ROOT).startsWith(ch.name.trim().toLowerCase(java.util.Locale.ROOT))) {
            t = t.substring(ch.name.trim().length()).replaceAll("^[\\s\\-–—:.·|]+", "");
        }
        // "Episode 3", "Épisode 03", "Ep 3", "E3": nothing more than the number.
        if (t.isEmpty() || t.matches("(?i)(épisode|episode|ep|e)\\.?\\s*0*\\d+")) return code;
        return code + " - " + t;
    }

    private final class EpisodeAdapter extends RecyclerView.Adapter<EpisodeAdapter.VH> {
        final class VH extends RecyclerView.ViewHolder {
            final EpisodeCard card;

            VH(EpisodeCard r) {
                super(r);
                card = r;
            }
        }

        @Override public VH onCreateViewHolder(ViewGroup parent, int type) {
            EpisodeCard r = new EpisodeCard(parent.getContext());
            r.setLayoutParams(new RecyclerView.LayoutParams(Ui.px(EpisodeCard.W), Ui.px(EpisodeCard.H)));
            final VH h = new VH(r);
            // Up goes to the button of the season being read; the ends of the row stay put.
            r.setOnKeyListener(new View.OnKeyListener() {
                @Override public boolean onKey(View v, int code, android.view.KeyEvent e) {
                    int at = h.getBindingAdapterPosition();
                    if (code == android.view.KeyEvent.KEYCODE_DPAD_UP) {
                        if (e.getAction() == android.view.KeyEvent.ACTION_DOWN) {
                            seasonBtn.requestFocus();
                        }
                        return true;
                    }
                    if (code == android.view.KeyEvent.KEYCODE_DPAD_DOWN) return true;
                    if (code == android.view.KeyEvent.KEYCODE_DPAD_LEFT && at == 0) return true;
                    return code == android.view.KeyEvent.KEYCODE_DPAD_RIGHT && at == cur.size() - 1;
                }
            });
            return h;
        }

        @Override public void onBindViewHolder(final VH h, int pos) {
            final Episode e = cur.get(pos);
            long r = Resume.get(e.url);
            h.card.set(episodeName(e), r < 0 ? "Vu" : r > 0 ? "Reprendre à " + Resume.time(r) : "");
            h.card.wants = "";
            h.card.setPicture(fallback);   // always the series' own picture (the episodes' are not used)
            h.card.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    int p = h.getBindingAdapterPosition();
                    if (p != RecyclerView.NO_POSITION && p < cur.size()) playEpisode(cur.get(p));
                }
            });
        }

        @Override public int getItemCount() {
            return cur.size();
        }
    }

    @Override public boolean dispatchKeyEvent(android.view.KeyEvent e) {
        if (popupOpen() && e.getKeyCode() == android.view.KeyEvent.KEYCODE_BACK) {
            if (e.getAction() == android.view.KeyEvent.ACTION_UP) closeSeasons();
            return true;
        }
        return super.dispatchKeyEvent(e) || Quiet.nav(this, e);
    }
}
