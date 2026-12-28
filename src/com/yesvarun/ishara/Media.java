package com.yesvarun.ishara;

import android.content.ComponentName;
import android.content.Context;
import android.media.MediaMetadata;
import android.media.session.MediaController;
import android.media.session.MediaSessionManager;
import android.media.session.PlaybackState;
import android.os.SystemClock;

/** The player that is in use, controlled directly like the lock screen does, instead of by hunting for buttons. */
final class Media {
    private Media() {}

    static boolean allowed(Context c) {
        try { c.getSystemService(MediaSessionManager.class).getActiveSessions(new ComponentName(c, MediaAccess.class)); return true; }
        catch (SecurityException e) { return false; }
    }

    /** The player of one app only. */
    static MediaController of(Context c, String pkg) {
        try {
            for (MediaController m : c.getSystemService(MediaSessionManager.class).getActiveSessions(new ComponentName(c, MediaAccess.class))) if (m.getPackageName().equals(pkg)) return m;
        } catch (SecurityException ignored) {}
        return null;
    }

    static MediaController now(Context c) {
        try {
            MediaController first = null;
            for (MediaController m : c.getSystemService(MediaSessionManager.class).getActiveSessions(new ComponentName(c, MediaAccess.class))) {
                if (m.getPlaybackState() == null) continue;
                if (isPlaying(m)) return m;
                if (first == null) first = m;
            }
            return first;
        } catch (SecurityException e) { return null; }
    }

    static boolean isPlaying(MediaController m) {
        PlaybackState p = m.getPlaybackState();
        return p != null && (p.getState() == PlaybackState.STATE_PLAYING || p.getState() == PlaybackState.STATE_BUFFERING);
    }
    static boolean can(MediaController m, long action) { PlaybackState p = m.getPlaybackState(); return p != null && (p.getActions() & action) != 0; }

    /** Where it is now, in ms. */
    static long at(MediaController m) {
        PlaybackState p = m.getPlaybackState();
        if (p == null) return -1;
        return p.getState() == PlaybackState.STATE_PLAYING ? p.getPosition() + (long) ((SystemClock.elapsedRealtime() - p.getLastPositionUpdateTime()) * p.getPlaybackSpeed()) : p.getPosition();
    }
    static long length(MediaController m) { MediaMetadata d = m.getMetadata(); return d == null ? 0 : d.getLong(MediaMetadata.METADATA_KEY_DURATION); }

    static String title(MediaController m) {
        MediaMetadata d = m == null ? null : m.getMetadata();
        if (d == null) return "";
        String t = Screen.str(d.getString(MediaMetadata.METADATA_KEY_TITLE)), a = Screen.str(d.getString(MediaMetadata.METADATA_KEY_ARTIST));
        return t.isEmpty() ? "" : "“" + Screen.cut(t, 90) + "”" + (a.isEmpty() ? "" : " by " + Screen.cut(a, 40));
    }
}
