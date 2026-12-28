package com.yesvarun.ishara;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.DatePickerDialog;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Locale;

/** Aladin's questions: before an order what exactly is wanted, and after the report what should be done now. */
@SuppressLint("SetTextI18n")
public final class FormActivity extends Activity {
    private Team team;
    private Team.Order order;
    private JSONObject form, draft;
    private boolean next;
    private LinearLayout page;
    private int ink, soft, accent;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        team = Team.get(this);
        order = team.order(getIntent().getLongExtra("id", 0));
        next = getIntent().getBooleanExtra("next", false);
        form = order == null ? null : next ? order.next : order.form;
        if (form == null || !next && order.state != Team.ASKING) { finish(); return; }
        draft = next ? order.nextDraft : order.draft;                      // what is ticked stays when he looks at something else in between
        ink = getColor(R.color.ink); soft = getColor(R.color.soft); accent = getColor(R.color.accent);
        LinearLayout all = new LinearLayout(this);
        all.setOrientation(LinearLayout.VERTICAL);
        all.setFitsSystemWindows(true);
        ScrollView s = new ScrollView(this);
        s.setVerticalScrollBarEnabled(false);
        page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(px(18), px(18), px(18), px(24));
        s.addView(page);
        all.addView(s, new LinearLayout.LayoutParams(-1, 0, 1));

        page.addView(text(next ? "What should I do now?" : order.title, 28, ink, true));
        String intro = form.optString("intro");
        if (!intro.isEmpty()) page.addView(text(intro, 16, soft, false), below(6));
        JSONArray todo = form.optJSONArray("todo"), q = form.optJSONArray("questions");
        for (int i = 0; todo != null && i < todo.length(); i++) if (todo.optJSONObject(i) != null) todo(i, todo.optJSONObject(i));
        if (next && q != null && q.length() > 0) page.addView(text("A few details", 20, ink, true), below(26));
        for (int i = 0; q != null && i < q.length(); i++) if (q.optJSONObject(i) != null) question(i, q.optJSONObject(i));
        LinearLayout c = card();
        c.addView(text(next ? "Anything else to do?" : "Anything else I should know?", 17, ink, true));
        c.addView(box("free", "Write it in your own words", InputType.TYPE_TEXT_FLAG_MULTI_LINE | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES), below(10));

        LinearLayout bar = new LinearLayout(this);
        bar.setPadding(px(14), px(10), px(14), px(12));
        bar.setBackgroundColor(getColor(R.color.card));
        Button no = button(next ? "Not now" : "Skip", R.drawable.chip, R.color.ink), yes = button(next ? "Go ahead" : "Start the work", R.drawable.btn, R.color.on_accent);
        no.setOnClickListener(v -> { if (!next) { team.answer(order, ""); show(order.id); } finish(); });
        yes.setOnClickListener(v -> go());
        bar.addView(no, new LinearLayout.LayoutParams(0, px(50), 1));
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, px(50), 2);
        p.leftMargin = px(8);
        bar.addView(yes, p);
        all.addView(bar);
        setContentView(all);
        if (BuildConfig.DEBUG) yes.postDelayed(() -> { spot("GO", yes); if (first != null) spot("PICK", first); }, 1200);
    }
    private View first;
    private void spot(String n, View v) { int[] a = new int[2]; v.getLocationOnScreen(a); Log.i("IsharaAt", n + " " + (a[0] + v.getWidth() / 2) + " " + (a[1] + v.getHeight() / 2)); }

    private void show(long id) { startActivity(new Intent(this, TeamActivity.class).putExtra("id", id).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP)); }

    private void go() {
        String all = answers();
        if (next && all.isEmpty()) { Toast.makeText(this, "Pick what I should do", Toast.LENGTH_SHORT).show(); return; }
        if (next) show(team.goOn(order, all).id); else { team.answer(order, all); show(order.id); }
        finish();
    }

    /** Everything that was chosen, as plain lines. */
    private String answers() {
        StringBuilder b = new StringBuilder();
        JSONArray todo = form.optJSONArray("todo"), q = form.optJSONArray("questions");
        for (int i = 0; todo != null && i < todo.length(); i++) if (draft.optBoolean("t" + i)) {
            JSONObject x = todo.optJSONObject(i);
            b.append("\nDO: ").append(x.optString("title")).append(". ").append(x.optString("text")).append(x.optString("link").isEmpty() ? "" : " Page: " + x.optString("link")).append(x.optString("app").isEmpty() ? "" : " App: " + x.optString("app"));
        }
        for (int i = 0; q != null && i < q.length(); i++) {
            JSONArray o = q.optJSONObject(i).optJSONArray("options");
            StringBuilder a = new StringBuilder();
            for (int k = 0; o != null && k < o.length(); k++) if (draft.optBoolean("q" + i + "." + k)) a.append(a.length() == 0 ? "" : ", ").append(o.optString(k));
            String w = draft.optString("q" + i).trim();
            if (!w.isEmpty()) a.append(a.length() == 0 ? "" : ", ").append(w);
            if (a.length() > 0) b.append("\n- ").append(q.optJSONObject(i).optString("ask")).append(" ").append(a);
        }
        String f = draft.optString("free").trim();
        if (!f.isEmpty()) b.append("\n- Also: ").append(f);
        return b.toString().trim();
    }

    // ---- the parts --------------------------------------------------------------------------

    private void put(String k, Object v) { try { draft.put(k, v); } catch (JSONException ignored) {} }

    private void todo(int i, JSONObject x) {
        LinearLayout c = card();
        TextView t = text("", 18, ink, true);
        Runnable look = () -> { boolean on = draft.optBoolean("t" + i); t.setText((on ? "☑  " : "☐  ") + x.optString("title")); t.setTextColor(on ? accent : ink); t.setContentDescription(x.optString("title") + (on ? ", chosen" : ", not chosen")); };
        look.run();
        c.addView(t);
        if (!x.optString("text").isEmpty()) c.addView(text(x.optString("text"), 16, soft, false), below(6));
        c.setOnClickListener(v -> { put("t" + i, !draft.optBoolean("t" + i)); look.run(); });
        if (first == null) first = t;
        String u = Team.address(order, x.optString("link"));
        if (x.optString("link").matches("\\[?S\\d{1,3}]?") && u.startsWith("http")) {
            Button o = button("Open it myself", R.drawable.chip, R.color.accent);
            o.setOnClickListener(v -> { try { startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(u))); } catch (android.content.ActivityNotFoundException e) { Toast.makeText(this, "No browser found", Toast.LENGTH_SHORT).show(); } });
            LinearLayout.LayoutParams p = below(12);
            p.height = px(46);
            c.addView(o, p);
        }
    }

    private void question(int i, JSONObject x) {
        LinearLayout c = card();
        c.addView(text(x.optString("ask"), 17, ink, true));
        if (!x.optString("why").isEmpty()) c.addView(text(x.optString("why"), 14, soft, false), below(2));
        String type = x.optString("type", "one");
        JSONArray o = x.optJSONArray("options");
        int n = o == null ? 0 : o.length();
        Button[] all = new Button[n];
        Runnable look = () -> { for (int k = 0; k < n; k++) { boolean on = draft.optBoolean("q" + i + "." + k); all[k].setBackgroundResource(on ? R.drawable.btn : R.drawable.chip); all[k].setTextColor(getColor(on ? R.color.on_accent : R.color.ink)); all[k].setSelected(on); } };
        if (type.equals("many") && n > 0) c.addView(text("You can pick several", 14, soft, false), below(2));
        for (int k = 0; k < n; k++) {
            int me = k;
            Button b = button(o.optString(k), R.drawable.chip, R.color.ink);
            b.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
            b.setPadding(px(14), px(11), px(14), px(11));
            b.setMinHeight(px(46)); b.setMinimumHeight(px(46));
            b.setOnClickListener(v -> {
                boolean on = !draft.optBoolean("q" + i + "." + me);
                if (!type.equals("many")) for (int m = 0; m < n; m++) draft.remove("q" + i + "." + m);
                put("q" + i + "." + me, on);
                look.run();
            });
            all[k] = b;
            c.addView(b, below(8));
            if (first == null) first = b;
        }
        look.run();
        if (type.equals("date")) {
            Button b = button(draft.optString("q" + i).isEmpty() ? "Choose the date" : draft.optString("q" + i), R.drawable.chip, R.color.accent);
            b.setOnClickListener(v -> {
                Calendar now = Calendar.getInstance();
                DatePickerDialog d = new DatePickerDialog(this, (w, y, m, day) -> { Calendar e = Calendar.getInstance(); e.set(y, m, day); String s = new SimpleDateFormat("EEEE d MMMM yyyy", Locale.ENGLISH).format(e.getTime()); put("q" + i, s); b.setText(s); }, now.get(Calendar.YEAR), now.get(Calendar.MONTH), now.get(Calendar.DAY_OF_MONTH));
                d.getDatePicker().setMinDate(System.currentTimeMillis() - 1000);
                d.show();
            });
            LinearLayout.LayoutParams p = below(10);
            p.height = px(48);
            c.addView(b, p);
        } else c.addView(box("q" + i, n == 0 ? "Your answer" : "Something else", type.equals("number") ? InputType.TYPE_CLASS_NUMBER : InputType.TYPE_TEXT_FLAG_CAP_SENTENCES), below(10));
    }

    private EditText box(String key, String hint, int kind) {
        EditText e = new EditText(this);
        e.setHint(hint);
        e.setInputType(kind == InputType.TYPE_CLASS_NUMBER ? kind : InputType.TYPE_CLASS_TEXT | kind);
        e.setText(draft.optString(key));
        e.setTextSize(16); e.setTextColor(ink); e.setBackgroundResource(R.drawable.field); e.setPadding(px(14), px(11), px(14), px(11));
        e.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void afterTextChanged(Editable s) { put(key, s.toString()); }
        });
        return e;
    }

    private int px(float v) { return Math.round(v * getResources().getDisplayMetrics().density); }
    private TextView text(String s, int sp, int color, boolean strong) {
        TextView t = new TextView(this);
        t.setText(s); t.setTextSize(sp); t.setTextColor(color); t.setLineSpacing(0, 1.12f);
        if (strong) t.setTypeface(android.graphics.Typeface.create("sans-serif-medium", 0));
        return t;
    }
    private Button button(String s, int back, int color) {
        Button b = new Button(this);
        b.setText(s); b.setAllCaps(false); b.setTextSize(16); b.setTextColor(getColor(color)); b.setBackgroundResource(back); b.setStateListAnimator(null);
        return b;
    }
    private LinearLayout.LayoutParams below(int top) { LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, -2); p.topMargin = px(top); return p; }
    private LinearLayout card() {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setBackgroundResource(R.drawable.card);
        c.setPadding(px(18), px(16), px(18), px(18));
        page.addView(c, below(14));
        return c;
    }
}
