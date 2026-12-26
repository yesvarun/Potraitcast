package com.yesvarun.ishara;

import java.util.ArrayDeque;

/**
 * Decides which sound is the owner's. When the phone is quiet, everything goes through. While Ishara talks, it knows how
 * loud it is playing its own voice, learns how much of that comes back into the microphone, and lets through anything
 * clearly above it. While a song or video plays it learns the usual level of that instead.
 */
final class MicGate {
    interface Sink { void send(byte[] frame); }

    private static final int LEAD = 12, CLOSE_AFTER = 30;                     // frames of 32 ms
    private final ArrayDeque<byte[]> lead = new ArrayDeque<>();
    private final Level echo = new Level(0.30, 0.10), song = new Level(700, 250);
    private double noise = 150;
    private int recent, quiet;
    private boolean open;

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

    boolean isOpen() { return open; }
    double noise() { return noise; }

    /**
     * @param own   how loud Ishara's own voice is being played right now, 0 when silent
     * @param other true when another app is playing sound
     * @param ease  1 is normal. Smaller lets quieter voices interrupt.
     */
    void push(byte[] frame, double rms, double own, boolean other, double ease, Sink sink) {
        if (own < 60 && !other) {
            noise += (rms < noise ? 0.2 : 0.004) * (rms - noise);
            if (open && ++quiet > CLOSE_AFTER) { open = false; quiet = 0; }
            lead.clear();
            recent = 0;
            sink.send(frame);
            return;
        }
        double floor = noise * 2.5 + 180;
        double expected = own >= 60 ? own * (echo.top() + 0.02) : song.top();
        boolean voice = rms > Math.max(floor, expected * 1.15 * ease);
        recent = (recent << 1 | (voice ? 1 : 0)) & 0x1F;
        if (open) {
            sink.send(frame);
            quiet = voice ? 0 : quiet + 1;
            if (quiet > CLOSE_AFTER) { open = false; recent = 0; }
            return;
        }
        // A sudden loud sound teaches slowly, so the owner's first word is not mistaken for echo.
        double rate = voice ? 0.015 : 0.06;
        if (own >= 60) echo.learn(Math.min(2.5, rms / own), rate); else song.learn(rms, rate);
        lead.add(frame);
        if (lead.size() > LEAD) lead.poll();
        if (Integer.bitCount(recent) < 3) { sink.send(new byte[frame.length]); return; }
        open = true;
        quiet = 0;
        for (byte[] f : lead) sink.send(f);                                    // the start of the word is not lost
        lead.clear();
    }
}
