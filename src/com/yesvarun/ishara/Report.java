package com.yesvarun.ishara;

import android.util.Base64;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.IOException;
import java.nio.file.Files;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Turns Aladin's finished report into a page with text, tables, charts, cards and pictures, and into plain text. */
final class Report {
    private Report() {}

    static final String SHAPE = """
{"type":"OBJECT","properties":{
"fix":{"type":"ARRAY","items":{"type":"OBJECT","properties":{"name":{"type":"STRING"},"what":{"type":"STRING"}},"required":["name","what"]}},
"more":{"type":"ARRAY","items":{"type":"OBJECT","properties":{"work":{"type":"STRING"},"job":{"type":"STRING"},"needs_phone":{"type":"BOOLEAN"},"app":{"type":"STRING"}},"required":["work","job","needs_phone"]}},
"headline":{"type":"STRING"},"short":{"type":"STRING"},
"blocks":{"type":"ARRAY","items":{"type":"OBJECT","properties":{
"type":{"type":"STRING","enum":["text","points","steps","table","bars","line","cards","actions","number","picture","quote","warning"]},
"title":{"type":"STRING"},"text":{"type":"STRING"},"picture":{"type":"STRING"},"unit":{"type":"STRING"},
"items":{"type":"ARRAY","items":{"type":"OBJECT","properties":{"title":{"type":"STRING"},"text":{"type":"STRING"},"price":{"type":"STRING"},"badge":{"type":"STRING"},"picture":{"type":"STRING"},"source":{"type":"STRING"}}}},
"columns":{"type":"ARRAY","items":{"type":"STRING"}},
"rows":{"type":"ARRAY","items":{"type":"OBJECT","properties":{"cells":{"type":"ARRAY","items":{"type":"STRING"}}},"required":["cells"]}},
"points":{"type":"ARRAY","items":{"type":"OBJECT","properties":{"label":{"type":"STRING"},"value":{"type":"NUMBER"}},"required":["label","value"]}}
},"required":["type"]}}},"required":["headline","short","blocks"]}""";

    static final String GUIDE = """
How to build the report
- "headline": the answer itself in at most ten words. "short": the message for the phone's notification, at most 140 characters, with the most important fact.
- "blocks": usually three to nine, in the order the owner needs them. Choose the form that shows each thing best, and mix them:
  text: one or two short paragraphs. points: short facts in "items" (title and text). steps: things in order, a plan or a timetable; put the time in "title".
  table: compare several things by the same questions; "columns" and "rows", at most four columns, short cells.
  bars: compare numbers of one kind; "points" with label and value, and "unit" such as ₹ or km. line: how one number changes over time; points in order.
  cards: products, places, films or people; "items" with title, text, price, badge ("Cheapest", "Best"), picture and source.
  actions: things to do now on a page; "items" with "title" (such as "Book this room"), "text" with date, price and what to have ready, and "source", the page that a big button opens.
  number: one figure that matters; "text" is the figure, "title" says what it is. picture: "picture" and a caption in "text". quote: words somebody really said. warning: what the owner must watch out for.
- Use a table or bars whenever there are three or more comparable numbers. Use a picture where seeing helps. Never use a form just for decoration.
- Pictures only by their number, such as P2, from the list. Sources only by their number: write [S3] straight after a fact in any text, or S3 in "source". Never write a web address and never make up a number.
- Every figure in a table or chart must stand in the helpers' work.
""";

    static final String FULL = """

This owner wants a complete study, not a summary
- Ten to twenty blocks. Go through his answers and the facts the report must contain, and give each its own place. Begin with the answer and the total cost, then every part in full: all options with price, rating and place in tables or cards (eight to fifteen, not three), free seats or stock, timings, tickets, rules, food, weather, risks, a plan by day and hour, and the costs added up.
- Leave no useful figure from the helpers' work out. A table may have five columns here.
- End with "actions" for the best choices, when there are pages for them.
""";

    /** The report as text that still names its sources, for Aladin himself. */
    static String cited(JSONObject r) { return r.toString().replaceAll("\"(type|title|text|items|cells|rows|columns|points|label|value|blocks|unit|short|badge|picture)\":", "").replaceAll("[{}\\[\\]\"]+", " ").replace("\\n", " ").replaceAll("\\s+", " "); }

    private static JSONArray list(JSONObject o, String k) { JSONArray a = o == null ? null : o.optJSONArray(k); return a == null ? new JSONArray() : a; }

    // ---- as plain text ----------------------------------------------------------------------

    private static final Pattern SOURCE = Pattern.compile("\\s*\\[(S\\d{1,4}(?:\\s*,\\s*S\\d{1,4})*)]");
    private static String bare(String s) { return SOURCE.matcher(s).replaceAll("").replace("**", "").trim(); }

    static String plain(JSONObject r) {
        StringBuilder b = new StringBuilder(bare(r.optString("headline")));
        JSONArray l = list(r, "blocks");
        for (int i = 0; i < l.length(); i++) {
            JSONObject x = l.optJSONObject(i);
            if (x == null) continue;
            StringBuilder p = new StringBuilder();
            String type = x.optString("type"), title = bare(x.optString("title")), text = bare(x.optString("text")), unit = x.optString("unit");
            if (type.equals("picture")) continue;
            if (type.equals("number")) p.append(title).append(": ").append(text);
            else {
                if (!title.isEmpty()) p.append(title).append("\n");
                if (!text.isEmpty()) p.append(type.equals("warning") ? "⚠ " : "").append(text).append("\n");
            }
            JSONArray it = list(x, "items"), rows = list(x, "rows"), pts = list(x, "points"), cols = list(x, "columns");
            for (int k = 0; k < it.length(); k++) {
                JSONObject y = it.optJSONObject(k);
                if (y == null) continue;
                p.append(type.equals("steps") ? k + 1 + ". " : "• ").append(bare(y.optString("title")));
                if (!y.optString("price").isEmpty()) p.append(", ").append(bare(y.optString("price")));
                if (!y.optString("badge").isEmpty()) p.append(" (").append(bare(y.optString("badge"))).append(")");
                if (!y.optString("text").isEmpty()) p.append(y.optString("title").isEmpty() ? "" : ": ").append(bare(y.optString("text")));
                p.append("\n");
            }
            for (int k = 0; k < rows.length(); k++) {
                JSONArray c = list(rows.optJSONObject(k), "cells");
                p.append("• ");
                for (int m = 0; m < c.length(); m++) p.append(m == 0 ? "" : m == 1 ? ": " : ", ").append(m > 1 && m < cols.length() ? cols.optString(m) + " " : "").append(bare(c.optString(m)));
                p.append("\n");
            }
            for (int k = 0; k < pts.length(); k++) p.append("• ").append(bare(pts.optJSONObject(k).optString("label"))).append(": ").append(with(pts.optJSONObject(k).optDouble("value"), unit)).append("\n");
            String s = p.toString().trim();
            if (!s.isEmpty()) b.append("\n\n").append(s);
        }
        return b.toString().trim();
    }

    private static String with(double v, String unit) {
        String n = v == Math.rint(v) && Math.abs(v) < 1e12 ? String.format(Locale.forLanguageTag("en-IN"), "%,d", (long) v) : String.format(Locale.ENGLISH, "%.1f", v);
        String u = unit.trim();
        return u.isEmpty() ? n : u.length() == 1 && "₹$€£".contains(u) ? u + n : n + (u.equals("%") ? "" : " ") + u;
    }

    // ---- as a page --------------------------------------------------------------------------

    private static String esc(String s) { return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;").replace("'", "&#39;"); }

    /** Text with its small source numbers. A number that does not exist is dropped. */
    private static String rich(String s, Team.Order o) {
        Matcher m = SOURCE.matcher(esc(s.trim()));
        StringBuffer b = new StringBuffer();
        while (m.find()) {
            StringBuilder l = new StringBuilder();
            for (String x : m.group(1).split("\\s*,\\s*")) l.append(link(x, o, x.substring(1), "src"));
            m.appendReplacement(b, Matcher.quoteReplacement(l.toString()));
        }
        return m.appendTail(b).toString().replaceAll("\\*\\*(.+?)\\*\\*", "<b>$1</b>").replace("\n", "<br>");
    }

    private static String link(String number, Team.Order o, String words, String look) {
        int n;
        try { n = Integer.parseInt(number.trim().replaceFirst("^S", "")); } catch (NumberFormatException e) { return ""; }
        if (n < 1 || n > o.sources.size()) return "";
        return "<a class='" + look + "' href='" + esc(o.sources.get(n - 1).url) + "'>" + esc(words) + "</a>";
    }

    private static String picture(String id, Team.Order o) {
        int n;
        try { n = Integer.parseInt(id.trim().replaceFirst("^P", "")); } catch (NumberFormatException e) { return ""; }
        if (n < 1 || n > o.pictures.size() || o.pictures.get(n - 1).file.isEmpty()) return "";
        Team.Picture p = o.pictures.get(n - 1);
        try { return "<img alt='" + esc(p.about) + "' src='data:image/jpeg;base64," + Base64.encodeToString(Files.readAllBytes(new java.io.File(p.file).toPath()), Base64.NO_WRAP) + "'>"; }
        catch (IOException e) { return ""; }
    }

    private static String bars(JSONArray p, String unit) {
        double top = 0;
        for (int i = 0; i < p.length(); i++) top = Math.max(top, Math.abs(p.optJSONObject(i).optDouble("value", 0)));
        StringBuilder b = new StringBuilder("<div class='bars'>");
        for (int i = 0; i < Math.min(14, p.length()); i++) {
            JSONObject x = p.optJSONObject(i);
            double v = x.optDouble("value", 0);
            b.append("<div class='bar'><div class='bl'><span>").append(esc(bare(x.optString("label")))).append("</span><b>").append(esc(with(v, unit))).append("</b></div><div class='track'><i style='width:")
                    .append(String.format(Locale.ENGLISH, "%.1f", top == 0 ? 0 : Math.max(1.5, 100 * Math.abs(v) / top))).append("%'></i></div></div>");
        }
        return b.append("</div>").toString();
    }

    private static String line(JSONArray p, String unit) {
        int n = p.length();
        if (n < 2) return bars(p, unit);
        double lo = Double.MAX_VALUE, hi = -Double.MAX_VALUE;
        for (int i = 0; i < n; i++) { double v = p.optJSONObject(i).optDouble("value", 0); lo = Math.min(lo, v); hi = Math.max(hi, v); }
        double room = hi == lo ? Math.max(1, Math.abs(hi)) : hi - lo, from = lo - room * 0.12, to = hi + room * 0.12;
        StringBuilder d = new StringBuilder(), dots = new StringBuilder(), names = new StringBuilder();
        int step = Math.max(1, (int) Math.ceil(n / 5.0));
        double x = 0, y = 0;
        for (int i = 0; i < n; i++) {
            x = 14 + 312.0 * i / (n - 1);
            y = 24 + 116 * (1 - (p.optJSONObject(i).optDouble("value", 0) - from) / (to - from));
            d.append(i == 0 ? "M" : "L").append(String.format(Locale.ENGLISH, "%.1f %.1f", x, y));
            double v = p.optJSONObject(i).optDouble("value", 0);
            boolean say = i == 0 || i == n - 1 || v == hi && hi != p.optJSONObject(0).optDouble("value") && hi != p.optJSONObject(n - 1).optDouble("value");
            if (say) dots.append(String.format(Locale.ENGLISH, "<circle cx='%.1f' cy='%.1f' r='4'/><text x='%.1f' y='%.1f' text-anchor='%s'>%s</text>", x, y, x, y - 10, i == 0 ? "start" : i == n - 1 ? "end" : "middle", esc(with(v, unit))));
            if (i % step == 0 && (i == 0 || n - 1 - i >= step * 0.6) || i == n - 1)
                names.append(String.format(Locale.ENGLISH, "<text class='ax' x='%.1f' y='164' text-anchor='%s'>%s</text>", x, i == 0 ? "start" : i == n - 1 ? "end" : "middle", esc(Screen.cut(p.optJSONObject(i).optString("label"), 12))));
        }
        return "<svg viewBox='0 0 340 172' role='img'><path class='base' d='M14 146H326'/><path class='ln' d='" + d + "'/>" + dots + names + "</svg>";
    }

    static String page(Team.Order o, boolean dark, String when) {
        JSONObject r = o.report;
        StringBuilder b = new StringBuilder();
        JSONArray l = list(r, "blocks");
        for (int i = 0; i < l.length(); i++) {
            JSONObject x = l.optJSONObject(i);
            if (x == null) continue;
            String type = x.optString("type"), title = x.optString("title").trim(), text = x.optString("text").trim(), h = title.isEmpty() ? "" : "<h2>" + rich(title, o) + "</h2>", t = text.isEmpty() ? "" : "<p>" + rich(text, o) + "</p>";
            JSONArray it = list(x, "items");
            StringBuilder s = new StringBuilder();
            switch (type) {
                case "points": case "steps":
                    s.append(h).append(t).append(type.equals("steps") ? "<ol class='steps'>" : "<ul class='points'>");
                    for (int k = 0; k < it.length(); k++) {
                        JSONObject y = it.optJSONObject(k);
                        if (y == null) continue;
                        s.append("<li>");
                        if (!y.optString("title").isEmpty()) s.append("<b>").append(rich(y.optString("title"), o)).append("</b> ");
                        s.append(rich(y.optString("text"), o)).append(y.optString("price").isEmpty() ? "" : " <span class='price'>" + rich(y.optString("price"), o) + "</span>").append(y.optString("source").isEmpty() ? "" : link(y.optString("source"), o, y.optString("source").replace("S", ""), "src")).append(picture(y.optString("picture"), o)).append("</li>");
                    }
                    s.append(type.equals("steps") ? "</ol>" : "</ul>");
                    break;
                case "table": {
                    JSONArray c = list(x, "columns"), rows = list(x, "rows");
                    s.append(h).append(t).append("<div class='wide'><table>");
                    if (c.length() > 0) { s.append("<tr>"); for (int k = 0; k < c.length(); k++) s.append("<th>").append(rich(c.optString(k), o)).append("</th>"); s.append("</tr>"); }
                    for (int k = 0; k < rows.length(); k++) { JSONArray q = list(rows.optJSONObject(k), "cells"); s.append("<tr>"); for (int m = 0; m < q.length(); m++) s.append("<td>").append(rich(q.optString(m), o)).append("</td>"); s.append("</tr>"); }
                    s.append("</table></div>");
                    break;
                }
                case "bars": s.append(h).append(t).append(bars(list(x, "points"), x.optString("unit"))); break;
                case "line": s.append(h).append(t).append(line(list(x, "points"), x.optString("unit"))); break;
                case "cards":
                    s.append(h).append(t).append("<div class='cards'>");
                    for (int k = 0; k < it.length(); k++) {
                        JSONObject y = it.optJSONObject(k);
                        if (y == null) continue;
                        s.append("<div class='card'>").append(picture(y.optString("picture"), o)).append("<div class='in'>");
                        if (!y.optString("badge").isEmpty()) s.append("<span class='badge'>").append(rich(y.optString("badge"), o)).append("</span>");
                        s.append("<h3>").append(rich(y.optString("title"), o)).append("</h3>");
                        if (!y.optString("price").isEmpty()) s.append("<div class='price'>").append(rich(y.optString("price"), o)).append("</div>");
                        if (!y.optString("text").isEmpty()) s.append("<p>").append(rich(y.optString("text"), o)).append("</p>");
                        s.append(link(y.optString("source"), o, "Open the page", "go")).append("</div></div>");
                    }
                    s.append("</div>");
                    break;
                case "actions":
                    s.append(h).append(t);
                    for (int k = 0; k < it.length(); k++) {
                        JSONObject y = it.optJSONObject(k);
                        if (y == null) continue;
                        String b2 = link(y.optString("source"), o, "Open the page", "btn");
                        s.append("<div class='act'><h3>").append(rich(y.optString("title"), o)).append("</h3>").append(y.optString("price").isEmpty() ? "" : "<div class='price'>" + rich(y.optString("price"), o) + "</div>").append(y.optString("text").isEmpty() ? "" : "<p>" + rich(y.optString("text"), o) + "</p>").append(b2).append("</div>");
                    }
                    break;
                case "number": s.append("<div class='num'>").append(rich(text, o)).append("</div>").append(title.isEmpty() ? "" : "<div class='of'>" + rich(title, o) + "</div>"); break;
                case "picture": { String p = picture(x.optString("picture"), o); if (!p.isEmpty()) s.append(h).append("<figure>").append(p).append(text.isEmpty() ? "" : "<figcaption>" + rich(text, o) + "</figcaption>").append("</figure>"); break; }
                case "quote": s.append("<blockquote>").append(rich(text, o)).append(title.isEmpty() ? "" : "<cite>" + rich(title, o) + "</cite>").append("</blockquote>"); break;
                case "warning": s.append("<div class='warn'>").append(h).append(t).append("</div>"); break;
                default: s.append(h).append(t).append(picture(x.optString("picture"), o));
            }
            if (s.length() > 0) b.append("<section>").append(s).append("</section>");
        }
        StringBuilder src = new StringBuilder(), whole = new StringBuilder(r.toString());
        String book = chapters(o);
        for (Book.Chapter c : o.chapters) if (c.done) whole.append(c.text());
        Matcher m = Pattern.compile("\\bS(\\d{1,4})\\b").matcher(whole);
        java.util.TreeSet<Integer> used = new java.util.TreeSet<>();
        while (m.find()) { int n = Integer.parseInt(m.group(1)); if (n >= 1 && n <= o.sources.size()) used.add(n); }
        for (int n : used) src.append("<li value='").append(n).append("'>").append(link("S" + n, o, o.sources.get(n - 1).title.isEmpty() ? o.sources.get(n - 1).url : o.sources.get(n - 1).title, "")).append("</li>");
        StringBuilder who = new StringBuilder();
        for (Team.Helper h : (List<Team.Helper>) o.helpers) if (h.state == Team.DONE) who.append(who.length() == 0 ? "" : ", ").append(h.name).append(" (").append(h.work).append(h.app.isEmpty() ? "" : ", " + h.app).append(")");
        String colors = dark ? "--bg:#0D111D;--card:#181E2F;--ink:#EAEEFB;--soft:#A5AEC8;--accent:#9DB0FF;--track:#262F47;--gold:#FFC24B;--goldbg:#3A2C0C;--warn:#FFB4A3;--warnbg:#3A1A14"
                : "--bg:#F2F4FA;--card:#FFFFFF;--ink:#141A2E;--soft:#545D78;--accent:#2B47C9;--track:#E3E8F6;--gold:#7A4B00;--goldbg:#FFE7B3;--warn:#8E2A14;--warnbg:#FDE6DF";
        return "<!DOCTYPE html><html><head><meta charset='utf-8'><meta name='viewport' content='width=device-width,initial-scale=1'><style>:root{" + colors + "}" + CSS + "</style></head><body><header><h1>" + rich(r.optString("headline"), o) + "</h1><div class='meta'>"
                + esc(when) + "</div></header>" + b + book + (src.length() == 0 ? "" : "<section class='foot'><h2>Sources</h2><ol>" + src + "</ol></section>")
                + "<footer>" + (o.pages.get() < 2 ? "" : o.pages.get() + " pages read. ") + (who.length() == 0 ? "" : "Aladin's team: " + esc(who.toString()) + ". ") + "Made by AI. Check prices, times and important facts before you act on them.</footer></body></html>";
    }

    /** The chapters: headings, lists, tables and source numbers, nothing else. */
    private static String chapters(Team.Order o) {
        if (o.chapters.isEmpty()) return "";
        StringBuilder list = new StringBuilder("<section class='toc'><h2>Contents</h2><ol>"), b = new StringBuilder();
        for (int i = 0; i < o.chapters.size(); i++) {
            Book.Chapter c = o.chapters.get(i);
            list.append("<li value='").append(i + 1).append("'>").append(c.done ? "<a href='#c" + (i + 1) + "'>" + esc(c.title) + "</a>" : esc(c.title) + " <span class='meta'>(not written yet)</span>").append("</li>");
            if (c.done) b.append("<section class='chapter' id='c").append(i + 1).append("'><div class='meta'>").append(i + 1).append("</div><h1>").append(esc(c.title)).append("</h1>").append(text(c.text(), o)).append("</section>");
        }
        return list.append("</ol></section>").append(b).toString();
    }

    static String text(String md, Team.Order o) {
        StringBuilder b = new StringBuilder();
        String open = "";
        boolean head = false;
        for (String raw : md.split("\n")) {
            String l = raw.trim();
            boolean bullet = l.matches("^[-*•] .+"), number = l.matches("^\\d{1,2}[.)] .+"), row = l.startsWith("|") && l.length() > 2;
            String now = bullet ? "ul" : number ? "ol" : row ? "table" : "";
            if (!now.equals(open)) {
                if (!open.isEmpty()) b.append("</").append(open).append(">").append(open.equals("table") ? "</div>" : "");
                if (!now.isEmpty()) b.append(now.equals("table") ? "<div class='wide'>" : "").append("<").append(now).append(now.equals("table") ? "" : " class='md'").append(">");
                open = now;
                head = row;
            }
            if (l.isEmpty() || l.matches("^-{3,}$")) continue;
            if (row) {
                if (l.matches("^[|:\\- ]+$")) continue;
                b.append("<tr>");
                for (String x : l.replaceAll("^\\||\\|$", "").split("\\|")) b.append(head ? "<th>" : "<td>").append(rich(x, o)).append(head ? "</th>" : "</td>");
                b.append("</tr>");
                head = false;
            } else if (bullet) b.append("<li>").append(rich(l.substring(2), o)).append("</li>");
            else if (number) b.append("<li>").append(rich(l.replaceFirst("^\\d{1,2}[.)] ", ""), o)).append("</li>");
            else if (l.startsWith("#")) b.append(l.startsWith("###") ? "<h3>" : "<h2>").append(rich(l.replaceAll("^#+ *", ""), o)).append(l.startsWith("###") ? "</h3>" : "</h2>");
            else b.append("<p>").append(rich(l, o)).append("</p>");
        }
        if (!open.isEmpty()) b.append("</").append(open).append(">").append(open.equals("table") ? "</div>" : "");
        return b.toString();
    }

    private static final String CSS = "*{box-sizing:border-box}body{margin:0;padding:8px 18px 40px;background:var(--bg);color:var(--ink);font:17px/1.55 sans-serif;overflow-wrap:break-word;-webkit-text-size-adjust:none}"
            + "h1{font-size:30px;line-height:1.2;margin:6px 0 8px;font-weight:700;letter-spacing:-.01em;text-wrap:balance}h2{font-size:20px;line-height:1.3;margin:0 0 10px;font-weight:700}h3{font-size:18px;line-height:1.3;margin:0 0 4px;font-weight:700}"
            + "p{margin:0 0 10px}p:last-child{margin-bottom:0}.meta{color:var(--soft);font-size:14px}section{margin-top:30px}img{display:block;width:100%;height:auto;max-height:420px;object-fit:cover;border-radius:14px;margin-top:8px;background:var(--track)}"
            + "figure{margin:0}figcaption{color:var(--soft);font-size:14px;margin-top:8px}ul.points{list-style:none;margin:0;padding:0}ul.points li{padding:11px 0;border-bottom:1px solid var(--track)}ul.points li:last-child{border:0}"
            + "ol.steps{margin:0;padding:0;list-style:none;counter-reset:s}ol.steps li{counter-increment:s;position:relative;padding:0 0 18px 44px}ol.steps li:before{content:counter(s);position:absolute;left:0;top:0;width:28px;height:28px;border-radius:14px;background:var(--accent);color:var(--bg);font-size:14px;font-weight:700;text-align:center;line-height:28px}"
            + "ol.steps li:not(:last-child):after{content:'';position:absolute;left:13px;top:32px;bottom:4px;width:2px;background:var(--track)}"
            + ".wide{overflow-x:auto;background:var(--card);border-radius:16px}table{border-collapse:collapse;width:100%;font-size:15px;line-height:1.4}th,td{text-align:left;vertical-align:top;padding:11px 12px;border-bottom:1px solid var(--track);min-width:84px}th{color:var(--soft);font-size:14px}tr:last-child td{border:0}td:first-child{font-weight:700}"
            + ".bar{margin-top:12px}.bl{display:flex;justify-content:space-between;gap:12px;font-size:16px}.bl b{white-space:nowrap;font-variant-numeric:tabular-nums}.track{background:var(--track);height:12px;border-radius:6px;margin-top:5px}.track i{display:block;height:12px;border-radius:6px;background:var(--accent)}"
            + "svg{width:100%;height:auto;display:block}.ln{fill:none;stroke:var(--accent);stroke-width:3;stroke-linejoin:round;stroke-linecap:round}.base{stroke:var(--track);stroke-width:1.5}circle{fill:var(--accent)}svg text{fill:var(--ink);font-size:13px;font-weight:700}svg .ax{fill:var(--soft);font-weight:400;font-size:12px}"
            + ".cards{display:grid;gap:14px}.card{background:var(--card);border-radius:18px;overflow:hidden}.card img{border-radius:0;margin:0;max-height:240px}.in{padding:14px 16px 16px}.badge{display:inline-block;background:var(--goldbg);color:var(--gold);font-size:14px;font-weight:700;padding:3px 10px;border-radius:10px;margin-bottom:8px}.price{font-size:20px;font-weight:700;color:var(--accent)}li .price{font-size:17px}"
            + "a{color:var(--accent)}a.go{display:inline-block;margin-top:10px;font-weight:700;text-decoration:none;padding:6px 0}a.src{display:inline-block;min-width:20px;text-align:center;font-size:12px;line-height:18px;border-radius:9px;background:var(--track);color:var(--accent);text-decoration:none;margin-left:4px;padding:0 5px;vertical-align:2px;font-weight:700}"
            + ".act{background:var(--card);border-radius:18px;padding:14px 16px 16px;margin-top:12px}a.btn{display:block;text-align:center;margin-top:12px;font-weight:700;text-decoration:none;padding:12px;border-radius:14px;background:var(--accent);color:var(--bg)}"
            + ".num{font-size:46px;line-height:1.1;font-weight:700;color:var(--accent);letter-spacing:-.02em}.of{color:var(--soft);margin-top:4px}blockquote{margin:0;font-size:20px;line-height:1.45}cite{display:block;font-style:normal;font-size:15px;color:var(--soft);margin-top:8px}"
            + ".warn{background:var(--warnbg);color:var(--warn);border-radius:16px;padding:14px 16px}.warn h2{font-size:18px;margin-bottom:4px}.foot{font-size:15px}.foot ol{margin:0;padding-left:26px}.foot li{margin-bottom:8px}footer{color:var(--soft);font-size:14px;margin-top:30px}"
            + ".chapter .wide,.chapter p{margin-bottom:14px}.chapter{margin-top:56px;padding-top:26px;border-top:2px solid var(--track)}.chapter h2{margin:26px 0 8px}.chapter h3{margin:18px 0 6px}.toc ol{margin:0;padding-left:30px}.toc li{padding:5px 0}ul.md,ol.md{margin:0 0 12px;padding-left:24px}ul.md li,ol.md li{margin-bottom:7px}"
            + "@media print{body{font-size:12pt}.chapter{break-before:page;border:0}h2,h3{break-after:avoid}section,.card,li{break-inside:avoid}body{padding:0}}";
}
