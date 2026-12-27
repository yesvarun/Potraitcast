package com.yesvarun.ishara;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

/**
 * What the owner taught Ishara while using it: how things work in an app, and jobs with a name of their own.
 * Kept on this phone. What is typed into apps is never part of it.
 */
final class Lessons {
    private static final int TIPS = 12, APPS = 60, JOBS = 40, STEPS = 25;
    private final SharedPreferences p;

    Lessons(Context c) { p = c.getApplicationContext().getSharedPreferences("ishara_lessons", Context.MODE_PRIVATE); }

    private JSONObject load(String what) {
        try { return new JSONObject(p.getString(what, "{}")); } catch (JSONException e) { return new JSONObject(); }
    }
    private void save(String what, JSONObject o) { p.edit().putString(what, o.toString()).apply(); }

    private static List<String> list(JSONArray a) {
        List<String> l = new ArrayList<>();
        for (int i = 0; a != null && i < a.length(); i++) l.add(a.optString(i));
        return l;
    }

    // ---- how an app works -------------------------------------------------------------------

    synchronized String learn(String pkg, String app, String lesson) {
        String t = Screen.cut(Screen.str(lesson), 220);
        if (t.isEmpty()) return "Say what was learned.";
        if (Memory.isSecret(t)) return "Not kept: passwords, codes and long numbers are never remembered.";
        try {
            JSONObject all = load("apps"), a = all.optJSONObject(pkg);
            List<String> tips = a == null ? new ArrayList<>() : list(a.optJSONArray("tips"));
            for (int i = tips.size() - 1; i >= 0; i--) if (Times.fit(tips.get(i), t) > 0.8) tips.remove(i);        // the newer wording wins
            tips.add(t);
            while (tips.size() > TIPS) tips.remove(0);
            all.remove(pkg);
            all.put(pkg, new JSONObject().put("name", app).put("tips", new JSONArray(tips)));
            while (all.length() > APPS) all.remove(all.keys().next());
            save("apps", all);
            return "Learned for " + app + ".";
        } catch (JSONException e) { return "That could not be kept."; }
    }

    synchronized List<String> tips(String pkg) {
        JSONObject a = load("apps").optJSONObject(pkg);
        return a == null ? new ArrayList<>() : list(a.optJSONArray("tips"));
    }

    // ---- jobs with a name -------------------------------------------------------------------

    synchronized String saveJob(String name, List<String> steps) {
        String n = Screen.cut(Screen.str(name), 60);
        if (n.isEmpty()) return "Give the job a name.";
        List<String> l = new ArrayList<>();
        for (String s : steps) {
            String t = Screen.cut(Screen.str(s), 200);
            if (Memory.isSecret(t)) return "Not kept: passwords, codes and long numbers are never remembered.";
            if (!t.isEmpty() && l.size() < STEPS) l.add(t);
        }
        if (l.isEmpty()) return "There are no steps.";
        try {
            JSONObject all = load("jobs");
            String old = match(all, n, 0.95);
            if (old != null) all.remove(old);
            all.put(n, new JSONArray(l));
            while (all.length() > JOBS) all.remove(all.keys().next());
            save("jobs", all);
            return "Saved “" + n + "” with " + l.size() + " steps.";
        } catch (JSONException e) { return "That could not be kept."; }
    }

    synchronized List<String> job(String name) {
        JSONObject all = load("jobs");
        String k = match(all, name, 0.5);
        return k == null ? null : list(all.optJSONArray(k));
    }

    synchronized String dropJob(String name) {
        JSONObject all = load("jobs");
        String k = match(all, name, 0.5);
        if (k == null) return "There is no job with that name.";
        all.remove(k);
        save("jobs", all);
        return "Forgot the job “" + k + "”.";
    }

    synchronized List<String> jobs() {
        List<String> l = new ArrayList<>();
        for (Iterator<String> i = load("jobs").keys(); i.hasNext(); ) l.add(i.next());
        return l;
    }

    private static String match(JSONObject all, String name, double least) {
        String best = null, want = Screen.squash(name);
        double top = least;
        for (Iterator<String> i = all.keys(); i.hasNext(); ) {
            String k = i.next(), have = Screen.squash(k);
            double v = have.equals(want) ? 1 : Times.fit(k, name);
            if (v >= top && (best == null || v > top)) { top = v; best = k; }
        }
        return best;
    }

    // ---- for the settings page --------------------------------------------------------------

    /** One line to show, and what removes it. */
    static final class Entry { final String text; final Runnable drop; Entry(String t, Runnable d) { text = t; drop = d; } }

    synchronized List<Entry> all() {
        List<Entry> l = new ArrayList<>();
        for (String j : jobs()) l.add(new Entry("“" + j + "”: " + String.join(", then ", job(j)), () -> dropJob(j)));
        JSONObject apps = load("apps");
        for (Iterator<String> i = apps.keys(); i.hasNext(); ) {
            String pkg = i.next();
            for (String t : tips(pkg)) l.add(new Entry(apps.optJSONObject(pkg).optString("name") + ": " + t, () -> dropTip(pkg, t)));
        }
        return l;
    }

    private synchronized void dropTip(String pkg, String tip) {
        try {
            JSONObject all = load("apps"), a = all.getJSONObject(pkg);
            List<String> tips = list(a.optJSONArray("tips"));
            tips.remove(tip);
            if (tips.isEmpty()) all.remove(pkg); else a.put("tips", new JSONArray(tips));
            save("apps", all);
        } catch (JSONException ignored) {}
    }

    synchronized void clear() { p.edit().clear().apply(); }

    /** For the model, at the start of a conversation. */
    String forModel() {
        List<String> j = jobs();
        return j.isEmpty() ? "" : "\nJobs the owner taught you. When they say such a name, call routine with run\n- " + String.join("\n- ", j) + "\n";
    }
}
