package com.yesvarun.ishara;

import android.content.Context;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;

import java.util.Locale;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/** Reads replies aloud with the phone's own voices. Free, no API use. */
final class Voice {
    private TextToSpeech tts;
    private volatile boolean ready;
    private volatile CountDownLatch waiting;

    Voice(Context c) {
        // Google's engine has Punjabi. Android falls back to the default engine if it is not installed.
        tts = new TextToSpeech(c, s -> ready = s == TextToSpeech.SUCCESS, "com.google.android.tts");
        tts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
            @Override public void onStart(String id) {}
            @Override public void onDone(String id) { release(); }
            @Override public void onError(String id) { release(); }
            @Override public void onStop(String id, boolean interrupted) { release(); }
        });
    }

    private void release() { CountDownLatch l = waiting; if (l != null) l.countDown(); }

    /** Speaks and waits until it is finished. Does nothing if the phone has no voice for the language. */
    void say(String text) {
        if (!ready || text == null || text.isEmpty()) return;
        int ok = tts.setLanguage(languageOf(text));
        if (ok < TextToSpeech.LANG_AVAILABLE) return;
        CountDownLatch l = new CountDownLatch(1);
        waiting = l;
        if (tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, "u") != TextToSpeech.SUCCESS) return;
        try { l.await(20, TimeUnit.SECONDS); }
        catch (InterruptedException e) { tts.stop(); Thread.currentThread().interrupt(); }
    }

    void hush() { if (ready) tts.stop(); }
    void close() { tts.shutdown(); }

    static Locale languageOf(String s) {
        int pa = 0, hi = 0, en = 0;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c >= 0x0A00 && c <= 0x0A7F) pa++;
            else if (c >= 0x0900 && c <= 0x097F) hi++;
            else if (c < 0x80 && Character.isLetter(c)) en++;
        }
        if (pa > 0 && pa >= hi && pa * 2 >= en) return new Locale("pa", "IN");
        if (hi > 0 && hi * 2 >= en) return new Locale("hi", "IN");
        return new Locale("en", "IN");
    }
}
