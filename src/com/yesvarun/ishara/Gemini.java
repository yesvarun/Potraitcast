package com.yesvarun.ishara;

import android.util.Base64;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

/** Talks to the Gemini API with the person's own key. */
final class Gemini {
    static final String GOOGLE = "https://generativelanguage.googleapis.com";

    /** An error worded for the person. */
    static final class Problem extends Exception {
        final int code;
        Problem(int code, String m) { super(m); this.code = code; }
    }

    private final Store store;
    private volatile HttpURLConnection live;
    private volatile boolean cancelled;

    Gemini(Store s) { store = s; }

    void cancel() {
        cancelled = true;
        HttpURLConnection c = live;
        if (c != null) new Thread(c::disconnect).start();
    }

    String transcribe(byte[] wav) throws Problem, JSONException {
        String ask = "Write down exactly what this person says. They speak Punjabi, Hindi or English, or mix them. "
                + "Write Punjabi in Gurmukhi, Hindi in Devanagari and English in English letters. Keep app names and "
                + "people's names recognisable. Output only the words. If there is no clear speech, output NONE.";
        JSONArray parts = new JSONArray()
                .put(new JSONObject().put("inlineData", new JSONObject().put("mimeType", "audio/wav")
                        .put("data", Base64.encodeToString(wav, Base64.NO_WRAP))))
                .put(new JSONObject().put("text", ask));
        JSONObject body = new JSONObject()
                .put("contents", new JSONArray().put(new JSONObject().put("role", "user").put("parts", parts)))
                .put("generationConfig", new JSONObject()
                        .put("thinkingConfig", new JSONObject().put("thinkingLevel", "MINIMAL")));
        String t = text(post(store.model(), body)).trim();
        return t.equals("NONE") || t.equals("NONE.") ? "" : t;
    }

    /** One agent step. Returns the model's content object, unchanged, so it can go back into the history as is. */
    JSONObject step(JSONArray history) throws Problem, JSONException {
        JSONObject body = new JSONObject()
                .put("systemInstruction", new JSONObject().put("parts",
                        new JSONArray().put(new JSONObject().put("text", Prompt.SYSTEM))))
                .put("contents", history)
                .put("tools", new JSONArray().put(new JSONObject().put("functionDeclarations",
                        new JSONArray(Prompt.TOOLS))))
                .put("toolConfig", new JSONObject().put("functionCallingConfig", new JSONObject().put("mode", "ANY")))
                .put("generationConfig", new JSONObject()
                        .put("thinkingConfig", new JSONObject().put("thinkingLevel", "LOW")));
        JSONObject r = post(store.model(), body);
        JSONArray c = r.optJSONArray("candidates");
        JSONObject content = c == null || c.length() == 0 ? null : c.getJSONObject(0).optJSONObject("content");
        return content == null ? new JSONObject().put("role", "model").put("parts", new JSONArray()) : content;
    }

    /** Checks the key without spending tokens. */
    void checkKey(String key) throws Problem {
        request("GET", store.baseUrl() + "/v1beta/models/" + store.model(), key, null);
    }

    static String text(JSONObject r) {
        JSONArray c = r.optJSONArray("candidates");
        JSONObject content = c == null || c.length() == 0 ? null : c.optJSONObject(0).optJSONObject("content");
        return content == null ? "" : textOf(content);
    }

    static String textOf(JSONObject content) {
        StringBuilder b = new StringBuilder();
        JSONArray parts = content.optJSONArray("parts");
        for (int i = 0; parts != null && i < parts.length(); i++) {
            JSONObject p = parts.optJSONObject(i);
            if (p != null && !p.optBoolean("thought")) b.append(p.optString("text", ""));
        }
        return b.toString();
    }

    private JSONObject post(String model, JSONObject body) throws Problem, JSONException {
        String url = store.baseUrl() + "/v1beta/models/" + model + ":generateContent";
        for (int attempt = 0; ; attempt++) {
            try {
                JSONObject r = new JSONObject(request("POST", url, store.apiKey(), body.toString()));
                JSONObject u = r.optJSONObject("usageMetadata");
                if (u != null) store.addUsage(u.optInt("promptTokenCount"),
                        u.optInt("candidatesTokenCount") + u.optInt("thoughtsTokenCount"));
                return r;
            } catch (Problem p) {
                JSONObject g = body.optJSONObject("generationConfig");
                if (p.code == 400 && g != null && p.getMessage().toLowerCase().contains("thinking")) {
                    body.remove("generationConfig");     // a model that does not take thinking levels
                    continue;
                }
                if (attempt >= 2 || cancelled || (p.code != 0 && p.code < 500)) throw p;
                try { Thread.sleep(700L << attempt); } catch (InterruptedException e) { throw stopped(); }
            }
        }
    }

    private String request(String method, String url, String key, String body) throws Problem {
        if (cancelled) throw stopped();
        if (key.isEmpty()) throw new Problem(401, "Add your Gemini API key in the Ishara app first.");
        HttpURLConnection c = null;
        try {
            c = (HttpURLConnection) new URL(url).openConnection();
            live = c;
            c.setRequestMethod(method);
            c.setConnectTimeout(12000);
            c.setReadTimeout(45000);
            c.setRequestProperty("x-goog-api-key", key);
            if (body != null) {
                byte[] b = body.getBytes(StandardCharsets.UTF_8);
                c.setDoOutput(true);
                c.setRequestProperty("Content-Type", "application/json; charset=utf-8");
                c.setFixedLengthStreamingMode(b.length);
                try (OutputStream o = c.getOutputStream()) { o.write(b); }
            }
            int code = c.getResponseCode();
            String s = read(code < 400 ? c.getInputStream() : c.getErrorStream());
            if (code < 400) return s;
            throw new Problem(code, explain(code, s));
        } catch (IOException e) {
            if (cancelled) throw stopped();
            throw new Problem(0, "No internet, or Gemini did not answer. Try again.");
        } finally {
            live = null;
            if (c != null) c.disconnect();
        }
    }

    private static Problem stopped() { return new Problem(-1, "Stopped."); }

    private static String explain(int code, String s) {
        String m = "";
        try { m = new JSONObject(s).getJSONObject("error").optString("message"); } catch (JSONException ignored) {}
        if (code == 400 && m.toLowerCase().contains("api key") || code == 401 || code == 403)
            return "Gemini did not accept the API key. Check it in the Ishara app.";
        if (code == 404) return "This Gemini model is not available. Choose another one in the Ishara app.";
        if (code == 429) return "Gemini's limit for your key is used up for now. Wait a minute and try again.";
        if (code >= 500) return "Gemini is busy right now. Try again in a moment.";
        return "Gemini error " + code + ": " + (m.length() > 160 ? m.substring(0, 160) : m);
    }

    private static String read(InputStream in) throws IOException {
        if (in == null) return "";
        try (InputStream i = in) {
            ByteArrayOutputStream o = new ByteArrayOutputStream();
            byte[] b = new byte[16384];
            for (int n; (n = i.read(b)) > 0; ) o.write(b, 0, n);
            return o.toString("UTF-8");
        }
    }
}
