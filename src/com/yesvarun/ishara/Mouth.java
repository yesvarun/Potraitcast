package com.yesvarun.ishara;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioDeviceCallback;
import android.media.AudioDeviceInfo;
import android.media.AudioFocusRequest;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioPlaybackConfiguration;
import android.media.AudioTrack;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;

import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

/**
 * Ishara's voice. It plays on the media volume, like a video, so the volume keys always reach it. When a television,
 * an adaptor or earphones come or go, or the sound system drops the player, it starts again by itself.
 */
final class Mouth {
    /** Problems the owner should know about. */
    interface Listener { void silent(String why); }

    static final int AUTO = 0, SPEAKER = 1, TV = 2, EARPHONES = 3;
    private static final int RATE = 24000, PIECE = 960;                         // 20 ms

    private final AudioManager am;
    private final Store store;
    private final Listener out;
    private final AudioAttributes talking = new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build();
    private final AudioAttributes attributes = new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build();
    private final AudioFocusRequest focus;
    private final LinkedBlockingQueue<byte[]> queue = new LinkedBlockingQueue<>();
    private final AudioDeviceCallback devices = new AudioDeviceCallback() {
        @Override public void onAudioDevicesAdded(AudioDeviceInfo[] d) { moved = true; }
        @Override public void onAudioDevicesRemoved(AudioDeviceInfo[] d) { moved = true; }
    };
    private final double[] loud = new double[128];
    private final long[] loudAt = new long[128];
    private int piece;

    private AudioTrack track;                       // touched only by the player thread
    private volatile String place = "";
    private volatile boolean on = true, hold, cut, soft, moved, active, headset;
    private boolean borrowed;
    private volatile long lostAt, talkingUntil, idleSince;
    private boolean ducked, warned;
    private long written;

    Mouth(Context c, Store s, Listener l) {
        am = c.getSystemService(AudioManager.class);
        store = s;
        out = l;
        focus = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK).setAudioAttributes(attributes)
                .setOnAudioFocusChangeListener(change -> { if (change < 0) lostAt = SystemClock.elapsedRealtime(); }).build();
        am.registerAudioDeviceCallback(devices, new Handler(Looper.getMainLooper()));
        new Thread(this::run, "mouth").start();
    }

    void say(byte[] pcm) { if (pcm.length > 4) queue.add(pcm); }

    /** The owner started talking: drop everything not yet played. */
    void hush() { queue.clear(); cut = true; talkingUntil = 0; }

    /** Keep songs and videos low for the whole conversation, so the owner is always heard. */
    void holdOthersDown(boolean b) { hold = b; }

    /** The owner chose another place for the voice. */
    void choose() { moved = true; }

    /** The owner began to speak: go soft at once, before the server has noticed. */
    void soft(boolean b) { soft = b; }

    boolean isTalking() { return !queue.isEmpty() || SystemClock.elapsedRealtime() < talkingUntil + 250; }

    /** Where the voice comes out, in words, once it has spoken. */
    String place() { return place; }

    void close() { on = false; hush(); am.unregisterAudioDeviceCallback(devices); }

    /** Whether another app is playing sound. Ishara's own voice is taken out of the count. */
    static boolean others(AudioManager am, Mouth me) {
        boolean mine = me != null && !me.headset && (me.active || SystemClock.elapsedRealtime() - me.idleSince < 1200);
        for (AudioPlaybackConfiguration c : am.getActivePlaybackConfigurations()) {
            AudioAttributes a = c.getAudioAttributes();
            if (a.getUsage() != AudioAttributes.USAGE_MEDIA && a.getUsage() != AudioAttributes.USAGE_GAME) continue;
            if (mine && a.getUsage() == AudioAttributes.USAGE_MEDIA && a.getContentType() == AudioAttributes.CONTENT_TYPE_SPEECH) { mine = false; continue; }
            return true;
        }
        return false;
    }

    /** How loud Ishara is at this very moment, going by when each piece really plays and not when it was handed over. */
    synchronized double level() {
        long now = SystemClock.elapsedRealtime();
        double top = 0;
        for (int i = 0; i < loud.length; i++) if (loudAt[i] > 0 && now - loudAt[i] >= 0 && now - loudAt[i] < 40) top = Math.max(top, loud[i]);
        return top;
    }

    private synchronized void played(byte[] b, int from, int n, long when) {
        double sum = 0;
        for (int i = from; i + 1 < from + n; i += 2) { double v = (short) ((b[i] & 0xFF) | b[i + 1] << 8); sum += v * v; }
        loud[piece] = Math.sqrt(sum / Math.max(1, n / 2)) * (soft ? 0.25 : 1);
        loudAt[piece] = when;
        piece = (piece + 1) % loud.length;
    }

    /** What was still waiting to be played never will be. */
    private synchronized void unplayed() {
        long now = SystemClock.elapsedRealtime();
        for (int i = 0; i < loud.length; i++) if (loudAt[i] > now) loudAt[i] = 0;
    }

    /** The kind of place the voice comes from now. Each sends its own echo back. */
    volatile int spot = AUTO;

    // ---- the player thread ------------------------------------------------------------------

    private void run() {
        while (on) {
            try {
                byte[] b = queue.poll(150, TimeUnit.MILLISECONDS);
                quietOthers(b != null);
                if (cut) { cut = false; flush(); if (b != null && queue.isEmpty()) b = null; }
                if (b == null) { rest(); continue; }
                speak(b);
            } catch (InterruptedException e) { break; }
            catch (RuntimeException e) { Log.w("Ishara", "voice", e); rebuild("error"); SystemClock.sleep(150); }
        }
        am.abandonAudioFocusRequest(focus);
        if (track != null) { track.release(); track = null; }
        giveBack();
        active = false;
        idleSince = SystemClock.elapsedRealtime();
    }

    private void giveBack() { if (borrowed) Route.close(am); borrowed = false; }

    /** The earphones, when talking should go there. */
    private AudioDeviceInfo ears() { return store.voiceOut() == AUTO || store.voiceOut() == EARPHONES ? Route.headset(am, store) : null; }

    private void quietOthers(boolean speaking) {
        boolean hold = this.hold && !headset;                       // the TV may play on while the talk is in the earphones
        // A video that starts takes the sound over completely. Take the low volume back.
        if (lostAt > 0 && SystemClock.elapsedRealtime() - lostAt > 500) {
            lostAt = 0;
            if (hold || ducked) { am.requestAudioFocus(focus); ducked = true; Log.i("Ishara", "sound turned low again"); }
        }
        if ((hold || speaking) && !ducked) { am.requestAudioFocus(focus); ducked = true; }
        if (ducked && !hold && !speaking && !isTalking()) { am.abandonAudioFocusRequest(focus); ducked = false; }
    }

    private void open() {
        int min = AudioTrack.getMinBufferSize(RATE, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT);
        AudioDeviceInfo ears = ears();
        giveBack();
        borrowed = ears != null && Route.open(am, ears);
        headset = borrowed;
        track = new AudioTrack.Builder().setAudioAttributes(headset ? talking : attributes)
                .setAudioFormat(new AudioFormat.Builder().setSampleRate(RATE).setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                .setBufferSizeInBytes(Math.max(min * 2, RATE / 3)).build();
        written = 0;
        prefer();
    }

    /** The place the owner chose. When it is not connected, Android's own choice is used. */
    private void prefer() {
        moved = false;
        if (headset) return;                                        // Android sends a call-like voice to the earphones by itself
        AudioDeviceInfo want = null;
        for (AudioDeviceInfo d : am.getDevices(AudioManager.GET_DEVICES_OUTPUTS)) if (kind(d.getType()) == store.voiceOut() && store.voiceOut() != AUTO) { want = d; break; }
        track.setPreferredDevice(want);
    }

    static int kind(int type) {
        switch (type) {
            case AudioDeviceInfo.TYPE_BUILTIN_SPEAKER: return SPEAKER;
            case AudioDeviceInfo.TYPE_HDMI: case AudioDeviceInfo.TYPE_HDMI_ARC: case AudioDeviceInfo.TYPE_HDMI_EARC:
            case AudioDeviceInfo.TYPE_LINE_DIGITAL: case AudioDeviceInfo.TYPE_DOCK: case AudioDeviceInfo.TYPE_USB_DEVICE: return TV;
            case AudioDeviceInfo.TYPE_BLUETOOTH_A2DP: case AudioDeviceInfo.TYPE_BLE_HEADSET: case AudioDeviceInfo.TYPE_WIRED_HEADSET:
            case AudioDeviceInfo.TYPE_WIRED_HEADPHONES: case AudioDeviceInfo.TYPE_USB_HEADSET: case AudioDeviceInfo.TYPE_HEARING_AID:
            case AudioDeviceInfo.TYPE_BLUETOOTH_SCO: return EARPHONES;
            default: return AUTO;
        }
    }

    private void rebuild(String why) {
        Log.i("Ishara", "voice restarted: " + why);
        if (track != null) { try { track.release(); } catch (RuntimeException ignored) {} track = null; }
        active = false;
        SystemClock.sleep(60);
    }

    private void flush() {
        if (track == null) return;
        unplayed();
        try { track.pause(); track.flush(); written = 0; } catch (IllegalStateException e) { rebuild("flush"); }
        active = false;
        idleSince = SystemClock.elapsedRealtime();
    }

    /** Nothing to say. Lets the last words play out, then frees the speaker. */
    private void rest() {
        if (track == null || !active || SystemClock.elapsedRealtime() < talkingUntil + 500) return;
        try { track.pause(); track.flush(); } catch (IllegalStateException e) { rebuild("rest"); }
        written = 0;
        active = false;
        idleSince = SystemClock.elapsedRealtime();
    }

    private void speak(byte[] b) {
        int at = 0, restarts = 0;
        long stuckSince = 0;
        while (at < b.length && on && !cut) {
            if (track != null && track.getState() != AudioTrack.STATE_INITIALIZED) rebuild("lost");
            if (track == null) open();
            if (moved) {
                if ((ears() != null) != headset) { moved = false; rebuild("other place"); continue; }
                prefer();
            }
            track.setVolume(soft ? 0.2f : 1f);
            if (track.getPlayState() != AudioTrack.PLAYSTATE_PLAYING) { track.play(); active = true; checkVolume(); }
            int n = track.write(b, at, Math.min(PIECE, b.length - at), AudioTrack.WRITE_NON_BLOCKING);
            if (n < 0) {                                        // the output is gone, for example the adaptor was pulled out
                rebuild("code " + n);
                if (++restarts > 6) { out.silent("The phone's sound output is not working. Plug the adaptor in again, or choose another place for the voice."); return; }
                SystemClock.sleep(120L * restarts);
                continue;
            }
            long now = SystemClock.elapsedRealtime();
            if (n == 0) {
                if (stuckSince == 0) stuckSince = now;
                else if (now - stuckSince > 1200) { rebuild("stuck"); stuckSince = 0; if (++restarts > 6) return; }
                SystemClock.sleep(6);
                continue;
            }
            stuckSince = 0;
            written += n / 2;
            talkingUntil = now + Math.max(0, written - (track.getPlaybackHeadPosition() & 0xFFFFFFFFL)) * 1000 / RATE;
            played(b, at, n, talkingUntil - n * 500L / RATE);
            at += n;
            if (written < RATE / 2 && written % (RATE / 10) < PIECE / 2) where();
        }
        where();
    }

    private void checkVolume() {
        if (am.isVolumeFixed() || headset) return;
        int v = am.getStreamVolume(AudioManager.STREAM_MUSIC);
        if (v > 0) { warned = false; return; }
        if (!warned) { warned = true; out.silent("Media volume is at 0, so you cannot hear me. Press volume up."); }
    }

    private void where() {
        AudioDeviceInfo d = track == null ? null : track.getRoutedDevice();
        if (d == null) return;
        spot = d.getType();                                         // the exact kind: a Bluetooth speaker is not an earphone
        int k = kind(d.getType()), max = Math.max(1, am.getStreamMaxVolume(AudioManager.STREAM_MUSIC));
        String p = (k == SPEAKER ? "phone speaker" : k == TV ? "TV" : k == EARPHONES ? "earphones" : "other output")
                + (am.isVolumeFixed() || headset ? "" : ", volume " + am.getStreamVolume(AudioManager.STREAM_MUSIC) * 100 / max + "%");
        if (!p.equals(place)) Log.i("Ishara", "voice on " + p);
        place = p;
    }

    /** Test builds: pretend the output disappeared. */
    void breakForTest() { AudioTrack t = track; if (BuildConfig.DEBUG && t != null) t.release(); }

    /** Two soft notes, to check where the voice comes out. */
    static byte[] chime() {
        int n = RATE * 9 / 10;
        byte[] b = new byte[n * 2];
        for (int i = 0; i < n; i++) {
            double t = i / (double) RATE, v = 0;
            v += t < 0.45 ? note(t, 523.25) : 0;
            v += t >= 0.32 ? note(t - 0.32, 783.99) : 0;
            int s = (int) (Math.max(-1, Math.min(1, v * 0.42)) * 32000);
            b[2 * i] = (byte) s;
            b[2 * i + 1] = (byte) (s >> 8);
        }
        return b;
    }

    private static double note(double t, double f) {
        return Math.min(1, t * 90) * Math.exp(-5.5 * t) * (Math.sin(2 * Math.PI * f * t) + 0.25 * Math.sin(4 * Math.PI * f * t));
    }
}
