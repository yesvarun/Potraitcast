package com.yesvarun.ishara;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.text.InputType;
import android.text.TextUtils;
import android.text.util.Linkify;
import android.view.Gravity;
import android.view.View;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/** Aladin's page: give an order, see who works on what, read what they tell each other, and the report. */
@SuppressLint("SetTextI18n")
public final class TeamActivity extends Activity {
    private static final int GOLD = 0xFFFFC24B, GOLD_INK = 0xFF3A2600;
    private static final int[] COLORS = {0xFF2F6FDB, 0xFFB5432E, 0xFF1F7F6B, 0xFF7A4BC2, 0xFFA6621B, 0xFF2D7D9A, 0xFFB03A72, 0xFF56702A};
    private static final String[] TRY = {"Which phone under ₹20,000 should I buy? Compare the best three", "Plan a one-day trip from Rampura Phul to Amritsar by car", "ਅੱਜ ਪੰਜਾਬ ਦੀਆਂ ਵੱਡੀਆਂ ਖ਼ਬਰਾਂ ਤੇ ਕੱਲ੍ਹ ਦਾ ਮੌਸਮ, ਪੰਜਾਬੀ ਵਿੱਚ"};

    private Team team;
    private static final long APPS = -1, SITES = -2;
    private Store store;
    private Button tone, depth;
    private LinearLayout page;
    private ScrollView scroll;
    private EditText box;
    private int ink, soft, accent, good;
    private long open;
    private boolean queued, visible;
    private long given;
    private final Runnable changed = () -> {
        if (queued || !visible) return;
        queued = true;
        page.postDelayed(() -> { queued = false; if (!visible) return; build(false); Team.Order g = team.order(given); if (g != null && g.state == Team.ASKING) { given = 0; form(g, false); } }, 250);
    };

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        team = Team.get(this);
        store = new Store(this);
        team.getReady();
        ink = getColor(R.color.ink); soft = getColor(R.color.soft); accent = getColor(R.color.accent); good = getColor(R.color.good);
        LinearLayout all = new LinearLayout(this);
        all.setOrientation(LinearLayout.VERTICAL);
        all.setFitsSystemWindows(true);
        scroll = new ScrollView(this);
        scroll.setVerticalScrollBarEnabled(false);
        page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(px(18), px(18), px(18), px(18));
        scroll.addView(page);
        all.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        all.addView(composer());
        setContentView(all);
        if (b != null) open = b.getLong("open");
        come(getIntent());
    }

    @Override protected void onSaveInstanceState(Bundle b) { super.onSaveInstanceState(b); b.putLong("open", open); }
    @Override protected void onNewIntent(Intent i) { super.onNewIntent(i); come(i); if (visible) build(true); }
    @Override protected void onResume() { super.onResume(); visible = true; team.watch(changed); build(true); }
    @Override protected void onPause() { visible = false; team.unwatch(changed); super.onPause(); }
    @Override public void onBackPressed() { if (open != 0) { open = 0; build(true); } else super.onBackPressed(); }

    private void come(Intent i) {
        if (i == null) return;
        if (i.hasExtra("id")) open = i.getLongExtra("id", 0);
        if (BuildConfig.DEBUG && i.hasExtra("fresh")) Pace.fresh();
        if (BuildConfig.DEBUG && i.hasExtra("order")) { open = team.take(i.getStringExtra("order")).id; if (i.hasExtra("list")) open = 0; }
        if (BuildConfig.DEBUG && i.hasExtra("list")) open = 0;
        if (BuildConfig.DEBUG && i.hasExtra("signin")) startActivity(new Intent(this, SignInActivity.class).putExtra("url", i.getStringExtra("signin")).putExtra("look", i.hasExtra("look")));
        if (BuildConfig.DEBUG && i.hasExtra("sites")) open = SITES;
        if (BuildConfig.DEBUG && i.hasExtra("form")) for (Team.Order o : team.orders()) if (o.state == Team.ASKING || i.hasExtra("next") && o.next != null) { form(o, i.hasExtra("next")); break; }
        i.removeExtra("form");
        if (BuildConfig.DEBUG) for (Writer w : Writer.ALL) if (i.hasExtra(w.id)) store.writerKey(w.id, i.getStringExtra(w.id));
        if (BuildConfig.DEBUG && i.hasExtra("goon")) { for (Team.Order o : team.orders()) if (!o.chapters.isEmpty()) { team.goOnWriting(o); break; } i.removeExtra("goon"); }
        if (BuildConfig.DEBUG && i.hasExtra("signout")) SignInActivity.signOut(store, () -> build(true));
        i.removeExtra("signin");
        i.removeExtra("order");
    }

    // ---- giving orders ----------------------------------------------------------------------

    private View composer() {
        LinearLayout both = new LinearLayout(this);
        both.setOrientation(LinearLayout.VERTICAL);
        both.setBackgroundColor(getColor(R.color.card));
        LinearLayout how = new LinearLayout(this);
        how.setPadding(px(14), px(10), px(14), 0);
        tone = small("", v -> pick("Tone of the report", Tone.NAMES, store.tone(), i -> { store.tone(i); options(); }));
        depth = small("", v -> pick("How deep", new String[]{"Quick answer", "Go deep", "Full book, up to 200 pages"}, store.depth(), i -> { store.depth(i); options(); }));
        how.addView(tone, share(0));
        how.addView(depth, share(8));
        both.addView(how);
        options();
        LinearLayout l = new LinearLayout(this);
        l.setGravity(Gravity.BOTTOM);
        l.setPadding(px(14), px(10), px(14), px(12));
        l.setBackgroundColor(getColor(R.color.card));
        box = new EditText(this);
        box.setHint("Give Aladin an order");
        box.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        box.setMaxLines(6);
        box.setTextSize(17);
        box.setTextColor(ink);
        box.setBackgroundResource(R.drawable.field);
        box.setPadding(px(14), px(13), px(14), px(13));
        l.addView(box, new LinearLayout.LayoutParams(0, -2, 1));
        ImageButton go = new ImageButton(this);
        go.setImageResource(R.drawable.ic_send);
        go.setBackgroundResource(R.drawable.btn);
        go.setContentDescription("Send the order");
        go.setOnClickListener(v -> give(box.getText().toString()));
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(px(52), px(52));
        p.leftMargin = px(10);
        l.addView(go, p);
        both.addView(l);
        return both;
    }

    private void options() {
        tone.setText("Tone: " + Tone.NAMES[store.tone()]);
        depth.setText(new String[]{"Quick", "Go deep", "Full book"}[store.depth()]);
    }

    private void pick(String title, String[] names, int now, java.util.function.IntConsumer then) {
        new AlertDialog.Builder(this).setTitle(title).setSingleChoiceItems(names, now, (d, i) -> { then.accept(i); d.dismiss(); }).show();
    }

    private void sounds() {
        pick("Sound of a finished order", Tone.SOUNDS, store.sound(), i -> {
            store.sound(i);
            int raw = Tone.raw(i == 0 ? 1 : i);
            if (raw != 0) { android.media.MediaPlayer p = android.media.MediaPlayer.create(this, raw); if (p != null) { p.setOnCompletionListener(android.media.MediaPlayer::release); p.start(); } }
        });
    }

    private void form(Team.Order o, boolean next) { startActivity(new Intent(this, FormActivity.class).putExtra("id", o.id).putExtra("next", next)); }
    private void open(Team.Order o) {
        if (o.state == Team.ASKING) { form(o, false); return; }
        if (o.report != null && o.state != Team.WORKING) startActivity(new Intent(this, ReportActivity.class).putExtra("id", o.id));
        else { open = o.id; build(true); }
    }

    private void give(String text) {
        if (text.trim().isEmpty()) return;
        if (new Store(this).apiKey().isEmpty()) {
            new AlertDialog.Builder(this).setMessage("Aladin needs your Gemini API key. Add it once in Ishara.").setPositiveButton("Open Ishara", (d, w) -> startActivity(new Intent(this, MainActivity.class))).setNegativeButton("Cancel", null).show();
            return;
        }
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 1);
        given = team.take(text).id;
        box.setText("");
        box.clearFocus();
        getSystemService(InputMethodManager.class).hideSoftInputFromWindow(box.getWindowToken(), 0);
        open = 0;
        build(true);
    }

    // ---- the page ---------------------------------------------------------------------------

    private void build(boolean fresh) {
        int at = scroll.getScrollY();
        boolean low = page.getHeight() - scroll.getHeight() - at < px(60);
        page.removeAllViews();
        if (open == SITES) { sites(); scroll.post(() -> scroll.scrollTo(0, fresh ? 0 : at)); return; }
        if (open == APPS) { apps(); scroll.post(() -> scroll.scrollTo(0, fresh ? 0 : at)); return; }
        Team.Order o = open == 0 ? null : team.order(open);
        if (o == null) { open = 0; list(); } else thread(o);
        scroll.post(() -> scroll.scrollTo(0, fresh ? 0 : open != 0 && low && at > 0 ? page.getHeight() : at));
    }

    private void list() {
        page.addView(text("Aladin's team", 32, ink, true));
        int busy = 0;
        for (Team.Order o : team.orders()) if (o.state == Team.WORKING) for (Team.Helper h : o.helpers) if (!h.over()) busy++;
        page.addView(text(busy == 0 ? "Ready for orders" : busy == 1 ? "1 helper at work" : busy + " helpers at work", 16, busy == 0 ? soft : good, false), below(2));
        LinearLayout more = new LinearLayout(this);
        more.addView(small("Apps", v -> { open = APPS; build(true); }), share(0));
        more.addView(small("Sign in", v -> { open = SITES; build(true); }), share(8));
        more.addView(small("Sound", v -> sounds()), share(8));
        page.addView(more, below(14));
        LinearLayout.LayoutParams qp = below(8);
        qp.height = px(48);
        StringBuilder in = new StringBuilder();
        for (Writer w : Writer.ALL) if (w.in(store)) in.append(in.length() == 0 ? "" : " and ").append(w.name);
        page.addView(small(in.length() == 0 ? "Add free writers: GLM 5.3, Qwen" : in + " in the team", v -> writers()), qp);
        if (team.orders().isEmpty()) {
            LinearLayout c = card();
            c.addView(text("Ask one simple, big thing. Aladin first asks what matters to you. Then his helpers study it in your apps and on websites at the same time, and you get a full report. After it he asks what to do next, such as tickets or a hotel, and gets it ready for you.", 16, ink, false));
            for (String t : TRY) {
                Button b = new Button(this);
                b.setText(t); b.setAllCaps(false); b.setTextSize(16); b.setTextColor(ink); b.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
                b.setBackgroundResource(R.drawable.chip); b.setPadding(px(14), px(12), px(14), px(12)); b.setStateListAnimator(null);
                b.setOnClickListener(v -> { box.setText(t); box.setSelection(t.length()); box.requestFocus(); });
                c.addView(b, below(10));
            }
            return;
        }
        for (Team.Order o : team.orders()) {
            LinearLayout c = card();
            c.setOnClickListener(v -> open(o));
            LinearLayout top = new LinearLayout(this);
            TextView t = text(o.title, 19, ink, true);
            t.setMaxLines(2); t.setEllipsize(TextUtils.TruncateAt.END);
            top.addView(t, new LinearLayout.LayoutParams(0, -2, 1));
            c.addView(top);
            c.addView(text(o.now() + "  ·  " + when(o.id), 14, o.state == Team.WORKING || o.state == Team.ASKING ? accent : o.state == Team.DONE ? good : soft, o.state != Team.STOPPED), below(2));
            if (o.state == Team.WORKING) for (Team.Helper h : o.helpers) c.addView(helper(h, false), below(12));
            else {
                if (!o.result.isEmpty()) { TextView r = text(o.report == null ? o.result : o.report.optString("headline") + "\n" + o.brief, 16, ink, false); r.setMaxLines(5); r.setEllipsize(TextUtils.TruncateAt.END); c.addView(r, below(10)); }
                if (!o.helpers.isEmpty()) {
                    StringBuilder n = new StringBuilder();
                    for (Team.Helper h : o.helpers) n.append(n.length() == 0 ? "" : ", ").append(h.name);
                    c.addView(text(n.toString(), 14, soft, false), below(8));
                }
            }
        }
    }

    /** A second AI, with the owner's own free key. */
    private void writers() {
        String[] l = new String[Writer.ALL.length];
        for (int i = 0; i < l.length; i++) l[i] = Writer.ALL[i].name + (Writer.ALL[i].in(store) ? ", in the team" : ", free key from " + Writer.ALL[i].at);
        new AlertDialog.Builder(this).setTitle("Free writers").setItems(l, (d, i) -> writer(Writer.ALL[i])).show();
    }

    private void writer(Writer who) {
        EditText x = new EditText(this);
        x.setHint("Paste the key here");
        x.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        android.widget.FrameLayout q = new android.widget.FrameLayout(this);
        q.setPadding(px(22), px(8), px(22), 0);
        q.addView(x);
        AlertDialog.Builder d = new AlertDialog.Builder(this).setTitle(who.name).setMessage(who.name + " writes parts of a book, so that your Gemini limit lasts longer. It runs at " + who.at + " with your own free key. It gets your order, your answers and the notes from websites, never your voice or your screen. A free service may keep what it gets, so leave private details out of the order.").setView(q)
                .setPositiveButton("Save", (a, w) -> {
                    String k = x.getText().toString().trim();
                    if (k.isEmpty()) return;
                    Toast.makeText(this, "Trying the key", Toast.LENGTH_SHORT).show();
                    new Thread(() -> {
                        String bad = who.check(store, k);
                        if (bad.isEmpty()) store.writerKey(who.id, k);
                        runOnUiThread(() -> { if (isFinishing()) return; if (bad.isEmpty()) Toast.makeText(this, who.name + " is in the team", Toast.LENGTH_LONG).show(); else new AlertDialog.Builder(this).setMessage(bad).setPositiveButton("OK", null).show(); if (visible) build(false); });
                    }).start();
                }).setNeutralButton("Get a free key", (a, w) -> { try { startActivity(new Intent(Intent.ACTION_VIEW, android.net.Uri.parse(who.keys))); } catch (android.content.ActivityNotFoundException e) { Toast.makeText(this, "No browser found", Toast.LENGTH_SHORT).show(); } });
        if (who.in(store)) d.setNegativeButton("Remove", (a, w) -> { store.writerKey(who.id, ""); build(false); }); else d.setNegativeButton("Cancel", null);
        d.show();
    }

    /** What Aladin has learned about the apps on this phone. */
    private void apps() {
        TextView back = text("‹  All orders", 16, accent, true);
        back.setPadding(0, px(6), px(20), px(10));
        back.setOnClickListener(v -> { open = 0; build(true); });
        page.addView(back, new LinearLayout.LayoutParams(-2, -2));
        page.addView(text("Apps Aladin knows", 26, ink, true));
        java.util.List<AppBook.App> l = team.book().all();
        page.addView(text(l.isEmpty() ? "He studies them with your first order, or when a new app comes." : "He picks from these. Tap one to leave it out or bring it back. Private apps are never here.", 16, soft, false), below(4));
        String kind = "";
        LinearLayout c = null;
        for (AppBook.App a : l) {
            if (!a.kind.equals(kind)) { kind = a.kind; c = card(); c.addView(text(kind.equals("ai") ? "AI" : kind.substring(0, 1).toUpperCase(Locale.ROOT) + kind.substring(1), 19, ink, true)); }
            LinearLayout r = new LinearLayout(this);
            r.setGravity(Gravity.CENTER_VERTICAL);
            android.widget.ImageView i = new android.widget.ImageView(this);
            try { i.setImageDrawable(getPackageManager().getApplicationIcon(a.pkg)); } catch (PackageManager.NameNotFoundException ignored) {}
            r.addView(i, new LinearLayout.LayoutParams(px(38), px(38)));
            LinearLayout w = new LinearLayout(this);
            w.setOrientation(LinearLayout.VERTICAL);
            w.addView(text(a.name + (a.off ? "  (left out)" : ""), 16, a.off ? soft : ink, true));
            w.addView(text(a.good + (a.worked > 0 ? "\nWorked " + a.worked + (a.worked == 1 ? " time" : " times") : "") + (a.failed > a.worked ? "\nOften failed" : ""), 14, soft, false));
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, -2, 1);
            p.leftMargin = px(12);
            r.addView(w, p);
            r.setAlpha(a.off ? 0.6f : 1);
            r.setOnClickListener(v -> { team.book().off(a.pkg, !a.off); build(false); });
            c.addView(r, below(14));
        }
    }

    /** Where the owner signs in once, so the hidden browsers see what he sees. */
    private void sites() {
        TextView back = text("‹  All orders", 16, accent, true);
        back.setPadding(0, px(6), px(20), px(10));
        back.setOnClickListener(v -> { open = 0; build(true); });
        page.addView(back, new LinearLayout.LayoutParams(-2, -2));
        page.addView(text("Sign in to sites", 26, ink, true));
        page.addView(text("Sign in once, and Aladin's helpers see your own prices and delivery there. They can look and search, but not order, pay or open your account pages.", 16, soft, false), below(4));

        LinearLayout f = card();
        boolean on = SignInActivity.autofill(this);
        f.addView(text(on ? "Autofill is on" : "Autofill is off", 19, on ? good : ink, true));
        f.addView(text(on ? "Tap a box on the sign-in page and your phone offers your saved details. If nothing comes, choose where they are saved, such as Google or Samsung Pass." : "Choose where your logins are saved, such as Google or Samsung Pass. Then your phone fills them in for you.", 16, soft, false), below(4));
        LinearLayout.LayoutParams fp = below(12);
        fp.height = px(48);
        f.addView(small("Choose autofill", v -> SignInActivity.chooseAutofill(this)), fp);

        java.util.Set<String> in = store.signedIn();
        LinearLayout c = card();
        java.util.Map<String, String> l = new java.util.LinkedHashMap<>();
        for (String[] k : Sites.KNOWN) l.put(k[1], k[0]);
        for (String s : in) l.putIfAbsent(s, s);
        boolean first = true;
        for (java.util.Map.Entry<String, String> e : l.entrySet()) {
            LinearLayout r = new LinearLayout(this);
            r.setGravity(Gravity.CENTER_VERTICAL);
            r.setMinimumHeight(px(52));
            r.addView(text(e.getValue(), 17, ink, true), new LinearLayout.LayoutParams(0, -2, 1));
            r.addView(text(in.contains(e.getKey()) ? "✓  Signed in" : "Sign in", 16, in.contains(e.getKey()) ? good : accent, true));
            r.setOnClickListener(v -> sign("https://www." + e.getKey()));
            c.addView(r, below(first ? 0 : 2));
            first = false;
        }
        LinearLayout.LayoutParams op = below(8);
        op.height = px(48);
        c.addView(small("Another site", v -> {
            EditText x = new EditText(this);
            x.setHint("example.com");
            x.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
            android.widget.FrameLayout q = new android.widget.FrameLayout(this);
            q.setPadding(px(22), px(8), px(22), 0);
            q.addView(x);
            new AlertDialog.Builder(this).setTitle("Which site?").setView(q).setPositiveButton("Open", (d, w) -> { String s = x.getText().toString().trim(); if (Sites.base(s).contains(".")) sign(s); else Toast.makeText(this, "Write it like example.com", Toast.LENGTH_LONG).show(); }).setNegativeButton("Cancel", null).show();
        }), op);
        if (!in.isEmpty()) {
            LinearLayout.LayoutParams p = below(16);
            p.height = px(48);
            page.addView(small("Sign out of all sites", v -> new AlertDialog.Builder(this).setMessage("Sign out of all sites in Aladin's browser? Your apps and Chrome stay signed in.").setPositiveButton("Sign out", (d, w) -> SignInActivity.signOut(store, () -> build(true))).setNegativeButton("Cancel", null).show()), p);
        }
    }

    private void sign(String url) { startActivity(new Intent(this, SignInActivity.class).putExtra("url", url)); }

    private void thread(Team.Order o) {
        TextView back = text("‹  All orders", 16, accent, true);
        back.setPadding(0, px(6), px(20), px(10));
        back.setOnClickListener(v -> { open = 0; build(true); });
        page.addView(back, new LinearLayout.LayoutParams(-2, -2));
        page.addView(text(o.title, 26, ink, true));
        page.addView(text(o.now(), 16, o.state == Team.DONE ? good : o.state == Team.WORKING ? accent : soft, true), below(2));

        if (!o.result.isEmpty()) {
            LinearLayout c = card();
            c.addView(who(Team.CHIEF, "chief of staff"));
            TextView r = text(o.result, 17, ink, false);
            r.setTextIsSelectable(true);
            r.setAutoLinkMask(0);
            Linkify.addLinks(r, Linkify.WEB_URLS);
            r.setLinkTextColor(accent);
            if (o.report != null) { r.setMaxLines(6); r.setEllipsize(TextUtils.TruncateAt.END); }
            c.addView(r, below(10));
            if (o.report != null) {
                Button see = small("See the report", v -> open(o));
                see.setBackgroundResource(R.drawable.btn); see.setTextColor(getColor(R.color.on_accent));
                LinearLayout.LayoutParams sp = below(12); sp.height = px(50);
                c.addView(see, sp);
            }
            LinearLayout b = new LinearLayout(this);
            b.addView(small("Copy", v -> { getSystemService(ClipboardManager.class).setPrimaryClip(ClipData.newPlainText(o.title, o.result)); Toast.makeText(this, "Copied", Toast.LENGTH_SHORT).show(); }), share(0));
            b.addView(small("Share", v -> startActivity(Intent.createChooser(new Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, o.result), null))), share(8));
            c.addView(b, below(14));
        }
        if (o.state == Team.ASKING || o.next != null && o.state != Team.WORKING) {
            Button q = small(o.state == Team.ASKING ? "Answer the questions" : "What should I do now?", v -> form(o, o.state != Team.ASKING));
            q.setBackgroundResource(R.drawable.btn); q.setTextColor(getColor(R.color.on_accent));
            LinearLayout.LayoutParams qp = below(14);
            qp.height = px(50);
            page.addView(q, qp);
        }
        if (!o.chapters.isEmpty() && o.written() < o.chapters.size() && o.state != Team.WORKING) {
            Button q = small("Write the missing chapters", v -> team.goOnWriting(o));
            LinearLayout.LayoutParams qp = below(14);
            qp.height = px(50);
            page.addView(q, qp);
        }
        LinearLayout b = new LinearLayout(this);
        if (o.state == Team.WORKING) b.addView(small("Stop", v -> team.stop(o)), share(0));
        else {
            if (o.state != Team.ASKING) b.addView(small("Again", v -> { open = team.again(o).id; build(true); }), share(0));
            b.addView(small("Delete", v -> { team.remove(o); open = 0; build(true); }), share(8));
        }
        page.addView(b, below(14));

        if (!o.helpers.isEmpty()) {
            LinearLayout c = card();
            c.addView(text("The team", 19, ink, true));
            for (Team.Helper h : o.helpers) c.addView(helper(h, true), below(14));
        }
        page.addView(text("Team chat", 19, ink, true), below(24));
        for (Team.Line l : o.chat) if (!(l.who.equals(Team.CHIEF) && l.text.equals(o.result))) page.addView(line(o, l), below(14));
    }

    private View line(Team.Order o, Team.Line l) {
        boolean me = l.who.equals("You");
        String work = l.who.equals(Team.CHIEF) ? "chief of staff" : "";
        for (Team.Helper h : o.helpers) if (h.name.equals(l.who)) work = h.work;
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.VERTICAL);
        if (!me) r.addView(who(l.who, work));
        TextView t = text((l.to.isEmpty() || l.to.equals("You") || me ? "" : "@" + l.to + "  ") + l.text, 16, me ? getColor(R.color.on_accent) : ink, false);
        t.setBackground(shape(me ? accent : getColor(R.color.card), 16));
        t.setPadding(px(14), px(10), px(14), px(11));
        if (l.text.length() > 420) {
            t.setMaxLines(7); t.setEllipsize(TextUtils.TruncateAt.END);
            t.setOnClickListener(v -> t.setMaxLines(t.getMaxLines() == 7 ? 400 : 7));
        }
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-2, -2);
        p.topMargin = px(me ? 0 : 6);
        if (me) { p.gravity = Gravity.END; p.leftMargin = px(40); } else { p.leftMargin = px(42); p.rightMargin = px(10); }
        r.addView(t, p);
        return r;
    }

    private View helper(Team.Helper h, boolean full) {
        LinearLayout r = new LinearLayout(this);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.addView(face(h.name, 38));
        LinearLayout w = new LinearLayout(this);
        w.setOrientation(LinearLayout.VERTICAL);
        w.addView(text(h.title() + (h.app.isEmpty() ? "" : " in " + h.app), 16, ink, true));
        String now = h.state == Team.DONE ? "✓  handed in" : h.now.isEmpty() ? "waiting" : h.now;
        TextView n = text(now, 14, h.state == Team.DONE ? good : soft, false);
        n.setSingleLine(!full); n.setEllipsize(TextUtils.TruncateAt.END);
        w.addView(n);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, -2, 1);
        p.leftMargin = px(12);
        r.addView(w, p);
        return r;
    }

    private View who(String name, String work) {
        LinearLayout r = new LinearLayout(this);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.addView(face(name, 32));
        TextView t = text(work.isEmpty() ? name : name + " · " + work, 14, soft, true);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, -2, 1);
        p.leftMargin = px(10);
        r.addView(t, p);
        return r;
    }

    private View face(String name, int size) {
        boolean chief = name.equals(Team.CHIEF);
        TextView t = text(name.substring(0, 1), size > 34 ? 17 : 15, chief ? GOLD_INK : 0xFFFFFFFF, true);
        t.setGravity(Gravity.CENTER);
        t.setBackground(shape(chief ? GOLD : COLORS[Math.floorMod(name.hashCode(), COLORS.length)], size / 2f));
        t.setLayoutParams(new LinearLayout.LayoutParams(px(size), px(size)));
        t.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        return t;
    }

    // ---- small parts ------------------------------------------------------------------------

    private static String when(long at) {
        String day = new SimpleDateFormat("d MMM", Locale.ENGLISH).format(new Date(at));
        boolean today = day.equals(new SimpleDateFormat("d MMM", Locale.ENGLISH).format(new Date()));
        return (today ? "" : day + ", ") + new SimpleDateFormat("h:mm a", Locale.ENGLISH).format(new Date(at));
    }
    private GradientDrawable shape(int color, float radius) { GradientDrawable d = new GradientDrawable(); d.setColor(color); d.setCornerRadius(px(radius)); return d; }
    private int px(float v) { return Math.round(v * getResources().getDisplayMetrics().density); }

    private TextView text(String s, int sp, int color, boolean strong) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        t.setLineSpacing(0, 1.12f);
        if (strong) t.setTypeface(android.graphics.Typeface.create("sans-serif-medium", 0));
        return t;
    }
    private LinearLayout.LayoutParams below(int top) { LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, -2); p.topMargin = px(top); return p; }
    private LinearLayout.LayoutParams share(int left) { LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, px(48), 1); p.leftMargin = px(left); return p; }
    private LinearLayout card() {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setBackgroundResource(R.drawable.card);
        c.setPadding(px(18), px(16), px(18), px(18));
        page.addView(c, below(16));
        return c;
    }
    private Button small(String s, View.OnClickListener go) {
        Button b = new Button(this);
        b.setText(s); b.setAllCaps(false); b.setTextSize(16); b.setTextColor(ink); b.setBackgroundResource(R.drawable.chip); b.setStateListAnimator(null); b.setMinHeight(0); b.setMinimumHeight(0);
        b.setOnClickListener(go);
        return b;
    }
}
