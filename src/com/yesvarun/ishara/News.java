package com.yesvarun.ishara;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.text.ParseException;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Reads newspapers from their own feeds. Much quicker than opening a browser, and nothing moves on the screen. */
final class News {
    static final class Story {
        String title, about, full, link;
        long time;
    }

    private static final class Page { final long at = System.currentTimeMillis(); final List<Story> stories; Page(List<Story> s) { stories = s; } }

    private static final long FRESH = 6 * 60 * 1000;
    private static final Pattern ITEM = Pattern.compile("<item[ >].*?</item>", Pattern.DOTALL);
    private static final Pattern PAID = Pattern.compile("(?i)(\\[India\\],? [A-Z][a-z]+ \\d+:|classified|matrimonial|वधू चाहिए|वर चाहिए|ਕਲਾਸੀਫਾਈਡ|ਦੀ ਲੋੜ$)");
    private static final Map<String, Page> cache = new HashMap<>();

    private volatile List<Story> last = new ArrayList<>();

    /** The feed for a newspaper and a section. */
    static String address(String source, String section, String topic) throws IOException {
        String s = source == null ? "" : source.toLowerCase(Locale.ROOT).replaceAll("[^a-z_]", ""), c = section == null ? "" : section.toLowerCase(Locale.ROOT).trim();
        if (topic != null && !topic.trim().isEmpty())
            return "https://news.google.com/rss/search?q=" + URLEncoder.encode(topic.trim() + (s.equals("tribune") ? " site:tribuneindia.com" : "") + " when:3d", "UTF-8") + "&hl=en-IN&gl=IN&ceid=IN:en";
        switch (s) {
            case "punjabi_tribune": return "https://publish.punjabitribuneonline.com/newscategory/punjab/feed/";
            case "bbc_punjabi": return "https://feeds.bbci.co.uk/punjabi/rss.xml";
            case "bbc_hindi": return "https://feeds.bbci.co.uk/hindi/rss.xml";
            case "bbc": return "https://feeds.bbci.co.uk/news/world/asia/india/rss.xml";
            case "bhaskar": return "https://www.bhaskar.com/rss-v1--category-1061.xml";
            case "hindustan_times": return "https://www.hindustantimes.com/feeds/rss/india-news/rssfeed.xml";
            case "times_of_india": return "https://timesofindia.indiatimes.com/rssfeedstopstories.cms";
            case "the_hindu": return "https://www.thehindu.com/news/national/feeder/default.rss";
        }
        String t = "https://publish.tribuneindia.com/";
        switch (c) {
            case "punjab": return t + "state/punjab/feed/";
            case "bathinda": return t + "city/bathinda/feed/";
            case "india": case "world": case "sports": case "business": return t + "newscategory/" + c + "/feed/";
            default: return t + "newscategory/top-headlines/feed/";
        }
    }

    List<Story> list(String source, String section, String topic) throws IOException {
        List<Story> l = load(address(source, section, topic));
        last = l;
        return l;
    }

    Story story(int number) { List<Story> l = last; return number < 1 || number > l.size() ? null : l.get(number - 1); }

    static List<Story> load(String url) throws IOException {
        synchronized (cache) { Page p = cache.get(url); if (p != null && System.currentTimeMillis() - p.at < FRESH) return p.stories; }
        List<Story> l = parse(get(url));
        if (l.isEmpty()) throw new IOException("empty");
        synchronized (cache) { cache.put(url, new Page(l)); }
        return l;
    }

    private static String get(String url) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        try {
            c.setConnectTimeout(7000);
            c.setReadTimeout(9000);
            c.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android) Ishara");
            if (c.getResponseCode() != 200) throw new IOException("code " + c.getResponseCode());
            ByteArrayOutputStream o = new ByteArrayOutputStream();
            byte[] b = new byte[16384];
            try (InputStream in = c.getInputStream()) { for (int n; (n = in.read(b)) > 0 && o.size() < 1_500_000; ) o.write(b, 0, n); }
            return new String(o.toByteArray(), StandardCharsets.UTF_8);
        } finally { c.disconnect(); }
    }

    static List<Story> parse(String xml) {
        List<Story> l = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        Matcher m = ITEM.matcher(xml);
        while (m.find() && l.size() < 60) {
            String i = m.group();
            Story s = new Story();
            s.title = plain(tag(i, "title"));
            s.about = plain(tag(i, "description"));
            s.full = plain(tag(i, "content:encoded"));
            s.link = plain(tag(i, "link"));
            s.time = when(plain(tag(i, "pubDate")));
            if (s.title.isEmpty() || PAID.matcher(s.title).find() || PAID.matcher(s.about).find() || !seen.add(s.title)) continue;
            if (s.about.startsWith(s.title.length() > 40 ? s.title.substring(0, 40) : s.title)) s.about = "";       // Google repeats the headline
            l.add(s);
        }
        List<Story> dated = new ArrayList<>(l);
        dated.sort((a, b) -> Long.compare(b.time, a.time));                      // newest first; undated ones keep their order
        return dated;
    }

    private static String tag(String s, String name) {
        int a = s.indexOf("<" + name);
        a = a < 0 ? -1 : s.indexOf('>', a) + 1;
        int b = a <= 0 ? -1 : s.indexOf("</" + name + ">", a);
        return b < 0 ? "" : s.substring(a, b);
    }

    static String plain(String s) {
        String t = s.replace("<![CDATA[", "").replace("]]>", "");
        for (int i = 0; i < 2; i++) t = t.replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&#39;", "'").replace("&apos;", "'").replace("&nbsp;", " ").replace("&amp;", "&");
        t = t.replaceAll("(?s)<(script|style)[^>]*>.*?</\\1>", " ").replaceAll("<[^>]+>", " ");
        Matcher m = Pattern.compile("&#(x?)([0-9a-fA-F]{1,6});").matcher(t);
        StringBuffer b = new StringBuffer();
        while (m.find()) {
            String r;
            try { r = new String(Character.toChars(Integer.parseInt(m.group(2), m.group(1).isEmpty() ? 10 : 16))); } catch (IllegalArgumentException e) { r = " "; }
            m.appendReplacement(b, Matcher.quoteReplacement(r));
        }
        return m.appendTail(b).toString().replaceAll("\\s+", " ").trim();
    }

    private static long when(String d) {
        for (String f : new String[]{"EEE, dd MMM yyyy HH:mm:ss Z", "EEE, dd MMM yyyy HH:mm:ss z", "EEE, dd MMM yyyy HH:mm Z"})
            try { return new SimpleDateFormat(f, Locale.ENGLISH).parse(d).getTime(); } catch (ParseException ignored) {}
        return 0;
    }

    /** What the model gets: numbered, short, with the age of each story. */
    static String brief(List<Story> l, int most, long now) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < l.size() && i < most; i++) {
            Story s = l.get(i);
            long h = s.time == 0 ? -1 : Math.max(0, (now - s.time) / 3600000);
            b.append(i + 1).append(". ").append(cut(s.title, 160)).append(h < 0 ? "" : h == 0 ? " [just now]" : h < 24 ? " [" + h + " h ago]" : " [" + h / 24 + " d ago]");
            if (!s.about.isEmpty()) b.append("\n   ").append(cut(s.about, 230));
            b.append('\n');
        }
        return b.toString();
    }

    private static String cut(String s, int n) { return s.length() <= n ? s : s.substring(0, n) + "…"; }
}
