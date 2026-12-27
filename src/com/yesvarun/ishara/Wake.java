package com.yesvarun.ishara;

import android.annotation.SuppressLint;
import android.content.Context;
import android.media.AudioDeviceCallback;
import android.media.AudioDeviceInfo;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import android.os.Handler;
import android.os.Looper;
import android.os.Process;
import android.os.SystemClock;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.vosk.Model;
import org.vosk.Recognizer;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayDeque;

/**
 * Waits for "Hello Ishara" while no conversation is on. Everything happens on the phone: the sound is compared with a
 * few words and thrown away. Nothing is stored or sent.
 */
final class Wake {
    interface Heard { void call(byte[] lastSeconds); }

    private static final int RATE = 16000, PIECE = 3200;                        // bytes, 100 ms
    private static final String HI = "इशारा";
    private static final String GRAMMAR = "[\"हेलो इशारा\",\"हैलो इशारा\",\"हे इशारा\",\"ओके इशारा\",\"सुनो इशारा\",\"सुन इशारा\",\"इशारा सुनो\",\"इशारा सुन\","
            + "\"इशारा चालू\",\"इशारा शुरू\",\"इशारा किया\",\"इशारा\",\"सारा\",\"हेलो\",\"हैलो\",\"सुनो\",\"कहाँ\",\"है\",\"हो\",\"में\",\"और\",\"का\",\"की\",\"ने\",\"से\",\"[unk]\"]";
    private static Model model;                                                 // big, so kept once loaded

    private final Context c;
    private final Store store;
    private final AudioManager am;
    private final Heard out;
    private volatile Thread thread;
    private volatile boolean devicesChanged;
    private final AudioDeviceCallback devices = new AudioDeviceCallback() {
        @Override public void onAudioDevicesAdded(AudioDeviceInfo[] d) { devicesChanged = true; }
        @Override public void onAudioDevicesRemoved(AudioDeviceInfo[] d) { devicesChanged = true; }
    };

    Wake(Context context, Store s, Heard h) {
        c = context; store = s; out = h;
        am = c.getSystemService(AudioManager.class);
        am.registerAudioDeviceCallback(devices, new Handler(Looper.getMainLooper()));
    }

    void close() { listen(false); am.unregisterAudioDeviceCallback(devices); }

    boolean isListening() { return thread != null; }

    synchronized void listen(boolean on) {
        if (on == (thread != null)) return;
        if (!on) { thread = null; return; }
        thread = new Thread(() -> run(), "wake");
        thread.start();
    }

    private boolean mine() { return thread == Thread.currentThread(); }

    // ---- the words --------------------------------------------------------------------------

    static synchronized Model model(Context c) throws IOException {
        if (model != null) return model;
        File dir = new File(c.getFilesDir(), "hearing"), done = new File(dir, "done-" + BuildConfig.VERSION_CODE);
        if (!done.exists()) {
            delete(dir);
            copy(c, "hearing", dir);
            if (!done.createNewFile()) throw new IOException("no space");
        }
        long t = SystemClock.elapsedRealtime();
        model = new Model(dir.getPath());
        Log.i("Ishara", "wake words loaded ms=" + (SystemClock.elapsedRealtime() - t));
        return model;
    }

    private static void delete(File f) {
        File[] l = f.listFiles();
        if (l != null) for (File x : l) delete(x);
        f.delete();
    }

    private static void copy(Context c, String from, File to) throws IOException {
        String[] in = c.getAssets().list(from);
        if (in != null && in.length > 0) {
            if (!to.isDirectory() && !to.mkdirs()) throw new IOException("no space");
            for (String n : in) copy(c, from + "/" + n, new File(to, n));
            return;
        }
        try (InputStream i = c.getAssets().open(from); OutputStream o = new FileOutputStream(to)) {
            byte[] b = new byte[65536];
            for (int n; (n = i.read(b)) > 0; ) o.write(b, 0, n);
        }
    }

    /** Listens to pieces of sound and says when the call was in them. */
    static final class Spotter implements AutoCloseable {
        private final Model m;
        private final Recognizer r;
        private final ArrayDeque<byte[]> last = new ArrayDeque<>(), lead = new ArrayDeque<>();
        private double noise = 200;
        private int loudFor, same;
        private String before = "";

        Spotter(Model model) throws IOException { m = model; r = new Recognizer(m, RATE, GRAMMAR); r.setWords(true); }

        /** The last three seconds, when the call was just heard; otherwise null. */
        byte[] push(byte[] b) throws IOException {
            last.add(b);
            if (last.size() > 30) last.poll();
            double sum = 0;
            for (int i = 0; i + 1 < b.length; i += 2) { double v = (short) ((b[i] & 0xFF) | b[i + 1] << 8); sum += v * v; }
            double rms = Math.sqrt(sum / (b.length / 2));
            noise += (rms < noise ? 0.3 : 0.01) * (rms - noise);
            if (rms > Math.max(90, noise * 1.7)) loudFor = 14;
            // In silence nothing is worked out, which saves the battery. The moment before a sound is kept.
            if (loudFor <= 0) { lead.add(b); if (lead.size() > 4) lead.poll(); return null; }
            loudFor--;
            for (byte[] x : lead) r.acceptWaveForm(x, x.length);
            lead.clear();
            if (r.acceptWaveForm(b, b.length)) { before = ""; same = 0; return judge(r.getResult()); }
            String now = word(r.getPartialResult(), "partial");
            if (!called(now)) { before = ""; same = 0; if (loudFor == 0) r.reset(); return null; }
            same = now.equals(before) ? same + 1 : 0;
            before = now;
            if (same < 3 && loudFor > 0) return null;                            // wait a moment: is the sentence over?
            before = ""; same = 0;
            return judge(r.getFinalResult());
        }

        private static String word(String json, String key) { try { return new JSONObject(json).optString(key); } catch (JSONException e) { return ""; } }

        private static boolean called(String t) { return t.matches("(?:.* )?(?:(?:हेलो|हैलो|हे|ओके|सुनो|सुन) इशारा|इशारा (?:सुनो|सुन|चालू|शुरू))(?: .*)?"); }

        private byte[] judge(String json) throws IOException {
            try {
                JSONObject o = new JSONObject(json);
                if (!called(o.optString("text"))) return null;
                JSONArray w = o.optJSONArray("result");
                boolean pair = false;
                for (int i = 0; w != null && i + 1 < w.length(); i++) {
                    JSONObject a = w.getJSONObject(i), b = w.getJSONObject(i + 1);
                    if (called(a.getString("word") + " " + b.getString("word")) && b.getDouble("start") - a.getDouble("end") < 0.45
                            && Math.min(a.getDouble("conf"), b.getDouble("conf")) > 0.4) pair = true;
                }
                if (!pair) return null;
            } catch (JSONException e) { return null; }
            // Second opinion, with the whole dictionary: was it really this name, and not part of a longer sentence?
            ByteArrayOutputStream all = new ByteArrayOutputStream();
            for (byte[] x : last) all.write(x, 0, x.length);
            byte[] s = all.toByteArray();
            String said;
            try (Recognizer free = new Recognizer(m, RATE)) { free.acceptWaveForm(s, s.length); said = word(free.getFinalResult(), "text"); }
            boolean yes = said.contains("इशार") && said.trim().split(" +").length <= 5;
            Log.i("Ishara", "wake " + (yes ? "yes" : "no"));
            return yes ? s : null;
        }

        @Override public void close() { r.close(); }
    }

    /** For the automatic tests: is the call in this sound? */
    static boolean test(Context c, byte[] pcm) throws IOException {
        try (Spotter s = new Spotter(model(c))) {
            for (int i = 0; i + PIECE <= pcm.length; i += PIECE) if (s.push(java.util.Arrays.copyOfRange(pcm, i, i + PIECE)) != null) return true;
            return false;
        }
    }

    // ---- the microphone ---------------------------------------------------------------------

    private boolean busy() { int m = am.getMode(); return m == AudioManager.MODE_IN_CALL || m == AudioManager.MODE_IN_COMMUNICATION || m == AudioManager.MODE_RINGTONE; }

    /** The earphones' microphone is only held while songs play somewhere else, because it would spoil them there. */
    private AudioDeviceInfo headset() { return Route.tv(am) && Route.music(am) != Mouth.EARPHONES ? Route.headset(am, store) : null; }

    @SuppressLint("MissingPermission")
    private void run() {
        Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND);
        try (Spotter spot = new Spotter(model(c))) {
            Log.i("Ishara", "wake listening");
            while (mine()) {
                if (busy()) { SystemClock.sleep(1500); continue; }
                devicesChanged = false;
                AudioDeviceInfo h = headset();
                boolean borrowed = h != null && Route.open(am, h);
                AudioRecord r = null;
                try {
                    r = new AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT,
                            Math.max(PIECE * 4, AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)));
                    if (r.getState() == AudioRecord.STATE_INITIALIZED) {
                        r.startRecording();
                        for (int n = 0; mine() && !(devicesChanged && n > 30); n++) {
                            byte[] b = new byte[PIECE];
                            int got = 0;
                            while (got < PIECE) { int k = r.read(b, got, PIECE - got); if (k <= 0) break; got += k; }
                            if (got < PIECE || n % 10 == 0 && busy()) break;
                            byte[] heard = spot.push(b);
                            if (heard != null && mine()) { thread = null; out.call(heard); return; }
                        }
                    }
                } catch (RuntimeException e) { Log.w("Ishara", "wake microphone", e); }
                finally {
                    if (r != null) { try { r.stop(); } catch (IllegalStateException ignored) {} r.release(); }
                    if (borrowed) Route.close(am);
                }
                if (mine()) SystemClock.sleep(800);
            }
        } catch (IOException | RuntimeException | LinkageError e) {
            Log.e("Ishara", "wake off", e);
            if (mine()) thread = null;
        }
    }
}
