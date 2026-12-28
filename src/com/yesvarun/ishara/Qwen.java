package com.yesvarun.ishara;

import android.os.SystemClock;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;

/** A second writer beside Gemini: the open model Qwen, run by Groq, with the owner's own free key. It only gets notes to write from. */
final class Qwen {
    private Qwen() {}
    static final String MODEL = "qwen/qwen3.8-27b";
    /** The free key allows about 8,000 tokens a minute and 200,000 a day, so it takes a part now and then and never makes anyone wait. */
    private static final int MOST_NOTES = 8500, ANSWER = 3200;
    private static long next;

    private static HttpURLConnection open(Store s, String path, String key) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL((BuildConfig.DEBUG && !s.askUrl().equals(Gemini.GOOGLE) ? s.askUrl() : "https://api.groq.com") + "/openai/v1/" + path).openConnection();
        c.setConnectTimeout(10000);
        c.setReadTimeout(70000);
        c.setRequestProperty("Authorization", "Bearer " + key);
        return c;
    }

    /** Empty when the key works, else what is wrong with it. */
    static String check(Store s, String key) {
        try {
            int code = open(s, "models", key).getResponseCode();
            return code < 300 ? "" : code == 401 || code == 403 ? "Groq did not accept this key." : "Groq answered " + code + ". Try again later.";
        } catch (IOException e) { return "No internet, or Groq did not answer."; }
    }

    private static synchronized boolean mine(int tokens) {
        long now = SystemClock.elapsedRealtime();
        if (now < next) return false;
        next = now + 1000L + 60000L * tokens / 7500;
        return true;
    }

    /** One part of a chapter, or null when it is not Qwen's turn or it did not work. Then Gemini writes it. */
    static String write(Store s, String rules, String notes) {
        String key = s.qwenKey();
        if (key.isEmpty()) return null;
        String n = notes.length() > MOST_NOTES ? notes.substring(0, MOST_NOTES) : notes;
        if (!mine((rules.length() + n.length()) / 3 + ANSWER)) return null;
        HttpURLConnection c = null;
        try {
            c = open(s, "chat/completions", key);
            c.setRequestProperty("Content-Type", "application/json");
            c.setDoOutput(true);
            c.getOutputStream().write(new JSONObject().put("model", MODEL).put("reasoning_effort", "none").put("max_completion_tokens", ANSWER).put("temperature", 0.6)
                    .put("messages", new JSONArray().put(new JSONObject().put("role", "system").put("content", rules)).put(new JSONObject().put("role", "user").put("content", n))).toString().getBytes("UTF-8"));
            int code = c.getResponseCode();
            if (code >= 300) {
                Log.w("Ishara", "qwen " + code);
                synchronized (Qwen.class) { next = SystemClock.elapsedRealtime() + (code == 429 ? 10 : 60) * 60000L; }
                return null;
            }
            JSONObject o = new JSONObject(read(c.getInputStream())).getJSONArray("choices").getJSONObject(0);
            String t = o.getJSONObject("message").optString("content").replaceAll("(?s)<think>.*?</think>", "").trim();
            if (t.length() < 400) return null;
            // Cut off in the middle: keep whole paragraphs only.
            if ("length".equals(o.optString("finish_reason")) && t.lastIndexOf("\n") > 400) t = t.substring(0, t.lastIndexOf("\n"));
            return t;
        } catch (IOException | JSONException e) { Log.w("Ishara", "qwen " + e.getMessage()); return null; }
        finally { if (c != null) c.disconnect(); }
    }

    private static String read(InputStream in) throws IOException {
        try (InputStream i = in) {
            ByteArrayOutputStream o = new ByteArrayOutputStream();
            byte[] b = new byte[8192];
            for (int n; (n = i.read(b)) > 0; ) o.write(b, 0, n);
            return o.toString("UTF-8");
        }
    }
}
