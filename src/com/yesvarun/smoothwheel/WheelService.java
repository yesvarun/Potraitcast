package com.yesvarun.smoothwheel;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.AccessibilityServiceInfo;
import android.accessibilityservice.GestureDescription;
import android.accessibilityservice.GestureDescription.StrokeDescription;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.hardware.display.DisplayManager;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.DisplayMetrics;
import android.view.Display;
import android.view.Gravity;
import android.view.InputDevice;
import android.view.MotionEvent;
import android.view.ViewConfiguration;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityEvent;
import android.widget.TextView;

import java.util.ArrayList;

/**
 * Receives every mouse event (Android then hides them from apps) and plays them back as touches.
 *
 * Wheel: one short flick whose speed is chosen so the app's own fling covers the wanted distance.
 * Android cancels an injected gesture whenever a real mouse event arrives, so gestures are kept
 * very short and drags are played back after the button is released.
 */
public class WheelService extends AccessibilityService
        implements SharedPreferences.OnSharedPreferenceChangeListener {

    private static final int HOLD_MS = 420, LONG_PRESS_MS = 650;
    private static final boolean LOG = android.util.Log.isLoggable("SmoothWheel", android.util.Log.DEBUG);
    /** Hands-free slide speeds, dp per second. */
    private static final int[] AUTO_SPEED = {8, 14, 22, 35, 55, 85, 130, 200, 320};

    private final Handler h = new Handler(Looper.getMainLooper());
    private SharedPreferences prefs;
    private boolean on, reverse, rightBack;
    private float distDp, boostMax;

    // Screen the mouse is on (phone, TV or DeX)
    private int displayId = -1, width, height;
    private float density = 1, slop = 24, minFling = 150;
    private Glide glide;

    // ---------------------------------------------------------------- set-up

    @Override protected void onServiceConnected() {
        prefs = Prefs.get(this);
        prefs.registerOnSharedPreferenceChangeListener(this);
        loadPrefs();
    }

    @Override public void onDestroy() {
        if (prefs != null) prefs.unregisterOnSharedPreferenceChangeListener(this);
        h.removeCallbacksAndMessages(null);
        hidePill();
        super.onDestroy();
    }

    @Override public void onSharedPreferenceChanged(SharedPreferences p, String key) { loadPrefs(); }

    private void loadPrefs() {
        on = prefs.getBoolean(Prefs.ON, true);
        distDp = prefs.getInt(Prefs.DIST, Prefs.DIST_DEF);
        boostMax = prefs.getInt(Prefs.BOOST, Prefs.BOOST_DEF) / 100f;
        reverse = prefs.getBoolean(Prefs.REVERSE, false);
        rightBack = prefs.getBoolean(Prefs.RIGHT_BACK, true);
        AccessibilityServiceInfo info = getServiceInfo();
        if (info == null) return;
        int want = on ? InputDevice.SOURCE_MOUSE : 0;
        if (info.getMotionEventSources() != want) {
            info.setMotionEventSources(want);
            setServiceInfo(info);
        }
        if (!on) stopAuto();
    }

    @Override public void onAccessibilityEvent(AccessibilityEvent e) {}
    @Override public void onInterrupt() {}

    private void useDisplayOf(MotionEvent e) {
        int id = Display.DEFAULT_DISPLAY;
        String s = e.toString();                       // the id has no public getter
        int i = s.indexOf("displayId=");
        if (i >= 0) {
            int a = i + 10, b = a;
            while (b < s.length() && Character.isDigit(s.charAt(b))) b++;
            if (b > a) id = Integer.parseInt(s.substring(a, b));
        }
        Display d = getSystemService(DisplayManager.class).getDisplay(id);
        if (d == null) { id = Display.DEFAULT_DISPLAY; d = getSystemService(DisplayManager.class).getDisplay(id); }
        DisplayMetrics m = new DisplayMetrics();
        d.getRealMetrics(m);
        if (id == displayId && m.widthPixels == width && m.heightPixels == height && m.density == density) return;
        displayId = id; width = m.widthPixels; height = m.heightPixels; density = m.density;
        ViewConfiguration vc = ViewConfiguration.get(createDisplayContext(d));
        slop = vc.getScaledTouchSlop();
        minFling = vc.getScaledMinimumFlingVelocity();
        glide = new Glide(density, slop, minFling, vc.getScaledMaximumFlingVelocity(),
                0.6f * Math.min(width, height));
        vel = 0;
    }

    // ---------------------------------------------------------------- events

    @Override public void onMotionEvent(MotionEvent e) {
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_SCROLL: onWheel(e); break;
            case MotionEvent.ACTION_DOWN: onPress(e); break;
            case MotionEvent.ACTION_MOVE: onDragMove(e); break;
            case MotionEvent.ACTION_UP: onRelease(e); break;
            case MotionEvent.ACTION_CANCEL: button = 0; h.removeCallbacks(longPress); break;
            default: break;
        }
    }

    // ---------------------------------------------------------------- wheel

    private double vel;             // current glide: speed (px/s), direction, axis, start time
    private int dir;
    private boolean horizontal;
    private long flickAt;
    private long lastNotchAt;
    private double pending;         // part-clicks from high-resolution wheels
    private float wx, wy;
    private int flickId;
    private boolean retried;

    private void onWheel(MotionEvent e) {
        useDisplayOf(e);
        float v = e.getAxisValue(MotionEvent.AXIS_VSCROLL), hz = -e.getAxisValue(MotionEvent.AXIS_HSCROLL);
        boolean horiz = v == 0;
        double n = horiz ? hz : v;                     // + means the finger moves down / right
        if (n == 0) return;
        if (reverse) n = -n;
        if (auto != 0) { if (!horiz) changeAuto(n < 0 ? 1 : -1); return; }

        long now = SystemClock.uptimeMillis();
        int s = n > 0 ? 1 : -1;
        long gap = now - lastNotchAt;
        lastNotchAt = now;
        double boost = 1;
        if (gap < 110 && s == dir) boost = 1 + (boostMax - 1) * Math.min(1, (110 - gap) / 75.0);

        double left = 0;
        if (vel > 0 && s == dir && horiz == horizontal) left = glide.remaining(vel, now - flickAt);
        if (s != dir || horiz != horizontal || gap > 400) pending = 0;
        pending += Math.abs(n) * distDp * density * boost;
        dir = s; horizontal = horiz; wx = e.getX(); wy = e.getY();
        if (pending < Math.min(20 * density, distDp * density * 0.5)) return;
        double want = left + pending;
        pending = 0;
        vel = glide.speedFor(want);
        log("wheel " + n + " want " + (int) want + " speed " + (int) vel + " at " + (int) wx + "," + (int) wy);
        retried = false;
        flick();
    }

    private void flick() {
        h.removeCallbacks(retry);
        float len = q((float) (vel * Glide.FLICK_MS / 1000));
        float x = wx, y = wy;
        if (horizontal) x = roomFor(wx, len, width); else y = roomFor(wy, len, height);
        x = q(clamp(x, 1, width - 2)); y = q(clamp(y, 1, height - 2));
        Path p = new Path();
        p.moveTo(x, y);
        p.lineTo(horizontal ? Math.max(0, x + dir * len) : x, horizontal ? y : Math.max(0, y + dir * len));
        final int id = ++flickId;
        flickAt = SystemClock.uptimeMillis();
        play(new StrokeDescription(p, 0, Glide.FLICK_MS), null, () -> {
            // Cancelled by a stray mouse movement rather than a new wheel click: play it once more
            if (id == flickId && !retried) h.postDelayed(retry, 14);
        });
    }

    private final Runnable retry = this::retryFlick;
    private void retryFlick() { retried = true; if (vel > 0 && button == 0 && auto == 0) flick(); }

    /** Start at the pointer; shift only as much as needed for the flick to stay clear of the edges. */
    private float roomFor(float at, float len, int size) {
        float edge = 40 * density;
        return dir > 0 ? clamp(at, edge, size - edge - len) : clamp(at, edge + len, size - edge);
    }

    // ---------------------------------------------------------------- buttons

    private static final class Pt {
        final long t; final float x, y;
        Pt(long t, float x, float y) { this.t = t; this.x = x; this.y = y; }
    }

    private int button;                              // 0 = none, or swallowing (-1)
    private final ArrayList<Pt> trail = new ArrayList<>();
    private boolean moved;
    private long pressPlayedAt;

    private void onPress(MotionEvent e) {
        useDisplayOf(e);
        vel = 0; pending = 0;
        flickId++;
        h.removeCallbacks(retry);
        if (auto != 0) { stopAuto(); button = -1; return; }
        int b = e.getButtonState();
        button = (b & MotionEvent.BUTTON_TERTIARY) != 0 ? MotionEvent.BUTTON_TERTIARY
                : (b & MotionEvent.BUTTON_SECONDARY) != 0 ? MotionEvent.BUTTON_SECONDARY
                : MotionEvent.BUTTON_PRIMARY;
        trail.clear();
        trail.add(new Pt(e.getEventTime(), e.getX(), e.getY()));
        moved = false;
        pressPlayedAt = 0;
        if (button == MotionEvent.BUTTON_PRIMARY) h.postDelayed(longPress, HOLD_MS);
    }

    private void onDragMove(MotionEvent e) {
        if (button != MotionEvent.BUTTON_PRIMARY) return;
        for (int i = 0; i < e.getHistorySize(); i++)
            trail.add(new Pt(e.getHistoricalEventTime(i), e.getHistoricalX(i), e.getHistoricalY(i)));
        trail.add(new Pt(e.getEventTime(), e.getX(), e.getY()));
        Pt a = trail.get(0);
        if (!moved && Math.hypot(e.getX() - a.x, e.getY() - a.y) > slop) {
            moved = true;
            h.removeCallbacks(longPress);
        }
    }

    private final Runnable longPress = () -> {
        pressPlayedAt = SystemClock.uptimeMillis();
        Pt a = trail.get(0);
        play(hold(a.x, a.y, LONG_PRESS_MS), null, null);
    };

    private void onRelease(MotionEvent e) {
        h.removeCallbacks(longPress);
        int b = button;
        button = 0;
        if (b <= 0 || trail.isEmpty()) return;
        Pt a = trail.get(0);
        if (b == MotionEvent.BUTTON_TERTIARY) { startAuto(e.getX(), e.getY()); return; }
        if (b == MotionEvent.BUTTON_SECONDARY) {
            if (rightBack) performGlobalAction(GLOBAL_ACTION_BACK);
            else play(hold(a.x, a.y, LONG_PRESS_MS), null, null);
            return;
        }
        long now = SystemClock.uptimeMillis();
        if (moved) { trail.add(new Pt(e.getEventTime(), e.getX(), e.getY())); replayDrag(); return; }
        if (pressPlayedAt != 0) {
            if (now - pressPlayedAt < ViewConfiguration.getLongPressTimeout() + 40) play(hold(a.x, a.y, LONG_PRESS_MS), null, null);
            return;
        }
        play(hold(a.x, a.y, 20), null, null);         // ordinary click
    }

    /** Plays a finished left-button drag as one finger movement, keeping its shape and release speed. */
    private void replayDrag() {
        Pt first = trail.get(0), last = trail.get(trail.size() - 1);
        long begin = first.t;
        for (Pt p : trail) if (Math.hypot(p.x - first.x, p.y - first.y) <= 3 * density) begin = p.t; else break;
        boolean held = begin - first.t >= HOLD_MS;
        Pt near = last;
        for (Pt p : trail) if (last.t - p.t >= 80) near = p;
        boolean stopsDead = Math.hypot(last.x - near.x, last.y - near.y) < slop / 2;
        long real = Math.max(16, last.t - begin), dur = Math.min(real, 700);
        int n = (int) Math.max(1, Math.min(24, dur / 16));

        float x = cx(first.x), y = cy(first.y);
        StrokeDescription s = null;
        if (held) { s = new StrokeDescription(dot(x, y), 0, LONG_PRESS_MS, true); play(s, null, null); }
        int k = 0;
        for (int i = 1; i <= n; i++) {
            long t = begin + real * i / n;
            while (k < trail.size() - 1 && trail.get(k + 1).t <= t) k++;
            Pt p = trail.get(k), r = trail.get(Math.min(k + 1, trail.size() - 1));
            float f = r.t > p.t ? clamp((t - p.t) / (float) (r.t - p.t), 0, 1) : 0;
            float nx = cx(i == n ? last.x : p.x + (r.x - p.x) * f), ny = cy(i == n ? last.y : p.y + (r.y - p.y) * f);
            Path path = new Path();
            path.moveTo(x, y);
            if (nx != x || ny != y) path.lineTo(nx, ny);
            boolean more = i < n || stopsDead;
            long ms = Math.max(1, dur * i / n - dur * (i - 1) / n);
            s = s == null ? new StrokeDescription(path, 0, ms, more) : s.continueStroke(path, 0, ms, more);
            play(s, null, null);
            x = nx; y = ny;
        }
        if (stopsDead) play(s.continueStroke(dot(x, y), 0, 60, false), null, null);
    }

    // ---------------------------------------------------------------- hands-free slide

    private int auto;                                // 0 off; +n page moves down, -n up, n = speed step
    private int autoRun;
    private float ax, ay;
    private StrokeDescription leg;
    private float legAt;
    private long legEnds;

    private void startAuto(float x, float y) {
        auto = 3; ax = x; ay = y;
        showPill("Sliding ↓  speed 3   ·   wheel changes speed, click stops", 2600);
        restartLeg();
    }

    private void changeAuto(int by) {
        int a = auto + by;
        if (a == 0) a = by;
        auto = Math.max(-AUTO_SPEED.length, Math.min(AUTO_SPEED.length, a));
        showPill("Sliding " + (auto > 0 ? "↓" : "↑") + "  speed " + Math.abs(auto), 1100);
        restartLeg();
    }

    private void restartLeg() {
        autoRun++;
        leg = null;
        h.removeCallbacks(autoStep);
        autoStep(true);
    }

    private void stopAuto() {
        if (auto == 0) return;
        auto = 0; autoRun++; leg = null;
        h.removeCallbacks(autoStep);
        showPill("Stopped", 700);
    }

    private final Runnable autoStep = () -> autoStep(false);

    private void autoStep(boolean fresh) {
        if (auto == 0) return;
        final int run = autoRun;
        int s = auto > 0 ? -1 : 1;                    // finger direction
        float v = AUTO_SPEED[Math.abs(auto) - 1] * density;
        float top = 56 * density, bottom = height - 56 * density;
        long now = SystemClock.uptimeMillis();
        Runnable again = () -> h.postDelayed(() -> { if (run == autoRun && auto != 0) restartLeg(); }, 30);

        if (leg == null) {
            float mid = top + (bottom - top) * (s < 0 ? 0.6f : 0.4f);
            legAt = cy(s < 0 ? clamp(Math.max(ay, mid), top, bottom) : clamp(Math.min(ay, mid), top, bottom));
            legEnds = now;
            // Get past the "is this a tap?" distance at once, unless the page is still coasting
            if (fresh || v < minFling * 1.3f) {
                float to = q(legAt + s * (slop + 1));
                leg = new StrokeDescription(line(cx(ax), legAt, to), 0, 10, true);
                legAt = to; legEnds += 10;
                play(leg, null, again);
            }
        }
        long ms = 400;
        float room = s < 0 ? legAt - top : bottom - legAt;
        boolean end = room <= v * ms / 1000;
        if (end) ms = Math.max(8, (long) (room * 1000 / v));
        float to = q(legAt + s * Math.min(room, v * ms / 1000));
        Path p = line(cx(ax), legAt, to);
        leg = leg == null ? new StrokeDescription(p, 0, ms, !end) : leg.continueStroke(p, 0, ms, !end);
        legAt = to;
        legEnds = Math.max(legEnds, now) + ms;
        if (end) {
            play(leg, () -> { if (run == autoRun && auto != 0) { leg = null; autoStep(false); } }, again);
        } else {
            play(leg, null, again);
            h.postAtTime(autoStep, legEnds - 90);
        }
    }

    // ---------------------------------------------------------------- helpers

    private void play(StrokeDescription s, Runnable done, Runnable cancelled) {
        GestureDescription g = new GestureDescription.Builder().setDisplayId(displayId).addStroke(s).build();
        dispatchGesture(g, done == null && cancelled == null ? null : new GestureResultCallback() {
            @Override public void onCompleted(GestureDescription d) { log("done"); if (done != null) done.run(); }
            @Override public void onCancelled(GestureDescription d) { log("cancelled"); if (cancelled != null) cancelled.run(); }
        }, h);
    }

    private static void log(String m) { if (LOG) android.util.Log.d("SmoothWheel", m); }

    private StrokeDescription hold(float x, float y, long ms) { return new StrokeDescription(dot(cx(x), cy(y)), 0, ms); }
    private static Path dot(float x, float y) { Path p = new Path(); p.moveTo(x, y); return p; }
    private static Path line(float x, float y0, float y1) {
        Path p = new Path(); p.moveTo(x, y0); if (y1 != y0) p.lineTo(x, y1); return p;
    }
    private static float clamp(float v, float lo, float hi) { return Math.max(lo, Math.min(hi, v)); }
    /** Eighth-pixel grid: continued strokes must meet at bit-identical points. */
    private static float q(float v) { return Math.round(v * 8) / 8f; }
    private float cx(float x) { return q(clamp(x, 0, width - 1)); }
    private float cy(float y) { return q(clamp(y, 0, height - 1)); }

    private TextView pill;
    private WindowManager pillWm;
    private final Runnable hidePill = this::hidePill;

    private void showPill(String text, long ms) {
        hidePill();
        try {
            Display d = getSystemService(DisplayManager.class).getDisplay(displayId);
            if (d == null) return;
            Context c = createDisplayContext(d);
            TextView t = new TextView(c);
            int pad = (int) (14 * density);
            t.setPadding(pad * 3 / 2, pad * 2 / 3, pad * 3 / 2, pad * 2 / 3);
            t.setText(text); t.setTextColor(0xFFFFFFFF); t.setTextSize(15);
            t.setBackgroundResource(R.drawable.pill);
            WindowManager.LayoutParams lp = new WindowManager.LayoutParams(-2, -2,
                    WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE | WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
                    PixelFormat.TRANSLUCENT);
            lp.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
            lp.y = (int) (32 * density);
            pillWm = c.getSystemService(WindowManager.class);
            pillWm.addView(t, lp);
            pill = t;
            h.postDelayed(hidePill, ms);
        } catch (RuntimeException ignored) { /* the label is optional */ }
    }

    private void hidePill() {
        h.removeCallbacks(hidePill);
        if (pill != null) try { pillWm.removeViewImmediate(pill); } catch (RuntimeException ignored) { }
        pill = null;
    }
}
