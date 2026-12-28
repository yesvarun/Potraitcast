package com.yesvarun.ishara;

import android.app.KeyguardManager;
import android.accessibilityservice.AccessibilityService;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Rect;
import android.hardware.HardwareBuffer;
import android.os.PowerManager;
import android.os.SystemClock;
import android.util.Log;
import android.view.Display;

import java.io.ByteArrayOutputStream;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/**
 * The live picture of the screen. Gemini accepts one frame a second, so that is the pace while the owner and Ishara
 * are busy. When nothing changes nothing is sent, and when nobody has spoken for a minute the pace drops.
 */
final class Eyes {
    private static final int SIDE = 1024, GX = 20, GY = 40;
    private final IsharaService s;
    private final Store store;
    private final LiveSession line;
    private final Thread thread = new Thread(this::run, "eyes");
    private final Object bell = new Object();
    private volatile boolean on = true, fresh;
    private volatile long busyAt = SystemClock.elapsedRealtime();
    private int[] last;
    private long sentAt;
    private boolean hidden;

    Eyes(IsharaService service, Store st, LiveSession l) { s = service; store = st; line = l; }
    void start() { thread.start(); }
    void close() { on = false; synchronized (bell) { bell.notifyAll(); } }

    /** Something is happening: look now, and keep the fast pace. */
    void wake(boolean lookNow) {
        busyAt = SystemClock.elapsedRealtime();
        if (lookNow) synchronized (bell) { fresh = true; bell.notifyAll(); }
    }

    /** A new connection has not seen the screen yet. */
    void again() { last = null; wake(true); }

    private void run() {
        while (on) {
            try { look(); } catch (RuntimeException e) { Log.w("Ishara", "eyes", e); }
            int used = store.paid() ? 0 : line.lastMinute();
            long gap = SystemClock.elapsedRealtime() - busyAt < 60000 ? 1000 : 5000;
            if (SystemClock.elapsedRealtime() - busyAt > 10000 && s.hands().player.playing()) gap = Math.max(gap, 4000);     // just watching
            if (used > 38000) gap = Math.max(gap, 3000);        // keep room for the owner's words
            synchronized (bell) {
                long until = SystemClock.elapsedRealtime() + gap;
                try {
                    while (on && !fresh && SystemClock.elapsedRealtime() < until) bell.wait(Math.max(1, until - SystemClock.elapsedRealtime()));
                } catch (InterruptedException e) { return; }
                fresh = false;
            }
            long early = 1000 - (SystemClock.elapsedRealtime() - sentAt);
            if (early > 0) SystemClock.sleep(early);            // never above one frame a second
        }
    }

    private void look() {
        if (!line.isReady() || !store.paid() && line.lastMinute() > 52000) return;
        if (!store.video() || !s.getSystemService(PowerManager.class).isInteractive()
                || s.getSystemService(KeyguardManager.class).isKeyguardLocked()) return;
        Rect d = s.hands().display();
        if (Screen.look(s, store, d).privateApp != null) { cover(d); return; }
        Bitmap full = capture(s);
        if (full == null) return;
        int[] print = fingerprint(full);
        long now = SystemClock.elapsedRealtime();
        if (last != null && !hidden && same(last, print) && now - sentAt < 25000) return;
        Screen sc = Screen.read(s, store, d);                   // where the private fields are, and a second check
        if (sc.privateApp != null) { cover(d); return; }
        float k = Math.min(1f, (float) SIDE / Math.max(full.getWidth(), full.getHeight()));
        Bitmap small = Bitmap.createScaledBitmap(full, Math.round(full.getWidth() * k), Math.round(full.getHeight() * k), true);
        small = paint(small, sc, d);
        if (send(small, print)) hidden = false;
    }

    private boolean send(Bitmap b, int[] print) {
        ByteArrayOutputStream o = new ByteArrayOutputStream(80000);
        b.compress(Bitmap.CompressFormat.JPEG, 65, o);
        if (!line.sendFrame(o.toByteArray())) return false;
        last = print;
        if (sentAt > 0) Log.i("Ishara", "picture sent after ms=" + (SystemClock.elapsedRealtime() - sentAt));
        sentAt = SystemClock.elapsedRealtime();
        return true;
    }

    /** One black frame, so the model does not go on believing the old picture. */
    private void cover(Rect d) {
        if (hidden) return;
        Bitmap b = Bitmap.createBitmap(512, Math.max(64, 512 * d.height() / Math.max(1, d.width())), Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        c.drawColor(Color.BLACK);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setColor(Color.WHITE);
        p.setTextSize(48);
        p.setTextAlign(Paint.Align.CENTER);
        c.drawText("Private", 256, b.getHeight() / 2f, p);
        hidden = send(b, null);
    }

    /** One sharp picture for the planner, with private fields painted over. Null when something private is in front. */
    static byte[] shot(IsharaService s, Store store) {
        Rect d = s.hands().display();
        if (Screen.look(s, store, d).privateApp != null) return null;
        Bitmap full = capture(s);
        for (int i = 0; i < 4 && full == null; i++) { SystemClock.sleep(370); full = capture(s); }              // Android allows only a few a second
        Screen sc = Screen.read(s, store, d);
        if (full == null || sc.privateApp != null) return null;
        float k = Math.min(1f, 1280f / Math.max(full.getWidth(), full.getHeight()));
        Bitmap b = paint(Bitmap.createScaledBitmap(full, Math.round(full.getWidth() * k), Math.round(full.getHeight() * k), true), sc, d);
        ByteArrayOutputStream o = new ByteArrayOutputStream(160000);
        b.compress(Bitmap.CompressFormat.JPEG, 75, o);
        return o.toByteArray();
    }

    private static Bitmap paint(Bitmap small, Screen sc, Rect d) {
        if (!small.isMutable()) small = small.copy(Bitmap.Config.ARGB_8888, true);
        if (sc.secrets.isEmpty()) return small;
        Canvas c = new Canvas(small);
        Paint p = new Paint();
        p.setColor(Color.BLACK);
        float kx = (float) small.getWidth() / d.width(), ky = (float) small.getHeight() / d.height();
        for (Rect r : sc.secrets) c.drawRect(r.left * kx, r.top * ky, r.right * kx, r.bottom * ky, p);
        return small;
    }

    private static Bitmap capture(IsharaService s) {
        CountDownLatch done = new CountDownLatch(1);
        AtomicReference<Bitmap> got = new AtomicReference<>();
        s.takeScreenshot(Display.DEFAULT_DISPLAY, Runnable::run, new AccessibilityService.TakeScreenshotCallback() {
            @Override public void onSuccess(AccessibilityService.ScreenshotResult r) {
                try (HardwareBuffer b = r.getHardwareBuffer()) {
                    Bitmap hw = Bitmap.wrapHardwareBuffer(b, r.getColorSpace());
                    if (hw != null) got.set(hw.copy(Bitmap.Config.ARGB_8888, false));
                }
                done.countDown();
            }
            @Override public void onFailure(int code) { done.countDown(); }
        });
        try { done.await(2, TimeUnit.SECONDS); } catch (InterruptedException e) { return null; }
        return got.get();
    }

    private static int[] fingerprint(Bitmap b) {
        Bitmap t = Bitmap.createScaledBitmap(b, GX * 4, GY * 4, true);
        int[] px = new int[GX * GY * 16], g = new int[GX * GY];
        t.getPixels(px, 0, GX * 4, 0, 0, GX * 4, GY * 4);
        for (int i = 0; i < px.length; i++) {
            int c = px[i];
            g[(i / (GX * 4) / 4) * GX + (i % (GX * 4)) / 4] += Color.red(c) + 2 * Color.green(c) + Color.blue(c);
        }
        return g;
    }

    /** Ignores a blinking cursor or the clock, notices a new line of text. */
    private static boolean same(int[] a, int[] b) {
        int changed = 0;
        for (int i = GX; i < a.length; i++) if (Math.abs(a[i] - b[i]) > 64 * 3 && ++changed > 1) return false;
        return true;
    }
}
