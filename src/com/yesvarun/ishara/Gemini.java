package com.yesvarun.ishara;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;

/** Checks a key, and words Gemini's errors for the person. The conversation itself is in LiveSession. */
final class Gemini {
    static final String GOOGLE = "https://generativelanguage.googleapis.com";
    static final String BAD_KEY = "Gemini did not accept the API key. Check it in the Ishara app.";

    static final class Problem extends Exception {
        final int code;
        Problem(int code, String m) { super(m); this.code = code; }
    }

    private Gemini() {}

    /** Asks Google about the chosen model. Uses no tokens. */
    static void checkKey(Store store, String key) throws Problem {
        HttpURLConnection c = null;
        try {
            c = (HttpURLConnection) new URL(store.baseUrl() + "/v1beta/models/" + store.model()).openConnection();
            c.setConnectTimeout(12000);
            c.setReadTimeout(15000);
            c.setRequestProperty("x-goog-api-key", key);
            int code = c.getResponseCode();
            if (code >= 400) throw new Problem(code, explain(code, read(c.getErrorStream())));
        } catch (IOException e) {
            throw new Problem(0, "No internet, or Gemini did not answer.");
        } finally { if (c != null) c.disconnect(); }
    }

    /** Google's own words, without the JSON around them. */
    static String words(String body) {
        String m = body == null ? "" : body;
        try { m = new JSONObject(m).getJSONObject("error").optString("message"); } catch (JSONException ignored) {}
        m = m.replaceAll("AIza[0-9A-Za-z_-]{10,}|AQ\\.[0-9A-Za-z_-]{10,}", "(key)").trim();
        return m.isEmpty() ? "No reason given." : Screen.cut(m, 400);
    }

    static String explain(int code, String body) {
        String m = words(body), l = m.toLowerCase();
        if (l.contains("prepay") || l.contains("credits are depleted"))
            return "This key's project has no paid credit left. Use a key from a project without billing.";
        if (l.contains("denied access")) return "Google has blocked this key's project. Use a key from another project.";
        if (l.contains("api key") || code == 401 || code == 403 && !l.contains("model")) return BAD_KEY;
        if (code == 429 || l.contains("quota") || l.contains("rate limit") || l.contains("resource_exhausted"))
            return "This key's limit is full right now. Try again in a few minutes.";
        if (code == 404 || l.contains("not found") || l.contains("not supported for"))
            return "This Gemini model is not available for your key. Choose another one in the Ishara app.";
        if (code >= 500 && code < 600) return "Gemini is busy right now. Try again in a moment.";
        return "Gemini said: " + Screen.cut(m, 160);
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
