package com.yesvarun.ishara;

import android.accessibilityservice.AccessibilityServiceInfo;
import android.app.KeyguardManager;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.hardware.display.DisplayManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.util.Log;
import android.view.Display;
import android.view.InputDevice;
import android.view.accessibility.AccessibilityManager;

import java.util.concurrent.Executor;
import java.util.regex.Pattern;

/**
 * Notices when the phone is connected to a TV and offers the owner's two helper apps, one after the other:
 * first Smooth Wheel, then Portrait Cast. It presses their own buttons, so they need no change.
 */
final class Tv implements DisplayManager.DisplayListener {
    static final String WHEEL = "com.yesvarun.smoothwheel", CAST = "portrait.cast";
    static final int ASK = 0, ALWAYS = 1, NEVER = 2;
    private static final String[] APPS = {WHEEL, CAST}, NAMES = {"Smooth Wheel", "Portrait Cast"};
    private static final int OFF = 0, ON = 1, NO_ACCESS = 2;
    private static final long WOBBLE = 15000;                   // adaptors often drop and return for a moment

    private final IsharaService s;
    private final Store store;
    private final Overlay overlay;
    private final Hands hands;
    private final Executor worker;
    private final DisplayManager dm;
    private final Handler main = new Handler(Looper.getMainLooper());
    private int tv = -1, round;
    private long goneAt = -WOBBLE;

    Tv(IsharaService service, Store st, Overlay o, Hands h, Executor w) {
        s = service; store = st; overlay = o; hands = h; worker = w;
        dm = s.getSystemService(DisplayManager.class);
        for (Display d : screens()) tv = d.getDisplayId();       // already connected when Ishara starts: do not interrupt
        dm.registerDisplayListener(this, main);
    }

    void close() { round++; dm.unregisterDisplayListener(this); }

    private Display[] screens() { return dm.getDisplays(DisplayManager.DISPLAY_CATEGORY_PRESENTATION); }

    private Display find(int id) { for (Display d : screens()) if (d.getDisplayId() == id) return d; return null; }

    @Override public void onDisplayAdded(int id) {
        if (tv != -1 || find(id) == null) return;
        tv = id;
        boolean wobble = SystemClock.elapsedRealtime() - goneAt < WOBBLE;
        Log.i("Ishara", "tv connected" + (wobble ? " again at once" : ""));
        if (wobble) return;
        int mine = ++round;
        main.postDelayed(() -> offer(0, mine), 2500);            // let the picture settle first
    }

    @Override public void onDisplayRemoved(int id) {
        if (id != tv) return;
        tv = -1;
        goneAt = SystemClock.elapsedRealtime();
        Log.i("Ishara", "tv gone");
        int then = round;
        main.postDelayed(() -> { if (tv == -1 && round == then) { round++; overlay.closeOffer(); } }, WOBBLE);
    }

    @Override public void onDisplayChanged(int id) {}

    boolean installed(String pkg) {
        try { s.getPackageManager().getApplicationInfo(pkg, 0); return true; }
        catch (PackageManager.NameNotFoundException e) { return false; }
    }

    /** Asks about app number i, then goes on to the next. */
    private void offer(int i, int mine) {
        if (mine != round || i >= APPS.length) return;
        int mode = store.tvMode(APPS[i]);
        if (mode == NEVER || !installed(APPS[i])) { offer(i + 1, mine); return; }
        if (s.getSystemService(KeyguardManager.class).isKeyguardLocked() || !s.getSystemService(PowerManager.class).isInteractive() || overlay.isAsking()) {
            main.postDelayed(() -> offer(i, mine), 2000);        // wait until the owner can see it
            return;
        }
        int wheel = i == 0 ? wheel() : OFF;
        if (mode == ALWAYS) { if (wheel == ON) offer(i + 1, mine); else act(i, true, mine); return; }
        boolean running = wheel == ON;
        String ask = running ? "Smooth Wheel is already on. Keep it on?" : wheel == NO_ACCESS
                ? "Smooth Wheel is switched off in Accessibility. Open it to turn it on?" : "Start " + NAMES[i] + "?";
        Log.i("Ishara", "tv offer: " + ask);
        overlay.offer("TV connected\n\n" + ask, running ? "Turn off" : "Not now", running ? "Keep on" : wheel == NO_ACCESS ? "Open" : "Start", a -> {
            if (mine != round) return;
            if (a == Overlay.PUSHED_ASIDE) main.postDelayed(() -> offer(i, mine), 3000);
            else if (a == Overlay.NO_ANSWER) round++;            // nobody is looking: leave them alone
            else if (running == (a == Overlay.YES)) offer(i + 1, mine);
            else act(i, !running, mine);
        });
    }

    private void act(int i, boolean start, int mine) {
        worker.execute(() -> {
            String r;
            try { r = i == 0 ? setWheel(start) : startCast(); }
            catch (RuntimeException e) { Log.e("Ishara", "tv", e); r = NAMES[i] + " did not react. Open it yourself this time."; }
            Log.i("Ishara", "tv did: " + r);
            if (!r.isEmpty()) overlay.notice(r);
            main.postDelayed(() -> offer(i + 1, mine), 700);
        });
    }

    /** Asked for by voice. Runs on the worker thread. */
    String now(int i, String v) {
        if (!installed(APPS[i])) return NAMES[i] + " is not installed.";
        for (int m = 0; m < 3; m++) if (v.contains(new String[]{"ask", "always", "never"}[m])) { store.tvMode(APPS[i], m); return "When a TV is connected: " + new String[]{"ask first", "start " + NAMES[i] + " by itself", "leave " + NAMES[i] + " alone"}[m] + "."; }
        boolean off = v.matches(".*(stop|off).*");
        if (i == 1 && off) return "Stop Portrait Cast from its notification.";
        try { return i == 0 ? setWheel(!off) : startCast() + " Only the owner may answer this."; }
        catch (RuntimeException e) { Log.e("Ishara", "tv", e); return NAMES[i] + " did not react."; }
    }

    // ---- Smooth Wheel ------------------------------------------------------------------------

    /** Android itself knows whether Smooth Wheel is catching the mouse, so the app need not be opened to find out. */
    private int wheel() {
        for (AccessibilityServiceInfo i : s.getSystemService(AccessibilityManager.class).getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK))
            if (i.getResolveInfo().serviceInfo.packageName.equals(WHEEL))
                return Build.VERSION.SDK_INT >= 34 && (i.getMotionEventSources() & InputDevice.SOURCE_MOUSE) == InputDevice.SOURCE_MOUSE ? ON : OFF;
        return NO_ACCESS;
    }

    private String setWheel(boolean on) {
        boolean access = wheel() != NO_ACCESS;
        Screen.Item b = open(WHEEL, access ? Pattern.compile("(?i)pause|resume") : Pattern.compile("(?i)open accessibility"));
        if (b == null) return "Smooth Wheel did not open.";
        if (!access) { hands.press(b, false); return "Choose Smooth Wheel under Installed apps and turn it on."; }
        if (b.label.equalsIgnoreCase(on ? "resume" : "pause")) hands.press(b, false);
        for (int k = 0; k < 15 && (wheel() == ON) != on; k++) Hands.nap(100);
        boolean ok = (wheel() == ON) == on;
        s.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK);      // back to what was open
        return !ok ? "Smooth Wheel did not react." : on ? "Smooth Wheel is on." : "Smooth Wheel is off.";
    }

    // ---- Portrait Cast -----------------------------------------------------------------------

    private String startCast() {
        Screen.Item b = open(CAST, Pattern.compile("(?i)start"));
        if (b == null) return "Portrait Cast did not open.";
        if (hands.read().text().contains("Casting is ON")) return "Portrait Cast is already on.";
        if (!hands.press(b, false).startsWith("Tapped")) return "Portrait Cast did not react.";
        return "Choose “Entire screen”, then Start.";             // Android asks this itself, every time, and only the owner may answer
    }

    /** Opens an app and waits for one of its buttons. */
    private Screen.Item open(String pkg, Pattern button) {
        Intent i = s.getPackageManager().getLaunchIntentForPackage(pkg);
        if (i == null) return null;
        s.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        for (int k = 0; k < 50; k++) {
            Hands.nap(120);
            Screen sc = hands.read();
            if (sc.privateApp != null) continue;
            for (Screen.Item it : sc.items) if (it.pkg.equals(pkg) && !it.plain && button.matcher(it.label).matches()) return it;
        }
        return null;
    }
}
