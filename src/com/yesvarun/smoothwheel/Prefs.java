package com.yesvarun.smoothwheel;

import android.content.Context;
import android.content.SharedPreferences;

/** Saved settings, shared by the screen, the tile and the service. */
final class Prefs {
    static final String ON = "on", DIST = "dist", BOOST = "boost", REVERSE = "reverse", RIGHT_BACK = "rightBack",
            LINES = "lines", SPEED = "speed", FLICK = "flick";
    static final int LINES_MIN = 1, LINES_MAX = 12, LINES_DEF = 3, LINE_DP = 20;
    /** Slow-slide speeds, dp per second, for speed 1 to 10. */
    static final int[] SPEEDS = {30, 50, 80, 110, 150, 200, 270, 360, 480, 640};
    static final int SPEED_DEF = 3;
    static final int DIST_MIN = 60, DIST_MAX = 320, DIST_DEF = 130;      // dp per wheel click
    static final int BOOST_MIN = 100, BOOST_MAX = 300, BOOST_DEF = 140;  // percent

    static SharedPreferences get(Context c) { return c.getSharedPreferences("wheel", Context.MODE_PRIVATE); }
    private Prefs() {}
}
