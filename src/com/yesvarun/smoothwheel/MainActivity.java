package com.yesvarun.smoothwheel;

import android.accessibilityservice.AccessibilityServiceInfo;
import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Bundle;
import android.provider.Settings;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.view.accessibility.AccessibilityManager;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;

import java.util.function.IntConsumer;

public class MainActivity extends Activity {
    private static final boolean LOG = Log.isLoggable("SmoothWheel", Log.DEBUG);
    private SharedPreferences prefs;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        setContentView(R.layout.main);
        prefs = Prefs.get(this);

        slider(R.id.dist, R.id.distLabel, Prefs.DIST, Prefs.DIST_MIN, Prefs.DIST_MAX, Prefs.DIST_DEF, "Slide per click: %d");
        slider(R.id.boost, R.id.boostLabel, Prefs.BOOST, Prefs.BOOST_MIN, Prefs.BOOST_MAX, Prefs.BOOST_DEF, "Fast-spin boost: %d%%");
        toggle(R.id.reverse, Prefs.REVERSE, false);
        toggle(R.id.rightBack, Prefs.RIGHT_BACK, true);

        findViewById(R.id.appInfo).setOnClickListener(v -> startActivity(
                new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + getPackageName()))));

        LinearLayout page = findViewById(R.id.page);
        float d = getResources().getDisplayMetrics().density;
        for (int i = 1; i <= (LOG ? 400 : 80); i++) {
            TextView t = new TextView(this);
            t.setText(String.valueOf(i));
            t.setTextSize(20);
            t.setTextColor(getColor(R.color.soft));
            t.setGravity(Gravity.CENTER_VERTICAL);
            t.setPadding((int) (20 * d), 0, 0, 0);
            if (i % 2 == 1) t.setBackgroundColor(getColor(R.color.band));
            page.addView(t, new LinearLayout.LayoutParams(-1, (int) (72 * d)));
            if (LOG) {
                final int n = i;
                t.setOnClickListener(v -> Log.d("SmoothWheel", "click " + n));
                t.setOnLongClickListener(v -> { Log.d("SmoothWheel", "long " + n); return true; });
            }
        }
        if (LOG) findViewById(R.id.scroll).setOnScrollChangeListener((v, x, y, ox, oy) ->
                Log.d("SmoothWheel", "y " + y));
    }

    @Override protected void onResume() { super.onResume(); showStatus(); }

    @Override public void onWindowFocusChanged(boolean f) { super.onWindowFocusChanged(f); if (f) showStatus(); }

    private boolean serviceOn() {
        for (AccessibilityServiceInfo i : getSystemService(AccessibilityManager.class)
                .getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK))
            if (i.getResolveInfo().serviceInfo.packageName.equals(getPackageName())) return true;
        return false;
    }

    private void showStatus() {
        TextView s = findViewById(R.id.status), help = findViewById(R.id.statusHelp);
        Button btn = findViewById(R.id.enable);
        boolean granted = serviceOn(), on = prefs.getBoolean(Prefs.ON, true);
        findViewById(R.id.appInfo).setVisibility(granted ? View.GONE : View.VISIBLE);
        if (!granted) {
            s.setText("One switch to turn on");
            help.setText("Open Accessibility, tap Installed apps, choose Smooth Wheel and turn it on.\n\n"
                    + "If the switch is greyed out: open App info, tap ⋮ at the top right, choose “Allow restricted settings”, then try again.");
            btn.setText("Open Accessibility");
            btn.setOnClickListener(v -> startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)));
        } else {
            s.setText(on ? "Smooth Wheel is on" : "Paused");
            help.setText(on ? "Works in every app. Drags with the left button play when you let go."
                    : "The mouse is back to normal Android behaviour.");
            btn.setText(on ? "Pause" : "Resume");
            btn.setOnClickListener(v -> { prefs.edit().putBoolean(Prefs.ON, !on).apply(); showStatus(); });
        }
    }

    private void slider(int bar, int label, String key, int min, int max, int def, String fmt) {
        SeekBar s = findViewById(bar);
        TextView l = findViewById(label);
        IntConsumer show = v -> l.setText(String.format(fmt, v));
        s.setMin(min); s.setMax(max);
        s.setProgress(prefs.getInt(key, def));
        show.accept(s.getProgress());
        s.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar b, int v, boolean user) {
                show.accept(v);
                if (user) prefs.edit().putInt(key, v).apply();
            }
            @Override public void onStartTrackingTouch(SeekBar b) {}
            @Override public void onStopTrackingTouch(SeekBar b) {}
        });
    }

    private void toggle(int id, String key, boolean def) {
        Switch s = findViewById(id);
        s.setChecked(prefs.getBoolean(key, def));
        s.setOnCheckedChangeListener((v, on) -> prefs.edit().putBoolean(key, on).apply());
    }
}
