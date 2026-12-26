package com.yesvarun.ishara;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** Runs one spoken task: ask Gemini for an action, do it, show Gemini the new screen, repeat. */
final class Agent {
    private static final int MAX_STEPS = 25;

    /** What the agent needs from the phone. */
    interface Phone {
        Screen read();
        String openApp(String name);
        String youtube(String q);
        String web(String q);
        String map(String place);
        String alarm(int h, int m, String label);
        String timer(int seconds);
        String torch(boolean on);
        String volume(int percent);
        String tap(Screen.Item it);
        String longPress(Screen.Item it);
        String type(Screen.Item it, String text, boolean submit);
        String scroll(Screen.Item it, String direction);
        String global(String what);
        /** Base64 JPEG, or null if the screen cannot be captured. */
        String screenshot();
        String tapPoint(int x, int y);
        String labelAt(Screen s, int x, int y);
        void settle();
        boolean locked();
        boolean confirm(String question);
        String askAloud(String question);
        void status(String s);
    }

    static final class Result {
        final String message; final boolean ok;
        Result(String m, boolean k) { message = m; ok = k; }
    }

    static final class Stopped extends RuntimeException {}

    private final Gemini ai;
    private final Phone phone;
    private final Store store;
    private volatile boolean stopped;
    private String lastTyped = "";
    private boolean saidNo;

    Agent(Gemini g, Phone p, Store s) { ai = g; phone = p; store = s; }

    void stop() { stopped = true; ai.cancel(); }
    private void check() { if (stopped || Thread.currentThread().isInterrupted()) throw new Stopped(); }

    Result run(String request, String earlier) {
        try { return loop(request, earlier); }
        catch (Gemini.Problem p) { if (stopped) throw new Stopped(); return new Result(p.getMessage(), false); }
        catch (JSONException e) { return new Result("Gemini sent something Ishara could not read. Try again.", false); }
    }

    private Result loop(String request, String earlier) throws Gemini.Problem, JSONException {
        Screen screen = phone.read();
        JSONArray history = new JSONArray();
        history.put(new JSONObject().put("role", "user").put("parts", new JSONArray().put(new JSONObject().put("text",
                (earlier.isEmpty() ? "" : "Earlier, for context only:\n" + earlier + "\n\n")
                + "Owner's request: " + request + "\n\nCurrent screen:\n" + describe(screen)))));
        int empty = 0;
        for (int step = 0; step < MAX_STEPS; step++) {
            check();
            JSONObject content;
            try { content = ai.step(history); }
            catch (Gemini.Problem p) {
                if (p.code != 400 || !unpackPicture(history)) throw p;
                content = ai.step(history);
            }
            check();
            JSONArray parts = content.optJSONArray("parts");
            JSONArray answers = new JSONArray();
            boolean acted = false;
            for (int i = 0; parts != null && i < parts.length(); i++) {
                JSONObject call = parts.getJSONObject(i).optJSONObject("functionCall");
                if (call == null) continue;
                String name = call.optString("name");
                JSONObject args = call.optJSONObject("args");
                if (args == null) args = new JSONObject();
                JSONObject answer = new JSONObject().put("name", name);
                if (call.has("id")) answer.put("id", call.get("id"));
                if (acted) {                        // one action at a time: numbers are stale after the first
                    answer.put("response", new JSONObject().put("result", "Skipped. Call one function per turn."));
                } else {
                    if (name.equals("finish")) return new Result(args.optString("message", "Done."), args.optBoolean("success", true));
                    acted = true;
                    if (!args.optString("note").isEmpty()) phone.status(args.optString("note"));
                    JSONObject response = new JSONObject();
                    String result = act(name, args, screen, answer, response);
                    check();
                    if (phone.locked()) return new Result("The phone is locked, so I stopped.", false);
                    boolean wasHidden = screen.privateApp != null;
                    screen = phone.read();
                    // Starting on top of a private app is fine: it stays unread, and alarms or other apps still work.
                    // Arriving at one during the task is where Ishara stops.
                    if (screen.privateApp != null && !wasHidden) {
                        return new Result(screen.systemGate
                                ? "Android is asking for a permission. That is for you to decide."
                                : screen.privateApp + " is a private app, so I stopped here.", false);
                    }
                    response.put("result", result).put("screen", describe(screen));
                    answer.put("response", response);
                }
                answers.put(new JSONObject().put("functionResponse", answer));
            }
            if (!acted) {
                String t = Gemini.textOf(content).trim();
                if (!t.isEmpty()) return new Result(t, true);
                if (++empty >= 2) return new Result("Gemini gave no answer. Try saying it another way.", false);
                continue;
            }
            forgetOldScreens(history);
            history.put(content);
            history.put(new JSONObject().put("role", "user").put("parts", answers));
        }
        return new Result("This took too many steps, so I stopped.", false);
    }

    /** Some models want the screenshot beside the function result, not inside it. */
    private static boolean unpackPicture(JSONArray history) throws JSONException {
        JSONArray parts = history.getJSONObject(history.length() - 1).getJSONArray("parts");
        JSONObject f = parts.getJSONObject(0).optJSONObject("functionResponse");
        JSONArray inner = f == null ? null : f.optJSONArray("parts");
        if (inner == null) return false;
        f.remove("parts");
        parts.put(inner.getJSONObject(0));
        return true;
    }

    private static String describe(Screen s) {
        return s.privateApp == null ? s.text : "(Hidden: a private app is open. Use open_app or another direct function.)";
    }

    /** Only the newest screen is sent. This keeps long tasks cheap. */
    private static void forgetOldScreens(JSONArray history) throws JSONException {
        for (int i = 1; i < history.length(); i++) {
            JSONObject turn = history.getJSONObject(i);
            if (!"user".equals(turn.optString("role"))) continue;
            JSONArray parts = turn.getJSONArray("parts");
            for (int j = parts.length() - 1; j >= 0; j--) {
                if (parts.getJSONObject(j).has("inlineData")) { parts.remove(j); continue; }
                JSONObject f = parts.getJSONObject(j).optJSONObject("functionResponse");
                if (f == null) continue;
                f.remove("parts");
                JSONObject r = f.optJSONObject("response");
                if (r != null) r.remove("screen");
            }
        }
        JSONObject t = history.getJSONObject(0).getJSONArray("parts").getJSONObject(0);
        String s = t.getString("text");
        int cut = s.indexOf("\n\nCurrent screen:\n");
        if (cut > 0) t.put("text", s.substring(0, cut));
    }

    private String act(String name, JSONObject a, Screen s, JSONObject answer, JSONObject response) throws JSONException {
        boolean hidden = s.privateApp != null;
        String note = a.optString("note");
        switch (name) {
            case "open_app": return phone.openApp(a.optString("name"));
            case "youtube_search": return phone.youtube(a.optString("query"));
            case "web_search": return phone.web(a.optString("query"));
            case "navigate": return phone.map(a.optString("place"));
            case "set_alarm": return phone.alarm(a.optInt("hour"), a.optInt("minute"), a.optString("label"));
            case "set_timer": return phone.timer(a.optInt("seconds"));
            case "torch": return phone.torch(a.optBoolean("on"));
            case "volume": return phone.volume(a.optInt("percent"));
            case "home": return phone.global("home");
            case "wait":
                sleep(1000L * Math.max(1, Math.min(5, a.optInt("seconds", 2))));
                return "Waited.";
            case "ask_user": {
                String t = phone.askAloud(a.optString("question"));
                return t.isEmpty() ? "The owner did not answer." : "The owner answered: " + t;
            }
        }
        if (hidden) return "Not allowed: a private app is open.";
        switch (name) {
            case "tap": case "long_press": case "type_text": {
                int id = a.optInt("id") - 1;
                if (id < 0 || id >= s.items.size()) return "There is no item with that number. Use the newest screen.";
                Screen.Item it = s.items.get(id);
                if (it.secret) return "Not allowed: this is a private field. The owner must fill it in.";
                if (name.equals("long_press")) return phone.longPress(it);
                if (name.equals("type_text")) {
                    if (!it.editable) return "That item is not a text field.";
                    String text = a.optString("text");
                    boolean submit = a.optBoolean("submit");
                    if (submit && !Guard.isSearchField(it.label, it.viewId)
                            && !ask("Type this and press Enter in " + it.app + "?\n\n“" + text + "”")) return refused();
                    String r = phone.type(it, text, submit);
                    lastTyped = text;
                    return r;
                }
                boolean unknown = it.label.isEmpty() && it.viewId == null;
                if (Guard.riskyLabel(it.label) || Guard.riskyId(it.viewId)
                        || (it.label.isEmpty() && Guard.riskyLabel(note))) {
                    if (!ask(question(it, note))) return refused();
                } else if (unknown && !ask("Tap a button that has no name in " + it.app + "?\n\nReason: " + note)) return refused();
                return phone.tap(it);
            }
            case "tap_xy": {
                int x = a.optInt("x"), y = a.optInt("y");
                if (x < 0 || y < 0 || x > 1000 || y > 1000) return "x and y must be between 0 and 1000.";
                String label = phone.labelAt(s, x, y);
                if (label == null || Guard.riskyLabel(label) || Guard.riskyLabel(note)) {
                    if (!ask("Tap this in " + s.app + "?\n\n" + (label == null || label.isEmpty() ? note : "“" + Screen.cut(label, 80) + "”: " + note)
                            + typed())) return refused();
                }
                return phone.tapPoint(x, y);
            }
            case "scroll": {
                int id = a.optInt("id", 0) - 1;
                return phone.scroll(id >= 0 && id < s.items.size() ? s.items.get(id) : null, a.optString("direction", "down"));
            }
            case "back": return phone.global("back");
            case "notifications": return phone.global("notifications");
            case "look": {
                if (!store.screenshots()) return "The owner has turned screenshots off. Use the text.";
                String jpg = phone.screenshot();
                if (jpg == null) return "This screen cannot be captured. Use the text.";
                answer.put("parts", new JSONArray().put(new JSONObject().put("inlineData",
                        new JSONObject().put("mimeType", "image/jpeg").put("data", jpg))));
                return "Screenshot attached.";
            }
        }
        return "Unknown function.";
    }

    /** Built mostly from what is really on the phone, so a mistaken AI cannot disguise it. */
    private String question(Screen.Item it, String note) {
        String button = it.label.isEmpty() ? "this button" : "“" + Screen.cut(it.label, 80) + "”";
        return "Tap " + button + " in " + it.app + "?" + (note.isEmpty() ? "" : "\n\n" + note) + typed();
    }

    private String typed() { return lastTyped.isEmpty() ? "" : "\n\nText: “" + Screen.cut(lastTyped, 220) + "”"; }

    private boolean ask(String q) {
        if (saidNo) return false;                   // one No ends all risky steps of this task
        boolean yes = phone.confirm(q);
        check();
        if (!yes) saidNo = true;
        return yes;
    }

    private static String refused() { return "The owner said no. Do not try again. Call finish."; }

    private void sleep(long ms) {
        try { Thread.sleep(ms); } catch (InterruptedException e) { throw new Stopped(); }
    }
}
