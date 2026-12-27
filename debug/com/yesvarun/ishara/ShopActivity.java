package com.yesvarun.ishara;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.text.InputType;
import android.view.View;
import android.view.inputmethod.BaseInputConnection;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputConnection;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

/** A pretend shop with awkward search boxes, for the automatic tests only. */
public final class ShopActivity extends Activity {
    @Override protected void onCreate(Bundle b) { super.onCreate(b); home(); }
    @Override protected void onNewIntent(Intent i) { super.onNewIntent(i); home(); }

    private LinearLayout page() {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        l.setFitsSystemWindows(true);
        l.setPadding(40, 200, 40, 40);
        setContentView(l);
        return l;
    }

    private void home() {
        LinearLayout l = page(), bar = new LinearLayout(this);
        TextView words = new TextView(this);
        words.setText("Search \"milk\"");
        words.setTextSize(20);
        words.setPadding(30, 40, 30, 40);
        bar.addView(words);
        bar.setBackgroundColor(0x22000000);
        bar.setClickable(true);
        bar.setOnClickListener(v -> v.postDelayed(this::search, 700));
        l.addView(bar, -1, -2);
        EditText pin = new EditText(this);
        pin.setHint("Pincode for delivery");
        l.addView(pin);
        for (boolean secret : new boolean[]{false, true}) {
            Button x = new Button(this);
            x.setAllCaps(false);
            x.setText(secret ? "Secret box" : "Strange box");
            x.setOnClickListener(v -> strange(secret));
            l.addView(x);
        }
    }

    private void results(CharSequence what) {
        TextView t = new TextView(this);
        t.setText("Results for " + what);
        t.setTextSize(24);
        page().addView(t);
    }

    private void keyboard(View v) { v.requestFocus(); v.postDelayed(() -> getSystemService(InputMethodManager.class).showSoftInput(v, 0), 200); }

    private void search() {
        EditText e = new EditText(this) {
            @Override public boolean performAccessibilityAction(int a, Bundle b) {
                return a != android.view.accessibility.AccessibilityNodeInfo.ACTION_SET_TEXT && a != android.view.accessibility.AccessibilityNodeInfo.ACTION_PASTE && super.performAccessibilityAction(a, b);
            }
        };
        e.setHint("Search for products");
        e.setSingleLine(true);
        e.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        e.setOnEditorActionListener((v, a, k) -> { results(e.getText()); return true; });
        page().addView(e, -1, -2);
        keyboard(e);
    }

    /** Draws its own text and tells accessibility nothing, like some game and shop frameworks. */
    private final class Box extends View {
        final boolean secret;
        final BaseInputConnection line = new BaseInputConnection(this, true) {
            @Override public boolean performEditorAction(int a) { results(getEditable()); return true; }
        };
        Box(Context c, boolean s) { super(c); secret = s; setFocusable(true); setFocusableInTouchMode(true); setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO); setBackgroundColor(0x33000000); }
        @Override public boolean onCheckIsTextEditor() { return true; }
        @Override public InputConnection onCreateInputConnection(EditorInfo o) {
            o.inputType = InputType.TYPE_CLASS_TEXT | (secret ? InputType.TYPE_TEXT_VARIATION_PASSWORD : 0);
            o.imeOptions = EditorInfo.IME_ACTION_SEARCH;
            return line;
        }
    }

    private void strange(boolean secret) { Box b = new Box(this, secret); page().addView(b, -1, 160); keyboard(b); }
}
