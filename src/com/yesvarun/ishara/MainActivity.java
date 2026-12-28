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
import android.text.TextUtils;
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
import java.util.function.IntConsumer;

/** Start and stop, the language, the owner's usual requests, and everything that can be set. */
@SuppressLint({"SetTextI18n", "UseSwitchCompatOrMaterialCode"})
public final class MainActivity extends Activity {
    private static final String[] LANGUAGES = {"Auto", "ਪੰਜਾਬੀ", "हिन्दी", "English"};

    private Store store;
    private Memory memory;
    private LinearLayout page;
    private int ink, soft, accent, good;
    private TextView state;
    private Button talk;
    private final Runnable tick = this::showState;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        store = new Store(this);
        memory = new Memory(this);
        ink = getColor(R.color.ink);
        soft = getColor(R.color.soft);
        accent = getColor(R.color.accent);
        good = getColor(R.color.good);
        ScrollView sv = new ScrollView(this);
        sv.setFitsSystemWindows(true);
        sv.setVerticalScrollBarEnabled(false);
        page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(px(18), px(18), px(18), px(28));
        sv.addView(page);
        setContentView(sv);
        debugHooks(getIntent());
    }

    @Override protected void onNewIntent(Intent i) { super.onNewIntent(i); debugHooks(i); }
    @Override protected void onResume() { super.onResume(); build(); }
    @Override protected void onPause() { if (state != null) state.removeCallbacks(tick); super.onPause(); }
    @Override public void onRequestPermissionsResult(int c, String[] p, int[] r) { build(); }

    /** Lets the automatic tests set a key and a mock server. Compiled out of the release build. */
    private void debugHooks(Intent i) {
        if (!BuildConfig.DEBUG || i == null) return;
        if (i.hasExtra("url")) store.debugUrl(i.getStringExtra("url"));
        if (i.hasExtra("key")) store.saveApiKey(i.getStringExtra("key"));
        if (i.hasExtra("fakeecho")) Ears.fakeEcho = i.getBooleanExtra("fakeecho", false);
        if (i.hasExtra("deep")) store.deep(i.getBooleanExtra("deep", false));
        if (i.hasExtra("paid")) store.paid(i.getBooleanExtra("paid", false));
        if (i.hasExtra("ask_more")) store.askMore(i.getBooleanExtra("ask_more", false));
        if (i.hasExtra("lang")) store.language(i.getIntExtra("lang", 0));
        if (i.hasExtra("break_voice") && IsharaService.live != null) IsharaService.live.breakVoiceForTest();
        if (i.hasExtra("private")) store.setPrivate(i.getStringExtra("private"), true);
        if (i.hasExtra("wake")) { store.wake(i.getIntExtra("wake", 0)); if (IsharaService.live != null) IsharaService.live.wakeChanged(); }
        if (i.hasExtra("hear")) new Thread(() -> {
            for (String f : i.getStringExtra("hear").split(",")) try {
                android.util.Log.i("IsharaTest", "HEARD " + f + " " + Wake.test(this, java.nio.file.Files.readAllBytes(new java.io.File(getFilesDir(), f).toPath())));
            } catch (Exception | LinkageError e) { android.util.Log.e("IsharaTest", "HEARD " + f + " error", e); }
        }).start();
        if (i.hasExtra("cmd") && IsharaService.live != null) {
            if (!i.hasExtra("stay")) moveTaskToBack(true);
            String cmd = i.getStringExtra("cmd");
            page.postDelayed(() -> IsharaService.live.say(cmd), 500);
        }
    }

    private boolean hasKey() { return !store.apiKey().isEmpty(); }
    private boolean hasMic() { return checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED; }
    private boolean isOn() { return IsharaService.live != null; }

    /** Up and running, or not: refreshed every second while this page is open. */
    private void showState() {
        IsharaService s = IsharaService.live;
        boolean live = s != null && s.isTalking();
        state.setText("●  " + (s == null ? "Off. Finish the set up below." : s.state()));
        state.setTextColor(s == null ? soft : good);
        if (talk != null) {
            String want = live ? "Stop" : "Start talking";
            if (!want.contentEquals(talk.getText())) {
                talk.setText(want);
                talk.setBackgroundResource(live ? R.drawable.btn_stop : R.drawable.btn);
                talk.setTextColor(live ? 0xFF2A1E00 : getColor(R.color.on_accent));
            }
        }
        state.removeCallbacks(tick);
        state.postDelayed(tick, 1000);
    }

    private void build() {
        ScrollView sv = (ScrollView) page.getParent();
        int at = sv.getScrollY();
        page.removeAllViews();
        talk = null;

        LinearLayout head = new LinearLayout(this);
        head.setGravity(Gravity.BOTTOM);
        head.addView(text("Ishara", 34, ink, true), new LinearLayout.LayoutParams(0, -2, 1));
        head.addView(text("Version " + BuildConfig.VERSION_NAME + " (build " + BuildConfig.VERSION_CODE + ")", 14, accent, true));
        page.addView(head);
        state = text("", 16, soft, false);
        page.addView(state, below(2));

        boolean ready = hasKey() && hasMic() && isOn();
        if (!ready) setUp(); else start();
        problem();
        if (hasKey()) teamCard();
        if (ready) usual();
        sound();
        tvCard();
        memoryCard();
        settings();
        keyCard();
        privacy();
        showState();
        sv.post(() -> sv.scrollTo(0, at));
    }

    // ---- the cards --------------------------------------------------------------------------

    private void setUp() {
        LinearLayout c = card("Set up");
        step(c, 1, "Gemini API key", hasKey(), "Free from Google AI Studio. Stays encrypted on this phone.", "Add key", v -> keyDialog());
        step(c, 2, "Microphone", hasMic(), "Open only while you are talking with Ishara.", "Allow", v -> { if (!hasMic()) requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, 1); });
        step(c, 3, "Control the phone", isOn(), "In Accessibility, open Ishara and turn it on.", "Turn on", v -> howToEnable());
    }

    private void teamCard() {
        LinearLayout c = card("Aladin's team");
        note(c, "For bigger work. Aladin splits an order, his helpers work on it at the same time, and you get a message when it is ready.");
        Button b = primary("Give an order");
        c.addView(b, height(12, 52));
        b.setOnClickListener(v -> startActivity(new Intent(this, TeamActivity.class)));
    }

    private void start() {
        LinearLayout c = card(null);
        talk = primary("Start talking");
        talk.setTextSize(19);
        c.addView(talk, height(0, 64));
        talk.setOnClickListener(v -> {
            IsharaService s = IsharaService.live;
            if (s == null) { build(); return; }
            boolean starting = !s.isTalking();
            s.toggle();
            if (starting) moveTaskToBack(true);
        });
        c.addView(text("Or tap the blue button in any app. It hears you all the time, also while it works. Tap again to stop.", 14, soft, false), below(10));
        toggle(c, "Start when I say “Hello Ishara”", store.wake() == 1 && !store.asleep(), on -> { store.wake(on ? 1 : 2); store.asleep(false); if (isOn()) IsharaService.live.wakeChanged(); });
        note(c, "Or ਸੁਣ ਇਸ਼ਾਰਾ, सुनो इशारा. The microphone stays open while the screen is on, uses some battery, and is only checked on this phone.");
        row(c, "What you can say", "", v -> new AlertDialog.Builder(this).setTitle("What you can say").setMessage(Controls.COMMANDS).setPositiveButton("Close", null).show());
        c.addView(text("It answers in", 14, soft, false), below(16));
        LinearLayout row = new LinearLayout(this);
        for (int i = 0; i < 4; i++) {
            int n = i;
            Button b = chip(LANGUAGES[i], store.language() == i);
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, px(46), 1);
            if (i > 0) p.leftMargin = px(6);
            row.addView(b, p);
            b.setOnClickListener(v -> { store.language(n); if (IsharaService.live != null) IsharaService.live.languageChanged(); build(); });
        }
        c.addView(row, below(6));
    }

    private void usual() {
        List<Memory.Habit> habits = memory.on() ? memory.habits(5) : new ArrayList<>();
        LinearLayout c = card(habits.isEmpty() ? "Try one" : "Your usual");
        List<String> l = new ArrayList<>();
        for (Memory.Habit h : habits) l.add(h.asRequest());
        String[][] first = {{"Punjab news from The Tribune", "ਪੰਜਾਬੀ ਟ੍ਰਿਬਿਊਨ ਦੀਆਂ ਖ਼ਬਰਾਂ ਸੁਣਾ", "ਸਤਿੰਦਰ ਸਰਤਾਜ ਦੇ ਗਾਣੇ ਦਿਖਾ"}, {"ਅੱਜ ਦੀਆਂ ਖ਼ਬਰਾਂ ਸੁਣਾ", "ਸਤਿੰਦਰ ਸਰਤਾਜ ਦਾ ਗਾਣਾ ਲਾ ਦੇ", "ਸਕ੍ਰੀਨ ਤੇ ਕੀ ਹੈ?"},
                {"आज की ताज़ा ख़बरें सुनाओ", "सुबह साढ़े पाँच का अलार्म लगाओ", "यूट्यूब पर कोई अच्छी ग़ज़ल चलाओ"}, {"Punjab news from The Tribune", "What is on my screen right now?", "Find a good dhaba on the way to Bathinda"}};
        boolean news = false;
        for (Memory.Habit h : habits) news |= h.kind.equals("news");
        for (String s : first[store.language()]) if (!(news && s.matches(".*(news|ਖ਼ਬਰਾਂ|ख़बरें).*")) && l.size() < (habits.isEmpty() ? 3 : 4) && !l.contains(s)) l.add(s);
        for (String s : l) {
            Button b = chip(s, false);
            b.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
            b.setSingleLine(true);
            b.setEllipsize(TextUtils.TruncateAt.END);
            b.setOnClickListener(v -> ask(s));
            c.addView(b, height(8, 50));
        }
        EditText in = field("Or type anything", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        in.setImeOptions(EditorInfo.IME_ACTION_GO);
        in.setOnEditorActionListener((v, a, e) -> { String t = in.getText().toString().trim(); if (!t.isEmpty()) { in.setText(""); ask(t); } return true; });
        c.addView(in, height(8, 50));
    }

    private void ask(String s) {
        if (!isOn()) { build(); return; }
        moveTaskToBack(true);
        IsharaService.live.say(s);
    }

    private void sound() {
        LinearLayout c = card("Voice and hearing");
        toggle(c, "Talk in earphones, music on TV", store.split(), on -> { store.split(on); if (isOn()) IsharaService.live.soundChanged(); });
        note(c, "When Bluetooth earphones and a TV are both connected.");
        row(c, "Sound check", "", v -> new AlertDialog.Builder(this).setTitle("Sound check").setMessage(Route.describe(this, store) + "\n\nSongs still in the earphones? " + Route.HOW)
                .setPositiveButton("Bluetooth settings", (d, w) -> startActivity(new Intent(Settings.ACTION_BLUETOOTH_SETTINGS))).setNegativeButton("Close", null).show());
        String[] places = {"Automatic", "Phone speaker", "TV", "Earphones"};
        row(c, "Voice comes from", places[store.voiceOut()], v -> pick("Voice comes from", new String[]{"Automatic: same as your videos", "Phone speaker", "TV", "Earphones"},
                store.voiceOut(), i -> { store.voiceOut(i); if (isOn()) IsharaService.live.soundChanged(); testVoice(); }));
        row(c, "Microphone", store.earphoneMic() ? "Earphones" : "Phone", v -> pick("Microphone", new String[]{"Phone (or wired earphones)", "Bluetooth earphones"},
                store.earphoneMic() ? 1 : 0, i -> { store.earphoneMic(i == 1); if (isOn()) IsharaService.live.soundChanged(); }));
        note(c, "Far from the phone? Choose Bluetooth earphones. Videos may play from the TV or in lower quality while their microphone is on.");
        Button t = chip("Test the voice", false);
        t.setOnClickListener(v -> testVoice());
        c.addView(t, height(10, 48));
        row(c, "Talking over Ishara", new String[]{"Easy", "Normal", "Hard"}[store.cutIn()], v -> pick("Talking over Ishara",
                new String[]{"Easy: hears a quiet voice", "Normal", "Hard: if it interrupts itself"}, store.cutIn(), store::cutIn));
        toggle(c, "Listen while it talks on a speaker", store.overSpeaker(), store::overSpeaker);
        note(c, "Off is safer: on a speaker it can hear itself and answer its own voice. To cut in, hold the blue button. With earphones you can always talk over it.");
        toggle(c, "Lower songs and videos while listening", store.quietOthers(), store::quietOthers);
        row(c, "Words along the bottom", new String[]{"Off", "Small", "Large"}[store.captionSize()], v -> pick("Words along the bottom",
                new String[]{"Off", "Small", "Large, for the TV"}, store.captionSize(), store::captionSize));
    }

    /** Plays two notes and says where they went, so a silent voice can be explained in one tap. */
    private void testVoice() {
        String[] bad = {null};
        Mouth m = new Mouth(this, store, why -> bad[0] = why);
        m.say(Mouth.chime());
        page.postDelayed(() -> {
            String where = m.place();
            m.close();
            toast(bad[0] != null ? bad[0] : where.isEmpty() ? "The sound did not start. Try another place for the voice." : "Two notes played on: " + where + ". If you did not hear them, turn the volume up there or choose another place.");
        }, 1700);
    }

    private void tvCard() {
        String[] pkgs = {Tv.WHEEL, Tv.CAST}, names = {"Smooth Wheel", "Portrait Cast"}, modes = {"Ask me", "Start by itself", "Do nothing"};
        LinearLayout c = card("When a TV is connected");
        for (int i = 0; i < 2; i++) {
            String pkg = pkgs[i], name = names[i];
            boolean there = getPackageManager().getLaunchIntentForPackage(pkg) != null;
            row(c, name, there ? modes[store.tvMode(pkg)] : "Not installed", v -> { if (there) pick(name, modes, store.tvMode(pkg), m -> store.tvMode(pkg, m)); });
        }
        note(c, "Asked one after the other. For Portrait Cast, Android always asks you once more before the screen is shared.");
    }

    private void memoryCard() {
        LinearLayout c = card("Memory");
        toggle(c, "Learn what I usually ask", memory.on(), on -> { memory.on(on); build(); });
        List<String> f = memory.facts();
        List<Memory.Habit> h = memory.habits(20);
        note(c, "Kept only on this phone, and sent to Gemini when you start talking. Say \"remember that…\" or \"forget that…\". Messages, screens and passwords are never kept.");
        List<Lessons.Entry> t = new Lessons(this).all();
        row(c, "What you taught it", t.size() + "", v -> taughtDialog());
        if (f.size() + h.size() > 0) row(c, "What it knows", f.size() + h.size() + "", v -> memoryDialog());
    }

    private void taughtDialog() {
        List<Lessons.Entry> t = new Lessons(this).all();
        AlertDialog.Builder b = new AlertDialog.Builder(this).setTitle("What you taught it").setPositiveButton("Close", null);
        if (t.isEmpty()) { b.setMessage("Nothing yet. While talking, say “Watch me, this is called…”, do it by hand and say “Done”. Or correct it: “In Blinkit, search is the top bar.”").show(); return; }
        String[] l = new String[t.size()];
        for (int i = 0; i < l.length; i++) l[i] = t.get(i).text;
        b.setItems(l, (d, i) -> new AlertDialog.Builder(this).setMessage("Forget this?\n\n" + l[i]).setPositiveButton("Forget", (x, w) -> { t.get(i).drop.run(); build(); }).setNegativeButton("Keep", null).show()).show();
    }

    /** What happened last, to send along when something goes wrong. */
    private void stepsDialog() {
        String s = Journal.read(this);
        new AlertDialog.Builder(this).setTitle("Last steps").setMessage(s.isEmpty() ? "Nothing yet." : s).setPositiveButton("Close", null)
                .setNeutralButton("Copy", (d, w) -> { getSystemService(android.content.ClipboardManager.class).setPrimaryClip(android.content.ClipData.newPlainText("Ishara", "Ishara " + BuildConfig.VERSION_NAME + "\n" + s)); toast("Copied. Check it for private names before you send it."); }).show();
    }

    private void memoryDialog() {
        List<String> facts = memory.facts(), shown = new ArrayList<>(facts);
        for (Memory.Habit h : memory.habits(20)) shown.add("Often " + h.asFact());
        new AlertDialog.Builder(this).setTitle("What Ishara knows").setItems(shown.toArray(new String[0]), (d, i) -> {
            if (i >= facts.size()) return;
            new AlertDialog.Builder(this).setMessage("Forget this?\n\n" + facts.get(i)).setPositiveButton("Forget", (x, w) -> { memory.drop(facts.get(i)); build(); })
                    .setNegativeButton("Keep", null).show();
        }).setPositiveButton("Close", null).setNegativeButton("Forget everything", (d, w) -> { memory.clear(); new Lessons(this).clear(); toast("Everything is forgotten."); build(); }).show();
    }

    private void settings() {
        LinearLayout c = card("How it works for you");
        row(c, "Private apps", "Never read or touched", v -> appsDialog());
        toggle(c, "Also ask before sending or deleting", store.askMore(), store::askMore);
        note(c, "Paying and buying always need your Yes.");
        row(c, "Exact video and music control", Media.allowed(this) ? "On" : "Turn on", v -> startActivity(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)));
        note(c, "Lets Ishara pause, jump and skip straight in the player, and know what is really playing. Android calls this notification access. Ishara reads no notifications.");
        toggle(c, "Live screen video", store.video(), store::video);
        note(c, "Off uses less data. Ishara then reads the text on screen instead.");
        toggle(c, "Think deeper", store.deep() && store.paid(), on -> {
            if (on && !store.paid()) { toast("Only works on a key with billing. Turn on “My key has billing” first."); build(); }
            else store.deep(on);
        });
        note(c, "Better at long jobs, a little slower to act.");
        toggle(c, "Floating button", store.bubble(), on -> { store.bubble(on); if (isOn()) IsharaService.live.bubbleSetting(); });
        note(c, "When off, use the Ishara tile in Quick Settings. It still shows while listening.");
        row(c, "Something went wrong? Last steps", "", v -> stepsDialog());
    }

    private void keyCard() {
        LinearLayout c = card("Gemini");
        if (hasKey()) row(c, "API key", store.keyTail(), v -> keyDialog());
        row(c, "Model", modelName(), v -> modelDialog());
        toggle(c, "My key has billing", store.paid(), store::paid);
        note(c, "Only for a paid key: Google Search inside Gemini, sharper video, longer memory of the talk.");
        int[] u = store.usage();
        c.addView(text("Today: " + u[0] / 60 + " min live, " + thousands(u[1]) + " tokens sent, " + thousands(u[2]) + " received", 14, soft, false), below(12));
    }

    private void problem() {
        if (store.problem().isEmpty()) return;
        LinearLayout c = card("Last answer from Google when it refused");
        TextView t = text(store.problem(), 15, soft, false);
        t.setTextIsSelectable(true);
        c.addView(t, below(4));
        row(c, "Clear", "", v -> { store.clearProblem(); build(); });
    }

    private void privacy() {
        LinearLayout c = card("What Gemini hears and sees");
        c.addView(text("From the first tap on the blue button until the second, everything the microphone picks up and the live picture of your "
                + "screen go to Google with your key. That includes other people talking nearby. With a free key, Google may use it to improve its "
                + "products. With a paid key it does not. After the second tap your voice and screen are not sent.\n\n"
                + "Orders for Aladin's team go to Google in the same way, also when you are not talking. A helper that needs an app sends pictures of the screen while it works there. The team reads public web pages.\n\n"
                + "“Hello Ishara” is recognised on the phone itself, with Vosk. That sound is not kept or sent, except the last three seconds when you call.\n\n"
                + "Private apps show as a black screen. Ishara acts without asking, except for money. It can make mistakes, so watch what it sends.",
                15, soft, false), below(4));
    }

    private String modelName() {
        String m = store.model();
        return m.equals(Store.FREE) ? "4 Live" : m.equals(Store.BEST) ? "Live 1" : m;
    }

    private static String thousands(int n) { return String.format(java.util.Locale.ENGLISH, "%,d", n); }

    // ---- dialogs ----------------------------------------------------------------------------

    private void pick(String title, String[] choices, int now, IntConsumer then) {
        new AlertDialog.Builder(this).setTitle(title).setSingleChoiceItems(choices, now, (d, i) -> { d.dismiss(); then.accept(i); build(); }).show();
    }

    private void howToEnable() {
        new AlertDialog.Builder(this).setTitle("Turn on Ishara")
                .setMessage("1. Tap Open Accessibility.\n2. Open Installed apps, then Ishara, and turn it on.\n\n"
                        + "Is the switch greyed out? Android does this for apps from outside the Play Store. Tap App info, then the three "
                        + "dots at the top right, then Allow restricted settings. After that, come back and turn it on.")
                .setPositiveButton("Open Accessibility", (d, w) -> startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)))
                .setNegativeButton("App info", (d, w) -> startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + getPackageName()))))
                .show();
    }

    private void keyDialog() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(px(24), px(8), px(24), 0);
        EditText in = field("Paste the key", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        box.addView(in, height(8, 52));
        AlertDialog d = new AlertDialog.Builder(this).setTitle("Gemini API key").setView(box).setPositiveButton("Save", null)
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
                    toast(fail == null ? "Google knows this key. Tap Start talking." : "Saved, but not checked: " + fail.getMessage());
                    d.dismiss();
                    build();
                });
            }).start();
        });
    }

    private void modelDialog() {
        String[] names = {"Gemini 4 Live (works with a free key)", "Gemini Live 1 (newest, may need a paid key)", "Other…"};
        int now = store.model().equals(Store.FREE) ? 0 : store.model().equals(Store.BEST) ? 1 : 2;
        pick("Gemini model", names, now, i -> {
            if (i < 2) { store.model(i == 0 ? Store.FREE : Store.BEST); return; }
            LinearLayout box = new LinearLayout(this);
            box.setPadding(px(24), px(8), px(24), 0);
            EditText in = field("gemini-…", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
            in.setText(store.model());
            box.addView(in, height(8, 52));
            new AlertDialog.Builder(this).setTitle("Model code").setView(box).setPositiveButton("Save", (x, w) -> {
                String m = in.getText().toString().trim();
                if (m.matches("[A-Za-z0-9._-]+")) { store.model(m); build(); }
            }).setNegativeButton("Cancel", null).show();
        });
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

    private LinearLayout card(String title) {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setBackgroundResource(R.drawable.card);
        c.setPadding(px(18), px(18), px(18), px(18));
        if (title != null) c.addView(text(title, 19, ink, true));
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

    /** A quiet button. The chosen one is filled. */
    private Button chip(String s, boolean chosen) {
        Button b = primary(s);
        b.setTextSize(15);
        b.setPadding(px(12), 0, px(12), 0);
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        if (!chosen) { b.setBackgroundResource(R.drawable.chip); b.setTextColor(ink); }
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

    private void note(LinearLayout c, String s) { c.addView(text(s, 14, soft, false), below(0)); }

    private void step(LinearLayout c, int n, String title, boolean done, String why, String action, View.OnClickListener go) {
        LinearLayout r = new LinearLayout(this);
        r.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout words = new LinearLayout(this);
        words.setOrientation(LinearLayout.VERTICAL);
        words.addView(text((done ? "✓  " : n + ".  ") + title, 17, done ? good : ink, true));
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
