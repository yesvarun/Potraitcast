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
    private Tv tv;
    private Wake wake;
    private Journal journal;
    private final android.content.BroadcastReceiver screen = new android.content.BroadcastReceiver() {
        @Override public void onReceive(android.content.Context c, Intent i) { wakeChanged(); }
    };
    private volatile long lastChange;
    private volatile Talk talk;

    @Override protected void onServiceConnected() {
        store = new Store(this);
        overlay = new Overlay(this, store);
        hands = new Hands(this, store, overlay, new Hands.Owner() {
            @Override public void ask(String q, Runnable yes) {
                Talk t = talk;
                overlay.ask(q, ok -> worker.execute(() -> {
                    if (talk != t) return;                                  // the conversation it belonged to is over
                    if (ok) yes.run(); else tell("The owner tapped No. Do not do it, and do not try it another way.");
                }));
            }
            @Override public void options(String q, List<String> o) { overlay.options(q, o, c -> tell("The owner tapped the choice: " + c)); }
            @Override public void clearQuestion() { overlay.clearQuestion(); }
        });
        tv = new Tv(this, store, overlay, hands, worker);
        journal = new Journal(this);
        wake = new Wake(this, store, heard -> main.post(() -> { if (talk == null && live == this) { Log.i("Ishara", "called"); start(null, heard); } }));
        android.content.IntentFilter f = new android.content.IntentFilter(Intent.ACTION_SCREEN_ON);
        f.addAction(Intent.ACTION_SCREEN_OFF);
        registerReceiver(screen, f);
        live = this;
        wakeChanged();
        main.postDelayed(this::offerWake, 4000);
        main.postDelayed(() -> { if (live == this) Team.get(this).getReady(); }, 15000);
        overlay.showBubble(store.bubble());
        Log.i("Ishara", "service on");
    }

    @Override public boolean onUnbind(Intent i) { shutDown(); return super.onUnbind(i); }
    @Override public void onDestroy() { shutDown(); super.onDestroy(); }

    private void shutDown() {
        if (live != this) return;
        live = null;
        tv.close();
        unregisterReceiver(screen);
        wake.close();
        stop(null);
        overlay.removeAll();
        worker.shutdown();
    }

    @Override public void onAccessibilityEvent(AccessibilityEvent e) {
        lastChange = SystemClock.uptimeMillis();
        Watch w = hands == null ? null : hands.watch;
        if (w != null) w.saw(e);
        Talk t = talk;
        if (t != null && e.getEventType() == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) t.eyes.wake(true);
    }
    @Override public void onInterrupt() {}
    @Override public void onConfigurationChanged(android.content.res.Configuration c) { super.onConfigurationChanged(c); if (overlay != null) overlay.turned(); }

    Hands hands() { return hands; }
    boolean isTalking() { return talk != null; }
    Mouth mouth() { Talk t = talk; return t == null ? null : t.mouth; }
    void breakVoiceForTest() { Mouth m = mouth(); if (m != null) m.breakForTest(); }

    /** The owner chose another speaker or microphone in the middle of a conversation. */
    void soundChanged() { Talk t = talk; if (t != null) { t.mouth.holdOthersDown(store.quietOthers()); t.ears.ease = store.ease(); t.mouth.choose(); t.ears.reopen(); } }

    private static final java.util.regex.Pattern FAILED = java.util.regex.Pattern.compile("^(Nothing here is called|The tap did not|It is gone|No text box|The text did not|The scroll did not|That did not work)");

    /** Words Gemini uses when something went wrong on its side. */
    private static final java.util.regex.Pattern SORRY = java.util.regex.Pattern.compile("(?iu)(gadbad|garbar|गड़बड|गड़बड़|ਗੜਬੜ|sorry|apolog|problem|issue|error|went wrong|माफ|ਮਾਫ|दिक्कत|ਦਿੱਕਤ|समस्या|ਸਮੱਸਿਆ|प्रॉब्लम|ਪ੍ਰੋਬਲਮ|एरर)");

    static final String[] TONGUES = {"the language of the owner's last sentence", "Punjabi, in natural Malwai speech", "Hindi", "English"};

    /** Said aloud or chosen in the app. Works at once, and stays. */
    String setLanguage(String name) {
        String n = name.toLowerCase(Locale.ROOT);
        store.language(n.startsWith("pun") ? 1 : n.startsWith("hin") ? 2 : n.startsWith("eng") ? 3 : 0);
        return "From now on answer in " + TONGUES[store.language()] + ".";
    }
    void languageChanged() { tell("The owner changed the language in the app. From now on answer in " + TONGUES[store.language()] + ". Do not reply to this."); }
    void bubbleSetting() { overlay.showBubble(store.bubble()); }

    /** Waits until the screen has been still for a moment, or the time is up. */
    void settle(int most) {
        long start = SystemClock.uptimeMillis();
        if (hands.player.playing()) most = Math.min(most, 750);         // a video never stands still
        Hands.nap(100);
        // First wait for the app to react at all. A busy phone can take a while, and the old screen would mislead.
        while (lastChange < start - 120 && SystemClock.uptimeMillis() - start < Math.min(most, 1100)) Hands.nap(30);
        while (SystemClock.uptimeMillis() - start < most && SystemClock.uptimeMillis() - lastChange < 160) Hands.nap(40);
    }

    /** True when there was something to hush. */
    boolean hush() {
        Talk t = talk;
        if (t == null || !t.mouth.isTalking()) return false;
        t.quiet();
        return true;
    }

    /** The phone has one screen, so a helper waits here for its turn. The voice's own jobs use the same queue. */
    Hands.Done onScreen(String who, java.util.function.BooleanSupplier stop, java.util.function.Function<java.util.function.BooleanSupplier, Hands.Done> job) throws Exception {
        java.util.concurrent.Future<Hands.Done> f = worker.submit(() -> {
            if (stop.getAsBoolean()) return new Hands.Done("Stopped.", null);
            overlay.notice(who + " is using the screen now.");
            return job.apply(() -> stop.getAsBoolean() || live != this);
        });
        while (true) {
            try { return f.get(500, java.util.concurrent.TimeUnit.MILLISECONDS); }
            catch (java.util.concurrent.TimeoutException e) { if (live != this) throw e; }
        }
    }

    /** One step of a job, for "Last steps". */
    void step(String what, org.json.JSONObject a, String result, String app) { journal.add(what, a, result, app); }
    boolean stopped() { return hands.stop.getAsBoolean(); }
    void caption(String words) { overlay.caption(words, false); }

    boolean changedSince(long uptime) { return lastChange > uptime; }

    // ---- "Hello Ishara" ----------------------------------------------------------------------

    boolean wakes() { return store.wake() == 1 && !store.asleep(); }

    /** Listens for the call only when it is wanted, the screen is on and no conversation is going. */
    void wakeChanged() {
        main.post(() -> {
            if (live != this) return;
            wake.listen(wakes() && talk == null && getSystemService(android.os.PowerManager.class).isInteractive()
                    && checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) == android.content.pm.PackageManager.PERMISSION_GRANTED);
        });
    }

    /** Asked once: an open microphone is the owner's choice. */
    private void offerWake() {
        if (live != this || talk != null || store.wake() != 0 || store.apiKey().isEmpty() || overlay.isAsking()) return;
        overlay.offer("Start by voice?\n\nSay “Hello Ishara” and it listens, without a tap. For this the phone's microphone stays open while the screen is on. "
                + "That sound is only checked on this phone. Nothing is sent until you say it.", "No", "Yes", a -> {
            if (a != Overlay.YES && a != Overlay.NO) return;
            store.wake(a == Overlay.YES ? 1 : 2);
            wakeChanged();
            overlay.notice(a == Overlay.YES ? "Say “Hello Ishara” any time the screen is on." : "The blue button starts it. You can change this in the app.");
        });
    }

    /** Ends the conversation after the goodbye. Off means the call is not listened for either, until the next tap. */
    void finish(boolean off) {
        Talk t = talk;
        long from = SystemClock.elapsedRealtime();
        if (t == null) return;
        if (off) store.asleep(true);
        main.postDelayed(new Runnable() {
            @Override public void run() {
                if (talk != t) return;
                long past = SystemClock.elapsedRealtime() - from;
                if (past < 2200 || t.mouth.isTalking() && past < 8000) { main.postDelayed(this, 200); return; }
                stop(null);
                if (off) overlay.notice("Ishara is off. Tap the blue button to use it again.");
            }
        }, 300);
    }

    /** Smooth Wheel or Portrait Cast, by voice. */
    String helper(int i, String v) { return tv.now(i, v); }

    // ---- the conversation --------------------------------------------------------------------

    /** The blue button: start, or stop. */
    void toggle() { main.post(() -> { if (talk == null) start(null); else stop(null); }); }

    /** Typed words. Starts a conversation if there is none. */
    void say(String text) { main.post(() -> { Talk t = talk; if (t == null) start(text); else { t.eyes.wake(true); t.line.sendText(text); } }); }

    /** News from the phone to the model. */
    void tell(String text) { Talk t = talk; if (t != null) { t.eyes.wake(true); t.line.sendText("[Phone] " + text); } }

    private void start(String first) { start(first, null); }

    private void start(String first, byte[] call) {
        store.asleep(false);
        wake.listen(false);
        if (!begin(first, call)) wakeChanged();
    }

    private boolean begin(String first, byte[] call) {
        if (store.apiKey().isEmpty()) { overlay.notice("Add your Gemini API key in the Ishara app first."); return false; }
        if (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            overlay.notice("Allow the microphone in the Ishara app first.");
            return false;
        }
        talk = new Talk(first);
        // "Hello Ishara, play a song": the song is not lost. This goes first, then the microphone follows.
        for (int i = 0; call != null && i < call.length; i += 3200) talk.line.sendAudio(java.util.Arrays.copyOfRange(call, i, Math.min(call.length, i + 3200)));
        talk.begin();
        return true;
    }

    private void stop(String why) {
        Talk t = talk;
        if (t == null) return;
        talk = null;
        hands.watch = null;
        t.end();
        journal.save();
        wakeChanged();
        main.postDelayed(this::offerWake, 1500);
        overlay.live(false);
        overlay.clearQuestion();
        if (why != null) overlay.notice(why);
        Log.i("Ishara", "talk over" + (why == null ? "" : ": " + why));
    }

    private final class Talk implements LiveSession.Listener, Ears.Listener {
        final Mouth mouth = new Mouth(IsharaService.this, store, why -> overlay.caption(why, true));
        final Ears ears = new Ears(IsharaService.this, mouth, store, this);
        final LiveSession line = new LiveSession(store, facts(), this);
        final Eyes eyes = new Eyes(IsharaService.this, store, line);
        final long began = SystemClock.elapsedRealtime();
        final String first;
        private final StringBuilder heard = new StringBuilder(), spoken = new StringBuilder();
        private boolean newTurn = true;
        private volatile int plan;              // goes up when the owner speaks, so older steps are not carried out
        private String lastSpoken = "", sorry = "";
        private volatile long voiceAt, toolAt;
        private final java.util.Set<String> toldAbout = new java.util.HashSet<>();      // these two only on the worker
        private int fails;

        Talk(String f) { first = f; }

        void begin() {
            overlay.live(true);
            overlay.caption("Connecting…", true);
            mouth.holdOthersDown(store.quietOthers());
            ears.ease = store.ease();
            ears.start();                       // words spoken while connecting are kept and sent
            line.connect();
            eyes.start();
            warmUp();
            if (first != null) line.sendText(first);
        }

        /** Fetches the usual newspaper before it is asked for. */
        private void warmUp() {
            if (!hands.memory.on()) return;
            for (Memory.Habit h : hands.memory.habits(6)) {
                if (!h.kind.equals("news")) continue;
                String w = h.what.toLowerCase(Locale.ROOT), section = w.contains("(") ? w.replaceAll(".*\\(|\\).*", "") : "";
                String source = w.startsWith("the tribune") ? "tribune" : w.replace(' ', '_');
                new Thread(() -> { try { News.load(News.address(source, section, "")); Log.i("Ishara", "news ready " + source); } catch (java.io.IOException ignored) {} }).start();
                return;
            }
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
            back = 0;
            Log.i("Ishara", "model=" + line.model());
            if (!again) journal.note("talk began: Ishara " + BuildConfig.VERSION_NAME + ", " + line.model() + ", thinking " + (line.thinks() ? "on" : "off") + ", key " + (store.paid() ? "paid" : "free")
                    + ", Android " + android.os.Build.VERSION.RELEASE);
            Log.i("Ishara", "ready ms=" + (SystemClock.elapsedRealtime() - began) + " again=" + again);
            if (!again) overlay.caption("Ishara " + BuildConfig.VERSION_NAME + " is listening. Speak any time.", true);
            else { overlay.caption("", true); eyes.again(); }
        }
        private volatile boolean ignoring, ignoreSeen;      // Gemini is answering Ishara's own echo
        private volatile long ignoreFrom, spokeUntil, skipFrom;       // skipFrom: the owner hushed this answer
        private int echoed;

        /** The owner held the blue button: stop this answer and listen now. */
        void quiet() { skipFrom = SystemClock.elapsedRealtime(); plan++; mouth.hush(); Log.i("Ishara", "hushed by the owner"); overlay.caption("Listening…", true); }

        private boolean ignore() {
            if (!ignoring) return false;
            if (SystemClock.elapsedRealtime() - ignoreFrom > 9000) { ignoring = false; return false; }
            return ignoreSeen = true;
        }

        @Override public void audio(byte[] pcm) {
            if (!mine() || ignore()) return;
            if (skipFrom > 0 && SystemClock.elapsedRealtime() - skipFrom < 8000) return;
            skipFrom = 0;
            mouth.say(pcm);
            spokeUntil = Math.max(spokeUntil, SystemClock.elapsedRealtime()) + pcm.length / 48;
        }
        /** The owner spoke over Ishara, or gave a new instruction in the middle of a job. */
        @Override public void interrupted() {
            plan++;
            skipFrom = 0;
            mouth.hush();
            spokeUntil = Math.min(spokeUntil, SystemClock.elapsedRealtime());
            newTurn = true;
            Log.i("Ishara", "steered");
        }
        @Override public void turnDone() {
            newTurn = true;
            skipFrom = 0;
            if (ignoring && ignoreSeen) { ignoring = false; heard.setLength(0); }
            if (mine() && SORRY.matcher(lastSpoken).find() && !lastSpoken.equals(sorry)) { sorry = lastSpoken; journal.note("Ishara said: " + Screen.cut(sorry, 140)); }
        }
        @Override public void note(String what) { if (mine()) journal.note(what); }
        @Override public void heard(String w) {
            if (!mine()) return;
            if (spoken.length() > 0) { heard.setLength(0); spoken.setLength(0); }
            heard.append(w);
            // New words that began after the last step was planned: a change of course while it works silently.
            if (voiceAt > toolAt + 150 && toolAt > 0) { plan++; toolAt = 0; Log.i("Ishara", "steered while working"); }
            eyes.wake(false);
            // Heard its own voice from the speaker or the TV: that is not a request. Drop the answer to it.
            boolean self = SystemClock.elapsedRealtime() < spokeUntil + 6000 && echoes(heard.toString(), lastSpoken);
            if (self && !ignoring) {
                ignoring = true;
                ignoreSeen = false;
                ignoreFrom = SystemClock.elapsedRealtime();
                mouth.hush();
                echoed++;
                Log.i("Ishara", "heard itself, times=" + echoed);
                journal.note("heard its own voice from " + (mouth.place().isEmpty() ? "the speaker" : mouth.place()));
                if (echoed == 2) { ears.strict = true; overlay.notice("I hear my own voice from the speaker. For now I listen after I finish talking. With earphones you can talk over me."); }
            } else if (!self) ignoring = false;
            if (ignoring) return;
            overlay.caption(heard.toString().trim(), true);
        }
        @Override public void spoken(String w) {
            if (!mine()) return;
            if (ignore()) return;
            if (newTurn) { spoken.setLength(0); newTurn = false; }
            spoken.append(w);
            lastSpoken = spoken.toString();
            eyes.wake(false);
            overlay.caption(spoken.toString().trim(), false);
        }
        @Override public void tool(LiveSession.Call c) {
            if (!mine()) return;
            if (ignore()) { line.answer(c, "Not done: those words were your own voice coming back, not the owner. Stay silent and wait for the owner.", ""); return; }
            long asked = SystemClock.elapsedRealtime();
            int then = plan;
            toolAt = asked;
            eyes.wake(false);
            worker.execute(() -> {
                if (!mine() || c.cancelled) { Log.i("Ishara", "skipped " + c.name); return; }
                if (then != plan) {
                    Log.i("Ishara", "held back " + c.name);
                    line.answer(c, "Not done, because the owner spoke first. Follow what they just said. If it does not change the plan, carry on.", "");
                    return;
                }
                Hands.Done d;
                hands.stop = () -> then != plan || !mine() || c.cancelled;
                try { d = hands.run(c.name, c.args); }
                catch (RuntimeException e) { Log.e("Ishara", "action " + c.name, e); d = new Hands.Done("That did not work this way. Try another way.", null);
                    StackTraceElement[] st = e.getStackTrace();
                    journal.note("error in " + c.name + ": " + e + (st.length > 0 ? " at " + st[0] : "")); }
                String app = d.screen == null || d.screen.privateApp != null ? "" : d.screen.app;
                journal.add(c.name, c.args, d.result, app);
                String note = "";
                if (!app.isEmpty() && hands.memory.on() && toldAbout.add(d.screen.pkg)) {
                    List<String> tips = hands.lessons.tips(d.screen.pkg);
                    if (!tips.isEmpty()) note = "What you learned about " + app + " before: " + String.join(" ", tips) + "\n";
                }
                fails = FAILED.matcher(d.result).find() ? fails + 1 : 0;
                String help = fails >= 2 ? "\nThis is try number " + fails + " that failed. Do something different: call read_screen, look at the newest video, use x and y, or scroll. After one more, tell the owner and offer to watch them do it." : "";
                Log.i("Ishara", "did " + c.name + " ms=" + (SystemClock.elapsedRealtime() - asked) + " " + d.result.replace('\n', ' '));
                if (!mine()) return;
                eyes.wake(true);
                line.answer(c, note + d.result + help, d.screen == null ? "" : hands.player.note(d.screen) + d.screen.text());
            });
        }
        @Override public void reconnecting() { if (mine()) overlay.caption("Reconnecting…", true); }
        @Override public void pausing(int seconds) { main.post(() -> { back = SystemClock.elapsedRealtime() + seconds * 1000L; countDown(); }); }

        private long back;
        private void countDown() {
            long left = (back - SystemClock.elapsedRealtime() + 999) / 1000;
            if (!mine() || left <= 0) return;
            overlay.caption("The free limit for this minute is full. Back in " + left + " s, no need to tap.", true);
            main.postDelayed(this::countDown, 1000);
        }
        int waitLeft() { return (int) Math.max(0, (back - SystemClock.elapsedRealtime()) / 1000); }
        @Override public void ended(String why) { main.post(() -> { if (mine()) stop(why); }); }

        // from the microphone
        @Override public void notice(String t) { if (mine()) overlay.caption(t, true); }
        private boolean wasVoice;
        @Override public void sound(byte[] pcm) { if (mine()) line.sendAudio(pcm); }
        @Override public void level(float v, boolean voice) {
            overlay.level(voice ? v : 0);
            if (voice && !wasVoice) { voiceAt = SystemClock.elapsedRealtime(); eyes.wake(true); }      // a fresh look when the owner speaks
            wasVoice = voice;
        }
        @Override public void broken() { main.post(() -> { if (mine()) stop("Another app is using the microphone, or it is not allowed."); }); }
    }

    private static boolean echoes(String heard, String said) {
        String[] w = Screen.squash(heard).split(" ");
        String s = " " + Screen.squash(said) + " ";
        int hit = 0;
        for (String x : w) if (s.contains(" " + x + " ")) hit++;
        return w.length >= 4 && hit >= w.length * 0.75;
    }

    /** One line for the app: is it on, and is it listening. */
    String state() {
        Talk t = talk;
        if (t == null) return wake.isListening() ? "On. Say “Hello Ishara”." : store.asleep() ? "Switched off. Tap the blue button." : "On. Not listening.";
        long m = (SystemClock.elapsedRealtime() - t.began) / 60000;
        if (t.line.isReady()) return "Listening now" + (m > 0 ? ", for " + m + " min" : "") + (t.mouth.place().isEmpty() ? "" : ". Voice on " + t.mouth.place()) + ".";
        return t.waitLeft() > 0 ? "Limit full. Back in " + t.waitLeft() + " s." : "Connecting to Gemini…";
    }

    /** The instructions, plus what is true right now. */
    private String facts() {
        String now = new SimpleDateFormat("EEEE d MMMM yyyy, HH:mm", Locale.ENGLISH).format(new Date());
        return Prompt.SYSTEM + "\nRight now\n- It is " + now + " (" + TimeZone.getDefault().getID() + ").\n- Installed apps: "
                + String.join(", ", Hands.appNames(this, store)) + ".\n"
                + (store.language() == 0 ? "" : "- ANSWER ONLY IN " + (store.language() == 1 ? "PUNJABI" : store.language() == 2 ? "HINDI" : "ENGLISH")
                        + ". The owner chose this. They may still speak Punjabi, Hindi or English to you, so understand all three, but every reply is in "
                        + TONGUES[store.language()] + ".\n")
                + (store.overSpeaker() ? "" : "- While you talk through a loudspeaker the owner cannot be heard. So one short sentence at a time, then listen.\n")
                + (store.video() ? "" : "- The owner has turned the screen video off. Use read_screen to see.\n")
                + (store.wake() == 1 ? "- A conversation can begin with the owner saying \"Hello Ishara\". Answer that with one or two words, such as \"ਹਾਂ ਜੀ\", and do what follows it.\n" : "")
                + hands.memory.forModel() + (hands.memory.on() ? hands.lessons.forModel() : "");
    }
}
