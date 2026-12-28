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
    private static final String[] TRY = {"5 ਕਿਲੋ ਆਟੇ ਦਾ ਰੇਟ ਤਿੰਨ ਥਾਵਾਂ ਤੋਂ ਪਤਾ ਕਰੋ", "Plan a one-day trip from Rampura Phul to Amritsar by car", "Today's Punjab news, and the weather for tomorrow, in Punjabi"};

    private Team team;
    private LinearLayout page;
    private ScrollView scroll;
    private EditText box;
    private int ink, soft, accent, good;
    private long open;
    private boolean queued, visible;
    private final Runnable changed = () -> {
        if (queued || !visible) return;
        queued = true;
        page.postDelayed(() -> { queued = false; if (visible) build(false); }, 250);
    };

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        team = Team.get(this);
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
        if (BuildConfig.DEBUG && i.hasExtra("order")) { open = team.take(i.getStringExtra("order")).id; if (i.hasExtra("list")) open = 0; }
        if (BuildConfig.DEBUG && i.hasExtra("list")) open = 0;
        i.removeExtra("order");
    }

    // ---- giving orders ----------------------------------------------------------------------

    private View composer() {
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
        return l;
    }

    private void give(String text) {
        if (text.trim().isEmpty()) return;
        if (new Store(this).apiKey().isEmpty()) {
            new AlertDialog.Builder(this).setMessage("Aladin needs your Gemini API key. Add it once in Ishara.").setPositiveButton("Open Ishara", (d, w) -> startActivity(new Intent(this, MainActivity.class))).setNegativeButton("Cancel", null).show();
            return;
        }
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 1);
        team.take(text);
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
        Team.Order o = open == 0 ? null : team.order(open);
        if (o == null) { open = 0; list(); } else thread(o);
        scroll.post(() -> scroll.scrollTo(0, fresh ? 0 : open != 0 && low && at > 0 ? page.getHeight() : at));
    }

    private void list() {
        page.addView(text("Aladin's team", 32, ink, true));
        int busy = 0;
        for (Team.Order o : team.orders()) if (o.state == Team.WORKING) for (Team.Helper h : o.helpers) if (!h.over()) busy++;
        page.addView(text(busy == 0 ? "Ready for orders" : busy == 1 ? "1 helper at work" : busy + " helpers at work", 16, busy == 0 ? soft : good, false), below(2));
        if (team.orders().isEmpty()) {
            LinearLayout c = card();
            c.addView(text("Say what you want done. Aladin splits it, his helpers work at the same time, and you get a message when it is ready. You can give several orders.", 16, ink, false));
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
            c.setOnClickListener(v -> { open = o.id; build(true); });
            LinearLayout top = new LinearLayout(this);
            TextView t = text(o.title, 19, ink, true);
            t.setMaxLines(2); t.setEllipsize(TextUtils.TruncateAt.END);
            top.addView(t, new LinearLayout.LayoutParams(0, -2, 1));
            c.addView(top);
            c.addView(text(o.now() + "  ·  " + when(o.id), 14, o.state == Team.WORKING ? accent : o.state == Team.DONE ? good : soft, o.state != Team.STOPPED), below(2));
            if (o.state == Team.WORKING) for (Team.Helper h : o.helpers) c.addView(helper(h, false), below(12));
            else {
                if (!o.result.isEmpty()) { TextView r = text(o.result, 16, ink, false); r.setMaxLines(5); r.setEllipsize(TextUtils.TruncateAt.END); c.addView(r, below(10)); }
                if (!o.helpers.isEmpty()) {
                    StringBuilder n = new StringBuilder();
                    for (Team.Helper h : o.helpers) n.append(n.length() == 0 ? "" : ", ").append(h.name);
                    c.addView(text(n.toString(), 14, soft, false), below(8));
                }
            }
        }
    }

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
            c.addView(r, below(10));
            LinearLayout b = new LinearLayout(this);
            b.addView(small("Copy", v -> { getSystemService(ClipboardManager.class).setPrimaryClip(ClipData.newPlainText(o.title, o.result)); Toast.makeText(this, "Copied", Toast.LENGTH_SHORT).show(); }), share(0));
            b.addView(small("Share", v -> startActivity(Intent.createChooser(new Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, o.result), null))), share(8));
            c.addView(b, below(14));
        }
        LinearLayout b = new LinearLayout(this);
        if (o.state == Team.WORKING) b.addView(small("Stop", v -> team.stop(o)), share(0));
        else {
            b.addView(small("Again", v -> { open = team.take(o.text).id; build(true); }), share(0));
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
        w.addView(text(h.title(), 16, ink, true));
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
