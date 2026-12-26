package com.yesvarun.ishara;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.app.KeyguardManager;
import android.app.SearchManager;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Bitmap;
import android.graphics.Path;
import android.graphics.Rect;
import android.hardware.HardwareBuffer;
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
import android.util.Base64;
import android.util.Log;
import android.view.Display;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

/** The part Android lets read the screen and tap. It works only while a task is running. */
public final class IsharaService extends AccessibilityService implements Agent.Phone {
    static volatile IsharaService live;

    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private Store store;
    private Overlay overlay;
    private Voice voice;
    private volatile Agent agent;
    private volatile Recorder recorder;
    private volatile Thread running;
    private volatile long lastChange;
    private volatile boolean stopping;
    private final AtomicBoolean busy = new AtomicBoolean();
    private String earlier = "";
    private long earlierAt;

    @Override protected void onServiceConnected() {
        store = new Store(this);
        voice = new Voice(this);
        overlay = new Overlay(this, store);
        live = this;
        overlay.showBubble(store.bubble());
        Log.i("Ishara", "service on");
    }

    @Override public boolean onUnbind(Intent i) { shutDown(); return super.onUnbind(i); }
    @Override public void onDestroy() { shutDown(); super.onDestroy(); }

    private void shutDown() {
        if (live != this) return;
        live = null;
        stopTask();
        overlay.removeAll();
        voice.close();
        worker.shutdown();
    }

    @Override public void onAccessibilityEvent(AccessibilityEvent e) { lastChange = SystemClock.uptimeMillis(); }
    @Override public void onInterrupt() {}

    void bubbleSetting() { main.post(() -> overlay.showBubble(store.bubble())); }

    // ---- starting and stopping -------------------------------------------------------------

    /** The bubble or the tile was tapped. */
    void talk() {
        Recorder r = recorder;
        if (r != null) { r.finish(); return; }
        start(null);
    }

    void start(String typed) {
        if (!busy.compareAndSet(false, true)) return;
        stopping = false;
        worker.execute(() -> {
            running = Thread.currentThread();
            Agent.Result res = null;
            try {
                res = task(typed);
            } catch (Agent.Stopped s) {
                res = new Agent.Result("Stopped.", false);
            } catch (Explained e) {
                res = new Agent.Result(e.getMessage(), false);
            } catch (RuntimeException e) {
                Log.e("Ishara", "task", e);
                res = new Agent.Result("Something went wrong. Try again.", false);
            } finally {
                Thread.interrupted();
                agent = null;
                recorder = null;
                Agent.Result f = res;
                if (f == null) overlay.idle();
                else {
                    Log.i("Ishara", "result ok=" + f.ok + " " + f.message);
                    overlay.result(f.message, f.ok);
                    if (store.speak() && !stopping) voice.say(f.message);
                    Thread.interrupted();
                    overlay.fadeOut();
                }
                running = null;
                busy.set(false);
            }
        });
    }

    private Agent.Result task(String typed) {
        if (locked()) return new Agent.Result("Unlock the phone first.", false);
        if (store.apiKey().isEmpty()) return new Agent.Result("Add your Gemini API key in the Ishara app first.", false);
        String request = typed;
        if (request == null) {
            request = listen("Listening…");
            if (request == null) return new Agent.Result("I could not use the microphone. Check its permission in the Ishara app.", false);
            if (request.isEmpty()) return stopping ? null : new Agent.Result("I did not hear anything.", false);
        }
        overlay.heard(request);
        Gemini ai = new Gemini(store);
        Agent a = new Agent(ai, this, store);
        agent = a;
        if (stopping) throw new Agent.Stopped();
        String before = SystemClock.elapsedRealtime() - earlierAt < 180000 ? earlier : "";
        Agent.Result r = a.run(request, before);
        earlier = "Owner: " + request + "\nIshara: " + r.message;
        earlierAt = SystemClock.elapsedRealtime();
        return r;
    }

    /** Text of what was said, "" for nothing, null when the microphone is not usable. */
    private String listen(String title) {
        Recorder r = new Recorder();
        recorder = r;
        overlay.listening(title);
        byte[] wav;
        try { wav = r.record(overlay::level); } finally { recorder = null; }
        if (wav == null) return null;
        if (stopping) throw new Agent.Stopped();
        if (wav.length == 0) return "";
        overlay.status("Understanding…");
        Gemini g = new Gemini(store);
        transcriber = g;
        try { return g.transcribe(wav); }
        catch (Gemini.Problem p) { if (stopping) throw new Agent.Stopped(); throw new Explained(p.getMessage()); }
        catch (org.json.JSONException e) { return ""; }
        finally { transcriber = null; }
    }

    private volatile Gemini transcriber;
    private static final class Explained extends RuntimeException { Explained(String m) { super(m); } }

    void stopTask() {
        stopping = true;
        Recorder r = recorder; if (r != null) r.cancel();
        Agent a = agent; if (a != null) a.stop();
        Gemini g = transcriber; if (g != null) g.cancel();
        if (voice != null) voice.hush();
        Thread t = running; if (t != null) t.interrupt();
    }

    // ---- what the agent can do -------------------------------------------------------------

    @Override public Screen read() {
        settle();
        return Screen.read(this, store, display());
    }

    private Rect display() { return getSystemService(WindowManager.class).getMaximumWindowMetrics().getBounds(); }

    /** Waits until the screen has been still for a moment. */
    @Override public void settle() {
        long start = SystemClock.uptimeMillis();
        pause(350);
        while (SystemClock.uptimeMillis() - start < 3000 && SystemClock.uptimeMillis() - lastChange < 350) pause(80);
    }

    private static void pause(long ms) {
        try { Thread.sleep(ms); } catch (InterruptedException e) { throw new Agent.Stopped(); }
    }

    @Override public boolean locked() { return getSystemService(KeyguardManager.class).isKeyguardLocked(); }

    @Override public String openApp(String name) {
        String want = squash(name);
        if (want.isEmpty()) return "Say which app.";
        PackageManager pm = getPackageManager();
        List<ResolveInfo> all = pm.queryIntentActivities(
                new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0);
        ResolveInfo best = null;
        int score = 0;
        List<String> names = new ArrayList<>();
        for (ResolveInfo r : all) {
            String label = r.loadLabel(pm).toString(), l = squash(label);
            names.add(label);
            int s = l.equals(want) ? 100 : l.startsWith(want) ? 80 - Math.min(20, l.length() - want.length())
                    : l.length() >= 3 && want.startsWith(l) ? 55 : l.contains(want) ? 50
                    : near(l, want) ? 40 : r.activityInfo.packageName.toLowerCase(Locale.ROOT).contains(want) ? 20 : 0;
            if (s > score) { score = s; best = r; }
        }
        if (best == null) {
            java.util.Collections.sort(names, String.CASE_INSENSITIVE_ORDER);
            return "No app has that name. Installed apps: " + Screen.cut(String.join(", ", names), 2500);
        }
        String pkg = best.activityInfo.packageName, label = best.loadLabel(pm).toString();
        if (best.activityInfo.name.equals(MainActivity.class.getName())) return "Not allowed: the owner changes Ishara's settings.";
        if (store.isPrivate(pkg, label)) return "Not allowed: " + label + " is a private app. The owner must open it.";
        Intent i = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
                .setClassName(pkg, best.activityInfo.name)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
        String r = go(i, "Opened " + label + ".");
        for (int k = 0; k < 40 && r.startsWith("Opened"); k++) {      // slow apps: wait until it is really in front
            AccessibilityNodeInfo top = getRootInActiveWindow();
            if (top != null && pkg.contentEquals(String.valueOf(top.getPackageName()))) return r;
            pause(100);
        }
        return r.startsWith("Opened") ? "Asked Android to open " + label + ". It may still be loading." : r;
    }

    private static String squash(String s) { return s.toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{M}\\p{N}]", ""); }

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
        try { startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); return ok; }
        catch (ActivityNotFoundException | SecurityException e) { return "The phone has no app for this."; }
    }

    @Override public String youtube(String q) {
        String r = go(new Intent(Intent.ACTION_SEARCH).setPackage("com.google.android.youtube")
                .putExtra(SearchManager.QUERY, q), "YouTube is showing results.");
        return r.startsWith("The phone") ? go(new Intent(Intent.ACTION_VIEW,
                Uri.parse("https://www.youtube.com/results?search_query=" + Uri.encode(q))), "YouTube is showing results.") : r;
    }

    @Override public String web(String q) {
        return go(new Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com/search?q=" + Uri.encode(q))), "Search opened.");
    }

    @Override public String map(String place) {
        return go(new Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=" + Uri.encode(place))), "Map opened.");
    }

    @Override public String alarm(int h, int m, String label) {
        if (h < 0 || h > 23 || m < 0 || m > 59) return "That is not a valid time.";
        Intent i = new Intent(AlarmClock.ACTION_SET_ALARM).putExtra(AlarmClock.EXTRA_HOUR, h)
                .putExtra(AlarmClock.EXTRA_MINUTES, m).putExtra(AlarmClock.EXTRA_SKIP_UI, true);
        if (!label.isEmpty()) i.putExtra(AlarmClock.EXTRA_MESSAGE, label);
        return go(i, String.format(Locale.ROOT, "The clock app was asked to set an alarm for %02d:%02d.", h, m));
    }

    @Override public String timer(int s) {
        if (s < 1 || s > 86400) return "A timer can be 1 second to 24 hours.";
        return go(new Intent(AlarmClock.ACTION_SET_TIMER).putExtra(AlarmClock.EXTRA_LENGTH, s)
                .putExtra(AlarmClock.EXTRA_SKIP_UI, true), "The clock app was asked to start a timer for " + s + " seconds.");
    }

    @Override public String torch(boolean on) {
        CameraManager c = getSystemService(CameraManager.class);
        try {
            for (String id : c.getCameraIdList())
                if (Boolean.TRUE.equals(c.getCameraCharacteristics(id).get(CameraCharacteristics.FLASH_INFO_AVAILABLE))) {
                    c.setTorchMode(id, on);
                    return on ? "Flashlight is on." : "Flashlight is off.";
                }
        } catch (CameraAccessException | IllegalArgumentException e) { return "The flashlight is in use by another app."; }
        return "This phone has no flashlight.";
    }

    @Override public String volume(int percent) {
        AudioManager a = getSystemService(AudioManager.class);
        int max = a.getStreamMaxVolume(AudioManager.STREAM_MUSIC), p = Math.max(0, Math.min(100, percent));
        a.setStreamVolume(AudioManager.STREAM_MUSIC, Math.round(max * p / 100f), AudioManager.FLAG_SHOW_UI);
        return "Media volume is " + p + "%.";
    }

    @Override public String tap(Screen.Item it) {
        if (!it.node.refresh() || !it.node.isVisibleToUser()) return "That item is gone. Use the new screen.";
        if (!it.node.isEnabled()) return "That item is disabled.";
        for (AccessibilityNodeInfo n = it.node; n != null; n = n.getParent())
            if (n.isClickable()) {
                if (n.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return "Tapped.";
                break;
            }
        Rect r = new Rect();
        it.node.getBoundsInScreen(r);
        return r.intersect(display()) && gesture(r.centerX(), r.centerY(), r.centerX(), r.centerY(), 60)
                ? "Tapped." : "The tap did not work.";
    }

    @Override public String longPress(Screen.Item it) {
        if (!it.node.refresh() || !it.node.isVisibleToUser()) return "That item is gone. Use the new screen.";
        if (it.node.isLongClickable() && it.node.performAction(AccessibilityNodeInfo.ACTION_LONG_CLICK)) return "Held.";
        Rect r = new Rect();
        it.node.getBoundsInScreen(r);
        return r.intersect(display()) && gesture(r.centerX(), r.centerY(), r.centerX(), r.centerY(), 700)
                ? "Held." : "The long press did not work.";
    }

    @Override public String type(Screen.Item it, String text, boolean submit) {
        AccessibilityNodeInfo n = it.node;
        if (!n.refresh() || !n.isVisibleToUser()) return "That field is gone. Use the new screen.";
        if (n.isPassword()) return "Not allowed: this is a private field.";
        n.performAction(AccessibilityNodeInfo.ACTION_FOCUS);
        Bundle b = new Bundle();
        b.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text);
        if (!n.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, b)) return "This field does not accept typing. Tap it first.";
        if (!submit) return "Typed.";
        pause(250);
        n.refresh();
        return n.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.getId())
                ? "Typed and pressed Enter." : "Typed, but Enter did not work. Tap the search or go button.";
    }

    @Override public String scroll(Screen.Item it, String dir) {
        boolean forward = dir.equals("down") || dir.equals("right");
        if (it != null && it.node.refresh() && it.node.isScrollable()
                && it.node.performAction(forward ? AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
                        : AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD)) return "Scrolled " + dir + ".";
        Rect d = display();
        int cx = d.centerX(), cy = d.centerY(), dx = d.width() * 3 / 10, dy = d.height() / 4;
        boolean ok;
        switch (dir) {
            case "up": ok = gesture(cx, cy - dy, cx, cy + dy, 350); break;
            case "left": ok = gesture(cx - dx, cy, cx + dx, cy, 300); break;
            case "right": ok = gesture(cx + dx, cy, cx - dx, cy, 300); break;
            default: ok = gesture(cx, cy + dy, cx, cy - dy, 350);
        }
        return ok ? "Scrolled " + dir + "." : "The scroll did not work.";
    }

    @Override public String global(String what) {
        int a = what.equals("back") ? GLOBAL_ACTION_BACK : what.equals("home") ? GLOBAL_ACTION_HOME : GLOBAL_ACTION_NOTIFICATIONS;
        return performGlobalAction(a) ? "Done." : "That did not work.";
    }

    @Override public String tapPoint(int x, int y) {
        Rect d = display();
        return gesture(d.left + Math.min(d.width() - 2, d.width() * x / 1000), d.top + Math.min(d.height() - 2, d.height() * y / 1000),
                -1, -1, 60) ? "Tapped." : "The tap did not work.";
    }

    /** The label of the smallest known item at a point. Null when the phone does not know what is there. */
    @Override public String labelAt(Screen s, int x, int y) {
        Rect d = display(), r = new Rect();
        int px = d.left + d.width() * x / 1000, py = d.top + d.height() * y / 1000;
        String best = null;
        long size = Long.MAX_VALUE;
        for (Screen.Item it : s.items) {
            if (it.node.isScrollable()) continue;
            it.node.getBoundsInScreen(r);
            if (!r.contains(px, py)) continue;
            if (it.secret) return null;
            long a = (long) r.width() * r.height();
            if (a >= size) continue;
            size = a;
            best = it.label.isEmpty() ? null : Guard.riskyId(it.viewId) ? "send " + it.label : it.label;
        }
        return best;
    }

    /** A finger movement. Moves Ishara's own panel out of the way first. */
    private boolean gesture(int x1, int y1, int x2, int y2, int ms) {
        if (x2 < 0) { x2 = x1; y2 = y1; }
        if (overlay.dodge(y1, y2)) pause(180);
        Path p = new Path();
        p.moveTo(x1, y1);
        if (x1 != x2 || y1 != y2) p.lineTo(x2, y2);
        CountDownLatch done = new CountDownLatch(1);
        AtomicBoolean ok = new AtomicBoolean();
        boolean sent = dispatchGesture(new GestureDescription.Builder()
                .addStroke(new GestureDescription.StrokeDescription(p, 0, ms)).build(), new GestureResultCallback() {
            @Override public void onCompleted(GestureDescription g) { ok.set(true); done.countDown(); }
            @Override public void onCancelled(GestureDescription g) { done.countDown(); }
        }, main);
        try { return sent && done.await(4, TimeUnit.SECONDS) && ok.get(); }
        catch (InterruptedException e) { throw new Agent.Stopped(); }
    }

    @Override public String screenshot() {
        overlay.hidden(true);
        try {
            pause(150);
            for (int i = 0; i < 2; i++) {
                CountDownLatch done = new CountDownLatch(1);
                AtomicReference<Bitmap> got = new AtomicReference<>();
                takeScreenshot(Display.DEFAULT_DISPLAY, Runnable::run, new TakeScreenshotCallback() {
                    @Override public void onSuccess(ScreenshotResult r) {
                        try (HardwareBuffer b = r.getHardwareBuffer()) {
                            Bitmap hw = Bitmap.wrapHardwareBuffer(b, r.getColorSpace());
                            if (hw != null) got.set(hw.copy(Bitmap.Config.ARGB_8888, false));
                        }
                        done.countDown();
                    }
                    @Override public void onFailure(int code) { Log.w("Ishara", "screenshot " + code); done.countDown(); }
                });
                try { done.await(4, TimeUnit.SECONDS); } catch (InterruptedException e) { throw new Agent.Stopped(); }
                Bitmap b = got.get();
                if (b != null) {
                    // A private app may have come up while the picture was taken.
                    if (Screen.read(this, store, display()).privateApp != null) return null;
                    float k = Math.min(1f, 1024f / Math.max(b.getWidth(), b.getHeight()));
                    Bitmap small = Bitmap.createScaledBitmap(b, Math.round(b.getWidth() * k), Math.round(b.getHeight() * k), true);
                    ByteArrayOutputStream o = new ByteArrayOutputStream();
                    small.compress(Bitmap.CompressFormat.JPEG, 70, o);
                    return Base64.encodeToString(o.toByteArray(), Base64.NO_WRAP);
                }
                pause(1100);                    // Android allows about one screenshot a second
            }
            return null;
        } finally { overlay.hidden(false); }
    }

    @Override public boolean confirm(String q) { return overlay.confirm(q); }

    @Override public String askAloud(String q) {
        overlay.status(q);
        if (store.speak()) voice.say(q);
        if (stopping) throw new Agent.Stopped();
        String t = listen(q);
        if (t != null && !t.isEmpty()) overlay.heard(t);
        return t == null ? "" : t;
    }

    @Override public void status(String s) { overlay.status(s); }
}
