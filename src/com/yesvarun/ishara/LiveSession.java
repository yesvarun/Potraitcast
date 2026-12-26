package com.yesvarun.ishara;

import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Base64;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.TimeUnit;

import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.WebSocket;
import okhttp3.WebSocketListener;
import okio.ByteString;

/**
 * One open line to Gemini Live. Voice and video go up all the time; speech and actions come back on the same line.
 * Google closes each connection after about ten minutes, so this moves to a new one without losing the conversation.
 */
final class LiveSession {
    interface Listener {
        void ready(boolean again);
        void audio(byte[] pcm24k);
        void heard(String words);
        void spoken(String words);
        void interrupted();
        void turnDone();
        void tool(Call call);
        void reconnecting();
        void ended(String why);
    }

    static final class Call {
        final String id, name; final JSONObject args; final int line;
        volatile boolean cancelled;
        Call(String i, String n, JSONObject a, int l) { id = i; name = n; args = a; line = l; }
    }

    private static final String PATH = "/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent";
    private static final int KEEP = 160;                        // about 5 seconds of voice while connecting

    private final Store store;
    private final String system;
    private final Listener out;
    private final OkHttpClient http = new OkHttpClient.Builder().connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(0, TimeUnit.SECONDS).pingInterval(20, TimeUnit.SECONDS).build();
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ArrayDeque<String> waiting = new ArrayDeque<>();
    private final Set<Call> open = new HashSet<>();

    private WebSocket ws;
    private int line;                       // counts connections, so late messages from an old one are ignored
    private boolean ready, everReady, closed, moving;
    private int tries, plain;
    private String handle;

    LiveSession(Store s, String systemText, Listener l) { store = s; system = systemText; out = l; }

    synchronized void connect() {
        if (closed) return;
        ready = false;
        moving = false;
        int me = ++line;
        Request r = new Request.Builder().url(store.baseUrl().replaceFirst("^http", "ws") + PATH)
                .header("x-goog-api-key", store.apiKey()).build();
        ws = http.newWebSocket(r, new WebSocketListener() {
            @Override public void onOpen(WebSocket w, Response x) { w.send(setup()); }
            @Override public void onMessage(WebSocket w, String t) { take(me, t); }
            @Override public void onMessage(WebSocket w, ByteString b) { take(me, b.utf8()); }
            @Override public void onClosing(WebSocket w, int code, String why) { w.close(1000, null); lost(me, code, why); }
            @Override public void onFailure(WebSocket w, Throwable t, Response x) {
                String body = null;
                try { if (x != null && x.body() != null) body = x.body().string(); } catch (Exception ignored) {}
                lost(me, x == null || x.code() == 101 ? 0 : x.code(), body == null ? "" : body);
            }
        });
    }

    private synchronized String setup() {
        try {
            boolean deep = store.deep();
            JSONArray tools = new JSONArray(Prompt.TOOLS);
            for (int i = 0; i < tools.length(); i++) tools.getJSONObject(i).put("behavior", "NON_BLOCKING");   // it can hear and talk while it works
            JSONObject gen = new JSONObject().put("responseModalities", new JSONArray().put("AUDIO"));
            if (deep) gen.put("thinkingConfig", new JSONObject().put("thinkingLevel", "LOW"));
            JSONArray toolList = new JSONArray().put(new JSONObject().put("functionDeclarations", tools));
            JSONObject s = new JSONObject().put("model", "models/" + store.model())
                    .put("systemInstruction", new JSONObject().put("parts", new JSONArray().put(new JSONObject().put("text", system))))
                    .put("inputAudioTranscription", new JSONObject())
                    .put("outputAudioTranscription", new JSONObject())
                    .put("sessionResumption", handle == null ? new JSONObject() : new JSONObject().put("handle", handle));
            JSONObject squeeze = new JSONObject().put("slidingWindow", new JSONObject());
            if (plain == 0) {
                toolList.put(new JSONObject().put("googleSearch", new JSONObject()));
                // A small memory window keeps long sessions quick and cheap.
                squeeze.put("triggerTokens", 40000).getJSONObject("slidingWindow").put("targetTokens", 16000);
                s.put("realtimeInputConfig", new JSONObject().put("automaticActivityDetection",
                        new JSONObject().put("prefixPaddingMs", 160).put("silenceDurationMs", 420)));
            }
            s.put("generationConfig", gen).put("tools", toolList).put("contextWindowCompression", squeeze);
            return new JSONObject().put("setup", s).toString();
        } catch (JSONException e) { throw new IllegalStateException(e); }
    }

    private void take(int me, String text) {
        try {
            JSONObject m = new JSONObject(text);
            synchronized (this) { if (me != line || closed) return; }
            if (m.has("setupComplete")) opened();
            JSONObject r = m.optJSONObject("sessionResumptionUpdate");
            if (r != null && r.optBoolean("resumable") && !r.optString("newHandle").isEmpty())
                synchronized (this) { handle = r.optString("newHandle"); }
            JSONObject u = m.optJSONObject("usageMetadata");
            if (u != null) store.addUsage(u.optInt("promptTokenCount"), u.optInt("responseTokenCount") + u.optInt("thoughtsTokenCount"));
            JSONObject c = m.optJSONObject("serverContent");
            if (c != null) content(c);
            JSONObject t = m.optJSONObject("toolCall");
            JSONArray calls = t == null ? null : t.optJSONArray("functionCalls");
            for (int i = 0; calls != null && i < calls.length(); i++) {
                JSONObject f = calls.getJSONObject(i);
                JSONObject a = f.optJSONObject("args");
                Call call = new Call(f.optString("id"), f.optString("name"), a == null ? new JSONObject() : a, me);
                synchronized (this) { open.add(call); }
                out.tool(call);
            }
            JSONObject x = m.optJSONObject("toolCallCancellation");
            JSONArray ids = x == null ? null : x.optJSONArray("ids");
            for (int i = 0; ids != null && i < ids.length(); i++)
                synchronized (this) { for (Call o : open) if (o.id.equals(ids.optString(i))) o.cancelled = true; }
            JSONObject g = m.optJSONObject("goAway");
            if (g != null) {
                Log.i("Ishara", "line closing soon " + g.optString("timeLeft"));
                synchronized (this) { moving = true; }
                main.postDelayed(() -> move(me), 6000);
                moveIfQuiet(me);
            }
        } catch (JSONException e) { Log.w("Ishara", "unreadable message"); }
    }

    private void content(JSONObject c) throws JSONException {
        if (c.optBoolean("interrupted")) out.interrupted();
        JSONObject turn = c.optJSONObject("modelTurn");
        JSONArray parts = turn == null ? null : turn.optJSONArray("parts");
        for (int i = 0; parts != null && i < parts.length(); i++) {
            JSONObject d = parts.getJSONObject(i).optJSONObject("inlineData");
            if (d != null && d.optString("mimeType").startsWith("audio")) out.audio(Base64.decode(d.optString("data"), Base64.DEFAULT));
        }
        JSONObject h = c.optJSONObject("inputTranscription"), s = c.optJSONObject("outputTranscription");
        if (h != null && !h.optString("text").isEmpty()) out.heard(h.optString("text"));
        if (s != null && !s.optString("text").isEmpty()) out.spoken(s.optString("text"));
        if (c.optBoolean("turnComplete")) { out.turnDone(); int me; synchronized (this) { me = line; } moveIfQuiet(me); }
    }

    private void opened() {
        boolean again;
        List<String> late;
        synchronized (this) {
            again = everReady;
            ready = everReady = true;
            tries = 0;
            late = new ArrayList<>(waiting);
            waiting.clear();
            for (String s : late) ws.send(s);
        }
        Log.i("Ishara", "line open" + (again ? " again" : ""));
        out.ready(again);
    }

    private void moveIfQuiet(int me) {
        synchronized (this) { if (!moving || !open.isEmpty()) return; }
        main.postDelayed(() -> move(me), 300);
    }

    private void move(int me) {
        WebSocket old;
        synchronized (this) {
            if (closed || me != line || !moving) return;
            old = ws;
            connect();
        }
        old.close(1000, null);
    }

    private void lost(int me, int code, String why) {
        boolean giveUp = false;
        long wait = 0;
        synchronized (this) {
            if (closed || me != line) return;
            Log.w("Ishara", "line lost " + code + " " + Screen.cut(why, 200));
            boolean was = ready;
            ready = false;
            String l = why.toLowerCase();
            boolean key = l.contains("api key") || code == 401 || code == 403;
            boolean quota = code == 429 || l.contains("quota") || l.contains("resource_exhausted");
            boolean refused = !was && (code == 1007 || code == 1008 || code == 1003 || code == 400 || code == 404);
            if (key || quota) giveUp = true;
            else if (refused && handle != null) handle = null;          // the old conversation has expired
            else if (refused && plain == 0) plain = 1;                  // try again without the optional extras
            else if (refused) giveUp = true;
            else { tries++; wait = tries == 1 ? 150 : 500L << Math.min(4, tries - 2); }     // only the owner ends it
            if (giveUp) closed = true;
        }
        if (giveUp) { out.ended(code == 0 ? "I lost the internet connection." : Gemini.explain(code, why)); return; }
        out.reconnecting();
        main.postDelayed(() -> { synchronized (this) { if (me == line) connect(); } }, wait);
    }

    synchronized boolean isReady() { return ready && !closed; }

    // ---- sending ---------------------------------------------------------------------------

    void sendAudio(byte[] pcm16k) { media("audio", "audio/pcm;rate=16000", pcm16k, true); }
    boolean sendFrame(byte[] jpeg) { return media("video", "image/jpeg", jpeg, false); }

    private boolean media(String kind, String mime, byte[] data, boolean keep) {
        String s = "{\"realtimeInput\":{\"" + kind + "\":{\"mimeType\":\"" + mime + "\",\"data\":\""
                + Base64.encodeToString(data, Base64.NO_WRAP) + "\"}}}";
        synchronized (this) {
            if (closed) return false;
            if (!ready) {
                if (keep) { waiting.add(s); while (waiting.size() > KEEP) waiting.poll(); }
                return false;
            }
            if (ws.queueSize() > 700_000) return false;         // slow network: drop, never fall behind
            return ws.send(s);
        }
    }

    void sendText(String text) {
        try {
            String s = new JSONObject().put("realtimeInput", new JSONObject().put("text", text)).toString();
            synchronized (this) { if (closed) return; if (ready) ws.send(s); else waiting.add(s); }
        } catch (JSONException ignored) {}
    }

    void answer(Call call, String result, String screen) {
        try {
            JSONObject r = new JSONObject().put("result", result);
            if (!screen.isEmpty()) r.put("screen", screen);
            JSONObject answer = new JSONObject().put("id", call.id).put("name", call.name).put("response", r);
            if (!store.deep()) answer.put("scheduling", "WHEN_IDLE");       // carry on as soon as the sentence is out
            String s = new JSONObject().put("toolResponse", new JSONObject().put("functionResponses", new JSONArray().put(answer))).toString();
            int me;
            synchronized (this) {
                open.remove(call);
                me = line;
                if (closed || call.cancelled) return;
                if (call.line == line && ready) ws.send(s);
                else sendText("[Phone] " + call.name + ": " + result + (screen.isEmpty() ? "" : "\nScreen now:\n" + screen));
            }
            moveIfQuiet(me);
        } catch (JSONException ignored) {}
    }

    void close() {
        WebSocket w;
        synchronized (this) { closed = true; w = ws; for (Call c : open) c.cancelled = true; }
        if (w != null) w.close(1000, null);
        http.dispatcher().executorService().shutdown();
    }
}
