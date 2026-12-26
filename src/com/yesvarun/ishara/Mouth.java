package com.yesvarun.ishara;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioTrack;
import android.os.SystemClock;
import android.util.Log;

import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

/** Plays Gemini's voice as it arrives, and goes quiet the moment the owner speaks. */
final class Mouth {
    private static final int RATE = 24000;
    private final AudioManager am;
    private final AudioFocusRequest focus;
    private final AudioTrack track;
    private final LinkedBlockingQueue<byte[]> queue = new LinkedBlockingQueue<>();
    private volatile boolean on = true;
    private volatile long talkingUntil;
    private volatile int round;
    private final double[] loud = new double[32];           // loudness of recent 40 ms pieces
    private final long[] loudAt = new long[32];
    private int piece;
    private volatile boolean hold;
    private volatile long lostAt;                          // a video that starts takes the sound over completely

    Mouth(Context c) {
        am = c.getSystemService(AudioManager.class);
        AudioAttributes a = new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANT)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build();
        // Songs and videos get quieter while Ishara speaks, and come back after.
        focus = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK).setAudioAttributes(a)
                .setOnAudioFocusChangeListener(change -> { if (change < 0) lostAt = SystemClock.elapsedRealtime(); }).build();
        int min = AudioTrack.getMinBufferSize(RATE, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT);
        track = new AudioTrack.Builder().setAudioAttributes(a)
                .setAudioFormat(new AudioFormat.Builder().setSampleRate(RATE).setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                .setBufferSizeInBytes(Math.max(min, RATE / 5)).setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY).build();
        new Thread(this::run, "mouth").start();
    }

    void say(byte[] pcm) { if (pcm.length > 4) queue.add(pcm); }

    /** The owner started talking: drop everything not yet played. */
    void hush() {
        round++;
        queue.clear();
        try { track.pause(); track.flush(); track.setVolume(1f); } catch (IllegalStateException ignored) {}
        talkingUntil = 0;
    }

    /** Keep songs and videos low for the whole conversation, so the owner is always heard. */
    void holdOthersDown(boolean on) { hold = on; }

    /** The owner began to speak: go soft at once, before the server has even noticed. */
    void soft(boolean on) { try { track.setVolume(on ? 0.2f : 1f); } catch (IllegalStateException ignored) {} }

    /** The loudest Ishara has been in the last half second, as it reaches the speaker. */
    synchronized double loudness() {
        long now = SystemClock.elapsedRealtime();
        double top = 0;
        for (int i = 0; i < loud.length; i++) if (now - loudAt[i] < 700) top = Math.max(top, loud[i]);
        return top;
    }

    private synchronized void played(byte[] b, int from, int n) {
        double sum = 0;
        for (int i = from; i + 1 < from + n; i += 2) { double v = (short) ((b[i] & 0xFF) | b[i + 1] << 8); sum += v * v; }
        loud[piece] = Math.sqrt(sum / Math.max(1, n / 2));
        loudAt[piece] = SystemClock.elapsedRealtime();
        piece = (piece + 1) % loud.length;
    }

    boolean isTalking() { return !queue.isEmpty() || SystemClock.elapsedRealtime() < talkingUntil + 250; }

    void close() { on = false; hush(); }

    private void run() {
        boolean ducked = false;
        try {
            while (on) {
                byte[] b = queue.poll(300, TimeUnit.MILLISECONDS);
                if (lostAt > 0 && SystemClock.elapsedRealtime() - lostAt > 500) {
                    lostAt = 0;
                    if (hold || ducked) { am.requestAudioFocus(focus); ducked = true; Log.i("Ishara", "sound turned low again"); }
                }
                if (b == null) {
                    if (hold && !ducked) { am.requestAudioFocus(focus); ducked = true; }
                    if (ducked && !hold && !isTalking()) { am.abandonAudioFocusRequest(focus); ducked = false; }
                    continue;
                }
                if (!ducked) { am.requestAudioFocus(focus); ducked = true; }
                int now = round;
                if (track.getPlayState() != AudioTrack.PLAYSTATE_PLAYING) track.play();
                for (int i = 0; i < b.length && on && now == round; i += 1920) {
                    int n = Math.min(1920, b.length - i);
                    long tail = SystemClock.elapsedRealtime() + track.getBufferSizeInFrames() * 1000L / RATE;
                    talkingUntil = Math.max(talkingUntil, tail);
                    played(b, i, n);
                    if (track.write(b, i, n) < 0) break;
                }
            }
        } catch (InterruptedException | IllegalStateException e) { Log.w("Ishara", "speaker", e); }
        finally { am.abandonAudioFocusRequest(focus); track.release(); }
    }
}
