package io.freemytv.iptv;

import android.content.Context;
import android.content.Intent;
import android.graphics.Rect;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** The Rechercher tab, as tvOS's: the text typed, the keyboard in a row, the matching channels, films and series below. */
final class SearchPane extends Pane {
    private static final int COLUMNS = 8;
        private static final int MAX_VOD = 60;

    private final MainActivity act;
    private final QueryView query;
    private final LinearLayout keys;
    private final RecyclerView grid;
    private final ResultAdapter results = new ResultAdapter();
    private final TextView note;
    private final StringBuilder text = new StringBuilder();
    private boolean digits;
    private int generation = 0;
    private final Runnable run = new Runnable() {
        @Override public void run() {
            search(text.toString());
        }
    };

    SearchPane(MainActivity a) {
        super(a);
        act = a;
        // Each child is cut to its own bounds: a row scrolled up must not show over the keyboard and the text.
        setClipChildren(true);

        query = new QueryView(a);
        query.set("");
        LayoutParams qp = new LayoutParams(Ui.px(1100), Ui.px(90), Gravity.TOP | Gravity.START);
        qp.leftMargin = Ui.px(90);
        addView(query, qp);

        TipView tip = new TipView(a);
        LayoutParams tp = new LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.END);
        tp.rightMargin = Ui.px(113);
        tp.topMargin = Ui.px(39);
        addView(tip, tp);

        keys = new LinearLayout(a);
        keys.setOrientation(LinearLayout.HORIZONTAL);
        keys.setGravity(Gravity.CENTER_VERTICAL);
        keys.setClipChildren(false);
        LayoutParams kp = new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.px(70), Gravity.TOP);
        kp.topMargin = Ui.px(126);
        addView(keys, kp);
        buildKeys();

        View rule = new View(a);
        rule.setBackgroundColor(Look.row());
        LayoutParams rp = new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, Ui.px(2)), Gravity.TOP);
        rp.leftMargin = Ui.px(90);
        rp.rightMargin = Ui.px(90);
        rp.topMargin = Ui.px(245);
        addView(rule, rp);

        grid = new RecyclerView(a);
        grid.setLayoutManager(new GridLayoutManager(a, COLUMNS));
        grid.setClipToPadding(false);
        grid.setClipChildren(true);
        grid.setItemAnimator(null);
        grid.setFocusable(false);
        grid.setPadding(Ui.px(90 - 14), Ui.px(24), Ui.px(90 - 14), Ui.px(40));
        grid.addItemDecoration(new RecyclerView.ItemDecoration() {
            @Override public void getItemOffsets(Rect out, View v, RecyclerView p, RecyclerView.State s) {
                out.set(Ui.px(14), 0, Ui.px(14), Ui.px(20));
            }
        });
        grid.setAdapter(results);
        LayoutParams gp = new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
        gp.topMargin = Ui.px(254);
        addView(grid, gp);

        note = new TextView(a);
        note.setGravity(Gravity.CENTER);
        note.setTextColor(Look.sub());
        note.setTextSize(TypedValue.COMPLEX_UNIT_PX, Ui.pf(32));
        note.setText("Écrivez le nom d'un film ou d'une série.");
        LayoutParams np = new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER);
        np.topMargin = Ui.px(200);
        addView(note, np);
    }

    private static final String LETTERS = "abcdefghijklmnopqrstuvwxyz";
    private static final String DIGITS = "0123456789.-'&";

    /**
     * The row of keys: 123 and space, 26 letter keys, delete. Built once: switching to digits only changes the labels and
     * hides the keys left over, since taking the focused key out of the screen would send the focus to the first tab.
     */
    private void buildKeys() {
        keys.setPadding(Ui.px(135), 0, 0, 0);
        keys.addView(key("123", KeyView.WORD), spaced(17));
        keys.addView(key("ESPACE", KeyView.WORD), spaced(27));
        for (int i = 0; i < LETTERS.length(); i++) keys.addView(key(String.valueOf(LETTERS.charAt(i)), KeyView.LETTER), spaced(0));
        keys.addView(key("", KeyView.DELETE), spaced(0));
    }

    private static LinearLayout.LayoutParams spaced(float gap) {
        LinearLayout.LayoutParams l = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        l.rightMargin = Ui.px(gap);
        return l;
    }

    private KeyView key(final String label, int type) {
        final KeyView k = new KeyView(act, label, type);
        k.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                press(k);
            }
        });
        if (k.type == KeyView.DELETE) {
            k.setOnLongClickListener(new View.OnLongClickListener() {
                @Override public boolean onLongClick(View v) {
                    text.setLength(0);
                    changed();
                    return true;
                }
            });
        }
        k.setOnKeyListener(new View.OnKeyListener() {
            @Override public boolean onKey(View v, int code, KeyEvent e) {
                // The ends of the row keep the focus: nothing to the right of delete or to the left of 123, and
                // Android would send it to a tab.
                if (code == KeyEvent.KEYCODE_DPAD_RIGHT && k.type == KeyView.DELETE) return true;
                if (code == KeyEvent.KEYCODE_DPAD_LEFT && k == keys.getChildAt(0)) return true;
                if (code != KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE) return false;
                if (e.getAction() == KeyEvent.ACTION_DOWN) switchKeyboard();
                return true;
            }
        });
        return k;
    }

    private void press(KeyView k) {
        if (k.type == KeyView.DELETE) {
            if (text.length() > 0) text.setLength(text.length() - 1);
        } else if (k.label.equals("123") || k.label.equals("ABC")) {
            switchKeyboard();
            return;
        } else if (k.label.equals("ESPACE")) {
            if (text.length() > 0 && text.charAt(text.length() - 1) != ' ') text.append(' ');
        } else {
            text.append(k.label);
        }
        changed();
    }

    /** Letters or digits. The focus goes to the key that switches first, which stays on screen. */
    private void switchKeyboard() {
        digits = !digits;
        keys.getChildAt(0).requestFocus();
        ((KeyView) keys.getChildAt(0)).setLabel(digits ? "ABC" : "123");
        String set = digits ? DIGITS : LETTERS;
        for (int i = 0; i < LETTERS.length(); i++) {
            KeyView k = (KeyView) keys.getChildAt(2 + i);
            if (i < set.length()) {
                k.setLabel(String.valueOf(set.charAt(i)));
                k.setVisibility(View.VISIBLE);
            } else {
                k.setVisibility(View.GONE);
            }
        }
    }

    private void changed() {
        query.set(text.toString());
        removeCallbacks(run);
        postDelayed(run, 250);
    }

    @Override void enter() {
        // On the first letter, as tvOS's keyboard.
        View k = keys.getChildCount() > 2 ? keys.getChildAt(2) : keys.getChildAt(0);
        k.requestFocus();
    }

    @Override boolean onBack() {
        View f = findFocus();
        if (f != null && f.getParent() == grid) {
            enter();
            return true;
        }
        return false;
    }

    /** Looks through the lists off the UI thread; only the newest search shows its answer. */
    private void search(final String text) {
        final int mine = ++generation;
        final String q = text.trim().toLowerCase(Locale.ROOT);
        if (q.isEmpty()) {
            results.setItems(new ArrayList<Channel>());
            note.setText("Écrivez le nom d'un film ou d'une série.");
            note.setVisibility(View.VISIBLE);
            return;
        }
        final String[] words = q.split("\\s+");
        Library.background(new Runnable() {
            @Override public void run() {
                // Films and series only, and never the groups switched off in Réglages.
                List<Channel> out = new ArrayList<Channel>();
                out.addAll(Library.search(1, words, Prefs.hidden(1), MAX_VOD));
                out.addAll(Library.search(2, words, Prefs.hidden(2), MAX_VOD));
                final List<Channel> found = out;
                Library.ui(new Runnable() {
                    @Override public void run() {
                        if (mine != generation) return;
                        results.setItems(found);
                        grid.scrollToPosition(0);
                        note.setText("Aucun résultat.");
                        note.setVisibility(found.isEmpty() ? View.VISIBLE : View.GONE);
                    }
                });
            }
        });
    }

    private void open(Channel c) {
        Library.detail = c;
        act.startActivity(new Intent(act, DetailActivity.class));
    }

    private final class ResultAdapter extends RecyclerView.Adapter<ResultAdapter.VH> {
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
            PosterCard c = new PosterCard(parent.getContext(), 160, 240, true);
            c.setLayoutParams(new RecyclerView.LayoutParams(Ui.px(160), Ui.px(240 + PosterCard.T)));
            return new VH(c);
        }

        @Override public void onBindViewHolder(final VH h, int pos) {
            h.card.bind(items.get(pos));
            h.card.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    int p = h.getBindingAdapterPosition();
                    if (p != RecyclerView.NO_POSITION) open(items.get(p));
                }
            });
        }

        @Override public int getItemCount() {
            return items.size();
        }
    }
}
