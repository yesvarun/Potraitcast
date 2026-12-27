package com.yesvarun.ishara;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.TreeMap;
import java.util.regex.Pattern;

/**
 * A small memory, kept on this phone. Facts are things the owner told Ishara or that it noticed. Habits are counts of
 * what is asked for, so the usual things need no questions. Messages, screens and typed text are never kept.
 */
final class Memory {
    static final class Habit {
        final String kind, what; final int times, hour; final double weight;
        Habit(String k, String w, int t, int h, double v) { kind = k; what = w; times = t; hour = h; weight = v; }
        /** The same thing as a request the owner could make. */
        String asRequest() {
            switch (kind) {
                case "open": return "Open " + what;
                case "play": return "Play " + what + " on YouTube";
                case "go": return "Show the way to " + what;
                case "news": return "Latest news: " + what;
                default: return what;
            }
        }
        String asFact() {
            String v = kind.equals("open") ? "opens " : kind.equals("play") ? "plays on YouTube: " : kind.equals("go") ? "asks the way to " : "asks for news from ";
            return v + what + " (" + times + " times, mostly " + part(hour) + ")";
        }
    }

    private static final Pattern SECRET = Pattern.compile("(?iu)(password|passcode|\\bpin\\b|\\botp\\b|\\bcvv\\b|aadhaar|account number|card number|\\d[\\d -]{6,}\\d|पासवर्ड|ਪਾਸਵਰਡ)");
    private static final int FACTS = 40, HABITS = 60;
    private final SharedPreferences p;

    Memory(Context c) { p = c.getApplicationContext().getSharedPreferences("ishara_memory", Context.MODE_PRIVATE); }

    static boolean isSecret(String s) { return SECRET.matcher(s).find(); }

    boolean on() { return p.getBoolean("on", true); }
    void on(boolean b) { p.edit().putBoolean("on", b).apply(); }

    // ---- facts ------------------------------------------------------------------------------

    synchronized List<String> facts() {
        List<String> l = new ArrayList<>();
        try { JSONArray a = new JSONArray(p.getString("facts", "[]")); for (int i = 0; i < a.length(); i++) l.add(a.getString(i)); } catch (JSONException ignored) {}
        return l;
    }

    private void save(List<String> l) { p.edit().putString("facts", new JSONArray(l).toString()).apply(); }

    synchronized String remember(String fact) {
        String f = Screen.str(fact);
        if (!on()) return "The owner has turned memory off.";
        if (f.isEmpty()) return "Nothing to remember.";
        if (SECRET.matcher(f).find()) return "Not kept: passwords, codes and long numbers are never remembered.";
        f = Screen.cut(f, 160);
        List<String> l = facts();
        String key = Screen.squash(f);
        for (String o : l) if (Screen.squash(o).equals(key)) return "Already known.";
        l.add(f);
        while (l.size() > FACTS) l.remove(0);
        save(l);
        return "Remembered.";
    }

    synchronized String forget(String words) {
        List<String> l = facts();
        String best = null;
        double top = 0.34;
        for (String f : l) { double v = Math.max(Times.fit(f, words), Screen.squash(f).contains(Screen.squash(words)) ? 1 : 0); if (v > top) { top = v; best = f; } }
        if (best == null) return "Nothing like that is remembered.";
        l.remove(best);
        save(l);
        return "Forgot: " + best;
    }

    synchronized void drop(String fact) { List<String> l = facts(); l.remove(fact); save(l); }
    synchronized void clear() { p.edit().remove("facts").remove("habits").apply(); }

    // ---- habits -----------------------------------------------------------------------------

    /** Counts something that was asked for and worked. */
    synchronized void noticed(String kind, String what) {
        String w = Screen.cut(Screen.str(what), 70);
        if (!on() || w.isEmpty() || SECRET.matcher(w).find()) return;
        try {
            JSONObject all = new JSONObject(p.getString("habits", "{}"));
            String key = kind + "|" + w.toLowerCase(Locale.ROOT);
            JSONObject h = all.optJSONObject(key);
            if (h == null) h = new JSONObject().put("w", w).put("n", 0).put("h", new JSONObject());
            java.util.Calendar c = java.util.Calendar.getInstance();
            String hour = String.valueOf(c.get(java.util.Calendar.HOUR_OF_DAY));
            h.put("n", h.getInt("n") + 1).put("at", c.getTimeInMillis());
            JSONObject hours = h.getJSONObject("h");
            hours.put(hour, hours.optInt(hour) + 1);
            all.put(key, h);
            while (all.length() > HABITS) {
                String worst = null; double low = Double.MAX_VALUE;
                for (java.util.Iterator<String> i = all.keys(); i.hasNext(); ) { String k = i.next(); double v = weight(all.getJSONObject(k)); if (v < low) { low = v; worst = k; } }
                all.remove(worst);
            }
            p.edit().putString("habits", all.toString()).apply();
        } catch (JSONException ignored) {}
    }

    /** Often and lately counts more than long ago. */
    private static double weight(JSONObject h) {
        return h.optInt("n") * Math.pow(0.93, (System.currentTimeMillis() - h.optLong("at")) / 86400000.0);
    }

    synchronized List<Habit> habits(int most) {
        TreeMap<Double, Habit> best = new TreeMap<>(Collections.reverseOrder());
        try {
            JSONObject all = new JSONObject(p.getString("habits", "{}"));
            int i = 0;
            for (java.util.Iterator<String> it = all.keys(); it.hasNext(); i++) {
                String k = it.next();
                JSONObject h = all.getJSONObject(k), hours = h.getJSONObject("h");
                if (h.getInt("n") < 2) continue;
                int hour = 12, n = 0;
                for (java.util.Iterator<String> x = hours.keys(); x.hasNext(); ) { String y = x.next(); if (hours.getInt(y) > n) { n = hours.getInt(y); hour = Integer.parseInt(y); } }
                double v = weight(h);
                best.put(v + i * 1e-6, new Habit(k.substring(0, k.indexOf('|')), h.getString("w"), h.getInt("n"), hour, v));
            }
        } catch (JSONException ignored) {}
        List<Habit> l = new ArrayList<>(best.values());
        return l.size() > most ? new ArrayList<>(l.subList(0, most)) : l;
    }

    private static String part(int h) { return h < 5 ? "at night" : h < 12 ? "in the morning" : h < 17 ? "in the afternoon" : h < 21 ? "in the evening" : "at night"; }

    /** For the model, at the start of a conversation. */
    String forModel() {
        if (!on()) return "";
        StringBuilder b = new StringBuilder();
        for (String f : facts()) b.append("- ").append(f).append('\n');
        for (Habit h : habits(10)) b.append("- Often ").append(h.asFact()).append('\n');
        return b.length() == 0 ? "" : "\nWhat you know about the owner. Use it silently to choose without asking, for example their usual newspaper when they only say \"news\"\n" + b;
    }
}
