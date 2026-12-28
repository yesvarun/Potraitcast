package com.yesvarun.ishara;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Knows an app by the sound of its name, in English, Hindi or Punjabi letters: "ओशो रेडियो", "ਓਸ਼ੋ ਰੇਡੀਓ" and
 * "Oshow radio" are all Osho Radio. Plain Java, so it can be tested anywhere.
 */
final class Names {
    private Names() {}

    /** The owner's own web apps: name, address, and other names he may use. They open even when they are not on the home screen. */
    static final String[][] OWN = {{"Osho Radio", "https://yesvarun.github.io/castradio/", "Osho Hindi Radio", "20 minute Osho", "Osho pravachan"},
            {"Osho Music", "https://yesvarun.github.io/osho-music/", "From the World of Osho", "Osho World Music", "Music from the World of Osho"},
            {"Osho Meditations", "https://yesvarun.github.io/osho-meditations/", "Osho Meditation", "Osho Dhyan"}};

    private static final String[] INDIC = {"a", "aa", "i", "ii", "u", "uu"};
    /** Hindi and Punjabi letters stand in the same order in Unicode, so one table does for both. */
    private static String latin(String s) {
        StringBuilder b = new StringBuilder();
        for (char ch : s.toLowerCase(Locale.ROOT).toCharArray()) {
            if (ch < 0x900 || ch > 0xA7F || ch >= 0x980 && ch < 0xA00) { b.append(ch); continue; }
            int c = ch % 0x80;
            String[] row = {"k", "kh", "g", "gh", "n", "c", "ch", "j", "jh", "n", "t", "th", "d", "dh", "n", "t", "th", "d", "dh", "n", "n", "p", "f", "b", "bh", "m", "y", "r", "r", "l", "l", "l", "v", "s", "s", "s", "h"};
            if (c >= 0x05 && c <= 0x0A) b.append(INDIC[c - 5]);
            else if (c >= 0x0D && c <= 0x10) b.append(c == 0x10 ? "ai" : "e");
            else if (c >= 0x11 && c <= 0x14) b.append("o");
            else if (c >= 0x15 && c <= 0x39) b.append(row[c - 0x15]);
            else if (c == 0x3E) b.append("a");
            else if (c == 0x3F || c == 0x40) b.append("i");
            else if (c == 0x41 || c == 0x42) b.append("u");
            else if (c >= 0x45 && c <= 0x48) b.append("e");
            else if (c >= 0x49 && c <= 0x4C) b.append("o");
            else if (c >= 0x59 && c <= 0x5E) b.append(new String[]{"kh", "g", "z", "r", "r", "f"}[c - 0x59]);
            else if (c == 0x02 || c == 0x70) b.append("n");
            else if (c >= 0x66 && c <= 0x6F) b.append((char) ('0' + c - 0x66));
        }
        return b.toString();
    }

    /** What is left of a word when only its sound counts. */
    private static String sound(String w) {
        String s = w.replaceAll("ph", "f").replaceAll("sh|ch|c(?=[eiy])", "s").replaceAll("[zx]", "s").replaceAll("[cqk]h?", "k").replace("w", "v").replaceAll("([gjtdbp])h", "$1").replace("j", "s");
        String first = s.isEmpty() ? "" : "aeiou".indexOf(s.charAt(0)) >= 0 ? "a" : "";
        return first + s.replaceAll("[aeiouyh]", "").replaceAll("(.)\\1+", "$1");
    }

    private static final Set<String> FILLER = new HashSet<>(Arrays.asList("app", "ap", "aip", "aap", "apps", "the", "my", "ji", "please", "open", "start", "play", "on", "a", "khol", "kholo", "kolo", "calao", "chalao", "cala", "chala", "calaao", "clao", "cla", "kholho", "lgao", "lga", "laga", "lagao", "lagaao", "vala", "wala", "vali", "wali", "do", "de", "dio"));

    static List<String> words(String s) {
        List<String> l = new ArrayList<>(), all = new ArrayList<>();
        for (String w : latin(s).split("[^\\p{L}\\p{N}]+")) if (!w.isEmpty()) { all.add(w); if (!FILLER.contains(w)) l.add(w); }
        return l.isEmpty() ? all : l;
    }

    private static int wrong(String a, String b) {
        int[] d = new int[b.length() + 1];
        for (int j = 0; j <= b.length(); j++) d[j] = j;
        for (int i = 1; i <= a.length(); i++) {
            int p = d[0];
            d[0] = i;
            for (int j = 1; j <= b.length(); j++) { int t = d[j]; d[j] = Math.min(Math.min(d[j] + 1, d[j - 1] + 1), p + (a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1)); p = t; }
        }
        return d[b.length()];
    }

    private static double word(String a, String b, boolean alone) {
        if (a.equals(b)) return 1;
        int n = Math.min(a.length(), b.length());
        if (n >= 4 && wrong(a, b) <= (n >= 7 ? 2 : 1)) return 0.93;
        String x = sound(a), y = sound(b);
        // A name of a single short word needs more than two sounds in common.
        return x.equals(y) && x.length() >= (alone && n < 5 ? 3 : 2) && a.matches(".*\\D.*") ? 0.9 : 0;
    }

    /** How well a spoken name fits an app: 1 is the same, 0 is another one. Every word that is missing or too many counts against it. */
    static double like(String label, String spoken) {
        List<String> l = words(label), s = words(spoken);
        if (l.isEmpty() || s.isEmpty()) return 0;
        String one = String.join("", l), two = String.join("", s);
        if (one.equals(two)) return 1;
        double sum = 0;
        List<String> left = new ArrayList<>(l);
        for (String w : s) {
            double best = 0;
            String hit = null;
            for (String x : left) { double v = word(x, w, l.size() == 1); if (v > best) { best = v; hit = x; } }
            if (hit != null) { left.remove(hit); sum += best; }
        }
        double v = sum / Math.max(l.size(), s.size());
        return Math.max(v, l.size() + s.size() > 2 && wrong(one, two) <= 1 && one.length() > 6 ? 0.9 : 0);      // "osho radio" and "oshoradio"
    }

    /** One of the owner's own web apps, only when the whole name fits. */
    static String[] own(String spoken) {
        for (String[] o : OWN) for (int i = 0; i < o.length; i++) if (i != 1 && like(o[i], spoken) >= 0.88) return o;
        return null;
    }
}
