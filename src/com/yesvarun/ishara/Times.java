package com.yesvarun.ishara;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Reads what YouTube writes for screen readers. Plain Java, so it can be tested anywhere. */
final class Times {
    private Times() {}

    private static final Pattern PART = Pattern.compile("(\\d+)\\s*(hour|minute|second|hr|min|sec)", Pattern.CASE_INSENSITIVE);
    private static final Pattern CLOCK = Pattern.compile("(?:(\\d+):)?(\\d{1,2}):(\\d{2})");
    static final Pattern VIDEO = Pattern.compile("(?iu)(play video\\s*$|\\d+ (hours?|minutes?|seconds?)\\b.*\\bviews?\\b|\\bviews?\\b.*\\bago\\b|\\bwatching\\b)");
    private static final Pattern NOT = Pattern.compile("(?iu)(sponsored|^ad\\b|play short|^mix\\b|\\bplaylist\\b)");

    static boolean isVideo(String label) { return label.length() > 12 && VIDEO.matcher(label).find() && !NOT.matcher(label).find(); }

    /** "1 hour, 2 minutes, 3 seconds" or "1:02:03" in seconds, or -1. */
    static int seconds(String s) {
        Matcher m = PART.matcher(s);
        int t = 0;
        boolean any = false;
        while (m.find()) {
            char c = Character.toLowerCase(m.group(2).charAt(0));
            t += Integer.parseInt(m.group(1)) * (c == 'h' ? 3600 : c == 'm' ? 60 : 1);
            any = true;
        }
        if (any) return t;
        m = CLOCK.matcher(s);
        return m.find() ? (m.group(1) == null ? 0 : 3600 * Integer.parseInt(m.group(1))) + 60 * Integer.parseInt(m.group(2)) + Integer.parseInt(m.group(3)) : -1;
    }

    /** {now, total} from "0 minutes 19 seconds of 4 minutes 2 seconds", or null. */
    static int[] progress(String s) {
        int i = s == null ? -1 : s.indexOf(" of ");
        if (i < 0) return null;
        int a = seconds(s.substring(0, i)), b = seconds(s.substring(i + 4));
        return a < 0 || b <= 0 || a > b ? null : new int[]{a, b};
    }

    static String clock(int s) {
        return s >= 3600 ? String.format(Locale.ROOT, "%d:%02d:%02d", s / 3600, s / 60 % 60, s % 60) : String.format(Locale.ROOT, "%d:%02d", s / 60, s % 60);
    }

    /** "Title (12:52, Channel)" from the long label of a search result. */
    static String brief(String label) {
        StringBuilder title = new StringBuilder();
        String length = "", channel = "";
        for (String p : label.split(" - ")) {
            p = p.replaceAll("^[-\\s]+|[-\\s]+$", "");
            if (p.isEmpty()) continue;
            if (length.isEmpty() && p.matches("(?i)(\\d+ (hours?|minutes?|seconds?),? ?)+")) { length = clock(seconds(p)); continue; }
            if (length.isEmpty() && !p.matches("(?i).*\\bviews?$")) title.append(title.length() > 0 ? " - " : "").append(p);
            else if (channel.isEmpty() && !p.matches("(?i)(go to channel.*|.*\\bviews?$|.*\\bago$|play video)")) channel = p;
        }
        String t = title.length() > 90 ? title.substring(0, 90) + "…" : title.toString();
        String tail = length.isEmpty() ? channel : channel.isEmpty() ? length : length + ", " + channel;
        return tail.isEmpty() ? t : t + " (" + tail + ")";
    }

    /** How well a result fits the words that were asked for, 0 to 1. */
    static double fit(String label, String query) {
        String l = " " + squash(label) + " ";
        int hit = 0, all = 0;
        for (String w : squash(query).split(" ")) if (w.length() > 1) { all++; if (l.contains(" " + w + " ")) hit++; }
        return all == 0 ? 0 : hit / (double) all;
    }

    private static String squash(String s) { return s.toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{M}\\p{N}]+", " ").trim(); }
}
