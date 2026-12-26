package com.yesvarun.ishara;

import android.app.PendingIntent;
import android.content.Intent;
import android.os.Build;
import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;

/** Quick Settings tile: starts listening, or opens setup if Ishara is off. */
public final class TalkTile extends TileService {
    @Override public void onStartListening() {
        Tile t = getQsTile();
        if (t == null) return;
        IsharaService s = IsharaService.live;
        t.setState(s != null && s.isTalking() ? Tile.STATE_ACTIVE : Tile.STATE_INACTIVE);
        t.updateTile();
    }

    @Override public void onClick() {
        IsharaService s = IsharaService.live;
        if (s != null) {
            if (Build.VERSION.SDK_INT >= 31) s.performGlobalAction(IsharaService.GLOBAL_ACTION_DISMISS_NOTIFICATION_SHADE);
            s.toggle();
            return;
        }
        Intent i = new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        if (Build.VERSION.SDK_INT >= 34) startActivityAndCollapse(PendingIntent.getActivity(this, 0, i, PendingIntent.FLAG_IMMUTABLE));
        else startActivityAndCollapse(i);
    }
}
