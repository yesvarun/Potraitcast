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
        /** Google asked for a pause. The conversation goes on by itself after this many seconds. */
        void pausing(int seconds);
        void ended(String why);
        /** Something worth keeping for "Last steps". */
        void note(String what);
    }

    static final class Call {
        final String id, name; final JSONObject args; final int line;
        volatile boolean cancelled;
        Call(String i, String n, JSONObject a, int l) { id = i; name = n; args = a; line = l; }
    }

    private static final String PATH = "/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent";
    private volatile boolean agreedDeep;                        // as this conversation was set up, also if the owner changes it meanwhile
    private static final int KEEP = 160;                        // about 5 seconds of voice while connecting

    private final Store store;
    private final String system;
    private final Listener out;
    private final OkHttpClient http = new OkHttpClient.Builder().connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(0, TimeUnit.SECONDS).pingInterval(20, TimeUnit.SECONDS).build();
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ArrayDeque<String> waiting = new ArrayDeque<>();
    private final Set<Call> open = new HashSet<>();
    private final Set<String> tried = new HashSet<>();

    private WebSocket ws;
    private int line;                       // counts connections, so late messages from an old one are ignored
    private boolean ready, everReady, closed, moving;
    private int tries, plain, full;         // full: how often Google said the limit is reached
    private String handle, model;
    private boolean search, answered, trouble, noThinking;
    private int stuck;                                          // spoken turns in a row that promised something without doing it
    private boolean working, askedDone;
    private final StringBuilder asked = new StringBuilder();    // the owner's last words, in case they must be sent again
    private final ArrayDeque<long[]> spent = new ArrayDeque<>();       // {time, tokens} of the last minute

    LiveSession(Store s, String systemText, Listener l) {
        store = s; system = systemText; out = l;
        model = s.model();
        search = s.paid();          // free keys are refused outright, with a misleading "quota" message, if this is asked for
    }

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
            // On free keys Gemini 4 Live cannot call functions while thinking: it only says, again and again, that it had a problem.
            boolean deep = agreedDeep = store.deep() && store.paid() && !noThinking;
            JSONArray tools = new JSONArray(Prompt.TOOLS);
            for (int i = 0; i < tools.length(); i++) tools.getJSONObject(i).put("behavior", "NON_BLOCKING");   // it can hear and talk while it works
            JSONObject gen = new JSONObject().put("responseModalities", new JSONArray().put("AUDIO"));
            if (deep) gen.put("thinkingConfig", new JSONObject().put("thinkingLevel", "LOW"));
            JSONArray toolList = new JSONArray().put(new JSONObject().put("functionDeclarations", tools));
            JSONObject s = new JSONObject().put("model", "models/" + model)
                    .put("systemInstruction", new JSONObject().put("parts", new JSONArray().put(new JSONObject().put("text", system))))
                    .put("inputAudioTranscription", new JSONObject())
                    .put("outputAudioTranscription", new JSONObject())
                    .put("sessionResumption", handle == null ? new JSONObject() : new JSONObject().put("handle", handle));
            JSONObject squeeze = new JSONObject().put("slidingWindow", new JSONObject());
            if (plain == 0) {
                // Every turn sends the whole memory again. A small one keeps a free key inside its 65,000 tokens a minute.
                squeeze.put("triggerTokens", store.paid() ? 40000 : 18000).getJSONObject("slidingWindow").put("targetTokens", store.paid() ? 16000 : 10000);
                if (!store.paid()) gen.put("mediaResolution", "MEDIA_RESOLUTION_LOW");
                s.put("realtimeInputConfig", new JSONObject().put("automaticActivityDetection",
                        new JSONObject().put("prefixPaddingMs", 160).put("silenceDurationMs", 420)));
            }
            if (search) toolList.put(new JSONObject().put("googleSearch", new JSONObject()));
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
            if (u != null) spend(u.optInt("promptTokenCount") + u.optInt("toolUsePromptTokenCount"));
            if (u != null) store.addUsage(u.optInt("promptTokenCount"), u.optInt("responseTokenCount") + u.optInt("thoughtsTokenCount"));
            JSONObject c = m.optJSONObject("serverContent");
            if (c != null) { synchronized (this) { answered = true; full = 0; if (trouble) { trouble = false; store.clearProblem(); } } content(c); }
            JSONObject t = m.optJSONObject("toolCall");
            JSONArray calls = t == null ? null : t.optJSONArray("functionCalls");
            if (calls != null) synchronized (this) { stuck = 0; }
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
        synchronized (this) {
            String state = c.optString("interactionStatus");
            if (state.equals("IN_PROGRESS")) working = true;
            if (state.equals("IDLE")) { working = false; stuck = 0; askedDone = true; }
            if (h != null && !h.optString("text").isEmpty()) { if (askedDone || stuck > 0) asked.setLength(0); asked.append(h.optString("text")); stuck = 0; askedDone = false; }
        }
        if (h != null && !h.optString("text").isEmpty()) out.heard(h.optString("text"));
        if (s != null && !s.optString("text").isEmpty()) out.spoken(s.optString("text"));
        if (c.optBoolean("turnComplete")) unstick();
        if (c.optBoolean("turnComplete")) { out.turnDone(); int me; synchronized (this) { me = line; } moveIfQuiet(me); }
    }

    /** While thinking it can go round in circles, promising and never acting. Then go on without thinking, with the same request. */
    private void unstick() {
        String again;
        WebSocket old;
        synchronized (this) {
            if (!working) { askedDone = true; return; }
            if (!agreedDeep || ++stuck < 3 || closed) return;
            noThinking = true;
            working = false;
            stuck = 0;
            again = asked.toString().trim();
            asked.setLength(0);
            Log.i("Ishara", "stuck while thinking, going on without");
            old = ws;
            connect();
        }
        old.close(1000, null);
        out.note("thinking got stuck, went on without it");
        if (!again.isEmpty()) sendText("[Phone] The line was renewed. The owner's last request was: “" + again + "”. Do it now.");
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
        int pause = 0;
        synchronized (this) {
            if (closed || me != line) return;
            Log.w("Ishara", "line lost " + code + " " + Screen.cut(why, 200));
            out.note("line lost " + code + " " + Screen.cut(Gemini.words(why), 160));
            boolean was = ready;
            ready = false;
            String l = why.toLowerCase();
            boolean key = l.contains("api key") || code == 401 || code == 403;
            boolean unpaid = l.contains("prepay") || l.contains("credits are depleted") || l.contains("denied access");
            boolean quota = code == 429 || l.contains("quota") || l.contains("resource_exhausted") || l.contains("rate limit");
            boolean refused = !was && (code == 1007 || code == 1008 || code == 1003 || code == 400 || code == 404);
            if (code != 0 && code != 1000 && code != 1001) trouble = true;
            if (trouble && !why.isEmpty()) store.problem(code + " · " + model + (search ? " · with search" : "") + "\n" + Gemini.words(why));
            if (key || unpaid) giveUp = true;
            else if (quota && search) { search = false; handle = null; wait = 400; }            // the usual reason on a free key
            else if (quota && !answered && nextModel()) wait = 800;
            else if (quota) {
                // Really full. Google blocks projects that hammer it, so wait longer each time.
                if (!answered) model = store.model();
                pause = Math.min(300, 35 << Math.min(3, full++));
                wait = pause * 1000L;
            }
            else if (refused && handle != null) handle = null;          // the old conversation has expired
            else if (refused && plain == 0) plain = 1;                  // try again without the optional extras
            else if (refused && nextModel()) wait = 500;
            else if (refused) giveUp = true;
            else { tries++; wait = tries == 1 ? 150 : Math.min(60000, 500L << Math.min(7, tries - 2)); }     // only the owner ends it
            if (giveUp) closed = true;
        }
        if (giveUp) { out.ended(Gemini.explain(code, why)); return; }
        if (pause > 0) out.pausing(pause); else out.reconnecting();
        main.postDelayed(() -> { synchronized (this) { if (me == line) connect(); } }, wait);
    }

    /** Another live model may have room, or be open to this key, when the chosen one is not. */
    private boolean nextModel() {
        String[] all = {Store.FREE, Store.BEST, "gemini-3.8-live"};
        for (String m : all) if (!tried.contains(m) && !m.equals(model)) {
            tried.add(model);
            model = m;
            handle = null;
            plain = 0;
            return true;
        }
        return false;
    }

    private synchronized void spend(int tokens) {
        long now = SystemClock.elapsedRealtime();
        spent.add(new long[]{now, tokens});
        while (!spent.isEmpty() && now - spent.peek()[0] > 60000) spent.poll();
    }

    /** Input tokens of the last minute, which is how Google counts the limit. */
    synchronized int lastMinute() {
        long now = SystemClock.elapsedRealtime();
        int sum = 0;
        for (long[] s : spent) if (now - s[0] <= 60000) sum += (int) s[1];
        return sum;
    }

    synchronized String model() { return model; }
    boolean thinks() { return agreedDeep; }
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
            if (!agreedDeep) answer.put("scheduling", "WHEN_IDLE");       // carry on as soon as the sentence is out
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
