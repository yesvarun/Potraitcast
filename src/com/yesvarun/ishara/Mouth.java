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

    Mouth(Context c) {
        am = c.getSystemService(AudioManager.class);
        AudioAttributes a = new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANT)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build();
        // Songs and videos get quieter while Ishara speaks, and come back after.
        focus = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK).setAudioAttributes(a).build();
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
        try { track.pause(); track.flush(); } catch (IllegalStateException ignored) {}
        talkingUntil = 0;
    }

    boolean isTalking() { return !queue.isEmpty() || SystemClock.elapsedRealtime() < talkingUntil + 250; }

    void close() { on = false; hush(); }

    private void run() {
        boolean ducked = false;
        try {
            while (on) {
                byte[] b = queue.poll(400, TimeUnit.MILLISECONDS);
                if (b == null) {
                    if (ducked && !isTalking()) { am.abandonAudioFocusRequest(focus); ducked = false; }
                    continue;
                }
                if (!ducked) { am.requestAudioFocus(focus); ducked = true; }
                int now = round;
                if (track.getPlayState() != AudioTrack.PLAYSTATE_PLAYING) track.play();
                for (int i = 0; i < b.length && on && now == round; i += 1920) {
                    int n = Math.min(1920, b.length - i);
                    long tail = SystemClock.elapsedRealtime() + track.getBufferSizeInFrames() * 1000L / RATE;
                    talkingUntil = Math.max(talkingUntil, tail);
                    if (track.write(b, i, n) < 0) break;
                }
            }
        } catch (InterruptedException | IllegalStateException e) { Log.w("Ishara", "speaker", e); }
        finally { am.abandonAudioFocusRequest(focus); track.release(); }
    }
}
