package io.freemytv.iptv;

import android.content.Context;
import android.content.Intent;
import android.graphics.Rect;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The Films and Séries tabs, as tvOS's library: the categories in a list on the left, the posters of the chosen one in a
 * grid on the right. OK on a category shows it and goes to the grid; OK on a poster opens its page.
 */
final class VodPane extends Pane {
    private static final int COLUMNS = 5;
    private static final int LIST_W = 480;

    private final MainActivity act;
    private final int kind;
    private final RecyclerView list;
    private final RecyclerView grid;
    private final PosterAdapter posters = new PosterAdapter();
    private final TextView empty;
    private int seenVersion = -1;
    private int gridGen = 0;
    /** The poster list of the shown category is being read: a focus asked meanwhile waits for it. */
    private boolean loadingGrid = false;
    private boolean wantFocus = false;
    private List<String> names = new ArrayList<String>();
    private Set<String> hiddenSeen = new HashSet<String>();
    private int sel = 0;
    /** The first line of the list: everything, in one grid. */
    private static final String ALL = "Tout";
    /** 0: the playlist's order; 1: the most recently added first. Kept per tab. */
    private int sort;
    private final SortButton sortBtn;
    private List<Channel> allList;
    private String allKey = "";

    VodPane(MainActivity a, int kind) {
        super(a);
        act = a;
        // Each child is cut to its own bounds: a row scrolled up must not show over the tabs.
        setClipChildren(true);
        this.kind = kind;
        sort = "1".equals(Prefs.get("vodsort" + kind, "0")) ? 1 : 0;

        list = new RecyclerView(a);
        list.setLayoutManager(new LinearLayoutManager(a));
        list.setClipToPadding(false);
        list.setClipChildren(true);
        list.setItemAnimator(null);
        list.setFocusable(false);
        list.setPadding(Ui.px(40), Ui.px(20), Ui.px(20), Ui.px(60));
        list.addItemDecoration(new RecyclerView.ItemDecoration() {
            @Override public void getItemOffsets(Rect out, View v, RecyclerView p, RecyclerView.State s) {
                out.set(0, 0, 0, Ui.px(8));
            }
        });
        list.setAdapter(new CategoryAdapter());
        addView(list, new LayoutParams(Ui.px(LIST_W + 60), ViewGroup.LayoutParams.MATCH_PARENT, Gravity.START));

        grid = new RecyclerView(a);
        grid.setLayoutManager(new GridLayoutManager(a, COLUMNS));
        grid.setClipToPadding(false);
        // Clipped to its own bounds: scrolled up, the posters must not slide over the tabs.
        grid.setClipChildren(true);
        grid.setItemAnimator(null);
        grid.setItemViewCacheSize(COLUMNS * 4);
        grid.setFocusable(false);
        grid.setPadding(Ui.px(30), Ui.px(30), Ui.px(40), Ui.px(60));
        grid.addItemDecoration(new RecyclerView.ItemDecoration() {
            @Override public void getItemOffsets(Rect out, View v, RecyclerView p, RecyclerView.State s) {
                out.set(Ui.px(20), 0, Ui.px(20), Ui.px(24));
            }
        });
        grid.setAdapter(posters);
        LayoutParams gp = new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
        gp.leftMargin = Ui.px(LIST_W + 80);
        gp.topMargin = Ui.px(100);
        addView(grid, gp);

        // The round button at the top right of the grid: each press flips between "last added first" and the playlist's order.
        sortBtn = new SortButton(a);
        sortBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                sort = 1 - sort;
                Prefs.put("vodsort" + kind, String.valueOf(sort));
                showSort();
                updateGrid();
                final String said = sort == 1 ? "Derniers ajouts d'abord" : "Ordre de la liste";
                final int order = sort;
                Library.background(new Runnable() {
                    @Override public void run() {
                        final boolean dates = order == 0 || Library.hasAddedDates(kind);
                        Library.ui(new Runnable() {
                            @Override public void run() {
                                android.widget.Toast.makeText(act, dates ? said
                                        : said + " : le fournisseur n'a donné aucune date, faites « Mettre à jour la liste » dans les réglages tvOS (IPTV, Maintenance)",
                                        android.widget.Toast.LENGTH_LONG).show();
                            }
                        });
                    }
                });
            }
        });
        sortBtn.setOnKeyListener(new View.OnKeyListener() {
            @Override public boolean onKey(View v, int code, KeyEvent e) {
                if (code == KeyEvent.KEYCODE_DPAD_UP || code == KeyEvent.KEYCODE_DPAD_RIGHT || code == KeyEvent.KEYCODE_DPAD_LEFT) return true;
                if (code == KeyEvent.KEYCODE_DPAD_DOWN) {
                    if (e.getAction() == KeyEvent.ACTION_DOWN) focusGrid();
                    return true;
                }
                return false;
            }
        });
        LayoutParams bp = new LayoutParams(Ui.px(76), Ui.px(76), Gravity.TOP | Gravity.END);
        bp.topMargin = Ui.px(14);
        bp.rightMargin = Ui.px(40);
        addView(sortBtn, bp);
        showSort();

        empty = new TextView(a);
        empty.setText(kind == 1 ? "Aucun film dans cette liste.\nDans les réglages tvOS : IPTV, Maintenance, Mettre à jour la liste."
                : "Aucune série dans cette liste.\nDans les réglages tvOS : IPTV, Maintenance, Mettre à jour la liste.");
        empty.setGravity(Gravity.CENTER);
        empty.setTextColor(Look.sub());
        empty.setTextSize(TypedValue.COMPLEX_UNIT_PX, Ui.pf(32));
        addView(empty, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER));

        reload();
    }

    @Override void onShow() {
        reload();
    }

    /** Reads the categories again, only when the list was read again or the shown groups changed: keeps the place otherwise. */
    private void reload() {
        Set<String> hid = Prefs.hidden(kind);
        if (seenVersion == Library.version && hid.equals(hiddenSeen)) return;
        String keep = sel < names.size() ? names.get(sel) : null;
        seenVersion = Library.version;
        hiddenSeen = hid;
        names = new ArrayList<String>();
        names.add(ALL);
        for (String n : Library.groupNames(kind)) if (!hid.contains(n)) names.add(n);
        sel = keep != null && names.contains(keep) ? names.indexOf(keep) : 0;
        list.getAdapter().notifyDataSetChanged();
        showCategory();
        empty.setVisibility(Library.groupNames(kind).isEmpty() ? View.VISIBLE : View.GONE);
    }

    private void showSort() {
        sortBtn.setLabel(sort == 1 ? "Derniers ajouts" : "Ordre de la liste");   // read aloud by TalkBack only
    }

    private void showCategory() {
        updateGrid();
        markSelected();
    }

    /** The posters of the shown category: at once when it is in memory, else read from the database off the UI thread. */
    private void updateGrid() {
        final int mine = ++gridGen;
        if (sel >= names.size()) {
            loadingGrid = false;
            posters.setItems(new ArrayList<Channel>());
            return;
        }
        final String group = names.get(sel);
        final boolean all = sel == 0;
        final String key = Library.version + "|" + sort + "|" + Prefs.hidden(kind);
        final int order = sort;
        final Set<String> hid = Prefs.hidden(kind);
        List<Channel> now = all ? (key.equals(allKey) ? allList : null) : Library.cachedItems(kind, group, order);
        if (now != null) {
            loadingGrid = false;
            posters.setItems(now);
            grid.scrollToPosition(0);
            return;
        }
        loadingGrid = true;
        Library.background(new Runnable() {
            @Override public void run() {
                final List<Channel> l = all ? Library.all(kind, hid, order) : Library.items(kind, group, order);
                Library.ui(new Runnable() {
                    @Override public void run() {
                        if (all) {
                            allList = l;
                            allKey = key;
                        }
                        if (mine != gridGen) return;
                        loadingGrid = false;
                        posters.setItems(l);
                        grid.scrollToPosition(0);
                        if (wantFocus) {
                            wantFocus = false;
                            focusGrid();
                        }
                    }
                });
            }
        });
    }

    /** The category being shown is grey while the focus is elsewhere (in the grid); on the list the focus is the only mark. */
    private void markSelected() {
        for (int i = 0; i < list.getChildCount(); i++) {
            View v = list.getChildAt(i);
            int p = list.getChildAdapterPosition(v);
            if (v instanceof CategoryView && p != RecyclerView.NO_POSITION) ((CategoryView) v).setOn(p == sel);
        }
    }

    private final Runnable gridRun = new Runnable() {
        @Override public void run() {
            updateGrid();
        }
    };

    /** The focus goes to the category being shown. */
    private void focusList() {
        RecyclerView.ViewHolder vh = list.findViewHolderForAdapterPosition(sel);
        if (vh != null) vh.itemView.requestFocus();
        else {
            list.scrollToPosition(sel);
            list.post(new Runnable() {
                @Override public void run() {
                    RecyclerView.ViewHolder h = list.findViewHolderForAdapterPosition(sel);
                    if (h != null) h.itemView.requestFocus();
                }
            });
        }
    }

    private void focusPoster(final int pos) {
        grid.scrollToPosition(pos);
        grid.post(new Runnable() {
            @Override public void run() {
                RecyclerView.ViewHolder vh = grid.findViewHolderForAdapterPosition(pos);
                if (vh != null) vh.itemView.requestFocus();
            }
        });
    }

    /** The focus goes to the first poster, once the grid has been laid out with the category's posters. */
    private void focusGrid() {
        if (loadingGrid) {
            wantFocus = true;
            return;
        }
        grid.getViewTreeObserver().addOnGlobalLayoutListener(new android.view.ViewTreeObserver.OnGlobalLayoutListener() {
            @Override public void onGlobalLayout() {
                grid.getViewTreeObserver().removeOnGlobalLayoutListener(this);
                RecyclerView.ViewHolder vh = grid.findViewHolderForAdapterPosition(0);
                if (vh != null) vh.itemView.requestFocus();
            }
        });
        grid.requestLayout();
    }

    @Override void enter() {
        focusList();
    }

    /** Down from the tabs goes to the list, on the category shown. */
    @Override View downTarget() {
        RecyclerView.ViewHolder vh = list.findViewHolderForAdapterPosition(sel);
        return vh == null ? null : vh.itemView;
    }

    /** Up from the list goes to the tabs. */
    @Override boolean topEdge(View focused) {
        return focused.getParent() == list;
    }

    /** Back from the grid goes to the list; from the list it goes to the tabs (the home screen does that). */
    @Override boolean onBack() {
        View f = findFocus();
        if (f != null && (f.getParent() == grid || f == sortBtn)) {
            focusList();
            return true;
        }
        return false;
    }

    private void open(Channel ch) {
        Library.detail = ch;
        act.startActivity(new Intent(act, DetailActivity.class));
    }

    private final class CategoryAdapter extends RecyclerView.Adapter<CategoryAdapter.VH> {
        final class VH extends RecyclerView.ViewHolder {
            final CategoryView view;

            VH(CategoryView v) {
                super(v);
                view = v;
            }
        }

        @Override public VH onCreateViewHolder(ViewGroup parent, int type) {
            CategoryView v = new CategoryView(parent.getContext());
            v.setLayoutParams(new RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.px(76)));
            return new VH(v);
        }

        @Override public void onBindViewHolder(final VH h, int pos) {
            h.view.set(names.get(pos), pos == sel);
            h.view.setOnFocusChangeListener(new View.OnFocusChangeListener() {
                @Override public void onFocusChange(View v, boolean has) {
                    // One selector: the category under the focus is the one shown (the grid follows a moment later).
                    int p = h.getBindingAdapterPosition();
                    if (!has || p == RecyclerView.NO_POSITION || p == sel) return;
                    sel = p;
                    markSelected();
                    list.removeCallbacks(gridRun);
                    list.postDelayed(gridRun, 150);
                }
            });
            h.view.setOnKeyListener(new View.OnKeyListener() {
                @Override public boolean onKey(View v, int code, KeyEvent e) {
                    // Up from the first category goes to the tabs (the home screen does it); Down stays on the last.
                    int at = h.getBindingAdapterPosition();
                    if (code == KeyEvent.KEYCODE_DPAD_DOWN && at == names.size() - 1) return true;
                    // Right goes to the grid.
                    if (code == KeyEvent.KEYCODE_DPAD_RIGHT) {
                        if (e.getAction() == KeyEvent.ACTION_DOWN) focusGrid();
                        return true;
                    }
                    return false;
                }
            });
            h.view.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    int p = h.getBindingAdapterPosition();
                    if (p == RecyclerView.NO_POSITION) return;
                    sel = p;
                    list.removeCallbacks(gridRun);
                    showCategory();
                    focusGrid();
                }
            });
        }

        @Override public int getItemCount() {
            return names.size();
        }
    }

    private final class PosterAdapter extends RecyclerView.Adapter<PosterAdapter.VH> {
        final class VH extends RecyclerView.ViewHolder {
            final PosterCard card;

            VH(PosterCard c) {
                super(c);
                card = c;
            }
        }

        private List<Channel> items = new ArrayList<Channel>();

        void setItems(List<Channel> l) {
            items = l;
            notifyDataSetChanged();
        }

        @Override public VH onCreateViewHolder(ViewGroup parent, int type) {
            PosterCard c = new PosterCard(parent.getContext(), PosterCard.W, PosterCard.H, true);
            c.setLayoutParams(new RecyclerView.LayoutParams(Ui.px(PosterCard.W), Ui.px(PosterCard.H + PosterCard.T)));
            final VH h = new VH(c);
            // Set once per card, not at every bind: scrolling makes no objects.
            c.setOnKeyListener(new View.OnKeyListener() {
                @Override public boolean onKey(View v, int code, KeyEvent e) {
                    // Up on the first row goes to the sort button: the way to the tabs is through the list (or Back).
                    if (code == KeyEvent.KEYCODE_DPAD_UP && h.getBindingAdapterPosition() < COLUMNS) {
                        if (e.getAction() == KeyEvent.ACTION_DOWN) sortBtn.requestFocus();
                        return true;
                    }
                    // Down on the last row stays on the grid (Android would pick a category of the list); under a
                    // column that a shorter last row doesn't have, it goes to that row's last poster.
                    if (code == KeyEvent.KEYCODE_DPAD_DOWN) {
                        int p = h.getBindingAdapterPosition();
                        int n = items.size();
                        if (p != RecyclerView.NO_POSITION && p + COLUMNS >= n) {
                            if (e.getAction() == KeyEvent.ACTION_DOWN && p / COLUMNS < (n - 1) / COLUMNS) focusPoster(n - 1);
                            return true;
                        }
                    }
                    // Left on the first column goes back to the list.
                    if (code == KeyEvent.KEYCODE_DPAD_LEFT && h.getBindingAdapterPosition() % COLUMNS == 0) {
                        if (e.getAction() == KeyEvent.ACTION_DOWN) focusList();
                        return true;
                    }
                    return false;
                }
            });
            c.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    int p = h.getBindingAdapterPosition();
                    if (p != RecyclerView.NO_POSITION) open(items.get(p));
                }
            });
            return h;
        }

        @Override public void onBindViewHolder(final VH h, int pos) {
            h.card.bind(items.get(pos));
            // The first poster of a row asks for the two rows below it, so they are there when the person gets to them.
            if (pos % COLUMNS == 0) {
                int end = Math.min(items.size(), pos + COLUMNS * 3);
                for (int i = pos + COLUMNS; i < end; i++) {
                    Channel n = items.get(i);
                    Images.warm(n.logo, Ui.px(PosterCard.W), Ui.px(PosterCard.H));
                }
            }
        }

        @Override public int getItemCount() {
            return items.size();
        }
    }
}
