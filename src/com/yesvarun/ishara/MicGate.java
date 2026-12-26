package com.yesvarun.ishara;

import java.util.ArrayDeque;

/**
 * Keeps Ishara from hearing its own voice or the song that is playing. While the phone makes sound, only a voice
 * clearly louder than that sound is let through. When the phone is quiet everything is let through.
 */
final class MicGate {
    private static final int LEAD = 10, OPEN_AFTER = 4, CLOSE_AFTER = 28;     // frames of 32 ms
    private final ArrayDeque<byte[]> lead = new ArrayDeque<>();
    private double echo = 900;
    private int loud, quiet;
    private boolean open;

    interface Sink { void send(byte[] frame); }

    boolean isOpen() { return open; }

    void push(byte[] frame, double rms, boolean phoneIsLoud, Sink sink) {
        if (!phoneIsLoud) { open = false; loud = 0; lead.clear(); sink.send(frame); return; }
        double gate = Math.max(700, echo * 2.2);
        if (rms > gate) { loud++; quiet = 0; } else { quiet++; if (loud > 0) loud--; }
        if (!open) {
            echo = echo * 0.94 + Math.min(rms, echo * 3 + 200) * 0.06;
            lead.add(frame);
            if (lead.size() > LEAD) lead.poll();
            if (loud < OPEN_AFTER) { sink.send(new byte[frame.length]); return; }
            open = true;
            for (byte[] f : lead) sink.send(f);                 // the start of the word is not lost
            lead.clear();
            return;
        }
        sink.send(frame);
        if (quiet > CLOSE_AFTER) { open = false; loud = 0; }
    }
}
