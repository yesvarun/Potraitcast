package com.yesvarun.smoothwheel;

import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;

/** Quick Settings tile: pause or resume without opening the app. */
public class PauseTile extends TileService {
    @Override public void onStartListening() { show(); }

    @Override public void onClick() {
        boolean on = Prefs.get(this).getBoolean(Prefs.ON, true);
        Prefs.get(this).edit().putBoolean(Prefs.ON, !on).apply();
        show();
    }

    private void show() {
        Tile t = getQsTile();
        if (t == null) return;
        t.setState(Prefs.get(this).getBoolean(Prefs.ON, true) ? Tile.STATE_ACTIVE : Tile.STATE_INACTIVE);
        t.updateTile();
    }
}
