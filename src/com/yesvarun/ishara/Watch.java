package com.yesvarun.ishara;

import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;

import java.util.ArrayList;
import java.util.List;

/** Writes down what the owner does while they show Ishara a job: which app, which buttons. Never what they type. */
final class Watch {
    private final IsharaService s;
    private final Store store;
    private final List<String> steps = new ArrayList<>();
    final String name;
    private String app = "";

    Watch(IsharaService service, Store st, String n) { s = service; store = st; name = n; }

    synchronized List<String> steps() { return new ArrayList<>(steps); }

    synchronized void saw(AccessibilityEvent e) {
        String pkg = Screen.str(e.getPackageName());
        if (pkg.isEmpty() || pkg.equals(s.getPackageName()) && !BuildConfig.DEBUG || pkg.equals("com.android.systemui") || Guard.isSystemGate(pkg)) return;
        String label = Screen.label(s, pkg);
        if (store.isPrivate(pkg, label)) return;
        int t = e.getEventType();
        if (t != AccessibilityEvent.TYPE_VIEW_CLICKED && t != AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED) return;
        AccessibilityNodeInfo n = e.getSource();
        if (e.isPassword() || n != null && n.isPassword()) return;
        if (!label.equals(app)) { app = label; add("open " + label); }
        if (t == AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED) {
            String hint = n == null ? "" : Screen.str(n.getHintText());
            if (Guard.isPrivateField(hint, n == null ? null : n.getViewIdResourceName())) return;
            add("type what the owner wants" + (hint.isEmpty() ? "" : " in “" + Screen.cut(hint, 50) + "”"));
            return;
        }
        String words = n != null && n.isEditable() ? Screen.str(n.getHintText()) : Screen.str(e.getContentDescription());
        if (words.isEmpty() && (n == null || !n.isEditable())) words = Screen.str(String.join(" ", e.getText()));
        if (words.isEmpty() && n != null && n.getViewIdResourceName() != null) words = n.getViewIdResourceName().replaceAll(".*/", "").replace('_', ' ');
        add(words.isEmpty() ? "tap something without words" : "tap “" + Screen.cut(words, 60) + "”");
    }

    private void add(String step) {
        if (!steps.isEmpty() && steps.get(steps.size() - 1).equals(step) || steps.size() >= 25) return;
        steps.add(step);
    }
}
