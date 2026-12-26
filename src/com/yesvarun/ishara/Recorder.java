package com.yesvarun.ishara;

import android.annotation.SuppressLint;
import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.AudioRecordingConfiguration;
import android.media.MediaRecorder;
import android.util.Log;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;

/** Records one spoken command and stops by itself when the person stops talking. */
final class Recorder {
    static final int RATE = 16000;
    private static final int FRAME = 480;              // 30 ms
    private static final int MAX_MS = 25000, NO_SPEECH_MS = 6000, SILENCE_MS = 1400;

    interface Level { void on(float zeroToOne); }

    private volatile boolean done, cancelled;

    void finish() { done = true; }
    void cancel() { cancelled = true; }

    /** WAV bytes, an empty array if nothing was said, or null if the microphone could not be used. */
    @SuppressLint("MissingPermission")
    byte[] record(Level level) {
        AudioRecord r = null;
        try {
            int min = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
            r = new AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, RATE, AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT, Math.max(min, RATE));
            if (r.getState() != AudioRecord.STATE_INITIALIZED) return null;
            r.startRecording();
            if (r.getRecordingState() != AudioRecord.RECORDSTATE_RECORDING) return null;

            ByteArrayOutputStream pcm = new ByteArrayOutputStream(RATE * 8);
            short[] f = new short[FRAME];
            ByteBuffer bb = ByteBuffer.allocate(FRAME * 2).order(ByteOrder.LITTLE_ENDIAN);
            double noise = 0;
            int ms = 0, quiet = 0, loud = 0;
            boolean spoke = false, silenced = false;
            while (ms < MAX_MS && !done && !cancelled) {
                int n = r.read(f, 0, FRAME);
                if (n <= 0) return null;
                double sum = 0;
                bb.clear();
                for (int i = 0; i < n; i++) { sum += (double) f[i] * f[i]; bb.putShort(f[i]); }
                pcm.write(bb.array(), 0, n * 2);
                double rms = Math.sqrt(sum / n);
                ms += n * 1000 / RATE;
                if (ms <= 240) { noise = Math.max(noise, rms); continue; }
                double gate = Math.max(260, Math.min(noise, 1500) * 2.0);
                if (rms > gate) { quiet = 0; if (++loud >= 4) spoke = true; }
                else { quiet += n * 1000 / RATE; loud = 0; noise = noise * 0.97 + rms * 0.03; }
                level.on((float) Math.min(1, rms / 5000));
                if (ms % 990 == 0) {
                    AudioRecordingConfiguration c = r.getActiveRecordingConfiguration();
                    silenced = c != null && c.isClientSilenced();
                }
                if (spoke && quiet > SILENCE_MS) break;
                if (!spoke && ms > NO_SPEECH_MS) break;
            }
            Log.i("Ishara", "recorded ms=" + ms + " spoke=" + spoke + " silenced=" + silenced);
            if (cancelled) return new byte[0];
            if (silenced) return null;
            if (!spoke && !(done && ms > 700)) return new byte[0];
            return wav(pcm.toByteArray());
        } catch (RuntimeException e) {
            Log.w("Ishara", "microphone", e);
            return null;
        } finally {
            if (r != null) { try { r.stop(); } catch (IllegalStateException ignored) {} r.release(); }
        }
    }

    static byte[] wav(byte[] pcm) {
        ByteBuffer b = ByteBuffer.allocate(44 + pcm.length).order(ByteOrder.LITTLE_ENDIAN);
        b.put("RIFF".getBytes(StandardCharsets.US_ASCII)).putInt(36 + pcm.length)
                .put("WAVEfmt ".getBytes(StandardCharsets.US_ASCII)).putInt(16).putShort((short) 1).putShort((short) 1)
                .putInt(RATE).putInt(RATE * 2).putShort((short) 2).putShort((short) 16)
                .put("data".getBytes(StandardCharsets.US_ASCII)).putInt(pcm.length).put(pcm);
        return b.array();
    }
}
