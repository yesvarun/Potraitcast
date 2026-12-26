package com.yesvarun.ishara;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.app.KeyguardManager;
import android.app.SearchManager;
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
import android.view.KeyEvent;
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
import java.util.regex.Pattern;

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

    private static final Pattern VIDEO = Pattern.compile("(?iu)(play video|\\bviews?\\b.*\\bago\\b|\\d+ (minutes?|seconds?|hours?)\\b.*\\bviews?\\b|देखे|ਵਿਊ)");
    private static final Pattern AD = Pattern.compile("(?iu)(sponsored|\\bad\\b|install|play short|\\bshorts?\\b|channel$|playlist|\\bmix\\b)");

    private final IsharaService s;
    private final Store store;
    private final Overlay overlay;
    private final Owner owner;
    private final Handler main = new Handler(Looper.getMainLooper());
    private volatile String lastTyped = "";
    private volatile long typedAt;

    Hands(IsharaService service, Store st, Overlay o, Owner w) { s = service; store = st; overlay = o; owner = w; }

    Done run(String name, JSONObject a) {
        if (s.getSystemService(KeyguardManager.class).isKeyguardLocked()
                && !name.equals("media") && !name.equals("volume") && !name.equals("torch") && !name.equals("show_options"))
            return new Done("The phone is locked. The owner must unlock it first.", null);
        if (!name.equals("show_options") && !name.equals("read_screen") && !name.equals("volume")) owner.clearQuestion();
        switch (name) {
            case "media": return new Done(media(a.optString("action")), null);
            case "volume": return new Done(volume(a.optInt("percent")), null);
            case "torch": return new Done(torch(a.optBoolean("on")), null);
            case "set_alarm": return new Done(alarm(a.optInt("hour", -1), a.optInt("minute"), a.optString("label")), null);
            case "set_timer": return new Done(timer(a.optInt("seconds")), null);
            case "show_options": return new Done(options(a), null);
            case "open_app": return after(openApp(a.optString("name")));
            case "play_youtube": return youtube(a.optString("query"), a.optBoolean("choose"));
            case "web_search": return after(go(new Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com/search?q=" + Uri.encode(a.optString("query")))), "Opened."));
            case "navigate": return after(go(new Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=" + Uri.encode(a.optString("place")))), "Opened the map."));
            case "press": return after(press(a.optString("button")));
            case "read_screen":
                int w = Math.max(0, Math.min(5, a.optInt("wait_seconds")));
                if (w > 0) nap(w * 1000L);
                return new Done("This is the screen now.", read());
        }
        Screen sc = read();
        if (sc.privateApp != null) return new Done("Not allowed here.", sc);
        switch (name) {
            case "tap": case "long_press": return touch(sc, a, name.equals("long_press"));
            case "type_text": return type(sc, a);
            case "scroll": return after(scroll(sc, a.optString("direction", "down"), a.optInt("times", 1)));
        }
        return new Done("There is no such function.", null);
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

    private String press(Screen.Item it, boolean hold) {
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

    private Done type(Screen sc, JSONObject a) {
        String text = a.optString("text"), target = a.optString("target");
        Screen.Item it = target.isEmpty() ? null : sc.find(target, -1, -1, true);
        if (it == null) for (Screen.Item i : sc.items) if (i.editable && i.node.isFocused()) { it = i; break; }
        if (it == null) for (Screen.Item i : sc.items) if (i.editable && !i.secret) { it = i; break; }
        if (it == null) return new Done("There is no text field on the screen. Tap the search or message box first.", sc);
        if (it.secret) return new Done("Not allowed: this field is private. The owner must fill it in.", sc);
        AccessibilityNodeInfo n = it.node;
        if (!n.refresh()) return new Done("The field is gone.", read());
        n.performAction(AccessibilityNodeInfo.ACTION_FOCUS);
        Bundle b = new Bundle();
        b.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text);
        if (!n.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, b)) return new Done("This field does not accept typing. Tap it first.", sc);
        lastTyped = text;
        typedAt = SystemClock.elapsedRealtime();
        if (!a.optBoolean("submit")) return after("Typed it.");
        if (sc.moneyPage && !Guard.isSearchField(it.label, it.viewId)) return after("Typed it. Enter was not pressed on a payment page.");
        nap(120);
        n.refresh();
        return after(n.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.getId())
                ? "Typed it and pressed Enter." : "Typed it, but Enter did not work. Tap the search or send button.");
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

    private boolean gesture(int x1, int y1, int x2, int y2, int ms) {
        Path p = new Path();
        p.moveTo(x1, y1);
        if (x1 != x2 || y1 != y2) p.lineTo(x2, y2);
        CountDownLatch done = new CountDownLatch(1);
        AtomicBoolean ok = new AtomicBoolean();
        overlay.letThrough(true);                       // never press Ishara's own button
        try {
            boolean sent = s.dispatchGesture(new GestureDescription.Builder()
                    .addStroke(new GestureDescription.StrokeDescription(p, 0, ms)).build(), new AccessibilityService.GestureResultCallback() {
                @Override public void onCompleted(GestureDescription g) { ok.set(true); done.countDown(); }
                @Override public void onCancelled(GestureDescription g) { done.countDown(); }
            }, main);
            return sent && done.await(3, TimeUnit.SECONDS) && ok.get();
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

    private Done youtube(String q, boolean choose) {
        String r = go(new Intent(Intent.ACTION_SEARCH).setPackage("com.google.android.youtube").putExtra(SearchManager.QUERY, q), "Opened YouTube results.");
        if (!r.startsWith("Opened")) r = go(new Intent(Intent.ACTION_VIEW, Uri.parse("https://www.youtube.com/results?search_query=" + Uri.encode(q))), "Opened YouTube results.");
        if (!r.startsWith("Opened") || choose) return after(r);
        long end = SystemClock.uptimeMillis() + 6000;
        Screen sc = null;
        nap(500);
        while (SystemClock.uptimeMillis() < end) {
            s.settle(700);
            sc = read();
            if (sc.privateApp != null) return new Done(r, sc);
            if (sc.pkg.contains("youtube"))
                for (Screen.Item it : sc.items)
                    if (!it.plain && !it.editable && it.label.length() > 12 && VIDEO.matcher(it.label).find() && !AD.matcher(it.label).find()) {
                        String t = press(it, false);
                        if (t.startsWith("Tapped")) { s.settle(1200); return new Done("Playing: " + Screen.cut(it.label, 100), read()); }
                    }
            nap(150);
        }
        return new Done("YouTube results are open, but no video was started. Tap one.", sc == null ? read() : sc);
    }

    private String openApp(String name) {
        String want = Screen.squash(name).replace(" ", "");
        if (want.isEmpty()) return "Say which app.";
        PackageManager pm = s.getPackageManager();
        ResolveInfo best = null;
        int score = 0;
        for (ResolveInfo r : launchable(pm)) {
            String l = Screen.squash(r.loadLabel(pm).toString()).replace(" ", "");
            int v = l.equals(want) ? 100 : l.startsWith(want) ? 80 - Math.min(20, l.length() - want.length())
                    : l.length() >= 3 && want.startsWith(l) ? 55 : l.contains(want) ? 50
                    : near(l, want) ? 40 : r.activityInfo.packageName.toLowerCase(Locale.ROOT).contains(want) ? 20 : 0;
            if (v > score) { score = v; best = r; }
        }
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

    private static List<ResolveInfo> launchable(PackageManager pm) {
        return pm.queryIntentActivities(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0);
    }

    static List<String> appNames(IsharaService s, Store store) {
        PackageManager pm = s.getPackageManager();
        List<String> names = new ArrayList<>();
        for (ResolveInfo r : launchable(pm)) {
            String l = r.loadLabel(pm).toString();
            if (!store.isPrivate(r.activityInfo.packageName, l) && !names.contains(l) && names.size() < 180) names.add(l);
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

    private String options(JSONObject a) {
        JSONArray o = a.optJSONArray("options");
        List<String> l = new ArrayList<>();
        for (int i = 0; o != null && i < o.length() && l.size() < 4; i++) if (!o.optString(i).isEmpty()) l.add(o.optString(i));
        if (l.isEmpty()) return "Give the options.";
        owner.options(a.optString("question"), l);
        return "The choices are on the screen. Wait for the owner to say or tap one.";
    }

    private String media(String action) {
        int k = action.equals("play") ? KeyEvent.KEYCODE_MEDIA_PLAY : action.equals("next") ? KeyEvent.KEYCODE_MEDIA_NEXT
                : action.equals("previous") ? KeyEvent.KEYCODE_MEDIA_PREVIOUS : action.equals("stop") ? KeyEvent.KEYCODE_MEDIA_STOP : KeyEvent.KEYCODE_MEDIA_PAUSE;
        AudioManager m = s.getSystemService(AudioManager.class);
        m.dispatchMediaKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, k));
        m.dispatchMediaKeyEvent(new KeyEvent(KeyEvent.ACTION_UP, k));
        return "Pressed " + action + ".";
    }

    private String volume(int percent) {
        AudioManager m = s.getSystemService(AudioManager.class);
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
