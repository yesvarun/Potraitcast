package portrait.cast;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Presentation;
import android.app.Service;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.SharedPreferences;
import android.content.pm.ServiceInfo;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.PixelFormat;
import android.graphics.Point;
import android.graphics.SurfaceTexture;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.media.projection.MediaProjection;
import android.media.projection.MediaProjectionManager;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.RemoteException;
import android.view.Display;
import android.view.Surface;
import android.view.TextureView;
import android.view.View;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.Toast;

import rikka.shizuku.Shizuku;

/**
 * Captures the phone screen and draws it, turned 90 degrees and scaled,
 * on the TV (HDMI adaptor or Smart View). A TV standing on its side then shows an upright,
 * full-height phone screen instead of a small picture with huge black bars.
 *
 * Two ways to capture. Android ends a wireless display the moment any app starts a
 * screen capture (MediaProjection), so Smart View needs the Shizuku way (ShellMirror).
 */
public class MirrorService extends Service
        implements DisplayManager.DisplayListener, TextureView.SurfaceTextureListener {

    static final String PREFS = "settings";
    static final String KEY_MODE = "mode";   // 0 fit, 1 fill, 2 stretch
    static final String KEY_FLIP = "flip";
    static final String ACTION_START = "portrait.cast.START";
    static final String ACTION_STOP = "portrait.cast.STOP";
    static final String ACTION_UPDATE = "portrait.cast.UPDATE";
    static final String EXTRA_CODE = "code";
    static final String EXTRA_DATA = "data";
    static final String EXTRA_SHELL = "shell";
    static final String OWN_DISPLAY = "PortraitCast";
    private static final String CHANNEL = "cast";

    static volatile boolean running;
    static volatile String lastError;

    private final Handler main = new Handler(Looper.getMainLooper());
    private SharedPreferences prefs;
    private DisplayManager dm;
    private MediaProjection projection;
    private VirtualDisplay virtualDisplay;
    private boolean shellMode;
    private IMirror shell;
    private Surface surface;
    private Display tv;
    private WindowManager tvWm;
    private View tvRoot;
    private Presentation tvScreen;
    private TextureView texture;
    private int capW, capH;
    private boolean closing;

    private final MediaProjection.Callback projectionCallback = new MediaProjection.Callback() {
        @Override
        public void onStop() {
            shutdown();
        }
    };

    private final ServiceConnection shellConnection = new ServiceConnection() {
        @Override
        public void onServiceConnected(ComponentName name, IBinder binder) {
            if (closing || binder == null || !binder.pingBinder()) return;
            shell = IMirror.Stub.asInterface(binder);
            attachToTv();
        }

        @Override
        public void onServiceDisconnected(ComponentName name) {
            shell = null;
            if (!closing) fail("Shizuku stopped. Start it again, then press Start");
        }
    };

    /** The TV, never our own mirror display, which Android also lists as a presentation display. */
    static Display findTv(DisplayManager dm) {
        for (Display d : dm.getDisplays(DisplayManager.DISPLAY_CATEGORY_PRESENTATION)) {
            if (!OWN_DISPLAY.equals(d.getName())) return d;
        }
        return null;
    }

    private Shizuku.UserServiceArgs shellArgs() {
        return new Shizuku.UserServiceArgs(new ComponentName(this, ShellMirror.class))
                .daemon(false).processNameSuffix("mirror").debuggable(false).version(1);
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public void onCreate() {
        super.onCreate();
        prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        dm = getSystemService(DisplayManager.class);
    }

    @Override
    @SuppressWarnings("deprecation")
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent == null ? null : intent.getAction();

        if (ACTION_UPDATE.equals(action)) {
            applyTransform();
            return START_NOT_STICKY;
        }
        if (!ACTION_START.equals(action)) {
            shutdown();
            return START_NOT_STICKY;
        }

        lastError = null;
        if (intent.getBooleanExtra(EXTRA_SHELL, false)) {
            startForeground(1, buildNotification("Starting"), Build.VERSION.SDK_INT >= 34
                    ? ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE : 0);
            if (running) return START_NOT_STICKY;
            shellMode = true;
            running = true;
            dm.registerDisplayListener(this, main);
            try {
                Shizuku.bindUserService(shellArgs(), shellConnection);
            } catch (Throwable e) {
                fail("Shizuku did not start the mirror: " + e.getMessage());
                return START_NOT_STICKY;
            }
            main.postDelayed(() -> {
                if (shell == null) fail("Shizuku did not answer. Open Shizuku and start it again");
            }, 15000);
            return START_NOT_STICKY;
        }

        startForeground(1, buildNotification("Starting"),
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION);
        if (projection != null) return START_NOT_STICKY;

        Intent data = intent.getParcelableExtra(EXTRA_DATA);
        int code = intent.getIntExtra(EXTRA_CODE, 0);
        try {
            projection = getSystemService(MediaProjectionManager.class)
                    .getMediaProjection(code, data);
        } catch (Exception e) {
            projection = null;
        }
        if (projection == null) {
            shutdown();
            return START_NOT_STICKY;
        }
        projection.registerCallback(projectionCallback, main);
        dm.registerDisplayListener(this, main);
        running = true;
        attachToTv();
        return START_NOT_STICKY;
    }

    // ---------- TV window ----------

    private void attachToTv() {
        if (closing || !canCapture() || tvRoot != null) return;
        tv = findTv(dm);
        if (tv == null) {
            notifyText("Waiting for TV - connect Smart View or the HDMI adaptor");
            return;
        }
        try {
            Context wc = createDisplayContext(tv).createWindowContext(
                    WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, null);
            tvWm = wc.getSystemService(WindowManager.class);

            texture = new TextureView(wc);
            texture.setSurfaceTextureListener(this);
            FrameLayout root = new FrameLayout(wc);
            root.setBackgroundColor(Color.BLACK);
            root.addView(texture, new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT));

            WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                    WindowManager.LayoutParams.MATCH_PARENT,
                    WindowManager.LayoutParams.MATCH_PARENT,
                    WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                            | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                            | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                            | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
                            | WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED
                            | WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON,
                    PixelFormat.OPAQUE);
            lp.layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
            if (!showOnTv(root)) tvWm.addView(root, lp);
            tvRoot = root;
            notifyText("Casting to " + tv.getName());
        } catch (Exception e) {
            tvRoot = null;
            texture = null;
            tv = null;
            notifyText("Could not open TV window: " + e.getMessage());
        }
    }

    /** Preferred: a window Android never hides. "Appear on top" windows vanish while Settings is open. */
    private boolean showOnTv(View root) {
        try {
            Presentation p = new Presentation(this, tv, android.R.style.Theme_Black_NoTitleBar_Fullscreen);
            p.getWindow().addFlags(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                    | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                    | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                    | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
                    | WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            p.getWindow().getAttributes().layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
            p.setContentView(root);
            p.show();
            tvScreen = p;
            return true;
        } catch (Exception e) {
            android.util.Log.w("PortraitCast", "using the on-top window instead", e);
            if (root.getParent() instanceof android.view.ViewGroup) {
                ((android.view.ViewGroup) root.getParent()).removeView(root);
            }
            return false;
        }
    }

    private void detachFromTv() {
        clearOutput();
        if (tvRoot != null) {
            try {
                if (tvScreen != null) tvScreen.dismiss();
                else tvWm.removeViewImmediate(tvRoot);
            } catch (Exception ignored) {
            }
        }
        if (surface != null) {
            surface.release();
            surface = null;
        }
        tvScreen = null;
        tvRoot = null;
        texture = null;
        tv = null;
        tvWm = null;
    }

    // ---------- capture ----------

    private boolean canCapture() {
        return shellMode ? shell != null : projection != null;
    }

    private void clearOutput() {
        if (virtualDisplay != null) virtualDisplay.setSurface(null);
        if (shell != null) {
            try {
                shell.clearSurface();
            } catch (RemoteException ignored) {
            }
        }
    }

    @SuppressWarnings("deprecation")
    private boolean measurePhone() {
        Point p = new Point();
        dm.getDisplay(Display.DEFAULT_DISPLAY).getRealSize(p);
        // 1080 px on the short side is all a Full HD TV can show
        float s = Math.min(1f, 1080f / Math.min(p.x, p.y));
        int w = Math.round(p.x * s) & ~1;
        int h = Math.round(p.y * s) & ~1;
        boolean changed = w != capW || h != capH;
        capW = w;
        capH = h;
        return changed;
    }

    @Override
    public void onSurfaceTextureAvailable(SurfaceTexture st, int width, int height) {
        if (closing || !canCapture()) return;
        measurePhone();
        st.setDefaultBufferSize(capW, capH);
        surface = new Surface(st);
        int dpi = getResources().getDisplayMetrics().densityDpi;
        if (shellMode) {
            String error;
            try {
                error = shell.start(capW, capH, surface);
            } catch (RemoteException e) {
                error = e.toString();
            }
            if (error != null) {
                fail("Could not mirror: " + error);
                return;
            }
            applyTransform();
            return;
        }
        try {
            if (virtualDisplay == null) {
                virtualDisplay = projection.createVirtualDisplay("PortraitCast",
                        capW, capH, dpi,
                        DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                        surface, null, main);
            } else {
                virtualDisplay.resize(capW, capH, dpi);
                virtualDisplay.setSurface(surface);
            }
        } catch (Exception e) {
            shutdown();
            return;
        }
        applyTransform();
    }

    @Override
    public void onSurfaceTextureSizeChanged(SurfaceTexture st, int width, int height) {
        st.setDefaultBufferSize(capW, capH);
        applyTransform();
    }

    @Override
    public boolean onSurfaceTextureDestroyed(SurfaceTexture st) {
        clearOutput();
        if (surface != null) {
            surface.release();
            surface = null;
        }
        return true;
    }

    @Override
    public void onSurfaceTextureUpdated(SurfaceTexture st) {
    }

    /** Turns the picture 90 degrees and scales it to the sideways TV. */
    private void applyTransform() {
        if (texture == null || capW == 0 || capH == 0) return;
        float w = texture.getWidth(), h = texture.getHeight();
        if (w == 0 || h == 0) return;

        int mode = prefs.getInt(KEY_MODE, 0);
        boolean phonePortrait = capH > capW;
        // Size of the picture on the TV panel after turning it
        float onTvW, onTvH;
        if (mode == 2 && phonePortrait) {
            onTvW = w;
            onTvH = h;
        } else {
            float fit = Math.min(w / capH, h / capW);
            float fill = Math.max(w / capH, h / capW);
            float s = (mode == 1 && phonePortrait) ? fill : fit;
            onTvW = capH * s;
            onTvH = capW * s;
        }
        Matrix m = new Matrix();
        m.setScale(onTvH / w, onTvW / h, w / 2f, h / 2f);
        m.postRotate(prefs.getBoolean(KEY_FLIP, false) ? -90 : 90, w / 2f, h / 2f);
        texture.setTransform(m);
        texture.invalidate();
    }

    // ---------- display changes ----------

    @Override
    public void onDisplayAdded(int id) {
        attachToTv();
    }

    @Override
    public void onDisplayRemoved(int id) {
        if (tv != null && tv.getDisplayId() == id) {
            detachFromTv();
            notifyText("TV disconnected - waiting");
        }
    }

    @Override
    public void onDisplayChanged(int id) {
        if (id == Display.DEFAULT_DISPLAY) {
            // phone was rotated or its resolution changed
            if (measurePhone() && texture != null) {
                SurfaceTexture st = texture.getSurfaceTexture();
                if (st != null) st.setDefaultBufferSize(capW, capH);
                if (virtualDisplay != null) {
                    virtualDisplay.resize(capW, capH,
                            getResources().getDisplayMetrics().densityDpi);
                }
                if (shell != null) {
                    try {
                        shell.resize(capW, capH);
                    } catch (RemoteException ignored) {
                    }
                }
            }
            applyTransform();
        } else if (tv == null) {
            attachToTv();
        } else if (tv.getDisplayId() == id) {
            applyTransform();
        }
    }

    // ---------- lifecycle ----------

    private void fail(String why) {
        if (closing) return;
        lastError = why;
        Toast.makeText(this, why, Toast.LENGTH_LONG).show();
        shutdown();
    }

    private void shutdown() {
        if (closing) return;
        closing = true;
        running = false;
        try {
            dm.unregisterDisplayListener(this);
        } catch (Exception ignored) {
        }
        detachFromTv();
        if (shellMode) {
            try {
                Shizuku.unbindUserService(shellArgs(), shellConnection, true);
            } catch (Throwable ignored) {
            }
            shell = null;
        }
        if (virtualDisplay != null) {
            virtualDisplay.release();
            virtualDisplay = null;
        }
        if (projection != null) {
            try {
                projection.unregisterCallback(projectionCallback);
                projection.stop();
            } catch (Exception ignored) {
            }
            projection = null;
        }
        stopForeground(STOP_FOREGROUND_REMOVE);
        stopSelf();
    }

    @Override
    public void onDestroy() {
        shutdown();
        super.onDestroy();
    }

    private Notification buildNotification(String text) {
        NotificationManager nm = getSystemService(NotificationManager.class);
        if (nm.getNotificationChannel(CHANNEL) == null) {
            nm.createNotificationChannel(new NotificationChannel(
                    CHANNEL, "Casting", NotificationManager.IMPORTANCE_LOW));
        }
        PendingIntent open = PendingIntent.getActivity(this, 0,
                new Intent(this, MainActivity.class), PendingIntent.FLAG_IMMUTABLE);
        PendingIntent stop = PendingIntent.getService(this, 1,
                new Intent(this, MirrorService.class).setAction(ACTION_STOP),
                PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Builder(this, CHANNEL)
                .setSmallIcon(android.R.drawable.ic_menu_rotate)
                .setContentTitle("Portrait Cast")
                .setContentText(text)
                .setContentIntent(open)
                .setOngoing(true)
                .addAction(new Notification.Action.Builder(null, "Stop", stop).build())
                .build();
    }

    private void notifyText(String text) {
        if (closing) return;
        getSystemService(NotificationManager.class).notify(1, buildNotification(text));
    }
}
