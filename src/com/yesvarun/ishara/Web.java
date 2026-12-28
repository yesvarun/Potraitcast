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

    static String read(String address) throws IOException {
        String a = address.trim();
        if (!a.matches("(?i)https?://.*")) a = "https://" + a;
        for (int hop = 0; hop < 6; hop++) {
            URL u = new URL(a);
            if (!u.getProtocol().matches("https?")) throw new IOException("not a web address");
            for (InetAddress i : InetAddress.getAllByName(u.getHost()))              // the owner's own router and devices are not the web
                if (!(BuildConfig.DEBUG && i.isLoopbackAddress()) && (i.isLoopbackAddress() || i.isAnyLocalAddress() || i.isSiteLocalAddress() || i.isLinkLocalAddress())) throw new IOException("not a public page");
            HttpURLConnection c = (HttpURLConnection) u.openConnection();
            try {
                c.setInstanceFollowRedirects(false);
                c.setConnectTimeout(8000);
                c.setReadTimeout(12000);
                c.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android) Ishara");
                c.setRequestProperty("Accept-Language", "en-IN,en;q=0.8,hi;q=0.6,pa;q=0.6");
                int code = c.getResponseCode();
                if (code >= 300 && code < 400 && c.getHeaderField("Location") != null) { a = new URL(u, c.getHeaderField("Location")).toString(); continue; }
                if (code != 200) throw new IOException("the site answered " + code);
                String type = c.getContentType() == null ? "" : c.getContentType();
                if (!type.isEmpty() && !type.matches("(?is).*(text|html|json|xml).*")) throw new IOException("not a text page");
                ByteArrayOutputStream o = new ByteArrayOutputStream();
                byte[] b = new byte[16384];
                try (InputStream in = c.getInputStream()) { for (int n; (n = in.read(b)) > 0 && o.size() < 2_000_000; ) o.write(b, 0, n); }
                Matcher m = Pattern.compile("(?i)charset=[\"']?([a-z0-9_-]+)").matcher(type + " " + new String(o.toByteArray(), 0, Math.min(2000, o.size()), "ISO-8859-1"));
                String html;
                try { html = o.toString(m.find() ? m.group(1) : "UTF-8"); } catch (java.io.UnsupportedEncodingException e) { html = o.toString("UTF-8"); }
                return u.getHost() + "\n" + text(html);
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
