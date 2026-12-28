package com.yesvarun.ishara;

import android.accessibilityservice.AccessibilityService;
import android.content.pm.PackageManager;
import android.graphics.Rect;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** What is written on the screen and what can be tapped, read from the apps themselves. */
final class Screen {
    private static final int MAX_LINES = 150, MAX_NODES = 4000;

    static final class Item {
        final AccessibilityNodeInfo node;
        final String label, viewId, app, pkg;
        final boolean editable, secret, plain;
        final Rect at;
        Item(AccessibilityNodeInfo n, String l, String v, Where w, boolean e, boolean s, boolean p, Rect r) {
            node = n; label = l; viewId = v; app = w.app; pkg = w.pkg; editable = e; secret = s; plain = p; at = r;
        }
    }

    private static final class Where { final String app, pkg; Where(String a, String p) { app = a; pkg = p; } }

    final List<Item> items = new ArrayList<>();
    final List<Rect> secrets = new ArrayList<>();
    /** Name of a private app on screen. When set, nothing was read. */
    String privateApp;
    boolean systemGate, moneyPage;
    String app = "", pkg = "";
    final Rect bounds;

    private final StringBuilder out = new StringBuilder(), all = new StringBuilder();
    private int lines, nodes;
    private final int maxChars;
    private boolean full;

    private Screen(Rect b, int chars) { bounds = b; maxChars = chars; }

    String text() {
        if (privateApp != null) return systemGate
                ? "(Hidden: Android is asking the owner for a permission. Only the owner may answer it.)"
                : "(Hidden: " + privateApp + " is private. You cannot see or touch it. Other apps can still be opened.)";
        return out.toString();
    }

    /** Fast check of which apps are in front, without reading them. */
    static Screen look(AccessibilityService s, Store store, Rect display) {
        Screen sc = new Screen(display, 0);
        sc.roots(s, store);
        return sc;
    }

    static Screen read(AccessibilityService s, Store store, Rect display) {
        Screen sc = new Screen(display, 4200);
        List<AccessibilityNodeInfo> roots = sc.roots(s, store);
        if (sc.privateApp != null) return sc;
        for (AccessibilityNodeInfo r : roots) {
            Where w = new Where(label(s, r.getPackageName().toString()), r.getPackageName().toString());
            sc.line("App: " + w.app);
            sc.visit(r, w, false, 0);
        }
        if (roots.isEmpty()) sc.line("(No text yet. It may still be loading.)");
        if (sc.full) sc.out.append("(There is more. Scroll to see it.)\n");
        sc.moneyPage = Guard.moneyPage(sc.all.toString());
        return sc;
    }

    private List<AccessibilityNodeInfo> roots(AccessibilityService s, Store store) {
        List<AccessibilityNodeInfo> roots = new ArrayList<>();
        String me = s.getPackageName();
        for (AccessibilityWindowInfo w : s.getWindows()) {                  // topmost first
            int t = w.getType();
            if (t == AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY || t == AccessibilityWindowInfo.TYPE_INPUT_METHOD) continue;
            AccessibilityNodeInfo r = w.getRoot();
            if (r == null || r.getPackageName() == null) continue;
            String p = r.getPackageName().toString();
            // The status and navigation bars are always there. The notification panel is active when open.
            if (p.equals("com.android.systemui") && !w.isActive() && !w.isFocused()) continue;
            // Ishara's own settings are off limits too, or a task could switch the private list off.
            boolean own = p.equals(me) && !(BuildConfig.DEBUG && str(w.getTitle()).matches("Ishara Test.*|Osho Radio"));
            if (hide(s, store, p, own)) return roots;
            roots.add(r);
        }
        if (roots.isEmpty()) {
            AccessibilityNodeInfo r = s.getRootInActiveWindow();
            if (r != null && r.getPackageName() != null && !hide(s, store, r.getPackageName().toString(), me.contentEquals(r.getPackageName())))
                roots.add(r);
        }
        if (!roots.isEmpty()) { pkg = roots.get(0).getPackageName().toString(); app = label(s, pkg); }
        return roots;
    }

    private boolean hide(AccessibilityService s, Store store, String p, boolean own) {
        systemGate = Guard.isSystemGate(p);
        if (!own && !systemGate && !store.isPrivate(p, label(s, p))) return false;
        privateApp = own ? "Ishara's own settings page" : label(s, p);
        return true;
    }

    static String label(AccessibilityService s, String pkg) {
        PackageManager pm = s.getPackageManager();
        try { return pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString(); }
        catch (PackageManager.NameNotFoundException e) { return pkg; }
    }

    private void visit(AccessibilityNodeInfo n, Where w, boolean insideItem, int depth) {
        if (n == null || depth > 70 || ++nodes > MAX_NODES || !n.isVisibleToUser()) return;
        Rect r = new Rect();
        n.getBoundsInScreen(r);
        boolean onScreen = r.width() > 1 && r.height() > 1 && Rect.intersects(r, bounds);
        boolean editable = n.isEditable();
        boolean act = n.isClickable() || n.isLongClickable() || n.isCheckable() || editable;
        boolean inside = insideItem;
        if (onScreen) {
            String hint = str(n.getHintText()), id = n.getViewIdResourceName(), desc = str(n.getContentDescription());
            boolean secret = n.isPassword() || editable && Guard.isPrivateField(hint, id, desc);
            String words = str(n.getText()), own = secret ? "" : squash(words).isEmpty() && !desc.isEmpty() ? desc : first(words, desc);      // a button that shows only ▶ has its name in the description
            if (secret) secrets.add(r);
            if (act) {
                String l = editable ? first(hint, desc) : first(own, gather(n, 0, new StringBuilder()).toString().trim());
                items.add(new Item(n, l, id, w, editable, secret, false, r));
                StringBuilder b = new StringBuilder(editable ? "text field" : n.isCheckable() ? "switch" : kind(n));
                if (!l.isEmpty()) b.append(" \"").append(cut(l, 130)).append('"');
                else b.append(" without words").append(id == null ? "" : " (" + id.substring(id.indexOf('/') + 1) + ")")
                        .append(" at x=").append(1000 * r.centerX() / Math.max(1, bounds.width()))
                        .append(" y=").append(1000 * r.centerY() / Math.max(1, bounds.height()));
                if (editable) {
                    boolean empty = n.isShowingHintText() || str(n.getText()).isEmpty();
                    b.append(secret ? " (private: only the owner may fill it)" : empty ? " empty" : " contains \"" + cut(str(n.getText()), 160) + '"');
                }
                if (n.isCheckable()) b.append(n.isChecked() ? " ON" : " OFF");
                if (n.isSelected()) b.append(" selected");
                if (!n.isEnabled()) b.append(" disabled");
                line(b.toString());
                inside = true;
            } else if (!own.isEmpty()) {
                items.add(new Item(n, own, id, w, false, false, true, r));
                if (!insideItem) line("\"" + cut(own, 220) + "\"");
            }
        }
        for (int i = 0; i < n.getChildCount(); i++) visit(n.getChild(i), w, inside, depth + 1);
    }

    /** The words inside a tappable row, for example a chat's name and last message. */
    private static StringBuilder gather(AccessibilityNodeInfo n, int depth, StringBuilder b) {
        for (int i = 0; depth < 12 && b.length() < 140 && i < n.getChildCount(); i++) {
            AccessibilityNodeInfo c = n.getChild(i);
            if (c == null || !c.isVisibleToUser() || c.isClickable() || c.isEditable()) continue;
            String t = first(str(c.getText()), str(c.getContentDescription()));
            if (!t.isEmpty()) b.append(b.length() > 0 ? " | " : "").append(t);
            else gather(c, depth + 1, b);
        }
        return b;
    }

    // ---- finding things by their words ------------------------------------------------------

    /** Best match for some words, and for a place (0 to 1000, or -1). Null when nothing fits. */
    Item find(String target, int x, int y, boolean fields) {
        String want = squash(target);
        Item best = null;
        double top = 0;
        for (Item it : items) {
            if (fields && !it.editable) continue;
            double s = want.isEmpty() ? 0 : score(it, want);
            if (s <= 0) continue;
            if (it.plain) s -= 6;
            if (x >= 0 && y >= 0) s -= Math.min(25, distance(it, x, y) / 20.0);
            if (s > top) { top = s; best = it; }
        }
        return best;
    }

    /** The smallest thing at a place. */
    Item at(int x, int y) {
        int px = bounds.left + bounds.width() * x / 1000, py = bounds.top + bounds.height() * y / 1000;
        Item best = null;
        long size = Long.MAX_VALUE;
        for (Item it : items) {
            long a = (long) it.at.width() * it.at.height();
            if (!it.plain && it.at.contains(px, py) && a < size) { size = a; best = it; }
        }
        return best;
    }

    private double distance(Item it, int x, int y) {
        return Math.hypot(1000.0 * it.at.centerX() / bounds.width() - x, 1000.0 * it.at.centerY() / bounds.height() - y);
    }

    private static double score(Item it, String want) {
        double best = 0;
        for (String part : (it.label + " | " + it.label.replace(" | ", " ")).split(" \\| ")) {
            String l = squash(part);
            if (l.isEmpty()) continue;
            double s = l.equals(want) ? 100 : l.startsWith(want) ? 82 : l.contains(want) ? 66
                    : want.length() >= 3 && l.length() >= 3 && want.contains(l) ? 48 : words(l, want);
            best = Math.max(best, s);
        }
        if (it.viewId != null && squash(it.viewId.substring(it.viewId.indexOf('/') + 1)).equals(want)) best = Math.max(best, 70);
        return best;
    }

    private static double words(String have, String want) {
        String[] w = want.split(" ");
        int hit = 0;
        for (String s : w) if ((" " + have + " ").contains(" " + s + " ")) hit++;
        double share = hit / (double) w.length;
        return w.length > 1 && share >= 0.6 ? 45 * share : 0;
    }

    static String squash(String s) {
        return s == null ? "" : s.toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{M}\\p{N}₹+]+", " ").trim();
    }

    private void line(String s) {
        if (all.length() < 12000) all.append(s).append('\n');
        if (lines >= MAX_LINES || out.length() + s.length() > maxChars) { full = true; return; }
        lines++;
        out.append(s).append('\n');
    }

    private static String kind(AccessibilityNodeInfo n) {
        String c = str(n.getClassName());
        return c.endsWith("Button") ? "button" : c.endsWith("ImageView") ? "icon" : "item";
    }

    static String str(CharSequence c) {
        return c == null ? "" : c.toString().replaceAll("[\\s\\u200e\\u200f\\u202a-\\u202e\\u2066-\\u2069\\ufffc]+", " ").trim();
    }

    private static String first(String a, String b) { return a.isEmpty() ? b : a; }
    static String cut(String s, int n) { return s.length() <= n ? s : s.substring(0, n) + "…"; }
}
