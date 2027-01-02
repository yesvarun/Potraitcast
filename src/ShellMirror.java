package portrait.cast;

import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.view.Surface;

import java.lang.reflect.InvocationTargetException;

/** Started by Shizuku with the rights of a USB-debugging shell. Mirrors the phone screen into a surface. */
public class ShellMirror extends IMirror.Stub {

    private VirtualDisplay display;

    @Override
    public synchronized String start(int w, int h, Surface s) {
        try {
            if (display != null) {
                display.resize(w, h, 160);
                display.setSurface(s);
                return null;
            }
            display = (VirtualDisplay) DisplayManager.class
                    .getMethod("createVirtualDisplay",
                            String.class, int.class, int.class, int.class, Surface.class)
                    .invoke(null, MirrorService.OWN_DISPLAY, w, h, 0, s);
            return display == null ? "the phone refused to mirror" : null;
        } catch (InvocationTargetException e) {
            return String.valueOf(e.getCause());
        } catch (Throwable e) {
            return e.toString();
        }
    }

    @Override
    public synchronized void resize(int w, int h) {
        if (display != null) display.resize(w, h, 160);
    }

    @Override
    public synchronized void clearSurface() {
        if (display != null) display.setSurface(null);
    }

    @Override
    public void destroy() {
        synchronized (this) {
            if (display != null) display.release();
            display = null;
        }
        System.exit(0);
    }
}
