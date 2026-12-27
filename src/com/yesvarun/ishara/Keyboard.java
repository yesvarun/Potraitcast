package com.yesvarun.ishara;

import android.accessibilityservice.InputMethod;
import android.annotation.TargetApi;
import android.os.Build;
import android.text.InputType;
import android.view.KeyEvent;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.SurroundingText;

/**
 * Types the way a keyboard does. Works in search boxes that refuse text from outside, or that do not even say
 * they are text boxes, as shopping apps often have. Needs Android 13.
 */
@TargetApi(33)
final class Keyboard {
    private final IsharaService s;
    Keyboard(IsharaService service) { s = service; }

    private InputMethod method() { return Build.VERSION.SDK_INT >= 33 ? s.getInputMethod() : null; }

    /** The cursor is in some text box now. */
    boolean ready() {
        InputMethod m = method();
        return m != null && m.getCurrentInputStarted() && m.getCurrentInputConnection() != null && m.getCurrentInputEditorInfo() != null
                && m.getCurrentInputEditorInfo().inputType != InputType.TYPE_NULL;
    }

    boolean waitReady(int ms) {
        for (int t = 0; t < ms; t += 80) { if (ready()) return true; Hands.nap(80); }
        return ready();
    }

    String app() { InputMethod m = method(); EditorInfo e = m == null ? null : m.getCurrentInputEditorInfo(); return e == null || e.packageName == null ? "" : e.packageName; }

    /** Passwords, PINs and the like are for the owner only. */
    boolean secret() {
        InputMethod m = method();
        EditorInfo e = m == null ? null : m.getCurrentInputEditorInfo();
        if (e == null) return true;
        int kind = e.inputType & InputType.TYPE_MASK_CLASS, look = e.inputType & InputType.TYPE_MASK_VARIATION;
        if (kind == InputType.TYPE_CLASS_TEXT && (look == InputType.TYPE_TEXT_VARIATION_PASSWORD || look == InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD && Guard.isPrivateField(Screen.str(e.hintText), Screen.str(e.label), e.fieldName)
                || look == InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD)) return true;
        if (kind == InputType.TYPE_CLASS_NUMBER && look == InputType.TYPE_NUMBER_VARIATION_PASSWORD) return true;
        return Guard.isPrivateField(Screen.str(e.hintText), Screen.str(e.label), e.fieldName);
    }

    boolean isSearch() {
        InputMethod m = method();
        EditorInfo e = m == null ? null : m.getCurrentInputEditorInfo();
        return e != null && ((e.imeOptions & EditorInfo.IME_MASK_ACTION) == EditorInfo.IME_ACTION_SEARCH || Guard.isSearchField(Screen.str(e.hintText), e.fieldName));
    }

    /** What the box contains, or null when it does not tell. */
    String read() {
        InputMethod m = method();
        if (m == null || m.getCurrentInputConnection() == null) return null;
        SurroundingText t = m.getCurrentInputConnection().getSurroundingText(2000, 2000, 0);
        return t == null ? null : t.getText().toString();
    }

    boolean write(String text) {
        if (!ready()) return false;
        InputMethod.AccessibilityInputConnection c = method().getCurrentInputConnection();
        String old = read();
        if (old == null || !old.isEmpty()) c.deleteSurroundingText(2000, 2000);
        c.commitText(text, 1, null);
        return true;
    }

    /** The search, go or send key of the keyboard. */
    boolean enter() {
        if (!ready()) return false;
        InputMethod.AccessibilityInputConnection c = method().getCurrentInputConnection();
        EditorInfo e = method().getCurrentInputEditorInfo();
        int action = e.imeOptions & EditorInfo.IME_MASK_ACTION;
        boolean key = action == EditorInfo.IME_ACTION_NONE || action == EditorInfo.IME_ACTION_UNSPECIFIED || (e.imeOptions & EditorInfo.IME_FLAG_NO_ENTER_ACTION) != 0;
        if (key) { c.sendKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ENTER)); c.sendKeyEvent(new KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_ENTER)); }
        else c.performEditorAction(action);
        return true;
    }
}
