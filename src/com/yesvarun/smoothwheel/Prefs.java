package com.yesvarun.smoothwheel;

import android.content.Context;
import android.content.SharedPreferences;

/** Saved settings, shared by the screen, the tile and the service. */
final class Prefs {
    static final String ON = "on", DIST = "dist", BOOST = "boost", REVERSE = "reverse", RIGHT_BACK = "rightBack";
    static final int DIST_MIN = 60, DIST_MAX = 320, DIST_DEF = 130;      // dp per wheel click
    static final int BOOST_MIN = 100, BOOST_MAX = 300, BOOST_DEF = 160;  // percent

    static SharedPreferences get(Context c) { return c.getSharedPreferences("wheel", Context.MODE_PRIVATE); }
    private Prefs() {}
}
