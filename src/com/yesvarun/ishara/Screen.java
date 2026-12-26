package com.yesvarun.ishara;

import android.accessibilityservice.AccessibilityService;
import android.content.pm.PackageManager;
import android.graphics.Rect;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;

import java.util.ArrayList;
import java.util.List;

/** A text picture of the screen: what is written on it and what can be tapped. */
final class Screen {
    private static final int MAX_CHARS = 7000, MAX_LINES = 170, MAX_NODES = 4000;

    static final class Item {
        final AccessibilityNodeInfo node;
        final String label, viewId, app;
        final boolean editable, secret;
        Item(AccessibilityNodeInfo n, String l, String v, String a, boolean e, boolean s) {
            node = n; label = l; viewId = v; app = a; editable = e; secret = s;
        }
    }

    final List<Item> items = new ArrayList<>();
    String text = "";
    /** Name of a private app on screen. When set, nothing was read. */
    String privateApp;
    boolean systemGate;
    String app = "";

    private final StringBuilder out = new StringBuilder();
    private int lines, nodes;
    private boolean full;
    private final Rect bounds;

    private Screen(Rect b) { bounds = b; }

    static Screen read(AccessibilityService s, Store store, Rect display) {
        Screen sc = new Screen(display);
        List<AccessibilityNodeInfo> roots = new ArrayList<>();
        List<AccessibilityWindowInfo> wins = s.getWindows();
        String me = s.getPackageName();
        for (AccessibilityWindowInfo w : wins) {                  // topmost first
            int t = w.getType();
            if (t == AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY
                    || t == AccessibilityWindowInfo.TYPE_INPUT_METHOD) continue;
            AccessibilityNodeInfo r = w.getRoot();
            if (r == null || r.getPackageName() == null) continue;
            String pkg = r.getPackageName().toString();
            // The status and navigation bars are always there. The notification panel is active when open.
            if (pkg.equals("com.android.systemui") && !w.isActive() && !w.isFocused()) continue;
            if (Guard.isSystemGate(pkg)) { sc.systemGate = true; sc.privateApp = label(s, pkg); return sc; }
            // Ishara's own settings are off limits too, or a task could switch the private list off.
            boolean own = pkg.equals(me) && !(BuildConfig.DEBUG && "Ishara Test Page".contentEquals(str(w.getTitle())));
            if (own || store.isPrivate(pkg, label(s, pkg))) { sc.privateApp = label(s, pkg); return sc; }
            roots.add(r);
        }
        if (roots.isEmpty()) {
            AccessibilityNodeInfo r = s.getRootInActiveWindow();
            if (r != null && r.getPackageName() != null) {
                String pkg = r.getPackageName().toString();
                if (Guard.isSystemGate(pkg) || pkg.equals(me) || store.isPrivate(pkg, label(s, pkg))) {
                    sc.systemGate = Guard.isSystemGate(pkg);
                    sc.privateApp = label(s, pkg);
                    return sc;
                }
                roots.add(r);
            }
        }
        for (AccessibilityNodeInfo r : roots) {
            String name = label(s, r.getPackageName().toString());
            if (sc.app.isEmpty()) sc.app = name;
            sc.line("App: " + name);
            sc.visit(r, name, false, 0);
        }
        if (roots.isEmpty()) sc.line("(The screen gives no text. It may still be loading.)");
        if (sc.full) sc.out.append("(More is on screen. Scroll to see it.)\n");
        sc.text = sc.out.toString();
        return sc;
    }

    static String label(AccessibilityService s, String pkg) {
        PackageManager pm = s.getPackageManager();
        try { return pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString(); }
        catch (PackageManager.NameNotFoundException e) { return pkg; }
    }

    private void visit(AccessibilityNodeInfo n, String appName, boolean insideItem, int depth) {
        if (n == null || full || depth > 70 || ++nodes > MAX_NODES || !n.isVisibleToUser()) return;
        Rect r = new Rect();
        n.getBoundsInScreen(r);
        boolean onScreen = r.width() > 1 && r.height() > 1 && Rect.intersects(r, bounds);
        boolean editable = n.isEditable();
        boolean act = n.isClickable() || n.isLongClickable() || n.isCheckable() || editable;
        boolean inside = insideItem;
        if (onScreen) {
            String hint = str(n.getHintText()), id = n.getViewIdResourceName();
            String own = first(str(n.getText()), str(n.getContentDescription()));
            boolean secret = n.isPassword() || editable && Guard.isPrivateField(hint, id, str(n.getContentDescription()));
            if (act) {
                String l = editable ? first(hint, str(n.getContentDescription()))
                        : first(own, gather(n, 0, new StringBuilder()).toString().trim());
                items.add(new Item(n, l, id, appName, editable, secret));
                StringBuilder b = new StringBuilder("[").append(items.size()).append("] ")
                        .append(editable ? "text field" : n.isCheckable() ? "switch" : kind(n));
                if (!l.isEmpty()) b.append(" \"").append(cut(l, 140)).append('"');
                else b.append(" unlabelled").append(shortId(id)).append(" at ")
                        .append(100 * r.centerX() / Math.max(1, bounds.width())).append("%,")
                        .append(100 * r.centerY() / Math.max(1, bounds.height())).append('%');
                if (editable) {
                    boolean empty = n.isShowingHintText() || str(n.getText()).isEmpty();
                    b.append(secret ? " (private, cannot be used)" : empty ? " empty" : " contains \"" + cut(str(n.getText()), 200) + '"');
                }
                if (n.isCheckable()) b.append(n.isChecked() ? " ON" : " OFF");
                if (n.isSelected()) b.append(" selected");
                if (!n.isEnabled()) b.append(" disabled");
                line(b.toString());
                inside = true;
            } else if (n.isScrollable()) {
                items.add(new Item(n, "", id, appName, false, false));
                line("[" + items.size() + "] scrollable area");
            } else if (!insideItem && !own.isEmpty()) {
                line("\"" + cut(own, 260) + "\"");
            }
        }
        for (int i = 0; i < n.getChildCount(); i++) visit(n.getChild(i), appName, inside, depth + 1);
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

    private void line(String s) {
        if (lines >= MAX_LINES || out.length() + s.length() > MAX_CHARS) { full = true; return; }
        lines++;
        out.append(s).append('\n');
    }

    private static String kind(AccessibilityNodeInfo n) {
        String c = str(n.getClassName());
        return c.endsWith("Button") ? "button" : c.endsWith("ImageView") ? "icon" : "item";
    }

    private static String shortId(String id) {
        if (id == null) return "";
        return " (" + id.substring(id.indexOf('/') + 1) + ")";
    }

    static String str(CharSequence c) {
        return c == null ? "" : c.toString().replaceAll("[\\s\\u200e\\u200f\\u202a-\\u202e\\u2066-\\u2069\\ufffc]+", " ").trim();
    }

    private static String first(String a, String b) { return a.isEmpty() ? b : a; }
    static String cut(String s, int n) { return s.length() <= n ? s : s.substring(0, n) + "…"; }
}
