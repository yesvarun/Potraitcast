package portrait.cast;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.hardware.display.DisplayManager;
import android.media.projection.MediaProjectionManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.view.Display;
import android.view.View;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import rikka.shizuku.Shizuku;

public class MainActivity extends Activity {

    private static final int REQ_CAPTURE = 1;
    private static final int ID_FIT = 100, ID_FILL = 101, ID_STRETCH = 102;

    private SharedPreferences prefs;
    private TextView status, wireless;
    private Button wirelessButton;

    private static final String SHIZUKU = "moe.shizuku.privileged.api";
    private static final int REQ_SHIZUKU = 3;
    private enum Setup { INSTALL, OPEN, ALLOW, READY }

    private final Shizuku.OnBinderReceivedListener shizukuUp = () -> runOnUiThread(this::refreshStatus);
    private final Shizuku.OnBinderDeadListener shizukuDown = () -> runOnUiThread(this::refreshStatus);
    private final Shizuku.OnRequestPermissionResultListener shizukuAnswer =
            (req, result) -> runOnUiThread(this::refreshStatus);

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        prefs = getSharedPreferences(MirrorService.PREFS, MODE_PRIVATE);

        int pad = (int) (20 * getResources().getDisplayMetrics().density);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(pad, pad, pad, pad);

        TextView title = new TextView(this);
        title.setText("Portrait Cast");
        title.setTextSize(26);
        box.addView(title);

        TextView help = new TextView(this);
        help.setText("Turn the TV on its side, connect it with Smart View or the HDMI adaptor, "
                + "then press Start.");
        help.setPadding(0, pad / 2, 0, pad / 2);
        box.addView(help);

        status = new TextView(this);
        status.setPadding(0, 0, 0, pad);
        box.addView(status);

        TextView l1 = new TextView(this);
        l1.setText("Picture size");
        box.addView(l1);

        RadioGroup modes = new RadioGroup(this);
        modes.addView(radio(ID_FIT, "Fit - whole phone screen, thin bars at the sides"));
        modes.addView(radio(ID_FILL, "Fill - no bars, top and bottom cropped"));
        modes.addView(radio(ID_STRETCH, "Stretch - no bars, slightly wider picture"));
        modes.check(ID_FIT + prefs.getInt(MirrorService.KEY_MODE, 0));
        modes.setOnCheckedChangeListener((g, id) -> {
            prefs.edit().putInt(MirrorService.KEY_MODE, id - ID_FIT).apply();
            notifyService();
        });
        box.addView(modes);

        CheckBox flip = new CheckBox(this);
        flip.setText("Flip 180 degrees (tick if the picture is upside down)");
        flip.setChecked(prefs.getBoolean(MirrorService.KEY_FLIP, false));
        flip.setOnCheckedChangeListener((v, on) -> {
            prefs.edit().putBoolean(MirrorService.KEY_FLIP, on).apply();
            notifyService();
        });
        box.addView(flip);

        Button start = new Button(this);
        start.setText("Start");
        start.setOnClickListener(v -> start());
        box.addView(start);

        Button stop = new Button(this);
        stop.setText("Stop");
        stop.setOnClickListener(v -> {
            if (MirrorService.running) {
                startService(new Intent(this, MirrorService.class)
                        .setAction(MirrorService.ACTION_STOP));
            }
            status.postDelayed(this::refreshStatus, 500);
        });
        box.addView(stop);

        TextView l2 = new TextView(this);
        l2.setText("Smart View (wireless)");
        l2.setPadding(0, pad, 0, 0);
        box.addView(l2);
        wireless = new TextView(this);
        wireless.setPadding(0, pad / 4, 0, pad / 4);
        box.addView(wireless);
        wirelessButton = new Button(this);
        wirelessButton.setOnClickListener(v -> nextSetupStep());
        box.addView(wirelessButton);

        Shizuku.addBinderReceivedListenerSticky(shizukuUp);
        Shizuku.addBinderDeadListener(shizukuDown);
        Shizuku.addRequestPermissionResultListener(shizukuAnswer);

        ScrollView scroll = new ScrollView(this);
        scroll.addView(box);
        setContentView(scroll);

        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 2);
        }
    }

    @Override
    protected void onDestroy() {
        Shizuku.removeBinderReceivedListener(shizukuUp);
        Shizuku.removeBinderDeadListener(shizukuDown);
        Shizuku.removeRequestPermissionResultListener(shizukuAnswer);
        super.onDestroy();
    }

    // ---------- Smart View needs Shizuku ----------

    private Setup setup() {
        try {
            if (Shizuku.pingBinder()) {
                return Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
                        ? Setup.READY : Setup.ALLOW;
            }
        } catch (Throwable ignored) {
        }
        return getPackageManager().getLaunchIntentForPackage(SHIZUKU) == null
                ? Setup.INSTALL : Setup.OPEN;
    }

    private void nextSetupStep() {
        switch (setup()) {
            case INSTALL:
                try {
                    startActivity(new Intent(Intent.ACTION_VIEW,
                            Uri.parse("market://details?id=" + SHIZUKU)));
                } catch (Exception e) {
                    startActivity(new Intent(Intent.ACTION_VIEW,
                            Uri.parse("https://shizuku.rikka.app/download/")));
                }
                break;
            case OPEN:
                startActivity(getPackageManager().getLaunchIntentForPackage(SHIZUKU));
                break;
            case ALLOW:
                try {
                    Shizuku.requestPermission(REQ_SHIZUKU);
                } catch (Throwable e) {
                    Toast.makeText(this, "Open Shizuku and allow Portrait Cast there",
                            Toast.LENGTH_LONG).show();
                }
                break;
            default:
        }
    }

    /** True only when the TV is surely on a cable, where the normal screen capture is safe. */
    private boolean onCable(Display tv) {
        if (Build.VERSION.SDK_INT >= 31 && tv.getDeviceProductInfo() != null) return true;
        try {
            return (int) Display.class.getMethod("getType").invoke(tv) == 2;   // TYPE_EXTERNAL
        } catch (Throwable e) {
            return false;
        }
    }

    private RadioButton radio(int id, String text) {
        RadioButton r = new RadioButton(this);
        r.setId(id);
        r.setText(text);
        return r;
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshStatus();
    }

    private void refreshStatus() {
        DisplayManager dm = getSystemService(DisplayManager.class);
        Display d = MirrorService.findTv(dm);
        String error = MirrorService.lastError;
        status.setText((d != null ? "TV connected: " + d.getName() : "No TV detected yet")
                + "\n" + (MirrorService.running ? "Casting is ON" : "Casting is OFF")
                + (error != null && !MirrorService.running ? "\n" + error : ""));

        Setup step = setup();
        wirelessButton.setVisibility(step == Setup.READY ? View.GONE : View.VISIBLE);
        switch (step) {
            case INSTALL:
                wireless.setText("Step 1 of 3: install the free Shizuku app. Without it, "
                        + "Android closes Smart View when casting starts.");
                wirelessButton.setText("Install Shizuku");
                break;
            case OPEN:
                wireless.setText("Step 2 of 3: start Shizuku with \"Start via Wireless debugging\". "
                        + "Needed again after the phone restarts.");
                wirelessButton.setText("Open Shizuku");
                break;
            case ALLOW:
                wireless.setText("Step 3 of 3: allow Portrait Cast to use Shizuku.");
                wirelessButton.setText("Allow");
                break;
            default:
                wireless.setText("Ready. Connect Smart View, then press Start.");
        }
    }

    private void notifyService() {
        if (MirrorService.running) {
            startService(new Intent(this, MirrorService.class)
                    .setAction(MirrorService.ACTION_UPDATE));
        }
    }

    private void start() {
        if (!Settings.canDrawOverlays(this)) {
            Toast.makeText(this, "Allow \"Appear on top\" for Portrait Cast, then press Start again",
                    Toast.LENGTH_LONG).show();
            startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:" + getPackageName())));
            return;
        }
        if (MirrorService.running) {
            Toast.makeText(this, "Already casting", Toast.LENGTH_SHORT).show();
            return;
        }
        if (setup() == Setup.READY) {
            startForegroundService(new Intent(this, MirrorService.class)
                    .setAction(MirrorService.ACTION_START)
                    .putExtra(MirrorService.EXTRA_SHELL, true));
            status.postDelayed(this::refreshStatus, 800);
            status.postDelayed(this::refreshStatus, 3000);
            return;
        }
        Display tv = MirrorService.findTv(getSystemService(DisplayManager.class));
        if (tv != null && onCable(tv)) {
            capture();
            return;
        }
        new AlertDialog.Builder(this)
                .setTitle("Is the TV on Smart View?")
                .setMessage("Android closes Smart View when a normal screen capture starts. "
                        + "For Smart View, finish the Shizuku steps first. "
                        + "With the HDMI adaptor you can start now.")
                .setPositiveButton("Set up Smart View", (d, w) -> nextSetupStep())
                .setNegativeButton("HDMI - start now", (d, w) -> capture())
                .show();
    }

    private void capture() {
        MediaProjectionManager mpm = getSystemService(MediaProjectionManager.class);
        startActivityForResult(mpm.createScreenCaptureIntent(), REQ_CAPTURE);
    }

    @Override
    protected void onActivityResult(int req, int result, Intent data) {
        super.onActivityResult(req, result, data);
        if (req != REQ_CAPTURE) return;
        if (result != RESULT_OK || data == null) {
            Toast.makeText(this, "Screen capture was not allowed", Toast.LENGTH_SHORT).show();
            return;
        }
        startForegroundService(new Intent(this, MirrorService.class)
                .setAction(MirrorService.ACTION_START)
                .putExtra(MirrorService.EXTRA_CODE, result)
                .putExtra(MirrorService.EXTRA_DATA, data));
        status.postDelayed(this::refreshStatus, 800);
    }
}
