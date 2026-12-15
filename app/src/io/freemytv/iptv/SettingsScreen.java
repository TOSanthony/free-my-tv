package io.freemytv.iptv;

import io.freemytv.R;

import android.content.Context;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.text.format.DateFormat;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** The Settings tab, in tvOS's way: a list of lines, and a list of groups to show or hide. */
final class SettingsScreen extends Pane {
    private static final String[] THEMES = {"Auto", "Clair", "Sombre"};

    private final MainActivity act;
    private final LinearLayout menu;
    private final View menuBox;
    private TextView pageTitle;
    private final RowView theme, format, clicks, tmdb, guide, groupsRow, update, change;
    private final LinearLayout groupsBox;
    private final RecyclerView groupsList;
    private List<String> groupNames = new ArrayList<String>();
    private static final String[] KINDS = {"TV", "Films", "Séries"};
    /** -1: the choice between TV, Films and Séries; else the kind whose groups are listed. */
    private int groupKind = -1;
    private TextView groupsTitle;
    /** A group was hidden or shown: the lists are rebuilt when the person leaves the groups. */
    private boolean dirty;
    private boolean updating;

    SettingsScreen(MainActivity a) {
        super(a);
        act = a;

        menu = new LinearLayout(a);
        menu.setOrientation(LinearLayout.VERTICAL);
        menu.setGravity(Gravity.CENTER_HORIZONTAL);
        theme = row("Thème", "");
        format = row("Format des chaînes (Xtream)", "");
        clicks = row("Sons de navigation", "");
        tmdb = row("Clé TMDB (affiches manquantes)", "");
        guide = row("Guide TV (EPG)", "");
        groupsRow = row("Groupes affichés", "");
        update = row("Mettre à jour la liste", "");
        change = row("Changer de playlist", "");
        menu.addView(theme, rowParams());
        menu.addView(format, rowParams());
        menu.addView(clicks, rowParams());
        menu.addView(tmdb, rowParams());
        menu.addView(guide, rowParams());
        menu.addView(groupsRow, rowParams());
        menu.addView(update, rowParams());
        menu.addView(change, rowParams());
        // As tvOS launcher's Settings: the title on top, the logo on the left, the list on the right.
        pageTitle = title("Réglages");
        pageTitle.setPadding(0, Ui.px(14), 0, 0);
        addView(pageTitle, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP));
        addView(new LogoView(a), new LayoutParams(Ui.px(1000), ViewGroup.LayoutParams.MATCH_PARENT, Gravity.START));
        LayoutParams mp = new LayoutParams(Ui.px(790), ViewGroup.LayoutParams.MATCH_PARENT, Gravity.TOP | Gravity.END);
        mp.topMargin = Ui.px(100);
        mp.rightMargin = Ui.px(95);
        // 11 lines don't fit the screen: the list scrolls (the focus brings the line into view).
        android.widget.ScrollView scroll = new android.widget.ScrollView(a);
        scroll.setFillViewport(false);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.addView(menu, new android.widget.FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        menuBox = scroll;
        addView(scroll, mp);

        groupsBox = new LinearLayout(a);
        groupsBox.setOrientation(LinearLayout.VERTICAL);
        groupsBox.setGravity(Gravity.CENTER_HORIZONTAL);
        groupsTitle = title("Groupes affichés");
        groupsBox.addView(groupsTitle);
        groupsList = new RecyclerView(a);
        groupsList.setLayoutManager(new LinearLayoutManager(a));
        groupsList.setClipToPadding(false);
        groupsList.setItemAnimator(null);
        groupsList.setFocusable(false);
        groupsList.addItemDecoration(new RecyclerView.ItemDecoration() {
            @Override public void getItemOffsets(Rect out, View v, RecyclerView p, RecyclerView.State s) {
                out.set(Ui.px(15), 0, Ui.px(15), Ui.px(14));
            }
        });
        groupsList.setAdapter(new GroupAdapter());
        groupsBox.addView(groupsList, new LinearLayout.LayoutParams(Ui.px(790), ViewGroup.LayoutParams.MATCH_PARENT));
        groupsBox.setVisibility(View.GONE);
        groupsTitle.setVisibility(View.GONE);   // the title at the top of the screen says it
        LayoutParams gp = new LayoutParams(Ui.px(790), ViewGroup.LayoutParams.MATCH_PARENT, Gravity.TOP | Gravity.END);
        gp.topMargin = Ui.px(100);
        gp.rightMargin = Ui.px(95);
        addView(groupsBox, gp);

        theme.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                Prefs.setThemeMode((Prefs.themeMode() + 1) % 3);
                act.showHome(5);
            }
        });
        format.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                Prefs.put("ext", "ts".equals(Prefs.get("ext", "m3u8")) ? "m3u8" : "ts");
                refreshValues();
            }
        });
        clicks.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                Prefs.put("sounds", Click.on() ? "0" : "1");
                refreshValues();
            }
        });
        tmdb.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                askTmdbKey();
            }
        });
        guide.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                toggleGuide();
            }
        });
        groupsRow.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                openGroups();
            }
        });
        update.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                runUpdate();
            }
        });
        change.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                act.showLogin();
            }
        });
        refreshValues();
    }

    private TextView title(String s) {
        TextView t = new TextView(act);
        t.setText(s);
        t.setTextColor(Look.text());
        t.setTextSize(TypedValue.COMPLEX_UNIT_PX, Ui.pf(52));
        t.setTypeface(Ui.medium);
        t.setGravity(Gravity.CENTER);
        t.setPadding(0, 0, 0, Ui.px(24));
        return t;
    }

    private RowView row(String title, String value) {
        RowView r = new RowView(act).launcherStyle();
        r.set(title, value);
        return r;
    }

    private LinearLayout.LayoutParams rowParams() {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(Ui.px(760), Ui.px(66));
        p.bottomMargin = Ui.px(14);
        return p;
    }

    @Override public void updateChanged() {
        refreshValues();
    }

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        refreshValues();
    }

    private void applyHidden() {
        if (!dirty) return;
        dirty = false;
        Library.reapply(act);
    }

    @Override protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        applyHidden();
    }

    private void refreshValues() {
        theme.set("Thème", THEMES[Prefs.themeMode()]);
        boolean xt = Source.XTREAM.equals(Prefs.get("type", ""));
        format.set("Format des chaînes (Xtream)", xt ? ("ts".equals(Prefs.get("ext", "m3u8")) ? "TS" : "M3U8 (HLS)") : "Sans objet");
        clicks.set("Sons de navigation", Click.on() ? "Oui" : "Non");
        tmdb.set("Clé TMDB (affiches manquantes)", Tmdb.key().isEmpty() ? "Non réglée" : "Réglée");
        guide.set("Guide TV (EPG)", Epg.summary());
        int hidden = Prefs.hidden(0).size() + Prefs.hidden(1).size() + Prefs.hidden(2).size();
        groupsRow.set("Groupes affichés", hidden == 0 ? "Tous" : hidden + " masqué" + (hidden > 1 ? "s" : ""));
        if (!updating) {
            long t = Prefs.updated();
            String when = t == 0 ? "" : DateFormat.format("d MMM, HH:mm", new Date(t)).toString();
            update.set("Mettre à jour la liste", when.isEmpty() ? Library.total + " chaînes" : Library.total + " chaînes · " + when);
        }
    }

    /** The person's own TMDB key, typed here: checked with TMDB, then kept only in the app's private preferences. */
    private void askTmdbKey() {
        final android.widget.EditText et = new android.widget.EditText(act);
        et.setSingleLine(true);
        et.setHint("Clé TMDB (v3)");
        android.app.AlertDialog.Builder b = new android.app.AlertDialog.Builder(act);
        b.setTitle("Clé TMDB");
        b.setMessage("Gratuite sur themoviedb.org (Paramètres, puis API). Elle sert à trouver l'affiche et le résumé quand la liste n'en donne pas, et reste sur cette TV.");
        b.setView(et);
        b.setPositiveButton("Enregistrer", new android.content.DialogInterface.OnClickListener() {
            @Override public void onClick(android.content.DialogInterface d, int w) {
                final String k = et.getText().toString().trim();
                if (k.isEmpty()) return;
                Library.background(new Runnable() {
                    @Override public void run() {
                        final boolean ok = Tmdb.check(k);
                        if (ok) Tmdb.setKey(k);
                        Library.ui(new Runnable() {
                            @Override public void run() {
                                android.widget.Toast.makeText(act, ok ? "Clé acceptée" : "Clé refusée par TMDB",
                                        android.widget.Toast.LENGTH_LONG).show();
                                refreshValues();
                            }
                        });
                    }
                });
            }
        });
        b.setNeutralButton("Effacer", new android.content.DialogInterface.OnClickListener() {
            @Override public void onClick(android.content.DialogInterface d, int w) {
                Tmdb.setKey("");
                refreshValues();
            }
        });
        b.setNegativeButton("Annuler", null);
        b.show();
    }

    /** Off to on: the guide is downloaded now; on to off: it is forgotten. The cards get (or lose) their programme line. */
    private void toggleGuide() {
        if (Epg.busy()) return;
        if (Epg.on()) {
            Epg.setOn(false);
            ChannelCard.T = 46;
            act.showHome(5);
            return;
        }
        if (!Source.XTREAM.equals(Prefs.get("type", ""))) {
            android.widget.Toast.makeText(act, "Le guide demande un compte Xtream", android.widget.Toast.LENGTH_LONG).show();
            return;
        }
        Epg.setOn(true);
        refreshValues();
        guide.set("Guide TV (EPG)", "Téléchargement…");
        Epg.refresh(act, Source.fromPrefs(), new Library.Done() {
            @Override public void done(String error) {
                if (error != null) {
                    Epg.setOn(false);
                    android.widget.Toast.makeText(act, error, android.widget.Toast.LENGTH_LONG).show();
                    refreshValues();
                    return;
                }
                ChannelCard.T = 78;
                act.showHome(5);
            }
        });
    }

    private void runUpdate() {
        if (updating) return;
        updating = true;
        update.set("Mettre à jour la liste", "Mise à jour…");
        Library.refresh(act, Source.fromPrefs(), new Library.Done() {
            @Override public void done(String error) {
                updating = false;
                refreshValues();
                if (error != null) update.set("Mettre à jour la liste", error);
            }
        });
    }

    /**
     * The view with the focus must never be hidden before another one has it: Android then hands the focus to the
     * first thing on the screen, the TV tab, and the tab switches. So the box holds it while the lines change.
     */
    private void hold() {
        groupsBox.setFocusable(true);
        groupsBox.requestFocus();
    }

    private void openGroups() {
        groupKind = -1;
        groupsBox.setVisibility(View.VISIBLE);
        hold();
        menuBox.setVisibility(View.GONE);
        showGroupList();
    }

    private void showGroupList() {
        hold();
        pageTitle.setText(groupKind < 0 ? "Groupes affichés" : "Groupes · " + KINDS[groupKind]);
        groupNames = groupKind < 0 ? new ArrayList<String>() : Library.groupNames(groupKind);
        groupsList.getAdapter().notifyDataSetChanged();
        groupsList.scrollToPosition(0);
        groupsList.post(new Runnable() {
            @Override public void run() {
                View first = groupsList.getChildAt(0);
                if (first != null && first.requestFocus()) groupsBox.setFocusable(false);
            }
        });
    }

    @Override boolean onBack() {
        if (groupsBox.getVisibility() == View.VISIBLE) {
            applyHidden();
            if (groupKind >= 0) {
                groupKind = -1;
                showGroupList();
                return true;
            }
            menuBox.setVisibility(View.VISIBLE);
            pageTitle.setText("Réglages");
            groupsBox.setFocusable(false);
            groupsRow.requestFocus();
            groupsBox.setVisibility(View.GONE);
            refreshValues();
            return true;
        }
        return false;
    }

    /** tvOS launcher's Settings: the logo (black on the light theme, white on the dark one) on the left, under it what the app is. */
    private final class LogoView extends View {
        private final android.graphics.Bitmap black, white;
        private final android.graphics.Paint pic = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG | android.graphics.Paint.FILTER_BITMAP_FLAG);
        private final android.graphics.Paint sub = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        private final android.graphics.RectF box = new android.graphics.RectF();
        private final String version;

        LogoView(Context c) {
            super(c);
            black = android.graphics.BitmapFactory.decodeResource(c.getResources(), R.drawable.iptv_logo_black);
            white = android.graphics.BitmapFactory.decodeResource(c.getResources(), R.drawable.iptv_logo_white);
            sub.setTextAlign(android.graphics.Paint.Align.CENTER);
            sub.setTextSize(Ui.pf(30));
            sub.setTypeface(Ui.medium);
            String v = "";
            try {
                v = "Version " + c.getPackageManager().getPackageInfo(c.getPackageName(), 0).versionName;
            } catch (Exception e) {
                // No version shown.
            }
            version = v;
        }

        @Override protected void onDraw(android.graphics.Canvas c) {
            android.graphics.Bitmap b = Look.dark ? white : black;
            if (b == null) return;
            float cx = Ui.pf(530);
            float cy = getHeight() / 2f - Ui.pf(60);
            float w = Ui.pf(540);
            float h = w * b.getHeight() / b.getWidth();
            box.set(cx - w / 2f, cy - h / 2f, cx + w / 2f, cy + h / 2f);
            c.drawBitmap(b, null, box, pic);
            sub.setColor(Look.sub());
            sub.setTextSize(Ui.pf(30));
            c.drawText("Vos chaînes, films et séries", cx, box.bottom + Ui.pf(70), sub);
            sub.setTextSize(Ui.pf(24));
            c.drawText(version, cx, box.bottom + Ui.pf(112), sub);
        }
    }

    /** First line: show all. Then one line per group, a check when it's shown. */
    private final class GroupAdapter extends RecyclerView.Adapter<GroupAdapter.VH> {
        final class VH extends RecyclerView.ViewHolder {
            final RowView row;

            VH(RowView r) {
                super(r);
                row = r;
            }
        }

        @Override public VH onCreateViewHolder(ViewGroup parent, int type) {
            Context c = parent.getContext();
            RowView r = new RowView(c).launcherStyle();
            r.setLayoutParams(new RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.px(66)));
            return new VH(r);
        }

        @Override public void onBindViewHolder(final VH h, int pos) {
            if (groupKind < 0) {
                final int k = pos;
                int n = Prefs.hidden(k).size();
                h.row.set(KINDS[k], n == 0 ? "Tous" : n + " masqué" + (n > 1 ? "s" : ""));
                h.row.setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        groupKind = k;
                        showGroupList();
                    }
                });
                return;
            }
            final int kind = groupKind;
            if (pos == 0) {
                h.row.set("Tout afficher", "");
                h.row.setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        Prefs.setHidden(kind, new HashSet<String>());
                        dirty = true;
                        notifyDataSetChanged();
                    }
                });
                return;
            }
            final String name = groupNames.get(pos - 1);
            h.row.set(name, Prefs.hidden(kind).contains(name) ? "" : "✓");
            h.row.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    Set<String> hidden = Prefs.hidden(kind);
                    if (!hidden.remove(name)) hidden.add(name);
                    Prefs.setHidden(kind, hidden);
                    dirty = true;
                    h.row.set(name, hidden.contains(name) ? "" : "✓");
                }
            });
        }

        @Override public int getItemCount() {
            return groupKind < 0 ? KINDS.length : groupNames.size() + 1;
        }
    }
}
