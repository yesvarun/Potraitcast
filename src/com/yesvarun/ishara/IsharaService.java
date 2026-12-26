package com.yesvarun.ishara;

import android.accessibilityservice.AccessibilityService;
import android.content.Intent;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import android.view.accessibility.AccessibilityEvent;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Runs a live conversation from one press of the blue button to the next. Between conversations it does nothing:
 * the microphone is closed, the screen is not read and nothing is sent.
 */
public final class IsharaService extends AccessibilityService {
    static volatile IsharaService live;

    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private Store store;
    private Overlay overlay;
    private Hands hands;
    private volatile long lastChange;
    private volatile Talk talk;

    @Override protected void onServiceConnected() {
        store = new Store(this);
        overlay = new Overlay(this, store);
        hands = new Hands(this, store, overlay, new Hands.Owner() {
            @Override public void ask(String q, Runnable yes) {
                Talk t = talk;
                overlay.ask(q, ok -> worker.execute(() -> {
                    if (talk != t || t == null) return;                     // the conversation is over
                    if (ok) yes.run(); else tell("The owner tapped No. Do not do it, and do not try it another way.");
                }));
            }
            @Override public void options(String q, List<String> o) { overlay.options(q, o, c -> tell("The owner tapped the choice: " + c)); }
            @Override public void clearQuestion() { overlay.clearQuestion(); }
        });
        live = this;
        overlay.showBubble(store.bubble());
        Log.i("Ishara", "service on");
    }

    @Override public boolean onUnbind(Intent i) { shutDown(); return super.onUnbind(i); }
    @Override public void onDestroy() { shutDown(); super.onDestroy(); }

    private void shutDown() {
        if (live != this) return;
        live = null;
        stop(null);
        overlay.removeAll();
        worker.shutdown();
    }

    @Override public void onAccessibilityEvent(AccessibilityEvent e) {
        lastChange = SystemClock.uptimeMillis();
        Talk t = talk;
        if (t != null && e.getEventType() == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) t.eyes.wake(true);
    }
    @Override public void onInterrupt() {}

    Hands hands() { return hands; }
    boolean isTalking() { return talk != null; }
    void bubbleSetting() { overlay.showBubble(store.bubble()); }

    /** Waits until the screen has been still for a moment, or the time is up. */
    void settle(int most) {
        long start = SystemClock.uptimeMillis();
        Hands.nap(160);
        while (SystemClock.uptimeMillis() - start < most && SystemClock.uptimeMillis() - lastChange < 160) Hands.nap(40);
    }

    // ---- the conversation --------------------------------------------------------------------

    /** The blue button: start, or stop. */
    void toggle() { main.post(() -> { if (talk == null) start(null); else stop(null); }); }

    /** Typed words. Starts a conversation if there is none. */
    void say(String text) { main.post(() -> { Talk t = talk; if (t == null) start(text); else { t.eyes.wake(true); t.line.sendText(text); } }); }

    /** News from the phone to the model. */
    void tell(String text) { Talk t = talk; if (t != null) { t.eyes.wake(true); t.line.sendText("[Phone] " + text); } }

    private void start(String first) {
        if (store.apiKey().isEmpty()) { overlay.notice("Add your Gemini API key in the Ishara app first."); return; }
        if (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            overlay.notice("Allow the microphone in the Ishara app first.");
            return;
        }
        talk = new Talk(first);
        talk.begin();
    }

    private void stop(String why) {
        Talk t = talk;
        if (t == null) return;
        talk = null;
        t.end();
        overlay.live(false);
        overlay.clearQuestion();
        if (why != null) overlay.notice(why);
        Log.i("Ishara", "talk over" + (why == null ? "" : ": " + why));
    }

    private final class Talk implements LiveSession.Listener, Ears.Listener {
        final Mouth mouth = new Mouth(IsharaService.this);
        final Ears ears = new Ears(IsharaService.this, mouth, this);
        final LiveSession line = new LiveSession(store, facts(), this);
        final Eyes eyes = new Eyes(IsharaService.this, store, line);
        final long began = SystemClock.elapsedRealtime();
        final String first;
        private final StringBuilder heard = new StringBuilder(), spoken = new StringBuilder();
        private boolean newTurn = true;

        Talk(String f) { first = f; }

        void begin() {
            overlay.live(true);
            overlay.caption("Connecting…", true);
            ears.start();                       // words spoken while connecting are kept and sent
            line.connect();
            eyes.start();
            if (first != null) line.sendText(first);
        }

        void end() {
            ears.close();
            eyes.close();
            mouth.close();
            line.close();
            store.addTime((int) ((SystemClock.elapsedRealtime() - began) / 1000));
        }

        private boolean mine() { return talk == this; }

        // from Gemini
        @Override public void ready(boolean again) {
            if (!mine()) return;
            Log.i("Ishara", "ready ms=" + (SystemClock.elapsedRealtime() - began) + " again=" + again);
            if (!again) overlay.caption("Listening. Speak any time.", true);
            else { overlay.caption("", true); eyes.again(); }
        }
        @Override public void audio(byte[] pcm) { if (mine()) mouth.say(pcm); }
        @Override public void interrupted() { mouth.hush(); newTurn = true; }
        @Override public void turnDone() { newTurn = true; }
        @Override public void heard(String w) {
            if (!mine()) return;
            if (spoken.length() > 0) { heard.setLength(0); spoken.setLength(0); }
            heard.append(w);
            eyes.wake(false);
            overlay.caption(heard.toString().trim(), true);
        }
        @Override public void spoken(String w) {
            if (!mine()) return;
            if (newTurn) { spoken.setLength(0); newTurn = false; }
            spoken.append(w);
            eyes.wake(false);
            overlay.caption(spoken.toString().trim(), false);
        }
        @Override public void tool(LiveSession.Call c) {
            if (!mine()) return;
            long asked = SystemClock.elapsedRealtime();
            eyes.wake(false);
            worker.execute(() -> {
                if (!mine() || c.cancelled) { Log.i("Ishara", "skipped " + c.name); return; }
                Hands.Done d;
                try { d = hands.run(c.name, c.args); }
                catch (RuntimeException e) { Log.e("Ishara", "action " + c.name, e); d = new Hands.Done("That did not work. The phone reported an error.", null); }
                Log.i("Ishara", "did " + c.name + " ms=" + (SystemClock.elapsedRealtime() - asked) + " " + d.result.replace('\n', ' '));
                if (!mine()) return;
                eyes.wake(true);
                line.answer(c, d.result, d.screen == null ? "" : d.screen.text());
            });
        }
        @Override public void reconnecting() { if (mine()) overlay.caption("Reconnecting…", true); }
        @Override public void ended(String why) { main.post(() -> { if (mine()) stop(why); }); }

        // from the microphone
        private boolean wasVoice;
        @Override public void sound(byte[] pcm) { if (mine()) line.sendAudio(pcm); }
        @Override public void level(float v, boolean voice) {
            overlay.level(voice ? v : 0);
            if (voice && !wasVoice) eyes.wake(true);        // a fresh look when the owner starts to speak
            wasVoice = voice;
        }
        @Override public void broken() { main.post(() -> { if (mine()) stop("Another app is using the microphone, or it is not allowed."); }); }
    }

    /** The instructions, plus what is true right now. */
    private String facts() {
        String now = new SimpleDateFormat("EEEE d MMMM yyyy, HH:mm", Locale.ENGLISH).format(new Date());
        return Prompt.SYSTEM + "\nRight now\n- It is " + now + " (" + TimeZone.getDefault().getID() + ").\n- Installed apps: "
                + String.join(", ", Hands.appNames(this, store)) + ".\n"
                + (store.video() ? "" : "- The owner has turned the screen video off. Use read_screen to see.\n");
    }
}
