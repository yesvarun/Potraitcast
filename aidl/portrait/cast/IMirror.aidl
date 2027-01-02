package portrait.cast;

import android.view.Surface;

/** Runs in Shizuku's process, which may mirror the screen without the "screen capture" that ends Smart View. */
interface IMirror {
    void destroy() = 16777114;                       // number fixed by Shizuku
    String start(int w, int h, in Surface s) = 1;    // null when it worked, otherwise the reason
    void resize(int w, int h) = 2;
    void clearSurface() = 3;
}
