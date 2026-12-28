package com.yesvarun.ishara;

import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.Map;

/**
 * Decides which sound is the owner's. When the phone is quiet, everything goes through. While Ishara talks, its own
 * voice comes back into the microphone, from a TV often much later and louder. That echo rises and falls exactly like
 * what was played, so it is recognised by its rhythm: this finds the delay and the strength, and lets through only
 * what does not fit. While a song or video plays it learns the usual level of that instead.
 */
final class MicGate {
    interface Sink { void send(byte[] frame); }

    private static final int LEAD = 14, CLOSE_AFTER = 30;                     // frames of 32 ms
    private static final int KEEP = 128, FAR = 46, LONG = 36, SHORT = 14;     // echoes up to 1.5 seconds late are found
    static final int LEARN_FIRST = 40;

    /** What was learned about one place the voice comes from. Kept while the app runs. */
    private static final class Place {
        final Level echo = new Level(0.30, 0.10);
        int lag = -1, sure, heard;
    }
    private static final Map<Integer, Place> PLACES = new HashMap<>();

    private final ArrayDeque<byte[]> lead = new ArrayDeque<>();
    private final Level song = new Level(700, 250);
    private final double[] mic = new double[KEEP], own = new double[KEEP];
    private Place p;
    private int place = -1, at, recent, quiet;
    private double noise = 150;
    private boolean open, active;

    MicGate() { place(0); }

    /** A running average and spread. */
    private static final class Level {
        double mean, spread;
        Level(double m, double s) { mean = m; spread = s; }
        void learn(double v, double rate) {
            double d = v - mean;
            mean += rate * d;
            spread += rate * (Math.abs(d) - spread);
        }
        double top() { return mean + 2.6 * spread; }
    }

    /** The voice comes from here now: phone, TV or earphones. Each has its own delay and strength. */
    void place(int where) {
        if (where == place) return;
        place = where;
        synchronized (PLACES) { p = PLACES.computeIfAbsent(where, k -> new Place()); }
    }
    static void forget() { synchronized (PLACES) { PLACES.clear(); } }

    boolean isOpen() { return open; }
    double noise() { return noise; }
    /** Ishara's voice is, or may still be, in the air. */
    boolean isActive() { return active; }
    /** How late the echo comes, in frames, or -1 while that is not sure. */
    int delay() { return p.sure > 1 ? p.lag : -1; }
    /** The voice clearly comes back into the microphone here, so this is no earphone. */
    boolean hearsItself() { return p.sure > 2; }

    private double own(int back) { return at - 1 - back < 0 ? 0 : own[Math.floorMod(at - 1 - back, KEEP)]; }
    private double mic(int back) { return at - 1 - back < 0 ? 0 : mic[Math.floorMod(at - 1 - back, KEEP)]; }
    private double ownMax(int from, int to) { double m = 0; for (int i = Math.max(0, from); i <= to; i++) m = Math.max(m, own(i)); return m; }

    /** How alike the last n microphone levels and the played levels of a moment earlier are: 1 is the same rhythm. */
    private double alike(int n, int lag) {
        double sx = 0, sy = 0, sxx = 0, syy = 0, sxy = 0;
        for (int i = 0; i < n; i++) {
            double x = Math.log(own(i + lag) + 60), y = Math.log(mic(i) + noise + 20);
            sx += x; sy += y; sxx += x * x; syy += y * y; sxy += x * y;
        }
        double vx = sxx - sx * sx / n, vy = syy - sy * sy / n;
        return vx < 0.06 * n || vy < 0.01 * n ? 0 : (sxy - sx * sy / n) / Math.sqrt(vx * vy);
    }

    /** Looks for the delay. Returns how alike the best one is. */
    private double search() {
        double best = 0;
        int lag = -1;
        for (int l = 0; l < FAR; l++) { double a = alike(LONG, l); if (a > best) { best = a; lag = l; } }
        if (best > 0.78) {
            if (p.lag >= 0 && Math.abs(lag - p.lag) <= 2) { p.sure = Math.min(8, p.sure + 1); p.lag = lag; }
            else if (p.sure > 0) p.sure--;
            else { p.lag = lag; p.sure = 1; }
        }
        return best;
    }

    /**
     * @param level  how loud Ishara's own voice is being played at this moment, 0 when silent
     * @param other  true when another app is playing sound
     * @param ease   1 is normal. Smaller lets quieter voices interrupt.
     * @param strict nothing at all passes while Ishara talks
     */
    void push(byte[] frame, double rms, double level, boolean other, double ease, boolean strict, Sink sink) {
        mic[at % KEEP] = rms;
        own[at % KEEP] = level;
        at++;
        boolean known = p.lag >= 0 && p.sure > 1;
        active = ownMax(0, known ? p.lag + 12 : FAR) >= 60;
        if (!active && !other) {
            noise += (rms < noise ? 0.2 : 0.004) * (rms - noise);
            if (open && ++quiet > CLOSE_AFTER) { open = false; quiet = 0; }
            lead.clear();
            recent = 0;
            sink.send(frame);
            return;
        }
        double floor = noise * 2.5 + 180;
        // With a known delay the microphone is compared with exactly what was played then.
        double played = !active ? 0 : known ? ownMax(p.lag - 2, p.lag + 5) : ownMax(0, FAR);
        double expected = active ? Math.max(played * (p.echo.top() + 0.02), other ? song.top() : 0) : song.top();
        boolean voice = rms > Math.max(floor, expected * 1.15 * ease);
        recent = (recent << 1 | (voice ? 1 : 0)) & 0x1F;
        boolean echo = false;
        if (active) {
            if (level >= 60) p.heard++;
            double like = at % 4 == 0 ? search() : 0;
            echo = like > 0.78 || p.lag >= 0 && p.sure > 0 && alike(open ? 24 : SHORT, p.lag) > 0.8;
        }
        if (open) {
            if (active && (strict || echo)) { open = false; recent = 0; quiet = 0; }          // it was the echo after all
            else {
                sink.send(frame);
                quiet = voice ? 0 : quiet + 1;
                if (quiet > CLOSE_AFTER) { open = false; recent = 0; }
                return;
            }
        }
        // A sudden loud sound teaches slowly, so the owner's first word is not mistaken for echo.
        boolean first = active && p.heard < LEARN_FIRST;
        double rate = echo || first ? 0.12 : voice ? 0.01 : 0.05;
        if (!active) song.learn(rms, voice ? 0.015 : 0.06);
        else if (played >= 60) p.echo.learn(Math.min(12, rms / played), rate);
        lead.add(frame);
        if (lead.size() > LEAD) lead.poll();
        if (Integer.bitCount(recent) < 3 || active && (strict || echo || first)) { sink.send(new byte[frame.length]); return; }
        open = true;
        quiet = 0;
        for (byte[] f : lead) sink.send(f);                                    // the start of the word is not lost
        lead.clear();
    }
}
