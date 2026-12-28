package com.yesvarun.ishara;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.Date;
import java.util.Locale;

/** The last steps, so the owner can show what went wrong. Stays on the phone. Typed words are left out. */
final class Journal {
    private static final int KEEP = 80;
    private final SharedPreferences p;
    private final ArrayDeque<String> lines = new ArrayDeque<>();

    Journal(Context c) {
        p = c.getApplicationContext().getSharedPreferences("ishara_journal", Context.MODE_PRIVATE);
        for (String l : p.getString("steps", "").split("\n")) if (!l.isEmpty()) lines.add(l);
    }

    synchronized void add(String tool, JSONObject args, String result, String app) {
        String target = args.optString("target", args.optString("name", args.optString("action", args.optString("do"))));
        if (tool.equals("remember") || tool.equals("learn")) target = "";
        lines.add(new SimpleDateFormat("d MMM HH:mm:ss", Locale.ENGLISH).format(new Date()) + "  " + tool + (target.isEmpty() ? "" : " (" + Screen.cut(target, 40) + ")")
                + (app.isEmpty() ? "" : " in " + app) + (tool.equals("news") ? "" : ": " + Screen.cut(result.replace('\n', ' '), 150)));
        while (lines.size() > KEEP) lines.poll();
    }

    /** Anything that is not a step, such as a lost line. Kept at once, because the app may not end normally. */
    synchronized void note(String what) {
        lines.add(new SimpleDateFormat("d MMM HH:mm:ss", Locale.ENGLISH).format(new Date()) + "  * " + Screen.cut(what.replace('\n', ' '), 220));
        while (lines.size() > KEEP) lines.poll();
        save();
    }

    synchronized void save() { p.edit().putString("steps", String.join("\n", lines)).apply(); }
    static String read(Context c) { return c.getSharedPreferences("ishara_journal", Context.MODE_PRIVATE).getString("steps", ""); }
}
