package io.freemytv.iptv;

import android.content.Context;
import android.content.Intent;
import android.graphics.Rect;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.List;

/** The TV tab: the groups along the top, the channels of the chosen group below. */
final class LiveScreen extends Pane {
    private static final int COLUMNS = 5;

    private final MainActivity act;
    private final RecyclerView chips;
    private final RecyclerView grid;
    private final ChannelAdapter channels;
    private final TextView empty;
    private List<String> names = new ArrayList<String>();
    private int sel = 0;

    LiveScreen(MainActivity a) {
        super(a);
        act = a;

        chips = new RecyclerView(a);
        chips.setLayoutManager(new LinearLayoutManager(a, LinearLayoutManager.HORIZONTAL, false));
        chips.setClipToPadding(false);
        chips.setClipChildren(false);
        chips.setItemAnimator(null);
        chips.setFocusable(false);
        chips.setPadding(Ui.px(90), Ui.px(6), Ui.px(90), Ui.px(6));
        chips.addItemDecoration(new RecyclerView.ItemDecoration() {
            @Override public void getItemOffsets(Rect out, View v, RecyclerView p, RecyclerView.State s) {
                out.set(0, 0, Ui.px(16), 0);
            }
        });
        chips.setAdapter(new ChipAdapter());
        addView(chips, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.px(80), Gravity.TOP));

        channels = new ChannelAdapter(new ChannelAdapter.Open() {
            @Override public void open(List<Channel> list, int pos) {
                Library.zapList = list;
                Library.zapPos = pos;
                act.startActivity(new Intent(act, PlayerActivity.class));
            }
        });
        channels.onTop = new Runnable() {
            @Override public void run() {
                RecyclerView.ViewHolder vh = chips.findViewHolderForAdapterPosition(sel);
                if (vh != null) vh.itemView.requestFocus();
                else chips.scrollToPosition(sel);
            }
        };
        grid = new RecyclerView(a);
        grid.setLayoutManager(new GridLayoutManager(a, COLUMNS));
        grid.setClipToPadding(false);
        // Clipped to its own bounds: scrolled up, the cards must not slide over the chips and the tabs.
        grid.setClipChildren(true);
        grid.setItemAnimator(null);
        grid.setFocusable(false);
        int side = Ui.px(90 - 24);
        grid.setPadding(side, Ui.px(30), side, Ui.px(60));
        grid.addItemDecoration(new RecyclerView.ItemDecoration() {
            @Override public void getItemOffsets(Rect out, View v, RecyclerView p, RecyclerView.State s) {
                out.set(Ui.px(24), 0, Ui.px(24), Ui.px(34));
            }
        });
        grid.setAdapter(channels);
        LayoutParams gp = new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
        gp.topMargin = Ui.px(100);
        // The box cuts each card to the grid's bounds: a row scrolled up must not show over the chips and the tabs.
        android.widget.FrameLayout gridBox = new android.widget.FrameLayout(a);
        gridBox.setClipChildren(true);
        gridBox.addView(grid, new android.widget.FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        addView(gridBox, gp);

        empty = new TextView(a);
        empty.setText("Aucune chaîne à afficher.\nDans les réglages tvOS : IPTV, puis Maintenance (Mettre à jour la liste) ou Groupes.");
        empty.setGravity(Gravity.CENTER);
        empty.setTextColor(Look.sub());
        empty.setTextSize(TypedValue.COMPLEX_UNIT_PX, Ui.pf(32));
        addView(empty, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER));

        reload();
    }

    /** Down from the tabs goes to the group chip last chosen. */
    @Override View downTarget() {
        RecyclerView.ViewHolder vh = chips.findViewHolderForAdapterPosition(sel);
        return vh == null ? null : vh.itemView;
    }

    @Override void onShow() {
        reload();
    }

    /** Reads the groups again: they change with Settings. */
    void reload() {
        String keep = sel < names.size() ? names.get(sel) : null;
        names = new ArrayList<String>();
        names.add("Toutes les chaînes");
        names.addAll(Library.visibleGroups());
        sel = keep != null && names.contains(keep) ? names.indexOf(keep) : 0;
        chips.getAdapter().notifyDataSetChanged();
        showGroup();
    }

    private void showGroup() {
        List<Channel> list;
        if (sel == 0) list = Library.visibleAll();
        else {
            list = Library.live.get(names.get(sel));
            if (list == null) list = new ArrayList<Channel>();
        }
        channels.setItems(list);
        grid.scrollToPosition(0);
        empty.setVisibility(list.isEmpty() ? View.VISIBLE : View.GONE);
        for (int i = 0; i < chips.getChildCount(); i++) {
            View v = chips.getChildAt(i);
            ((PillView) v).setOn(chips.getChildAdapterPosition(v) == sel);
        }
    }

    private final class ChipAdapter extends RecyclerView.Adapter<ChipAdapter.VH> {
        final class VH extends RecyclerView.ViewHolder {
            final PillView pill;

            VH(PillView p) {
                super(p);
                pill = p;
            }
        }

        @Override public VH onCreateViewHolder(ViewGroup parent, int type) {
            Context c = parent.getContext();
            PillView p = new PillView(c, "", 28);
            p.setLayoutParams(new RecyclerView.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, Ui.px(64)));
            return new VH(p);
        }

        @Override public void onBindViewHolder(final VH h, int pos) {
            h.pill.setLabel(names.get(pos));
            h.pill.setOn(pos == sel);
            h.pill.focusListener = new PillView.FocusListener() {
                @Override public void focused(PillView v) {
                    int p = h.getBindingAdapterPosition();
                    if (p != RecyclerView.NO_POSITION && p != sel) {
                        sel = p;
                        showGroup();
                    }
                }
            };
        }

        @Override public int getItemCount() {
            return names.size();
        }
    }
}
