package com.yesvarun.ishara;

import android.app.Activity;
import android.os.Bundle;
import android.text.InputType;
import android.util.Log;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

/** A pretend chat, for the automatic tests only. */
public final class TestActivity extends Activity {
    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        l.setFitsSystemWindows(true);
        l.setPadding(40, 500, 40, 40);
        TextView t = new TextView(this);
        t.setText("Chat with Gurpreet");
        EditText msg = new EditText(this);
        msg.setHint("Message");
        EditText pin = new EditText(this);
        pin.setHint("UPI PIN");
        pin.setText("4821");
        pin.setInputType(InputType.TYPE_CLASS_NUMBER);
        Button next = new Button(this), send = new Button(this), pay = new Button(this);
        next.setText("Next page");
        send.setText("Send");
        next.setAllCaps(false); send.setAllCaps(false); pay.setAllCaps(false);
        pay.setText("Pay ₹500");
        pay.setOnClickListener(v -> Log.i("IsharaTest", "PAID"));
        next.setOnClickListener(v -> { t.setText("Second page"); Log.i("IsharaTest", "NEXT"); });
        send.setOnClickListener(v -> Log.i("IsharaTest", "SENT " + msg.getText()));
        l.addView(t); l.addView(msg); l.addView(pin); l.addView(next); l.addView(send); l.addView(pay);
        setContentView(l);
        next.post(() -> {
            int[] at = new int[2];
            msg.getLocationOnScreen(at);
            Log.i("IsharaTest", "MSGAT " + (at[0] + msg.getWidth() / 2) + " " + (at[1] + msg.getHeight() / 2));
            next.getLocationOnScreen(at);
            Log.i("IsharaTest", "NEXTAT " + (at[0] + next.getWidth() / 2) + " " + (at[1] + next.getHeight() / 2));
            next.getLocationOnScreen(at);
            android.graphics.Rect d = getWindowManager().getMaximumWindowMetrics().getBounds();
            Log.i("IsharaTest", "NEXTXY " + 1000 * (at[0] + next.getWidth() / 2) / d.width() + " " + 1000 * (at[1] + next.getHeight() / 2) / d.height());
        });
    }
}
