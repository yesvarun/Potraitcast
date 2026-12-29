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

/** Free writers beside Gemini, each with the owner's own key. They only get the order and notes from websites to write from. */
final class Writer {
    static final Writer GLM = new Writer("glm", "GLM 5.3", "z-ai/glm-5.3:free", "https://openrouter.ai", "/api/v1/", "OpenRouter", "https://openrouter.ai/settings/keys"),
            QWEN = new Writer("qwen", "Qwen", "qwen/qwen3.8-27b", "https://api.groq.com", "/openai/v1/", "Groq", "https://console.groq.com/keys");
    /** The smarter one is asked first. */
    static final Writer[] ALL = {GLM, QWEN};

    final String id, name, model, at, keys;
    private final String host, path;
    private long next;

    private Writer(String i, String n, String m, String h, String p, String a, String k) { id = i; name = n; model = m; host = h; path = p; at = a; keys = k; }

    boolean in(Store s) { return !s.writerKey(id).isEmpty(); }
    /** How many letters of notes it can take. Groq's free key allows about 8,000 tokens a minute; OpenRouter counts questions, not tokens. */
    int room() { return this == GLM ? 42000 : 6500; }

    private HttpURLConnection send(Store s, String key, String rules, String text, int most) throws IOException, JSONException {
        HttpURLConnection c = (HttpURLConnection) new URL((BuildConfig.DEBUG && !s.askUrl().equals(Gemini.GOOGLE) ? s.askUrl() : host) + path + "chat/completions").openConnection();
        c.setConnectTimeout(10000);
        c.setReadTimeout(this == GLM ? 170000 : 70000);
        c.setRequestProperty("Authorization", "Bearer " + key);
        c.setRequestProperty("Content-Type", "application/json");
        c.setDoOutput(true);
        JSONObject b = new JSONObject().put("model", model).put("temperature", 0.6)
                .put("messages", new JSONArray().put(new JSONObject().put("role", "system").put("content", rules)).put(new JSONObject().put("role", "user").put("content", text)));
        // GLM always thinks, and that counts as part of its answer.
        if (this == GLM) b.put("reasoning", new JSONObject().put("effort", "low")).put("max_tokens", most + 5000);
        else b.put("reasoning_effort", "none").put("max_completion_tokens", most);
        c.getOutputStream().write(b.toString().getBytes("UTF-8"));
        return c;
    }

    /** Empty when it really answers with this key, else what is wrong, in plain words. */
    String check(Store s, String key) {
        HttpURLConnection c = null;
        try {
            c = send(s, key, "Answer with one word.", "Say ok.", 60);
            int code = c.getResponseCode();
            if (code < 300 || code == 429) return "";                       // 429: the key is right, only today's or this minute's questions are used up
            String why = read(c.getErrorStream());
            Log.w("Ishara", id + " check " + code);
            if (code == 401) return at + " did not accept this key.";
            if (code == 404 && why.toLowerCase().contains("policy")) return "Free models are switched off in your OpenRouter privacy settings. Allow them at openrouter.ai/settings/privacy, then try again.";
            return at + " answered " + code + ". Try again later.";
        } catch (IOException | JSONException e) { return "No internet, or " + at + " did not answer."; }
        finally { if (c != null) c.disconnect(); }
    }

    private synchronized boolean mine(int tokens) {
        long now = SystemClock.elapsedRealtime();
        if (now < next) return false;
        next = now + (this == GLM ? 4000L : 1000L + 60000L * tokens / 7500);
        return true;
    }
    private synchronized void rest(long minutes) { next = SystemClock.elapsedRealtime() + minutes * 60000L; }

    /** One part of a chapter, or null when it is not this writer's turn or it did not work. Then somebody else writes it. */
    String write(Store s, String rules, String text) {
        String key = s.writerKey(id);
        if (key.isEmpty()) return null;
        int most = this == GLM ? 7000 : 3200;
        String n = Screen.cut(text, this == GLM ? 52000 : 8500);
        if (!mine((rules.length() + n.length()) / 3 + most)) return null;
        HttpURLConnection c = null;
        try {
            c = send(s, key, rules, n, most);
            int code = c.getResponseCode();
            if (code >= 300) {
                Log.w("Ishara", id + " " + code);
                rest(code == 429 ? 10 : code >= 500 ? 3 : 60);
                return null;
            }
            JSONArray all = new JSONObject(read(c.getInputStream())).optJSONArray("choices");
            if (all == null || all.length() == 0) { rest(3); return null; }
            JSONObject o = all.getJSONObject(0), m = o.getJSONObject("message");
            String t = (m.isNull("content") ? "" : m.optString("content")).replaceAll("(?s)<think>.*?</think>", "").trim();
            if (t.length() < 400) return null;
            // Cut off in the middle: keep whole paragraphs only.
            if ("length".equals(o.optString("finish_reason")) && t.lastIndexOf("\n") > 400) t = t.substring(0, t.lastIndexOf("\n"));
            return t;
        } catch (IOException | JSONException e) { Log.w("Ishara", id + " " + e.getMessage()); rest(3); return null; }
        finally { if (c != null) c.disconnect(); }
    }

    private static String read(InputStream in) throws IOException {
        if (in == null) return "";
        try (InputStream i = in) {
            ByteArrayOutputStream o = new ByteArrayOutputStream();
            byte[] b = new byte[8192];
            for (int n; (n = i.read(b)) > 0; ) o.write(b, 0, n);
            return o.toString("UTF-8");
        }
    }
}
