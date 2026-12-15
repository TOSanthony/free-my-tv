package io.freemytv.iptv;

import android.content.Context;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Signing in: an Xtream account (server, user, password) or an M3U address. */
final class LoginScreen extends FrameLayout implements MainActivity.Back {
    private final MainActivity act;
    private final PillView xtream;
    private final PillView m3u;
    private final PillView go;
    private final EditText server, user, pass, url;
    private final TextView status;
    private String type;
    private boolean busy;

    LoginScreen(MainActivity a) {
        super(a);
        act = a;
        setClipChildren(false);
        Source s = Source.fromPrefs();
        type = Prefs.hasSource() ? s.type : Source.XTREAM;

        LinearLayout col = new LinearLayout(a);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setGravity(Gravity.CENTER_HORIZONTAL);
        col.setClipChildren(false);

        TextView title = text("Connexion", 60, Look.text());
        title.setTypeface(Ui.medium);
        col.addView(title);
        TextView sub = text("Entrez les identifiants de votre abonnement IPTV.", 30, Look.sub());
        col.addView(sub, params(0, 10));

        LinearLayout modes = new LinearLayout(a);
        modes.setOrientation(LinearLayout.HORIZONTAL);
        GradientDrawable cap = new GradientDrawable();
        cap.setCornerRadius(Ui.pf(40));
        cap.setColor(Look.capsule());
        modes.setBackground(cap);
        int pad = Ui.px(6);
        modes.setPadding(pad, pad, pad, pad);
        xtream = new PillView(a, "Xtream Codes", 29);
        xtream.zoom = false;
        m3u = new PillView(a, "Lien M3U", 29);
        m3u.zoom = false;
        modes.addView(xtream, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, Ui.px(64)));
        modes.addView(m3u, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, Ui.px(64)));
        LinearLayout.LayoutParams mp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        mp.topMargin = Ui.px(36);
        col.addView(modes, mp);

        server = field("Serveur, par exemple http://exemple.com:8080",
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI, false);
        user = field("Nom d'utilisateur",
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS, false);
        pass = field("Mot de passe",
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD, true);
        url = field("Adresse de la liste M3U",
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI, true);
        col.addView(server, fieldParams());
        col.addView(user, fieldParams());
        col.addView(pass, fieldParams());
        col.addView(url, fieldParams());

        status = text("", 30, Look.sub());
        col.addView(status, params(0, 20));

        go = new PillView(a, "Se connecter", 32);
        go.setMinWidth(Ui.px(420));
        LinearLayout.LayoutParams gp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, Ui.px(64));
        gp.topMargin = Ui.px(10);
        col.addView(go, gp);

        server.setText(s.server);
        user.setText(s.user);
        pass.setText(s.pass);
        url.setText(s.url);

        xtream.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { setType(Source.XTREAM); }
        });
        m3u.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { setType(Source.M3U); }
        });
        go.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { connect(); }
        });
        TextView.OnEditorActionListener done = new TextView.OnEditorActionListener() {
            @Override public boolean onEditorAction(TextView v, int id, android.view.KeyEvent e) {
                connect();
                return true;
            }
        };
        pass.setOnEditorActionListener(done);
        url.setOnEditorActionListener(done);

        addView(col, new LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER));
        setType(type);
        post(new Runnable() {
            @Override public void run() { xtream.requestFocus(); }
        });
    }

    private TextView text(String s, float px, int color) {
        TextView t = new TextView(act);
        t.setText(s);
        t.setTextColor(color);
        t.setGravity(Gravity.CENTER);
        t.setTextSize(TypedValue.COMPLEX_UNIT_PX, Ui.pf(px));
        return t;
    }

    private LinearLayout.LayoutParams params(int w, int topMargin) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(
                w == 0 ? ViewGroup.LayoutParams.WRAP_CONTENT : Ui.px(w), ViewGroup.LayoutParams.WRAP_CONTENT);
        p.topMargin = Ui.px(topMargin);
        return p;
    }

    private LinearLayout.LayoutParams fieldParams() {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(Ui.px(1000), Ui.px(96));
        p.topMargin = Ui.px(20);
        return p;
    }

    private EditText field(String hint, int inputType, boolean last) {
        EditText e = new EditText(act);
        e.setHint(hint);
        e.setSingleLine(true);
        e.setInputType(inputType);
        e.setTextSize(TypedValue.COMPLEX_UNIT_PX, Ui.pf(32));
        e.setTextColor(Look.text());
        e.setHintTextColor(Look.sub());
        e.setPadding(Ui.px(32), 0, Ui.px(32), 0);
        e.setImeOptions(last ? EditorInfo.IME_ACTION_DONE : EditorInfo.IME_ACTION_NEXT);
        final GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(Ui.pf(28));
        bg.setColor(Look.field());
        e.setBackground(bg);
        e.setOnFocusChangeListener(new View.OnFocusChangeListener() {
            @Override public void onFocusChange(View v, boolean focused) {
                bg.setStroke(focused ? Ui.px(5) : 0, Look.text());
            }
        });
        return e;
    }

    private void setType(String t) {
        type = t;
        boolean x = Source.XTREAM.equals(t);
        xtream.setOn(x);
        m3u.setOn(!x);
        server.setVisibility(x ? View.VISIBLE : View.GONE);
        user.setVisibility(x ? View.VISIBLE : View.GONE);
        pass.setVisibility(x ? View.VISIBLE : View.GONE);
        url.setVisibility(x ? View.GONE : View.VISIBLE);
    }

    private void fail(String msg) {
        status.setTextColor(0xFFFF6B6B);
        status.setText(msg);
    }

    private void connect() {
        if (busy) return;
        Source s = new Source();
        s.type = type;
        if (Source.XTREAM.equals(type)) {
            s.server = server.getText().toString().trim();
            s.user = user.getText().toString().trim();
            s.pass = pass.getText().toString();
            if (s.server.isEmpty() || s.user.isEmpty() || s.pass.isEmpty()) {
                fail("Remplissez le serveur, le nom d'utilisateur et le mot de passe.");
                return;
            }
        } else {
            s.url = url.getText().toString().trim();
            if (s.url.isEmpty()) {
                fail("Entrez l'adresse de la liste.");
                return;
            }
        }
        InputMethodManager imm = (InputMethodManager) act.getSystemService(Context.INPUT_METHOD_SERVICE);
        if (imm != null) imm.hideSoftInputFromWindow(getWindowToken(), 0);
        busy = true;
        status.setTextColor(Look.sub());
        status.setText("Connexion et chargement de la liste…");
        Library.refresh(act, s, new Library.Done() {
            @Override public void done(String error) {
                busy = false;
                if (error == null) act.showHome(1);
                else fail(error);
            }
        });
    }

    @Override public boolean onBack() {
        // Signed in before: Back returns to the home screen instead of closing the app.
        if (Prefs.hasSource() && !busy) {
            act.showHome(0);
            return true;
        }
        return false;
    }
}
