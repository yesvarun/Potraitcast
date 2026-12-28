package com.yesvarun.ishara;

import android.app.ActivityManager;
import android.content.Context;
import android.os.SystemClock;
import android.util.Log;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

/**
 * Reads many pages at the same time. Loading costs nothing at Google, asking does. So the phone loads dozens of pages
 * at once, picks the passages that matter by itself, and only those go to Gemini, all in one question.
 */
final class Reader {
    static final int AT_ONCE = 32, A_SITE = 5, MOST = 30;

    static final class Got { String url = "", title = "", text = "", picture = "", why = ""; boolean browser; }

    private final Context c;
    private final ExecutorService pool;
    private final Semaphore light = new Semaphore(AT_ONCE, true);
    private final Map<String, Semaphore> sites = new HashMap<>();
    /** Full browsers are heavy, so their number follows the phone's memory. */
    final Semaphore browsers;
    final int browserCount;

    Reader(Context context, ExecutorService p) {
        c = context;
        pool = p;
        ActivityManager.MemoryInfo m = new ActivityManager.MemoryInfo();
        c.getSystemService(ActivityManager.class).getMemoryInfo(m);
        double gb = m.totalMem / 1e9;
        browserCount = gb > 9.5 ? 10 : gb > 6.5 ? 6 : gb > 4.5 ? 4 : 3;
        browsers = new Semaphore(browserCount, true);
    }

    /** One more browser only while the phone has room for it. */
    boolean browser(long patience, BooleanSupplier stop) {
        long end = SystemClock.elapsedRealtime() + patience;
        while (!stop.getAsBoolean()) {
            ActivityManager.MemoryInfo m = new ActivityManager.MemoryInfo();
            c.getSystemService(ActivityManager.class).getMemoryInfo(m);
            boolean room = !m.lowMemory && m.availMem > m.threshold * 3 / 2 || browsers.availablePermits() == browserCount;
            if (room) try { if (browsers.tryAcquire(300, TimeUnit.MILLISECONDS)) return true; } catch (InterruptedException e) { Thread.currentThread().interrupt(); return false; }
            else SystemClock.sleep(300);
            if (SystemClock.elapsedRealtime() > end) return false;
        }
        return false;
    }

    private Semaphore site(String url) {
        String h = url.replaceAll("(?i)^https?://(www\\.)?", "").replaceAll("[/?#:].*", "").toLowerCase(Locale.ROOT);
        synchronized (sites) { return sites.computeIfAbsent(h, k -> new Semaphore(BuildConfig.DEBUG && h.equals("127.0.0.1") ? 100 : A_SITE, true)); }
    }

    /** All at once. The result has the same order as the addresses. */
    List<Got> read(List<String> urls, BooleanSupplier stop, Runnable step) {
        List<Future<Got>> f = new ArrayList<>();
        for (String u : urls) f.add(pool.submit(() -> { Got g = one(u, stop); step.run(); return g; }));
        List<Got> all = new ArrayList<>();
        long end = SystemClock.elapsedRealtime() + 100000;
        for (int i = 0; i < f.size(); i++) {
            Got g = null;
            try { g = f.get(i).get(Math.max(1, end - SystemClock.elapsedRealtime()), TimeUnit.MILLISECONDS); } catch (Exception e) { f.get(i).cancel(true); }
            if (g == null) { g = new Got(); g.url = urls.get(i); g.why = "too slow"; }
            all.add(g);
        }
        return all;
    }

    private Got one(String url, BooleanSupplier stop) {
        Got g = new Got();
        g.url = url;
        Semaphore s = site(url);
        s.acquireUninterruptibly();
        try {
            light.acquireUninterruptibly();
            try {
                if (stop.getAsBoolean()) return g;
                Web.Page p = Web.read(url);
                g.url = p.url; g.title = p.title; g.text = p.text; g.picture = p.picture;
            } catch (IOException | RuntimeException e) { g.why = String.valueOf(e.getMessage()); }
            finally { light.release(); }
            // An empty page is mostly one that only a real browser can show.
            if (g.text.length() >= 350 || g.why.matches("(?i).*(not a |unable to resolve|404|410).*") || stop.getAsBoolean()) return g;
            if (!browser(45000, stop)) return g;
            Browser b = new Browser(c);
            try {
                Browser.Page p = b.open(url);
                if (p.text.length() > g.text.length()) { g.url = p.url; g.title = p.title; g.text = p.text.replaceAll("(?s)\n\nThings to press:.*", ""); g.browser = true; g.why = ""; }
            } catch (IOException | RuntimeException e) { if (g.text.isEmpty()) g.why = String.valueOf(e.getMessage()); }
            finally { b.close(); browsers.release(); }
            return g;
        } finally { s.release(); }
    }

    // ---- picking what matters, without asking anyone ----------------------------------------

    private static final Set<String> EMPTY = new TreeSet<>(java.util.Arrays.asList("the a an of in on for and or to is are was with by from at as it this that what which how best top find price prices cost rate india 2026 का के की में है और से को पर ਦਾ ਦੇ ਦੀ ਵਿੱਚ ਹੈ ਤੇ ਨੂੰ".split(" ")));

    static List<String> words(String q) {
        Set<String> w = new LinkedHashSet<>();
        for (String x : Screen.squash(q).split(" ")) if (x.length() > 1 && !EMPTY.contains(x)) w.add(x.length() > 5 ? x.substring(0, x.length() - 1) : x);
        return new ArrayList<>(w);
    }

    /** The passages of a page that speak about the question, in their own order, within the room. */
    static String passages(String text, String question, int room) {
        List<String> parts = new ArrayList<>(), want = words(question);
        StringBuilder now = new StringBuilder();
        for (String line : text.split("\n")) {
            String l = line.trim();
            if (l.isEmpty()) continue;
            while (l.length() > 420) {                                       // one endless line is cut at a sentence
                int k = Math.max(l.lastIndexOf(". ", 400), l.lastIndexOf("। ", 400));
                k = k < 120 ? 400 : k + 1;
                if (now.length() > 0) { parts.add(now.toString()); now.setLength(0); }
                parts.add(l.substring(0, k).trim());
                l = l.substring(k).trim();
            }
            if (now.length() + l.length() > 340) { parts.add(now.toString()); now.setLength(0); }
            now.append(now.length() == 0 ? "" : " | ").append(l);
        }
        if (now.length() > 0) parts.add(now.toString());
        boolean figures = question.matches("(?is).*(price|cost|rate|₹|rs|how much|how many|fee|time|date|ਰੇਟ|ਕੀਮਤ|कीमत|दाम).*");
        double[] score = new double[parts.size()];
        List<Integer> order = new ArrayList<>();
        for (int i = 0; i < score.length; i++) {
            String s = " " + Screen.squash(parts.get(i)) + " ";
            int hit = 0;
            for (String w : want) if (s.contains(" " + w)) hit++;
            score[i] = want.isEmpty() ? 1 : hit * 2.0 / want.size() * Math.sqrt(hit);
            if (hit > 0 && figures && parts.get(i).matches("(?s).*(₹|Rs\\.?|INR|\\d).*")) score[i] += parts.get(i).contains("₹") || parts.get(i).contains("Rs") ? 0.8 : 0.25;
            if (score[i] > 0) order.add(i);
        }
        Collections.sort(order, (a, b) -> Double.compare(score[b], score[a]));
        TreeSet<Integer> take = new TreeSet<>();
        int used = 0;
        for (int i : order) {
            if (used + parts.get(i).length() > room && !take.isEmpty()) continue;
            take.add(i);
            used += parts.get(i).length();
            if (used > room * 0.9) break;
        }
        StringBuilder b = new StringBuilder();
        int last = -1;
        for (int i : take) { b.append(b.length() == 0 ? "" : last == i - 1 ? "\n" : "\n… ").append(parts.get(i)); last = i; }
        return b.length() > room ? b.substring(0, room) + "…" : b.toString();
    }

    static void log(List<Got> l, long ms) {
        int ok = 0, br = 0;
        for (Got g : l) { if (!g.text.isEmpty()) ok++; if (g.browser) br++; }
        Log.i("Ishara", "read many pages=" + l.size() + " ok=" + ok + " browser=" + br + " ms=" + ms);
    }
}
