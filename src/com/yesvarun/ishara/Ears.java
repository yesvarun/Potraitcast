package com.yesvarun.ishara;

import android.annotation.SuppressLint;
import android.content.Context;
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
    }

    private static final int RATE = 16000, FRAME = 512;
    private final AudioManager am;
    private final Mouth mouth;
    private final Listener out;
    private final Thread thread = new Thread(this::run, "ears");
    private volatile boolean on = true;
    /** 1 is normal; smaller hears quieter voices over other sound. */
    volatile double ease = 0.85;

    Ears(Context c, Mouth m, Listener l) { am = c.getSystemService(AudioManager.class); mouth = m; out = l; }
    void start() { thread.start(); }
    void close() { on = false; }

    @SuppressLint("MissingPermission")
    private AudioRecord open() {
        int min = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
        for (int source : new int[]{MediaRecorder.AudioSource.VOICE_COMMUNICATION, MediaRecorder.AudioSource.VOICE_RECOGNITION}) {
            try {
                AudioRecord r = new AudioRecord(source, RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, Math.max(min, FRAME * 8));
                if (r.getState() == AudioRecord.STATE_INITIALIZED) {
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
            AudioRecord r = open();
            if (r != null) {
                long start = SystemClock.elapsedRealtime();
                try { stream(r); } catch (RuntimeException e) { Log.w("Ishara", "microphone", e); }
                finally { try { r.stop(); } catch (IllegalStateException ignored) {} r.release(); }
                if (SystemClock.elapsedRealtime() - start > 10000) failures = 0;
            }
            if (!on) return;
            if (++failures > 4) { out.broken(); return; }       // another app may hold it: try a few times
            SystemClock.sleep(700);
        }
    }

    private void stream(AudioRecord r) {
        short[] f = new short[FRAME];
        MicGate gate = new MicGate();
        byte[] silence = new byte[FRAME * 2];
        int count = 0;
        boolean silenced = false;
        while (on) {
            int n = r.read(f, 0, FRAME);
            if (n < 0) return;
            if (n < FRAME) continue;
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
            double own = mouth.loudness();
            boolean other = own < 60 && am.isMusicActive(), before = gate.isOpen();
            gate.push(b, rms, own, other, ease, out::sound);
            if (gate.isOpen() != before) { Log.i("Ishara", (before ? "voice ends" : "voice over sound")); mouth.soft(gate.isOpen()); }
            boolean voice = own >= 60 || other ? gate.isOpen() : rms > 500;
            if (count % 3 == 0) out.level((float) Math.min(1, rms / 5000), voice);
        }
    }
}
