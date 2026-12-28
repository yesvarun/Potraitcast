package com.yesvarun.ishara;

import android.app.Activity;
import android.os.Bundle;
import android.widget.Button;
import android.widget.LinearLayout;

/** Behaves like the owner's radio page for the automatic tests: its play button comes late and changes to Pause. */
public final class RadioActivity extends Activity {
    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        setTitle("Ishara Test Radio");
        LinearLayout l = new LinearLayout(this);
        l.setFitsSystemWindows(true);
        l.setPadding(60, 400, 60, 0);
        setContentView(l);
        l.postDelayed(() -> {
            Button p = new Button(this);
            p.setContentDescription("Play");
            p.setText("▶");
            p.setOnClickListener(v -> p.setContentDescription("Play".contentEquals(p.getContentDescription()) ? "Pause" : "Play"));
            l.addView(p, 300, 300);
        }, 1500);
    }
}
