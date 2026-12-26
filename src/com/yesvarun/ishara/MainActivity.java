package com.yesvarun.ishara;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.net.Uri;
import android.os.Bundle;
import android.provider.Settings;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** Setup in three steps, then a few settings. */
@SuppressLint({"SetTextI18n", "UseSwitchCompatOrMaterialCode"})
public final class MainActivity extends Activity {
    private Store store;
    private LinearLayout page;
    private int ink, soft, accent;
    private TextView state;
    private final Runnable tick = this::showState;

    /** Up and running, or not: refreshed every second while this page is open. */
    private void showState() {
        IsharaService s = IsharaService.live;
        String t = s == null ? "Off. Finish the set up below." : s.state();
        state.setText("●  " + t);
        state.setTextColor(s == null ? soft : getColor(R.color.good));
        state.removeCallbacks(tick);
        state.postDelayed(tick, 1000);
    }

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        store = new Store(this);
        ink = getColor(R.color.ink);
        soft = getColor(R.color.soft);
        accent = getColor(R.color.accent);
        ScrollView sv = new ScrollView(this);
        sv.setFitsSystemWindows(true);
        page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(px(18), px(18), px(18), px(28));
        sv.addView(page);
        setContentView(sv);
        debugHooks(getIntent());
    }

    @Override protected void onNewIntent(Intent i) { super.onNewIntent(i); debugHooks(i); }
    @Override protected void onResume() { super.onResume(); build(); }
    @Override protected void onPause() { state.removeCallbacks(tick); super.onPause(); }
    @Override public void onRequestPermissionsResult(int c, String[] p, int[] r) { build(); }

    /** Lets the automatic tests set a key and a mock server. Compiled out of the release build. */
    private void debugHooks(Intent i) {
        if (!BuildConfig.DEBUG || i == null) return;
        if (i.hasExtra("url")) store.debugUrl(i.getStringExtra("url"));
        if (i.hasExtra("key")) store.saveApiKey(i.getStringExtra("key"));
        if (i.hasExtra("paid")) store.paid(i.getBooleanExtra("paid", false));
        if (i.hasExtra("ask_more")) store.askMore(i.getBooleanExtra("ask_more", false));
        if (i.hasExtra("private")) store.setPrivate(i.getStringExtra("private"), true);
        if (i.hasExtra("cmd") && IsharaService.live != null) {
            if (!i.hasExtra("stay")) moveTaskToBack(true);
            String cmd = i.getStringExtra("cmd");
            page.postDelayed(() -> IsharaService.live.say(cmd), 500);
        }
    }

    private boolean hasKey() { return !store.apiKey().isEmpty(); }
    private boolean hasMic() { return checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED; }
    private boolean isOn() { return IsharaService.live != null; }

    private void build() {
        page.removeAllViews();
        TextView name = text("Ishara", 32, ink, true);
        page.addView(name);
        page.addView(text("Version " + BuildConfig.VERSION_NAME + " (build " + BuildConfig.VERSION_CODE + ")", 16, accent, true), below(2));
        state = text("", 16, soft, false);
        page.addView(state, below(2));
        showState();

        boolean ready = hasKey() && hasMic() && isOn();
        if (!ready) {
            LinearLayout c = card();
            c.addView(text("Set up", 19, ink, true));
            step(c, 1, "Gemini API key", hasKey(), "Free from Google AI Studio. Stays encrypted on this phone.", "Add key", v -> keyDialog());
            step(c, 2, "Microphone", hasMic(), "Open only while you are talking with Ishara.", "Allow", v -> askMic());
            step(c, 3, "Control the phone", isOn(), "In Accessibility, open Ishara and turn it on.", "Turn on", v -> howToEnable());
        } else {
            LinearLayout c = card();
            c.addView(text("Ready", 19, getColor(R.color.good), true));
            c.addView(text("Tap the blue button once. From then on it hears you all the time, also while it works, so just say what to change. Tap it again to stop. Hold it to come back here.", 15, soft, false), below(4));
            EditText in = field("Or type a task here", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
            in.setImeOptions(EditorInfo.IME_ACTION_GO);
            c.addView(in, height(14, 52));
            Button go = primary("Do it");
            c.addView(go, height(10, 52));
            Runnable run = () -> {
                String t = in.getText().toString().trim();
                if (t.isEmpty() || !isOn()) return;
                in.setText("");
                moveTaskToBack(true);
                IsharaService.live.say(t);
            };
            go.setOnClickListener(v -> run.run());
            in.setOnEditorActionListener((v, a, e) -> { run.run(); return true; });

            LinearLayout t = card();
            t.addView(text("Try saying", 19, ink, true));
            for (String s : new String[]{"ਸਤਿੰਦਰ ਸਰਤਾਜ ਦਾ ਕੋਈ ਵਧੀਆ ਗਾਣਾ ਲਾ ਦੇ", "अब अगला वाला चलाओ, आवाज़ थोड़ी कम",
                    "What is on my screen right now?", "Find me a good dhaba on the way to Bathinda and give me options"})
                t.addView(text("“" + s + "”", 16, soft, false), below(10));
        }

        if (!store.problem().isEmpty()) {
            LinearLayout pr = card();
            pr.addView(text("Last answer from Google when it refused", 19, ink, true));
            TextView pt = text(store.problem(), 15, soft, false);
            pt.setTextIsSelectable(true);
            pr.addView(pt, below(4));
            row(pr, "Clear", "", v -> { store.clearProblem(); build(); });
        }

        LinearLayout set = card();
        set.addView(text("Settings", 19, ink, true));
        row(set, "Gemini model", modelName(), v -> modelDialog());
        row(set, "Private apps", "Never read or touched", v -> appsDialog());
        toggle(set, "Live screen video", store.video(), store::video);
        set.addView(text("Off uses less data. Ishara then reads the text on screen instead.", 14, soft, false));
        toggle(set, "Think deeper", store.deep(), store::deep);
        set.addView(text("Better at long jobs, a little slower to act.", 14, soft, false));
        toggle(set, "Also ask before sending or deleting", store.askMore(), store::askMore);
        set.addView(text("Paying and buying always need your Yes.", 14, soft, false));
        row(set, "Talking over Ishara", new String[]{"Easy", "Normal", "Hard"}[store.cutIn()], v -> new AlertDialog.Builder(this)
                .setTitle("Talking over Ishara").setSingleChoiceItems(new String[]{"Easy: hears a quiet voice", "Normal", "Hard: if it interrupts itself"},
                        store.cutIn(), (d, i) -> { store.cutIn(i); d.dismiss(); build(); }).show());
        toggle(set, "Lower songs and videos while listening", store.quietOthers(), store::quietOthers);
        toggle(set, "Words along the bottom edge", store.captions(), store::captions);
        toggle(set, "Floating button", store.bubble(), on -> { store.bubble(on); if (isOn()) IsharaService.live.bubbleSetting(); });
        set.addView(text("When off, use the Ishara tile in Quick Settings. It still shows while listening.", 14, soft, false));
        if (hasKey()) row(set, "Change API key", store.keyTail(), v -> keyDialog());
        toggle(set, "My key has billing", store.paid(), store::paid);
        set.addView(text("Only for a paid key: Google Search inside Gemini, sharper video, longer memory. Free keys are refused if this is on.", 14, soft, false));

        int[] u = store.usage();
        LinearLayout use = card();
        use.addView(text("Used today", 19, ink, true));
        use.addView(text(u[0] / 60 + " min live, " + thousands(u[1]) + " tokens sent, " + thousands(u[2]) + " received", 16, soft, false), below(4));

        LinearLayout safe = card();
        safe.addView(text("What Gemini hears and sees", 19, ink, true));
        safe.addView(text("From the first tap on the blue button until the second, everything the microphone picks up and the live picture of your "
                + "screen go to Google with your key. That includes other people talking nearby. With a free key, Google may use it to improve its "
                + "products. With a paid key it does not. After the second tap nothing is sent.\n\n"
                + "Private apps show as a black screen. Ishara acts without asking, except for money. It can make mistakes, so watch what it sends.",
                15, soft, false), below(4));
    }

    private String modelName() {
        String m = store.model();
        return m.equals(Store.FREE) ? "4 Live" : m.equals(Store.BEST) ? "Live 1" : m;
    }

    private static String thousands(int n) { return String.format(java.util.Locale.ENGLISH, "%,d", n); }

    private void askMic() {
        if (!hasMic()) requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, 1);
    }

    private void howToEnable() {
        new AlertDialog.Builder(this).setTitle("Turn on Ishara")
                .setMessage("1. Tap Open Accessibility.\n2. Open Installed apps, then Ishara, and turn it on.\n\n"
                        + "Is the switch greyed out? Android does this for apps from outside the Play Store. Tap App info, then the three "
                        + "dots at the top right, then Allow restricted settings. After that, come back and turn it on.")
                .setPositiveButton("Open Accessibility", (d, w) -> startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)))
                .setNegativeButton("App info", (d, w) -> startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.parse("package:" + getPackageName()))))
                .show();
    }

    private void keyDialog() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(px(24), px(8), px(24), 0);
        EditText in = field("Paste the key", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        box.addView(in, height(8, 52));
        AlertDialog d = new AlertDialog.Builder(this).setTitle("Gemini API key").setView(box)
                .setPositiveButton("Save", null)
                .setNeutralButton("Get a key", (x, w) -> startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse("https://aistudio.google.com/apikey"))))
                .setNegativeButton("Cancel", null).create();
        d.getWindow().setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE);
        d.show();
        d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String k = in.getText().toString().trim();
            if (k.isEmpty()) return;
            v.setEnabled(false);
            new Thread(() -> {
                Gemini.Problem bad = null;
                try { Gemini.checkKey(store, k); } catch (Gemini.Problem p) { bad = p; }
                Gemini.Problem fail = bad;
                runOnUiThread(() -> {
                    if (isDestroyed()) return;
                    v.setEnabled(true);
                    // Offline, or a busy server, says nothing about the key. Only a refusal does.
                    if (fail != null && (fail.code == 400 || fail.code == 401 || fail.code == 403)) { toast(fail.getMessage()); return; }
                    if (!store.saveApiKey(k)) { toast("The key could not be saved."); return; }
                    store.clearProblem();
                    toast(fail == null ? "Google knows this key. Tap the blue button to start." : "Saved, but not checked: " + fail.getMessage());
                    d.dismiss();
                    build();
                });
            }).start();
        });
    }

    private void modelDialog() {
        String[] names = {"Gemini 4 Live (works with a free key)", "Gemini Live 1 (newest, may need a paid key)", "Other…"};
        int now = store.model().equals(Store.FREE) ? 0 : store.model().equals(Store.BEST) ? 1 : 2;
        new AlertDialog.Builder(this).setTitle("Gemini model").setSingleChoiceItems(names, now, (d, i) -> {
            d.dismiss();
            if (i < 2) { store.model(i == 0 ? Store.FREE : Store.BEST); build(); return; }
            LinearLayout box = new LinearLayout(this);
            box.setPadding(px(24), px(8), px(24), 0);
            EditText in = field("gemini-…", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
            in.setText(store.model());
            box.addView(in, height(8, 52));
            new AlertDialog.Builder(this).setTitle("Model code").setView(box).setPositiveButton("Save", (x, w) -> {
                String m = in.getText().toString().trim();
                if (m.matches("[A-Za-z0-9._-]+")) { store.model(m); build(); }
            }).setNegativeButton("Cancel", null).show();
        }).show();
    }

    private void appsDialog() {
        PackageManager pm = getPackageManager();
        TreeMap<String, String> apps = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        for (ResolveInfo r : pm.queryIntentActivities(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)) {
            String pkg = r.activityInfo.packageName, l = r.loadLabel(pm).toString();
            if (pkg.equals(getPackageName())) continue;
            apps.put(apps.containsKey(l) && !pkg.equals(apps.get(l)) ? l + " (" + pkg + ")" : l, pkg);
        }
        // Private ones first, so they are easy to check.
        Map<String, Boolean> state = new LinkedHashMap<>();
        for (int pass = 0; pass < 2; pass++)
            for (Map.Entry<String, String> e : apps.entrySet())
                if (store.isPrivate(e.getValue(), e.getKey()) == (pass == 0)) state.put(e.getKey(), pass == 0);
        List<String> names = new ArrayList<>(state.keySet());
        boolean[] on = new boolean[names.size()];
        for (int i = 0; i < on.length; i++) on[i] = Boolean.TRUE.equals(state.get(names.get(i)));
        new AlertDialog.Builder(this).setTitle("Private apps")
                .setMultiChoiceItems(names.toArray(new String[0]), on, (d, i, c) -> store.setPrivate(apps.get(names.get(i)), c))
                .setPositiveButton("Done", null).show();
    }

    // ---- small view helpers ----------------------------------------------------------------

    private int px(float v) { return Math.round(v * getResources().getDisplayMetrics().density); }
    private void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_LONG).show(); }

    private TextView text(String s, int sp, int color, boolean strong) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        t.setLineSpacing(0, 1.12f);
        if (strong) t.setTypeface(android.graphics.Typeface.create("sans-serif-medium", 0));
        return t;
    }

    private LinearLayout.LayoutParams below(int top) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, -2);
        p.topMargin = px(top);
        return p;
    }

    private LinearLayout.LayoutParams height(int top, int h) {
        LinearLayout.LayoutParams p = below(top);
        p.height = px(h);
        return p;
    }

    private LinearLayout card() {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setBackgroundResource(R.drawable.card);
        c.setPadding(px(18), px(18), px(18), px(18));
        page.addView(c, below(16));
        return c;
    }

    private Button primary(String s) {
        Button b = new Button(this);
        b.setText(s);
        b.setAllCaps(false);
        b.setTextSize(16);
        b.setTextColor(getColor(R.color.on_accent));
        b.setBackgroundResource(R.drawable.btn);
        b.setStateListAnimator(null);
        return b;
    }

    private EditText field(String hint, int type) {
        EditText e = new EditText(this);
        e.setHint(hint);
        e.setInputType(type);
        e.setTextSize(16);
        e.setTextColor(ink);
        e.setBackgroundResource(R.drawable.field);
        e.setPadding(px(14), 0, px(14), 0);
        e.setSingleLine(true);
        e.setLayoutParams(new ViewGroup.LayoutParams(-1, -2));
        return e;
    }

    private void step(LinearLayout c, int n, String title, boolean done, String why, String action, View.OnClickListener go) {
        LinearLayout r = new LinearLayout(this);
        r.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout words = new LinearLayout(this);
        words.setOrientation(LinearLayout.VERTICAL);
        words.addView(text((done ? "✓  " : n + ".  ") + title, 17, done ? getColor(R.color.good) : ink, true));
        if (!done) words.addView(text(why, 14, soft, false));
        r.addView(words, new LinearLayout.LayoutParams(0, -2, 1));
        if (!done) {
            Button b = primary(action);
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(px(100), px(48));
            p.leftMargin = px(12);
            r.addView(b, p);
            b.setOnClickListener(go);
        }
        c.addView(r, below(16));
    }

    private void row(LinearLayout c, String title, String value, View.OnClickListener go) {
        LinearLayout r = new LinearLayout(this);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setMinimumHeight(px(52));
        r.addView(text(title, 16, ink, false), new LinearLayout.LayoutParams(0, -2, 1));
        TextView v = text(value.isEmpty() ? "›" : value + "  ›", 15, accent, false);
        v.setGravity(Gravity.END);
        r.addView(v);
        r.setOnClickListener(go);
        c.addView(r);
    }

    private interface Flag { void set(boolean on); }

    private void toggle(LinearLayout c, String title, boolean on, Flag f) {
        Switch s = new Switch(this);
        s.setText(title);
        s.setTextSize(16);
        s.setTextColor(ink);
        s.setChecked(on);
        s.setMinHeight(px(52));
        s.setOnCheckedChangeListener((b, v) -> f.set(v));
        c.addView(s, new LinearLayout.LayoutParams(-1, -2));
    }
}
