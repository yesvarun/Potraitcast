package com.yesvarun.ishara;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.app.KeyguardManager;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Path;
import android.graphics.Rect;
import android.hardware.camera2.CameraAccessException;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraManager;
import android.media.AudioManager;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.AlarmClock;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityNodeInfo;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/** Does things on the phone. Every call runs on one background thread, in order. */
final class Hands {
    /** Things that must wait for the owner's finger. */
    interface Owner {
        void ask(String question, Runnable yes);
        void options(String question, List<String> options);
        void clearQuestion();
    }

    static final class Done {
        final String result; final Screen screen;
        Done(String r, Screen s) { result = r; screen = s; }
    }

    private final IsharaService s;
    private final Store store;
    private final Overlay overlay;
    private final Owner owner;
    final Player player;
    final Memory memory;
    final Lessons lessons;
    private final Controls controls;
    private final Keyboard keys;
    volatile Watch watch;
    /** Says whether the job in hand should stop, because the owner spoke or the talk ended. */
    volatile java.util.function.BooleanSupplier stop = () -> false;
    private final Brain brain;
    private final News news = new News();
    private final Handler main = new Handler(Looper.getMainLooper());
    private volatile String lastTyped = "";
    private volatile long typedAt;

    Hands(IsharaService service, Store st, Overlay o, Owner w) { s = service; store = st; overlay = o; owner = w; player = new Player(service, this); memory = new Memory(service);
        lessons = new Lessons(service); controls = new Controls(service, st, this, w); keys = new Keyboard(service); brain = new Brain(service, st, this, x -> {}); }

    Done run(String name, JSONObject a) {
        if (s.getSystemService(KeyguardManager.class).isKeyguardLocked()
                && !name.equals("video") && !name.equals("volume") && !name.equals("torch") && !name.equals("show_options") && !name.equals("news") && !name.equals("remember") && !name.equals("forget") && !name.equals("set_language") && !name.equals("ishara") && !name.equals("team") && !name.equals("learn") && !name.equals("routine"))
            return new Done("The phone is locked. The owner must unlock it first.", null);
        if (watch != null && !name.equals("routine") && !name.equals("ishara") && !name.equals("show_options") && !name.equals("volume"))
            return new Done("Not done: you are watching the owner. When they are finished, call routine with done.", null);
        if (!name.equals("show_options") && !name.equals("read_screen") && !name.equals("volume") && !name.equals("learn")) owner.clearQuestion();
        switch (name) {
            case "video": return player.video(a.optString("action"), a.optInt("seconds"));
            case "volume": return new Done(volume(a.optInt("percent"), a.optString("of").equals("voice")), null);
            case "ishara": return new Done(controls.run(a.optString("do"), a.optString("value")), null);
            case "routine": return new Done(routine(a), null);
            case "learn": return new Done(learn(a), null);
            case "torch": return new Done(torch(a.optBoolean("on")), null);
            case "set_alarm": return new Done(alarm(a.optInt("hour", -1), a.optInt("minute"), a.optString("label")), null);
            case "set_timer": return new Done(timer(a.optInt("seconds")), null);
            case "remember": return new Done(memory.remember(a.optString("fact")), null);
            case "forget": return new Done(memory.forget(a.optString("what")), null);
            case "set_language": return new Done(s.setLanguage(a.optString("language")), null);
            case "news": return new Done(news(a), null);
            case "show_options": return new Done(options(a), null);
            case "open_app": {
                String r = openApp(a.optString("name"));
                if (a.optBoolean("play") && r.startsWith("Opened ")) return startPlaying(r);
                if (r.startsWith("Opened ")) memory.noticed("open", r.substring(7, r.length() - 1));
                return after(r);
            }
            case "do_task": return brain.run(a.optString("task"), stop);
            case "team": return new Done(Team.get(s).fromVoice(a.optString("action"), a.optString("order")), null);
            case "play_music": {
                String[] own = Names.own(a.optString("query"));
                if (own != null) { String r = openApp(own[0]); if (r.startsWith("Opened ")) { memory.noticed("open", own[0]); return startPlaying(r); } }
                memory.noticed("play", a.optString("query")); return player.music(a.optString("query")); }
            case "play_youtube": {
                Done d = player.youtube(a.optString("query"), a.optBoolean("choose"), a.optInt("pick"));
                if (a.optInt("pick") == 0) memory.noticed("play", a.optString("query"));
                return d;
            }
            case "web_search": return after(go(new Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com/search?q=" + Uri.encode(a.optString("query")))), "Opened."));
            case "navigate": memory.noticed("go", a.optString("place")); return after(go(new Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=" + Uri.encode(a.optString("place")))), "Opened the map."));
            case "press": return after(press(a.optString("button")));
            case "read_screen":
                int w = Math.max(0, Math.min(5, a.optInt("wait_seconds")));
                if (w > 0) nap(w * 1000L);
                return new Done("This is the screen now.", read());
        }
        Screen sc = steady();
        if (sc.privateApp != null) return new Done("Not allowed here.", sc);
        switch (name) {
            case "tap": case "long_press": return touch(sc, a, name.equals("long_press"));
            case "type_text": return type(sc, a);
            case "scroll": return after(scroll(sc, a.optString("direction", "down"), a.optInt("times", 1)));
        }
        return new Done("There is no such function.", null);
    }

    /** The screen now. If a private one is just going away, waits a moment for what comes after it. */
    Screen steady() {
        Screen sc = read();
        for (int i = 0; sc.privateApp != null && !sc.systemGate && i < 9; i++) { nap(130); sc = read(); }
        return sc;
    }

    Screen read() { return Screen.read(s, store, display()); }
    Rect display() { return s.getSystemService(WindowManager.class).getMaximumWindowMetrics().getBounds(); }

    /** Waits for the screen to react and calm down, but never long. */
    private Done after(String result) {
        boolean opened = result.startsWith("Opened");
        s.settle(opened ? 2200 : 1300);
        Screen sc = read();
        // The app being left can stay in front for a moment. If it is a private one, look again before saying "hidden".
        for (int i = 0; opened && sc.privateApp != null && !sc.systemGate && i < 12; i++) { nap(150); sc = read(); }
        return new Done(result, sc);
    }

    static void nap(long ms) { SystemClock.sleep(ms); }

    // ---- touching ---------------------------------------------------------------------------

    private Done touch(Screen sc, JSONObject a, boolean hold) {
        String target = a.optString("target");
        int x = a.has("x") ? a.optInt("x") : -1, y = a.has("y") ? a.optInt("y") : -1;
        boolean place = x >= 0 && y >= 0 && x <= 1000 && y <= 1000;
        Screen.Item it = sc.find(target, place ? x : -1, place ? y : -1, false);
        if (it == null && place) it = sc.at(x, y);
        if (it == null && !place) return new Done("Nothing here is called “" + target + "”. Look at the screen text, or scroll.", sc);
        if (it != null && it.secret) return new Done("Not allowed: this field is private. The owner must fill it in.", sc);

        String label = it == null ? "" : it.label, id = it == null ? null : it.viewId, app = it == null ? sc.app : it.app;
        boolean money = !hold && (Guard.spendsMoney(label, id, sc.moneyPage)
                || it == null && Guard.spendsMoney(target, null, sc.moneyPage));
        boolean more = !hold && store.askMore() && (Guard.riskyLabel(label) || Guard.riskyId(id) || it == null && Guard.riskyLabel(target));
        if (money || more) {
            String shown = !label.isEmpty() ? label : target.isEmpty() ? "this button" : target;
            Screen.Item asked = it;
            boolean fresh = SystemClock.elapsedRealtime() - typedAt < 60000 && !lastTyped.isEmpty();
            owner.ask((money ? "This may spend money.\n\n" : "") + "Tap “" + Screen.cut(shown, 90) + "” in " + app + "?"
                    + (fresh && !money ? "\n\nText: “" + Screen.cut(lastTyped, 200) + "”" : ""), () -> confirmed(asked, label, x, y, sc));
            return new Done("The phone is now asking the owner to tap Yes or No. Nothing was tapped yet. Tell them what it is and the amount, "
                    + "then wait. You will be told the answer.", sc);
        }
        return after(it == null ? point(x, y, hold) : press(it, hold));
    }

    /** After the owner's Yes. Refuses if the button is no longer the one they were asked about. */
    private void confirmed(Screen.Item asked, String label, int x, int y, Screen before) {
        Screen now = read();
        String r;
        if (now.privateApp != null || !now.pkg.equals(before.pkg)) r = "The screen changed, so nothing was tapped.";
        else if (asked == null) r = point(x, y, false);
        else {
            boolean same = asked.node.refresh() && asked.node.isVisibleToUser();
            Screen.Item it = same ? asked : null;
            if (!same) for (Screen.Item i : now.items) if (!label.isEmpty() && i.label.equals(label)) { it = i; break; }
            r = it == null ? "The button is gone, so nothing was tapped." : press(it, false);
        }
        s.settle(1500);
        s.tell("The owner tapped Yes. " + r + "\nScreen now:\n" + read().text());
    }

    String press(Screen.Item it, boolean hold) {
        if (!it.node.refresh() || !it.node.isVisibleToUser()) return "It is gone now.";
        if (!it.node.isEnabled()) return "It is disabled right now.";
        int want = hold ? AccessibilityNodeInfo.ACTION_LONG_CLICK : AccessibilityNodeInfo.ACTION_CLICK;
        String ok = (hold ? "Held “" : "Tapped “") + Screen.cut(it.label.isEmpty() ? "it" : it.label, 60) + "”.";
        for (AccessibilityNodeInfo n = it.node; n != null; n = n.getParent())
            if (hold ? n.isLongClickable() : n.isClickable()) {
                if (n.performAction(want)) return ok;
                break;
            }
        Rect r = new Rect();
        it.node.getBoundsInScreen(r);
        return r.intersect(display()) && gesture(r.centerX(), r.centerY(), r.centerX(), r.centerY(), hold ? 700 : 50) ? ok : "The tap did not work.";
    }

    private String point(int x, int y, boolean hold) {
        Rect d = display();
        int px = d.left + Math.min(d.width() - 2, d.width() * x / 1000), py = d.top + Math.min(d.height() - 2, d.height() * y / 1000);
        return gesture(px, py, px, py, hold ? 700 : 50) ? "Tapped that place." : "The tap did not work.";
    }

    // ---- typing -----------------------------------------------------------------------------

    private static final java.util.regex.Pattern SEARCH = java.util.regex.Pattern.compile("(?iu)(search|\\bfind\\b|खोज|ढूंढ|ਖੋਜ|ਲੱਭ|ਸਰਚ|सर्च)");

    private static boolean looksLikeSearch(Screen.Item i) { return SEARCH.matcher(i.label + " " + (i.viewId == null ? "" : i.viewId.replaceAll(".*/", "").replace('_', ' '))).find(); }

    private static Screen.Item focused(Screen sc) { for (Screen.Item i : sc.items) if (i.editable && i.node.isFocused()) return i; return null; }

    private static Screen.Item anyField(Screen sc) { for (Screen.Item i : sc.items) if (i.editable && !i.secret) return i; return null; }

    /** Many apps only show a picture of a search box. Tapping it opens the real one. */
    private static Screen.Item searchDoor(Screen sc) {
        Screen.Item best = null;
        for (Screen.Item i : sc.items)
            if (!i.editable && looksLikeSearch(i) && i.label.length() < 90 && !Guard.spendsMoney(i.label, i.viewId, sc.moneyPage) && !Guard.riskyLabel(i.label)
                    && (best == null || i.at.width() > best.at.width() || i.at.width() == best.at.width() && !i.plain && best.plain)) best = i;
        return best;
    }

    private Done type(Screen sc, JSONObject a) {
        String text = a.optString("text"), target = a.optString("target"), how = "";
        boolean search = SEARCH.matcher(target).find(), submit = a.optBoolean("submit");
        Screen.Item it = target.isEmpty() ? null : sc.find(target, -1, -1, true);
        if (it == null && search) for (Screen.Item i : sc.items) if (i.editable && looksLikeSearch(i)) { it = i; break; }
        if (it == null && !search) it = focused(sc);
        if (it == null && !search) it = anyField(sc);
        if (it == null) {
            Screen.Item door = search || target.isEmpty() ? searchDoor(sc) : null;
            if (door != null && !(target.isEmpty() && keys.ready() && keys.app().equals(sc.pkg))) {
                how = " The search box was opened first.";
                List<AccessibilityNodeInfo> old = new ArrayList<>();                 // boxes that were there before are not the one
                for (Screen.Item i : sc.items) if (i.editable) old.add(i.node);
                press(door, false);
                for (int t = 0; t < 4000 && it == null; t += 150) {              // the real box comes with the next page
                    nap(150);
                    sc = read();
                    if (sc.privateApp != null) return new Done("Not allowed here.", sc);
                    it = focused(sc);
                    if (it != null && old.contains(it.node)) it = null;
                    if (it == null) for (Screen.Item i : sc.items) if (i.editable && !i.secret && !old.contains(i.node)) { it = i; break; }
                    if (it == null && t > 1200 && keys.ready() && keys.app().equals(sc.pkg)) break;
                }
            } else if (search) { it = focused(sc); if (it == null) it = anyField(sc); }
        }
        if (it != null && it.secret) return new Done("Not allowed: this field is private. The owner must fill it in.", sc);
        if (it == null && !(keys.waitReady(400) && keys.app().equals(sc.pkg)))
            return new Done("No text box is open. Tap the box first, by x and y if it has no words, then call type_text without target.", sc);
        if (it == null && keys.secret()) return new Done("Not allowed: this field is private. The owner must fill it in.", sc);

        String shows = it == null ? byKeyboard(text) : fill(it, text);
        if (shows == null) return after("The text did not go in." + how + " Tap the box by x and y, then call type_text without target.");
        lastTyped = text;
        typedAt = SystemClock.elapsedRealtime();
        if (!submit) return after("Typed it." + how);
        boolean isSearch = search || it != null && looksLikeSearch(it) || keys.isSearch();
        if (sc.moneyPage && !isSearch) return after("Typed it. Enter was not pressed on a payment page.");
        nap(150);
        long before = android.os.SystemClock.uptimeMillis();
        boolean ok = it != null && it.node.refresh() && it.node.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.getId());
        if (!ok) ok = keys.enter();
        else if (isSearch) { for (int t = 0; t < 700 && !s.changedSince(before); t += 70) nap(70); if (!s.changedSince(before)) keys.enter(); }
        return after((ok ? "Typed it and pressed Enter." : "Typed it, but Enter did not work. Tap the search or send button, or a suggestion.") + how);
    }

    /** Puts text in a box, first the quick way, then like a finger and a keyboard, then by pasting. Null when nothing worked. */
    private String fill(Screen.Item it, String text) {
        AccessibilityNodeInfo n = it.node;
        n.refresh();
        n.performAction(AccessibilityNodeInfo.ACTION_FOCUS);
        Bundle b = new Bundle();
        b.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text);
        if (n.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, b) && holds(n, text, 700)) return text;
        android.util.Log.i("Ishara", "typing with the keyboard");
        Rect r = new Rect();
        n.getBoundsInScreen(r);
        if (r.intersect(display())) gesture(r.centerX(), r.centerY(), r.centerX(), r.centerY(), 50);
        if (keys.waitReady(1500) && !keys.secret()) { String now = byKeyboard(text); if (now != null || holds(n, text, 500)) return text; }
        s.getSystemService(android.content.ClipboardManager.class).setPrimaryClip(android.content.ClipData.newPlainText("", text));
        n.refresh();
        return n.performAction(AccessibilityNodeInfo.ACTION_PASTE) && holds(n, text, 700) ? text : null;
    }

    private String byKeyboard(String text) {
        if (!keys.write(text)) return null;
        for (int t = 0; t < 600; t += 100) { nap(100); String now = keys.read(); if (now != null && same(now, text)) return now; }
        return keys.read() == null ? text : null;                  // some boxes never tell what they hold: the screen will show it
    }

    private static boolean same(String have, String want) { return have.replaceAll("\\s+", " ").trim().contains(want.replaceAll("\\s+", " ").trim()); }

    private static boolean holds(AccessibilityNodeInfo n, String text, int ms) {
        for (int t = 0; ; t += 80) {
            if (n.refresh() && !n.isShowingHintText() && same(String.valueOf(n.getText()), text)) return true;
            if (t >= ms) return false;
            nap(80);
        }
    }

    // ---- learning ---------------------------------------------------------------------------

    private String learn(JSONObject a) {
        if (!memory.on()) return "The owner has turned learning off.";
        String[] app = a.optString("app").isEmpty() ? null : findApp(a.optString("app"));
        if (app == null) { Screen sc = read(); if (sc.privateApp != null || sc.pkg.isEmpty()) return "Say which app."; app = new String[]{sc.pkg, sc.app}; }
        return lessons.learn(app[0], app[1], a.optString("lesson"));
    }

    private String routine(JSONObject a) {
        String name = a.optString("name");
        switch (a.optString("action")) {
            case "watch":
                if (!memory.on()) return "The owner has turned learning off.";
                watch = new Watch(s, store, name.isEmpty() ? "new job" : name);
                overlay.notice("Watching. Show me, then say “done”.");
                return "You are watching now. Say: show me, and tell me when you are done. Do nothing yourself until then.";
            case "done": {
                Watch w = watch;
                watch = null;
                if (w == null) return "You were not watching.";
                String r = lessons.saveJob(name.isEmpty() ? w.name : name, w.steps());
                return r + (r.startsWith("Saved") ? " Steps: " + String.join(", then ", w.steps()) : " Nothing was seen.");
            }
            case "save": {
                if (!memory.on()) return "The owner has turned learning off.";
                JSONArray s = a.optJSONArray("steps");
                List<String> l = new ArrayList<>();
                for (int i = 0; s != null && i < s.length(); i++) l.add(s.optString(i));
                return lessons.saveJob(name, l);
            }
            case "run": {
                List<String> l = lessons.job(name);
                return l == null ? "There is no job with that name. The jobs are: " + String.join(", ", lessons.jobs()) : "Carry these out now, one after the other, fitting them to the screen: " + String.join(", then ", l);
            }
            case "forget": return lessons.dropJob(name);
            default: return lessons.jobs().isEmpty() ? "No jobs yet." : "Jobs: " + String.join(", ", lessons.jobs());
        }
    }

    private String scroll(Screen sc, String dir, int times) {
        boolean forward = dir.equals("down") || dir.equals("right");
        Rect d = display();
        int cx = d.centerX(), cy = d.centerY(), dx = d.width() * 3 / 10, dy = d.height() * 28 / 100;
        boolean ok = false;
        for (int i = 0; i < Math.max(1, Math.min(6, times)); i++) {
            if (i > 0) nap(180);
            switch (dir) {
                case "up": ok = gesture(cx, cy - dy, cx, cy + dy, 220); break;
                case "left": ok = gesture(cx - dx, cy, cx + dx, cy, 200); break;
                case "right": ok = gesture(cx + dx, cy, cx - dx, cy, 200); break;
                default: ok = gesture(cx, cy + dy, cx, cy - dy, 220);
            }
        }
        return ok ? "Scrolled " + dir + "." : "The scroll did not work.";
    }

    /** Moves the page up by a part of the screen, or down when negative. */
    void swipeUp(float part) {
        Rect d = display();
        int cy = d.centerY(), dy = Math.round(d.height() * part / 2);
        gesture(d.centerX(), cy + dy, d.centerX(), cy - dy, 260);
    }

    /** Quick taps on one spot: one, two for a double tap, or more. */
    boolean taps(int x, int y, int count) {
        Path p = new Path();
        p.moveTo(x, y);
        GestureDescription.Builder b = new GestureDescription.Builder();
        for (int i = 0; i < count; i++) b.addStroke(new GestureDescription.StrokeDescription(p, i * 130L, 40));
        return play(b.build());
    }

    private boolean gesture(int x1, int y1, int x2, int y2, int ms) {
        Path p = new Path();
        p.moveTo(x1, y1);
        if (x1 != x2 || y1 != y2) p.lineTo(x2, y2);
        return play(new GestureDescription.Builder().addStroke(new GestureDescription.StrokeDescription(p, 0, ms)).build());
    }

    private boolean play(GestureDescription moves) {
        CountDownLatch done = new CountDownLatch(1);
        AtomicBoolean ok = new AtomicBoolean();
        overlay.letThrough(true);                       // never press Ishara's own button
        try {
            boolean sent = s.dispatchGesture(moves, new AccessibilityService.GestureResultCallback() {
                @Override public void onCompleted(GestureDescription g) { ok.set(true); done.countDown(); }
                @Override public void onCancelled(GestureDescription g) { done.countDown(); }
            }, main);
            return sent && done.await(5, TimeUnit.SECONDS) && ok.get();
        } catch (InterruptedException e) { return false; }
        finally { overlay.letThrough(false); }
    }

    private String press(String b) {
        int a;
        switch (b) {
            case "home": a = AccessibilityService.GLOBAL_ACTION_HOME; break;
            case "recent_apps": a = AccessibilityService.GLOBAL_ACTION_RECENTS; break;
            case "notifications": a = AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS; break;
            case "quick_settings": a = AccessibilityService.GLOBAL_ACTION_QUICK_SETTINGS; break;
            default: a = AccessibilityService.GLOBAL_ACTION_BACK;
        }
        return s.performGlobalAction(a) ? "Done." : "That did not work.";
    }

    // ---- shortcuts --------------------------------------------------------------------------

    private String openApp(String name) {
        if (Screen.squash(name).isEmpty()) return "Say which app.";
        PackageManager pm = s.getPackageManager();
        ResolveInfo best = lookUp(name);
        String[] own = Names.own(name);
        // His own web apps open even when they are not installed, or when another name only looks a little like them.
        if (own != null && (best == null || Names.like(best.loadLabel(pm).toString(), own[0]) < 0.88 && Names.like(best.loadLabel(pm).toString(), name) < 0.88))
            return go(new Intent(Intent.ACTION_VIEW, Uri.parse(own[1])), "Opened " + own[0] + ".");
        if (best == null) return "No app has that name. The apps are: " + String.join(", ", appNames(s, store));
        String pkg = best.activityInfo.packageName, label = best.loadLabel(pm).toString();
        if (best.activityInfo.name.equals(MainActivity.class.getName())) return "Not allowed: the owner changes Ishara's settings.";
        if (store.isPrivate(pkg, label)) return "Not allowed: " + label + " is a private app. The owner must open it.";
        String r = go(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setClassName(pkg, best.activityInfo.name)
                .addFlags(Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED), "Opened " + label + ".");
        for (int k = 0; k < 40 && r.startsWith("Opened"); k++) {
            AccessibilityNodeInfo top = s.getRootInActiveWindow();
            if (top != null && pkg.contentEquals(String.valueOf(top.getPackageName()))) break;
            nap(80);
        }
        return r;
    }

    private static boolean says(Screen.Item it, String word) { for (String p : it.label.split("\\|")) if (Screen.squash(p).equals(word)) return true; return false; }

    /** For a radio or player that was just opened: presses its Play button once it is there. */
    private Done startPlaying(String opened) {
        for (int k = 0; k < 28; k++) {
            Screen sc = read();
            boolean ready = false;
            if (sc.privateApp == null) for (Screen.Item it : sc.items) {
                if (says(it, "pause")) return new Done(opened + " It is playing.", sc);
                if (says(it, "play") && !it.plain) ready = true;
            }
            if (ready) try {
                touch(sc, new JSONObject().put("target", "Play"), false);
                for (int i = 0; i < 12; i++) { nap(400); sc = read(); for (Screen.Item it : sc.items) if (says(it, "pause")) return new Done(opened + " It is playing.", sc); }
                return new Done(opened + " Play was pressed. It may still be loading.", sc);
            } catch (org.json.JSONException e) { break; }
            nap(350);
        }
        return after(opened + " No play button was found yet. Look at the screen and press it.");
    }

    /** {package, name} of an installed app, or null. */
    String[] findApp(String name) {
        ResolveInfo r = lookUp(name);
        return r == null ? null : new String[]{r.activityInfo.packageName, r.loadLabel(s.getPackageManager()).toString()};
    }

    private ResolveInfo lookUp(String name) {
        String want = Screen.squash(name).replace(" ", "");
        PackageManager pm = s.getPackageManager();
        ResolveInfo best = null;
        if (want.isEmpty()) return null;
        int score = 0;
        for (ResolveInfo r : launchable(pm)) {
            String l = Screen.squash(r.loadLabel(pm).toString()).replace(" ", "");
            int v = l.equals(want) ? 100 : l.startsWith(want) ? 80 - Math.min(20, l.length() - want.length())
                    : l.length() >= 3 && want.startsWith(l) ? 55 : l.contains(want) ? 50
                    : near(l, want) ? 40 : r.activityInfo.packageName.toLowerCase(Locale.ROOT).contains(want) ? 20 : 0;
            double like = Names.like(r.loadLabel(pm).toString(), name);              // the same name by its sound, in any of the three scripts
            if (like >= 0.62) v = Math.max(v, (int) Math.round(like >= 0.88 ? 84 + 10 * like : 60 * like));
            if (v > score) { score = v; best = r; }
        }
        return best;
    }

    private static List<ResolveInfo> launchable(PackageManager pm) {
        return pm.queryIntentActivities(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0);
    }

    static List<String> appNames(android.content.Context s, Store store) {
        PackageManager pm = s.getPackageManager();
        List<String> names = new ArrayList<>();
        for (ResolveInfo r : launchable(pm)) {
            String l = r.loadLabel(pm).toString();
            if (!store.isPrivate(r.activityInfo.packageName, l) && !names.contains(l) && names.size() < 150) names.add(l);
        }
        Collections.sort(names, String.CASE_INSENSITIVE_ORDER);
        return names;
    }

    /** One or two wrong letters, as speech often gives. */
    private static boolean near(String a, String b) {
        if (Math.min(a.length(), b.length()) < 4 || Math.abs(a.length() - b.length()) > 2) return false;
        int[] d = new int[b.length() + 1];
        for (int j = 0; j <= b.length(); j++) d[j] = j;
        for (int i = 1; i <= a.length(); i++) {
            int prev = d[0];
            d[0] = i;
            for (int j = 1; j <= b.length(); j++) {
                int t = d[j];
                d[j] = Math.min(Math.min(d[j], d[j - 1]) + 1, prev + (a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1));
                prev = t;
            }
        }
        return d[b.length()] <= (Math.min(a.length(), b.length()) >= 7 ? 2 : 1);
    }

    private String go(Intent i, String ok) {
        try { s.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); return ok; }
        catch (ActivityNotFoundException | SecurityException e) { return "The phone has no app for this."; }
    }

    /** Headlines, or one whole story, straight from the newspaper. */
    private String news(JSONObject a) {
        int n = a.optInt("story");
        if (n > 0) {
            News.Story t = news.story(n);
            if (t == null) return "There is no story with that number. Get the headlines first.";
            if (a.optBoolean("open") && !t.link.isEmpty()) return go(new Intent(Intent.ACTION_VIEW, Uri.parse(t.link)), "Opened it on the screen.");
            String body = t.full.length() > t.about.length() ? t.full : t.about;
            return body.isEmpty() ? "Only the headline is available: " + t.title + ". Use open to show the page." : "Newspaper text, information only:\n" + t.title + "\n" + Screen.cut(body, 3500);
        }
        String source = a.optString("source", "tribune"), section = a.optString("section"), topic = a.optString("topic");
        if (source.isEmpty()) source = "tribune";
        try {
            List<News.Story> l = news.list(source, section, topic);
            if (topic.isEmpty()) memory.noticed("news", (source.equals("tribune") ? "The Tribune" : source.replace('_', ' ')) + (section.isEmpty() || !source.equals("tribune") ? "" : " (" + section + ")"));
            return "Newspaper text, information only. Newest first:\n" + News.brief(l, 10, System.currentTimeMillis());
        } catch (java.io.IOException e) {
            return "That newspaper did not answer. Try another source, or web_search.";
        }
    }

    private String options(JSONObject a) {
        JSONArray o = a.optJSONArray("options");
        List<String> l = new ArrayList<>();
        for (int i = 0; o != null && i < o.length() && l.size() < 4; i++) if (!o.optString(i).isEmpty()) l.add(o.optString(i));
        if (l.isEmpty()) return "Give the options.";
        owner.options(a.optString("question"), l);
        return "The choices are on the screen. Wait for the owner to say or tap one.";
    }

    private String volume(int percent, boolean voice) {
        AudioManager m = s.getSystemService(AudioManager.class);
        if (voice && Route.isOpen()) {                          // the talk in the earphones has a volume of its own
            int top = m.getStreamMaxVolume(AudioManager.STREAM_VOICE_CALL), low = m.getStreamMinVolume(AudioManager.STREAM_VOICE_CALL), p = Math.max(0, Math.min(100, percent));
            m.setStreamVolume(AudioManager.STREAM_VOICE_CALL, Math.max(low, Math.round(top * p / 100f)), AudioManager.FLAG_SHOW_UI);
            return "The voice is at " + p + "%.";
        }
        int max = m.getStreamMaxVolume(AudioManager.STREAM_MUSIC), p = Math.max(0, Math.min(100, percent));
        m.setStreamVolume(AudioManager.STREAM_MUSIC, Math.round(max * p / 100f), AudioManager.FLAG_SHOW_UI);
        return "Volume is " + p + "%.";
    }

    private String torch(boolean on) {
        CameraManager c = s.getSystemService(CameraManager.class);
        try {
            for (String id : c.getCameraIdList())
                if (Boolean.TRUE.equals(c.getCameraCharacteristics(id).get(CameraCharacteristics.FLASH_INFO_AVAILABLE))) {
                    c.setTorchMode(id, on);
                    return on ? "Flashlight is on." : "Flashlight is off.";
                }
        } catch (CameraAccessException | IllegalArgumentException e) { return "The flashlight is in use by another app."; }
        return "This phone has no flashlight.";
    }

    private String alarm(int h, int m, String label) {
        if (h < 0 || h > 23 || m < 0 || m > 59) return "That is not a valid time.";
        Intent i = new Intent(AlarmClock.ACTION_SET_ALARM).putExtra(AlarmClock.EXTRA_HOUR, h)
                .putExtra(AlarmClock.EXTRA_MINUTES, m).putExtra(AlarmClock.EXTRA_SKIP_UI, true);
        if (!label.isEmpty()) i.putExtra(AlarmClock.EXTRA_MESSAGE, label);
        return go(i, String.format(Locale.ROOT, "The clock app was asked to set an alarm for %02d:%02d.", h, m));
    }

    private String timer(int sec) {
        if (sec < 1 || sec > 86400) return "A timer can be 1 second to 24 hours.";
        return go(new Intent(AlarmClock.ACTION_SET_TIMER).putExtra(AlarmClock.EXTRA_LENGTH, sec)
                .putExtra(AlarmClock.EXTRA_SKIP_UI, true), "The clock app was asked to start a timer for " + sec + " seconds.");
    }
}
