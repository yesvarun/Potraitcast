package com.yesvarun.ishara;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.URL;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Reads public web pages as plain text, without a browser. */
final class Web {
    private Web() {}
    private static final int MOST = 9000;

    static final class Page { String url = "", title = "", text = "", picture = ""; byte[] raw; }

    /** The owner's own router and devices are not the web. */
    static void check(String address) throws IOException {
        URL u = new URL(address);
        if (!u.getProtocol().matches("https?")) throw new IOException("not a web address");
        for (InetAddress i : InetAddress.getAllByName(u.getHost()))
            if (!(BuildConfig.DEBUG && i.isLoopbackAddress()) && (i.isLoopbackAddress() || i.isAnyLocalAddress() || i.isSiteLocalAddress() || i.isLinkLocalAddress())) throw new IOException("not a public page");
    }

    /** Open connections are not used; nearly every site answers on the locked one too. */
    static String secure(String a) { return BuildConfig.DEBUG ? a : a.replaceFirst("(?i)^http://", "https://"); }

    /** The same by the look of the address alone, where there is no time to ask. */
    static boolean looksPublic(String address) {
        String h;
        try { URL u = new URL(address); h = u.getHost().toLowerCase(java.util.Locale.ROOT); } catch (java.net.MalformedURLException e) { return false; }
        if (BuildConfig.DEBUG && h.equals("127.0.0.1")) return true;
        return address.matches("(?i)https?://.*") && h.contains(".") && !h.endsWith(".local") && !h.matches("(127|10|0)\\..*|192\\.168\\..*|169\\.254\\..*|172\\.(1[6-9]|2\\d|3[01])\\..*|\\[.*");
    }

    /** What an open interface answers, as it is. */
    static String raw(String address) throws IOException { byte[] b = get(address, false).raw; return b == null ? "" : new String(b, java.nio.charset.StandardCharsets.UTF_8); }
    static Page read(String address) throws IOException { return get(address, false); }
    /** A picture, at most 4 MB. */
    static byte[] picture(String address) throws IOException { return get(address, true).raw; }

    private static Page get(String address, boolean image) throws IOException {
        String a = address.trim();
        if (!a.matches("(?i)https?://.*")) a = "https://" + a;
        a = secure(a);
        for (int hop = 0; hop < 6; hop++) {
            URL u = new URL(a);
            check(a);
            HttpURLConnection c = (HttpURLConnection) u.openConnection();
            try {
                c.setInstanceFollowRedirects(false);
                c.setConnectTimeout(8000);
                c.setReadTimeout(12000);
                c.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android) Ishara");
                c.setRequestProperty("Accept-Language", "en-IN,en;q=0.8,hi;q=0.6,pa;q=0.6");
                int code = c.getResponseCode();
                if (code >= 300 && code < 400 && c.getHeaderField("Location") != null) { a = secure(new URL(u, c.getHeaderField("Location")).toString()); continue; }
                if (code != 200) throw new IOException("the site answered " + code);
                String type = c.getContentType() == null ? "" : c.getContentType();
                if (image ? !type.startsWith("image/") : !type.isEmpty() && !type.matches("(?is).*(text|html|json|xml).*")) throw new IOException("not a " + (image ? "picture" : "text page"));
                ByteArrayOutputStream o = new ByteArrayOutputStream();
                byte[] b = new byte[16384];
                try (InputStream in = c.getInputStream()) { for (int n; (n = in.read(b)) > 0 && o.size() < 4_000_000; ) o.write(b, 0, n); }
                Page p = new Page();
                p.url = a;
                p.raw = o.toByteArray();
                if (image) return p;
                if (type.contains("json")) { p.title = u.getHost(); p.text = Screen.cut(new String(p.raw, java.nio.charset.StandardCharsets.UTF_8), MOST); return p; }
                Matcher m = Pattern.compile("(?i)charset=[\"']?([a-z0-9_-]+)").matcher(type + " " + new String(o.toByteArray(), 0, Math.min(2000, o.size()), "ISO-8859-1"));
                String html;
                try { html = o.toString(m.find() ? m.group(1) : "UTF-8"); } catch (java.io.UnsupportedEncodingException e) { html = o.toString("UTF-8"); }
                Matcher g = Pattern.compile("(?is)<meta[^>]+property=[\"']og:image[\"'][^>]*content=[\"']([^\"']+)").matcher(html);
                if (g.find()) try { p.picture = new URL(u, News.plain(g.group(1))).toString(); } catch (java.net.MalformedURLException ignored) {}
                Matcher n = Pattern.compile("(?is)<title[^>]*>(.*?)</title>").matcher(html);
                p.title = n.find() ? Screen.cut(News.plain(n.group(1)), 120) : u.getHost();
                p.text = text(html);
                p.raw = null;
                return p;
            } finally { c.disconnect(); }
        }
        throw new IOException("the address keeps moving");
    }

    static String text(String html) {
        Matcher m = Pattern.compile("(?is)<title[^>]*>(.*?)</title>").matcher(html);
        String title = m.find() ? News.plain(m.group(1)) : "";
        String body = html.replaceAll("(?is)<(script|style|noscript|svg|nav|footer|form|iframe)\\b.*?</\\1>", " ").replaceAll("(?is)<!--.*?-->", " ")
                .replaceAll("(?i)<(br|/p|/div|/li|/tr|/h[1-6])[^>]*>", " \u0001 ");
        String t = News.plain(body).replaceAll("(\\s*\u0001\\s*)+", "\n").trim();
        return title + "\n" + (t.length() > MOST ? t.substring(0, MOST) + "…" : t);
    }
}
