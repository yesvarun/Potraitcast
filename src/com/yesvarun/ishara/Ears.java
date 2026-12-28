package com.yesvarun.ishara;

import android.annotation.SuppressLint;
import android.content.Context;
import android.media.AudioDeviceInfo;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioRecord;
import android.media.AudioRecordingConfiguration;
import android.media.MediaRecorder;
import android.media.audiofx.AcousticEchoCanceler;
import android.media.audiofx.NoiseSuppressor;
import android.os.Process;
import android.os.SystemClock;
import android.util.Log;

/** Streams the microphone in 32 ms pieces until it is closed. */
final class Ears {
    interface Listener {
        void sound(byte[] pcm);
        void level(float zeroToOne, boolean voice);
        void broken();
        void notice(String text);
    }

    private static final int RATE = 16000, FRAME = 512;
    private final AudioManager am;
    private final Mouth mouth;
    private final Listener out;
    private final Thread thread = new Thread(this::run, "ears");
    private volatile boolean on = true;
    /** 1 is normal; smaller hears quieter voices over other sound. */
    volatile double ease = 0.85;
    /** Listen only between sentences, because its own voice kept coming back. */
    volatile boolean strict;

    private final Store store;
    private final Boost boost = new Boost();
    private volatile boolean again;
    private boolean borrowed, others, told;
    private final android.media.AudioDeviceCallback devices = new android.media.AudioDeviceCallback() {
        @Override public void onAudioDevicesAdded(AudioDeviceInfo[] d) { changedAt = SystemClock.elapsedRealtime(); }
        @Override public void onAudioDevicesRemoved(AudioDeviceInfo[] d) { changedAt = SystemClock.elapsedRealtime(); }
    };
    private volatile long changedAt;
    private long askedAt;

    Ears(Context c, Mouth m, Store s, Listener l) { am = c.getSystemService(AudioManager.class); mouth = m; store = s; out = l; }

    /** The owner chose another microphone. */
    void reopen() { again = true; }

    /** Opens the earphones for talking when they should be used, and closes them when not. */
    private void headset() {
        release();
        AudioDeviceInfo d = Route.headset(am, store);
        if (d == null) { if (store.earphoneMic()) out.notice("No earphones with a microphone are connected. Using the phone's microphone."); return; }
        borrowed = Route.open(am, d);
        if (borrowed && !told && Route.tv(am) && Route.music(am) == Mouth.EARPHONES) { told = true; out.notice("Songs still play in the earphones. Say “sound check” to send them to the TV."); }
    }

    private void release() { if (borrowed) Route.close(am); borrowed = false; }

    private void prefer(AudioRecord r) {
        if (!borrowed) return;
        for (AudioDeviceInfo d : am.getDevices(AudioManager.GET_DEVICES_INPUTS)) {
            int t = d.getType();
            if (t == AudioDeviceInfo.TYPE_BLE_HEADSET || t == AudioDeviceInfo.TYPE_BLUETOOTH_SCO) { r.setPreferredDevice(d); return; }
        }
    }
    void start() { am.registerAudioDeviceCallback(devices, new android.os.Handler(android.os.Looper.getMainLooper())); thread.start(); }
    void close() { on = false; am.unregisterAudioDeviceCallback(devices); }

    @SuppressLint("MissingPermission")
    private AudioRecord open() {
        int min = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
        for (int source : new int[]{MediaRecorder.AudioSource.VOICE_COMMUNICATION, MediaRecorder.AudioSource.VOICE_RECOGNITION}) {
            try {
                AudioRecord r = new AudioRecord(source, RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, Math.max(min, FRAME * 8));
                if (r.getState() == AudioRecord.STATE_INITIALIZED) {
                    prefer(r);
                    r.startRecording();
                    if (r.getRecordingState() == AudioRecord.RECORDSTATE_RECORDING) {
                        if (AcousticEchoCanceler.isAvailable()) { AcousticEchoCanceler a = AcousticEchoCanceler.create(r.getAudioSessionId()); if (a != null) a.setEnabled(true); }
                        if (NoiseSuppressor.isAvailable()) { NoiseSuppressor n = NoiseSuppressor.create(r.getAudioSessionId()); if (n != null) n.setEnabled(true); }
                        return r;
                    }
                }
                r.release();
            } catch (RuntimeException e) { Log.w("Ishara", "microphone " + source, e); }
        }
        return null;
    }

    private void run() {
        Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO);
        int failures = 0;
        while (on) {
            again = false;
            headset();
            AudioRecord r = open();
            if (r != null) {
                long start = SystemClock.elapsedRealtime();
                try { stream(r); } catch (RuntimeException e) { Log.w("Ishara", "microphone", e); }
                finally { try { r.stop(); } catch (IllegalStateException ignored) {} r.release(); }
                if (SystemClock.elapsedRealtime() - start > 10000) failures = 0;
            }
            if (!on) { release(); return; }
            if (again) { failures = 0; continue; }
            if (++failures > 4) { release(); out.broken(); return; }       // another app may hold it: try a few times
            SystemClock.sleep(700);
        }
    }

    static volatile boolean fakeEcho;

    private static boolean isEar(int type) {
        return type == AudioDeviceInfo.TYPE_BLE_HEADSET || type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO || type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP
                || type == AudioDeviceInfo.TYPE_WIRED_HEADSET || type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES || type == AudioDeviceInfo.TYPE_HEARING_AID;
    }

    /** How long the voice may still be heard after the last word, in ms. A TV is late, the phone's own speaker is not. */
    private long tail(int delay) {
        boolean phone = mouth.spot == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER;
        long learned = delay < 0 ? 0 : delay * 32L + 350;
        return phone ? Math.min(900, Math.max(500, learned)) : learned > 0 ? Math.max(500, learned) : 1300;
    }

    private void stream(AudioRecord r) {
        short[] f = new short[FRAME];
        MicGate gate = new MicGate();
        byte[] silence = new byte[FRAME * 2];
        int count = 0, delay = -1;
        long talked = 0;
        boolean shut = false;
        boolean silenced = false;
        while (on && !again) {
            int n = r.read(f, 0, FRAME);
            if (n < 0) return;
            if (n < FRAME) continue;
            if (BuildConfig.DEBUG && fakeEcho) {                 // test builds: a room that sends the voice straight back
                double v = 300 + mouth.level() * 1.2;
                for (int i = 0; i < FRAME; i++) f[i] = (short) ((Math.random() * 2 - 1) * v);
            }
            double sum = 0;
            byte[] b = new byte[FRAME * 2];
            for (int i = 0; i < FRAME; i++) {
                sum += (double) f[i] * f[i];
                b[2 * i] = (byte) f[i];
                b[2 * i + 1] = (byte) (f[i] >> 8);
            }
            double rms = Math.sqrt(sum / FRAME);
            if (count++ % 30 == 0) {
                AudioRecordingConfiguration c = r.getActiveRecordingConfiguration();
                boolean s = c != null && c.isClientSilenced();
                if (count == 1 || s != silenced) Log.i("Ishara", "listening silenced=" + s);
                silenced = s;
            }
            int mode = am.getMode();
            if (mode == AudioManager.MODE_IN_CALL || mode == AudioManager.MODE_IN_COMMUNICATION) {
                out.sound(silence);                             // a phone call is nobody's business
                continue;
            }
            // Earphones or a TV came or went: use the right microphone from here on.
            if (changedAt > 0 && SystemClock.elapsedRealtime() - changedAt > 1500) {
                changedAt = 0;
                if ((Route.headset(am, store) != null) != borrowed) { again = true; mouth.choose(); }
            }
            gate.place(mouth.spot);
            if (SystemClock.elapsedRealtime() - askedAt > 250) { others = Mouth.others(am, mouth); askedAt = SystemClock.elapsedRealtime(); }
            long now = SystemClock.elapsedRealtime();
            if (mouth.isTalking()) talked = now;
            boolean ear = isEar(mouth.spot) && !strict && !gate.hearsItself();
            // On a loudspeaker the microphone is simply shut while Ishara talks and until the last sound has died away.
            boolean closed = !ear && !store.overSpeaker() && now - talked < tail(gate.delay());
            if (closed != shut) { shut = closed; Log.i("Ishara", closed ? "microphone shut while talking" : "microphone open again"); }
            boolean other = others, before = gate.isOpen(), voice;
            boolean speech = gate.isActive() || other ? before : rms > Math.max(140, gate.noise() * 2.6);
            boolean direct = !closed && !ear && !store.overSpeaker() && !other;
            gate.push(b.clone(), rms, mouth.level(), other, ease, strict, closed || direct ? x -> { } : x -> { boost.apply(x, rms, speech); out.sound(x); });
            if (closed) { out.sound(silence); voice = false; }
            else if (direct) {
                voice = rms > Math.max(140, gate.noise() * 2.6);
                boost.apply(b, rms, voice);
                out.sound(b);
            } else {
                if (gate.isOpen() != before) { Log.i("Ishara", (before ? "voice ends" : "voice over sound")); mouth.soft(gate.isOpen()); }
                voice = gate.isActive() || other ? gate.isOpen() : speech;
            }
            if (gate.delay() != delay) { delay = gate.delay(); Log.i("Ishara", "own voice comes back after ms=" + delay * 32); }
            if (count % 3 == 0) out.level((float) Math.min(1, rms * boost.gain() / 5000), voice);
        }
    }
}
