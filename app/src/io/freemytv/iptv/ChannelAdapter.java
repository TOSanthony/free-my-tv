package io.freemytv.iptv;

import android.view.ViewGroup;

import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.List;

final class ChannelAdapter extends RecyclerView.Adapter<ChannelAdapter.VH> {
    interface Open {
        void open(List<Channel> list, int pos);
    }

    static final class VH extends RecyclerView.ViewHolder {
        final ChannelCard card;

        VH(ChannelCard c) {
            super(c);
            card = c;
        }
    }

    /** Up from the first row: the screen puts the focus on the chip of the group being shown. */
    Runnable onTop;
    private List<Channel> items = new ArrayList<Channel>();
    private final Open open;

    ChannelAdapter(Open open) {
        this.open = open;
    }

    void setItems(List<Channel> list) {
        items = list;
        notifyDataSetChanged();
    }

    @Override public VH onCreateViewHolder(ViewGroup parent, int type) {
        ChannelCard c = new ChannelCard(parent.getContext());
        c.setLayoutParams(new RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.px(ChannelCard.H + ChannelCard.T)));
        final VH h = new VH(c);
        // Left and Right at the ends of a row stay on the grid (Android would pick a group chip above).
        c.setOnKeyListener(new android.view.View.OnKeyListener() {
            @Override public boolean onKey(android.view.View v, int code, android.view.KeyEvent e) {
                int p = h.getBindingAdapterPosition();
                if (p == RecyclerView.NO_POSITION) return false;
                if (code == android.view.KeyEvent.KEYCODE_DPAD_UP && p < 5 && onTop != null) {
                    if (e.getAction() == android.view.KeyEvent.ACTION_DOWN) onTop.run();
                    return true;
                }
                if (code == android.view.KeyEvent.KEYCODE_DPAD_LEFT) return p % 5 == 0;
                if (code == android.view.KeyEvent.KEYCODE_DPAD_RIGHT) return p % 5 == 4 || p == items.size() - 1;
                return false;
            }
        });
        return h;
    }

    @Override public void onBindViewHolder(final VH h, int pos) {
        h.card.bind(items.get(pos));
        h.card.setOnClickListener(new android.view.View.OnClickListener() {
            @Override public void onClick(android.view.View v) {
                int p = h.getBindingAdapterPosition();
                if (p != RecyclerView.NO_POSITION) open.open(items, p);
            }
        });
    }

    @Override public int getItemCount() {
        return items.size();
    }
}
