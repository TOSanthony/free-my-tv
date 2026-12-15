package io.freemytv.iptv;

import android.content.Intent;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.List;

/**
 * The Accueil tab: the films and series the person is in the middle of (OK plays a film from where they stopped, opens a series
 * at its episode), and the channels watched last (OK plays it, Up/Down zap in its group).
 */
final class HomePane extends Pane {
    private final MainActivity act;
    private final TextView resumeTitle;
    private final TextView liveTitle;
    private final TextView favTitle;
    private final RecyclerView favRv;
    private final FavAdapter favAd = new FavAdapter();
    private List<Channel> favs = new ArrayList<Channel>();
    private int favVersion = -1;
    private final TextView addedTitle;
    private final TextView empty;
    private final RecyclerView addedRv;
    private final AddedAdapter addedAd = new AddedAdapter();
    private List<Channel> added = new ArrayList<Channel>();
    private int addedVersion = -1;
    private final RecyclerView resumeRv;
    private final RecyclerView liveRv;
    private final ResumeAdapter resumeAd = new ResumeAdapter();
    private final LiveAdapter liveAd = new LiveAdapter();
    private List<History.Entry> resume = new ArrayList<History.Entry>();
    private List<History.Entry> recents = new ArrayList<History.Entry>();
    private String shown = null;
    private final ScrollView sv;

    HomePane(MainActivity a) {
        super(a);
        act = a;
        // Each child is cut to its own bounds: the rows scrolled up must not show over the tabs.
        setClipChildren(true);
        LinearLayout col = new LinearLayout(a);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setClipChildren(false);

        resumeTitle = title("Reprendre la lecture");
        col.addView(resumeTitle, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        resumeRv = row(resumeAd);
        col.addView(resumeRv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                Ui.px(PosterCard.H + PosterCard.T + 70)));

        liveTitle = title("Chaînes récentes");
        LinearLayout.LayoutParams lt = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lt.topMargin = Ui.px(10);
        col.addView(liveTitle, lt);
        liveRv = row(liveAd);
        col.addView(liveRv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                Ui.px(ChannelCard.H + ChannelCard.T + 70)));

        favTitle = title("Favoris");
        LinearLayout.LayoutParams ft = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        ft.topMargin = Ui.px(10);
        col.addView(favTitle, ft);
        favRv = row(favAd);
        col.addView(favRv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                Ui.px(PosterCard.H + PosterCard.T + 70)));
        favTitle.setVisibility(View.GONE);
        favRv.setVisibility(View.GONE);

        addedTitle = title("Ajoutés récemment");
        LinearLayout.LayoutParams at = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        at.topMargin = Ui.px(10);
        col.addView(addedTitle, at);
        addedRv = row(addedAd);
        col.addView(addedRv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                Ui.px(PosterCard.H + PosterCard.T + 70)));

        // The rows are taller than the screen: the page scrolls to the row the focus goes to.
        sv = new ScrollView(a);
        sv.setVerticalScrollBarEnabled(false);
        sv.setFocusable(false);
        sv.setClipChildren(true);
        sv.addView(col, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        addView(sv, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        empty = new TextView(a);
        empty.setText("Rien à reprendre pour l'instant.\nLancez un film, une série ou une chaîne : ils s'afficheront ici.");
        empty.setGravity(Gravity.CENTER);
        empty.setTextColor(Look.sub());
        empty.setTextSize(TypedValue.COMPLEX_UNIT_PX, Ui.pf(32));
        addView(empty, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER));

        reload();
    }

    private TextView title(String text) {
        TextView t = new TextView(getContext());
        t.setText(text);
        t.setTextColor(Look.text());
        t.setTextSize(TypedValue.COMPLEX_UNIT_PX, Ui.pf(38));
        t.setTypeface(Ui.medium);
        t.setPadding(Ui.px(90), Ui.px(8), 0, 0);
        return t;
    }

    private RecyclerView row(RecyclerView.Adapter adapter) {
        RecyclerView rv = new RecyclerView(getContext());
        rv.setLayoutManager(new LinearLayoutManager(getContext(), LinearLayoutManager.HORIZONTAL, false));
        rv.setClipToPadding(false);
        // The cards lift when focused: room above and below, nothing cut.
        rv.setClipChildren(false);
        rv.setItemAnimator(null);
        rv.setFocusable(false);
        rv.setPadding(Ui.px(90), Ui.px(30), Ui.px(90), Ui.px(30));
        rv.addItemDecoration(new RecyclerView.ItemDecoration() {
            @Override public void getItemOffsets(Rect out, View v, RecyclerView p, RecyclerView.State s) {
                out.set(0, 0, Ui.px(28), 0);
            }
        });
        rv.setAdapter(adapter);
        return rv;
    }

    @Override void onShow() {
        reload();
    }

    /** Reads what was watched; the rows change only when it did, so the focus stays where it is. */
    private void reload() {
        List<History.Entry> r = History.vod();
        List<History.Entry> l = History.live();
        loadAdded();
        loadFavorites();
        String key = signature(r) + "|" + signature(l);
        if (key.equals(shown)) return;
        shown = key;
        resume = r;
        recents = l;
        resumeAd.notifyDataSetChanged();
        liveAd.notifyDataSetChanged();
        int v = r.isEmpty() ? View.GONE : View.VISIBLE;
        resumeTitle.setVisibility(v);
        resumeRv.setVisibility(v);
        v = l.isEmpty() ? View.GONE : View.VISIBLE;
        liveTitle.setVisibility(v);
        liveRv.setVisibility(v);
        showEmpty();
    }

    /** The titles the person put in their favourites: read again only when the list changed. */
    private void loadFavorites() {
        if (favVersion == Favorites.version) return;
        favVersion = Favorites.version;
        favs = Favorites.all();
        favAd.notifyDataSetChanged();
        int v = favs.isEmpty() ? View.GONE : View.VISIBLE;
        favTitle.setVisibility(v);
        favRv.setVisibility(v);
        showEmpty();
    }

    /** What the provider added last, read from the database when the playlist was read again. */
    private void loadAdded() {
        if (addedVersion == Library.version) return;
        addedVersion = Library.version;
        Library.background(new Runnable() {
            @Override public void run() {
                final List<Channel> l = Library.recent(20);
                Library.ui(new Runnable() {
                    @Override public void run() {
                        added = l;
                        addedAd.notifyDataSetChanged();
                        int v = l.isEmpty() ? View.GONE : View.VISIBLE;
                        addedTitle.setVisibility(v);
                        addedRv.setVisibility(v);
                        showEmpty();
                    }
                });
            }
        });
    }

    private void showEmpty() {
        empty.setVisibility(resume.isEmpty() && recents.isEmpty() && favs.isEmpty() && added.isEmpty() ? View.VISIBLE : View.GONE);
    }

    private static String signature(List<History.Entry> l) {
        StringBuilder b = new StringBuilder();
        for (History.Entry e : l) b.append(e.url).append(':').append(e.pos).append(';');
        return b.toString();
    }

    private RecyclerView firstRow() {
        if (!resume.isEmpty()) return resumeRv;
        if (!recents.isEmpty()) return liveRv;
        if (!favs.isEmpty()) return favRv;
        return added.isEmpty() ? null : addedRv;
    }

    @Override View downTarget() {
        RecyclerView r = firstRow();
        if (r == null) return null;
        RecyclerView.ViewHolder vh = r.findViewHolderForAdapterPosition(0);
        return vh == null ? null : vh.itemView;
    }

    @Override void enter() {
        View t = downTarget();
        if (t != null) t.requestFocus();
    }

    /** Up from the first row goes to the tabs. */
    @Override boolean topEdge(View focused) {
        RecyclerView r = firstRow();
        return r != null && focused.getParent() == r;
    }

    private void openVod(History.Entry e) {
        // A film or a series: its page, as from the grid (Reprendre à … is on it).
        Library.detail = e.channel();
        act.startActivity(new Intent(act, DetailActivity.class));
    }

    private void openAdded(Channel ch) {
        // A new title: its page first (summary, seasons), not straight to the player.
        Library.detail = ch;
        act.startActivity(new Intent(act, DetailActivity.class));
    }

    private void openLive(History.Entry e) {
        Channel ch = e.channel();
        List<Channel> group = Library.live.get(ch.group);
        List<Channel> zap = new ArrayList<Channel>();
        int at = 0;
        if (group != null) {
            for (int i = 0; i < group.size(); i++) {
                if (group.get(i).url.equals(ch.url)) {
                    zap = group;
                    at = i;
                    break;
                }
            }
        }
        if (zap.isEmpty()) zap.add(ch);
        Library.zapList = zap;
        Library.zapPos = at;
        act.startActivity(new Intent(act, PlayerActivity.class));
    }

    /** The rows that show something, top to bottom. */
    private List<RecyclerView> shownRows() {
        List<RecyclerView> out = new ArrayList<RecyclerView>();
        if (resumeRv.getVisibility() == View.VISIBLE && !resume.isEmpty()) out.add(resumeRv);
        if (liveRv.getVisibility() == View.VISIBLE && !recents.isEmpty()) out.add(liveRv);
        if (favRv.getVisibility() == View.VISIBLE && !favs.isEmpty()) out.add(favRv);
        if (addedRv.getVisibility() == View.VISIBLE && !added.isEmpty()) out.add(addedRv);
        return out;
    }

    private View titleOf(RecyclerView r) {
        return r == resumeRv ? resumeTitle : r == liveRv ? liveTitle : r == favRv ? favTitle : addedTitle;
    }

    /** Up and Down go from row to row by themselves (Android's search jumped to the tabs once the next row was out of sight). */
    private void moveRow(RecyclerView from, int step, int pos) {
        List<RecyclerView> rows = shownRows();
        int at = rows.indexOf(from) + step;
        if (at < 0 || at >= rows.size()) return;
        final RecyclerView to = rows.get(at);
        final int p = Math.min(pos, to.getAdapter().getItemCount() - 1);
        sv.smoothScrollTo(0, Math.max(0, titleOf(to).getTop() - Ui.px(10)));
        to.scrollToPosition(p);
        to.post(new Runnable() {
            @Override public void run() {
                RecyclerView.ViewHolder vh = to.findViewHolderForAdapterPosition(p);
                if (vh != null) vh.itemView.requestFocus();
            }
        });
    }

    /** The ends of a row keep the focus; Up and Down change row. */
    private View.OnKeyListener ends(final RecyclerView.ViewHolder h, final RecyclerView.Adapter a) {
        return new View.OnKeyListener() {
            @Override public boolean onKey(View v, int code, KeyEvent e) {
                int p = h.getBindingAdapterPosition();
                if (code == KeyEvent.KEYCODE_DPAD_DOWN || code == KeyEvent.KEYCODE_DPAD_UP) {
                    RecyclerView rv = (RecyclerView) v.getParent();
                    List<RecyclerView> rows = shownRows();
                    int at = rows.indexOf(rv);
                    if (at < 0 || p == RecyclerView.NO_POSITION) return false;
                    boolean down = code == KeyEvent.KEYCODE_DPAD_DOWN;
                    // Up from the first row is the way to the tabs (the home screen does that).
                    if (!down && at == 0) return false;
                    if (e.getAction() == KeyEvent.ACTION_DOWN) moveRow(rv, down ? 1 : -1, p);
                    return true;
                }
                return (code == KeyEvent.KEYCODE_DPAD_LEFT && p == 0)
                        || (code == KeyEvent.KEYCODE_DPAD_RIGHT && p == a.getItemCount() - 1);
            }
        };
    }

    private final class ResumeAdapter extends RecyclerView.Adapter<ResumeAdapter.VH> {
        final class VH extends RecyclerView.ViewHolder {
            final PosterCard card;

            VH(PosterCard c) {
                super(c);
                card = c;
            }
        }

        @Override public VH onCreateViewHolder(ViewGroup parent, int type) {
            PosterCard c = new PosterCard(parent.getContext(), PosterCard.W, PosterCard.H, true);
            c.setLayoutParams(new RecyclerView.LayoutParams(Ui.px(PosterCard.W), Ui.px(PosterCard.H + PosterCard.T)));
            final VH h = new VH(c);
            c.setOnKeyListener(ends(h, this));
            c.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    int p = h.getBindingAdapterPosition();
                    if (p != RecyclerView.NO_POSITION && p < resume.size()) openVod(resume.get(p));
                }
            });
            return h;
        }

        @Override public void onBindViewHolder(VH h, int pos) {
            History.Entry e = resume.get(pos);
            h.card.bind(e.channel());
            h.card.setProgress(e.progress());
        }

        @Override public int getItemCount() {
            return resume.size();
        }
    }

    private final class LiveAdapter extends RecyclerView.Adapter<LiveAdapter.VH> {
        final class VH extends RecyclerView.ViewHolder {
            final ChannelCard card;

            VH(ChannelCard c) {
                super(c);
                card = c;
            }
        }

        @Override public VH onCreateViewHolder(ViewGroup parent, int type) {
            ChannelCard c = new ChannelCard(parent.getContext());
            c.setLayoutParams(new RecyclerView.LayoutParams(Ui.px(ChannelCard.W), Ui.px(ChannelCard.H + ChannelCard.T)));
            final VH h = new VH(c);
            c.setOnKeyListener(ends(h, this));
            c.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    int p = h.getBindingAdapterPosition();
                    if (p != RecyclerView.NO_POSITION && p < recents.size()) openLive(recents.get(p));
                }
            });
            return h;
        }

        @Override public void onBindViewHolder(VH h, int pos) {
            h.card.bind(recents.get(pos).channel());
        }

        @Override public int getItemCount() {
            return recents.size();
        }
    }

    private final class AddedAdapter extends RecyclerView.Adapter<AddedAdapter.VH> {
        final class VH extends RecyclerView.ViewHolder {
            final PosterCard card;

            VH(PosterCard c) {
                super(c);
                card = c;
            }
        }

        @Override public VH onCreateViewHolder(ViewGroup parent, int type) {
            PosterCard c = new PosterCard(parent.getContext(), PosterCard.W, PosterCard.H, true);
            c.setLayoutParams(new RecyclerView.LayoutParams(Ui.px(PosterCard.W), Ui.px(PosterCard.H + PosterCard.T)));
            final VH h = new VH(c);
            c.setOnKeyListener(ends(h, this));
            c.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    int p = h.getBindingAdapterPosition();
                    if (p != RecyclerView.NO_POSITION && p < added.size()) openAdded(added.get(p));
                }
            });
            return h;
        }

        @Override public void onBindViewHolder(VH h, int pos) {
            h.card.bind(added.get(pos));
        }

        @Override public int getItemCount() {
            return added.size();
        }
    }

    private final class FavAdapter extends RecyclerView.Adapter<FavAdapter.VH> {
        final class VH extends RecyclerView.ViewHolder {
            final PosterCard card;

            VH(PosterCard c) {
                super(c);
                card = c;
            }
        }

        @Override public VH onCreateViewHolder(ViewGroup parent, int type) {
            PosterCard c = new PosterCard(parent.getContext(), PosterCard.W, PosterCard.H, true);
            c.setLayoutParams(new RecyclerView.LayoutParams(Ui.px(PosterCard.W), Ui.px(PosterCard.H + PosterCard.T)));
            final VH h = new VH(c);
            c.setOnKeyListener(ends(h, this));
            c.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    int p = h.getBindingAdapterPosition();
                    if (p != RecyclerView.NO_POSITION && p < favs.size()) openAdded(favs.get(p));
                }
            });
            return h;
        }

        @Override public void onBindViewHolder(VH h, int pos) {
            h.card.bind(favs.get(pos));
        }

        @Override public int getItemCount() {
            return favs.size();
        }
    }
}
