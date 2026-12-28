package com.yesvarun.ishara;

import android.app.SearchManager;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.graphics.Rect;
import android.media.AudioManager;
import android.net.Uri;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.KeyEvent;
import android.view.accessibility.AccessibilityNodeInfo;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Videos and music. A video player hides its buttons while it plays, so finding them step by step is slow and fails.
 * Here each wish is one action, and what really happened is checked before it is reported.
 */
final class Player {
    private static final Pattern PAUSE = Pattern.compile("(?i)^pause( video)?$"), PLAY = Pattern.compile("(?i)^(play|replay|resume)( video)?$"),
            INTO_FULL = Pattern.compile("(?i)^(enter )?full ?screen$"), OUT_OF_FULL = Pattern.compile("(?i)^(exit full ?screen|leave full ?screen)$"),
            NEXT = Pattern.compile("(?i)^next( video)?$"), PREVIOUS = Pattern.compile("(?i)^previous( video)?$"),
            CAPTIONS = Pattern.compile("(?i)^(captions|subtitles|closed captions|turn (on|off) captions|cc).*"),
            SKIP = Pattern.compile("(?i)^skip( ads?)?$"), LIKE = Pattern.compile("(?i)^like this video.*"),
            ANY = Pattern.compile("(?i)^((pause|play|replay)( video)?|(enter|exit) full ?screen|next video|previous video)$");

    private final IsharaService s;
    private final Hands hands;
    private final AudioManager am;
    private final List<String> found = new ArrayList<>();          // the titles last offered, in order

    Player(IsharaService service, Hands h) { s = service; hands = h; am = s.getSystemService(AudioManager.class); }

    /** Is any app playing a song or video right now? Ishara's own voice does not count. */
    boolean playing() {
        return Mouth.others(am, s.mouth());
    }

    private boolean waitPlaying(boolean want, int ms) {
        long end = SystemClock.uptimeMillis() + ms;
        while (playing() != want) { if (SystemClock.uptimeMillis() > end) return false; Hands.nap(80); }
        return true;
    }

    // ---- YouTube search ---------------------------------------------------------------------

    private static List<Screen.Item> videos(Screen sc) {
        List<Screen.Item> l = new ArrayList<>();
        for (Screen.Item it : sc.items) if (!it.plain && !it.editable && Times.isVideo(it.label)) l.add(it);
        return l;
    }

    Hands.Done youtube(String q, boolean choose, int pick) {
        if (pick > 0) {
            if (pick > found.size()) return new Hands.Done("There are only " + found.size() + " choices. Search again with choose.", hands.read());
            String want = found.get(pick - 1);
            Screen sc = hands.read();
            for (int i = 0; i < 7; i++) {                         // it may have been scrolled away: look up first, then down
                for (Screen.Item it : videos(sc)) if (it.label.equals(want)) return open(it);
                hands.swipeUp(i < 4 ? -0.5f : 0.9f);
                Hands.nap(450);
                sc = hands.read();
            }
            return new Hands.Done("That video is not on the page any more. Search for its title.", sc);
        }
        if (q.trim().isEmpty()) return new Hands.Done("Say what to look for.", null);
        try {
            s.startActivity(new Intent(Intent.ACTION_SEARCH).setPackage("com.google.android.youtube").putExtra(SearchManager.QUERY, q)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (ActivityNotFoundException | SecurityException e) {
            try { s.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse("https://www.youtube.com/results?search_query=" + Uri.encode(q))).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); }
            catch (ActivityNotFoundException | SecurityException x) { return new Hands.Done("YouTube is not on this phone.", null); }
        }
        // The page opens empty and fills in after a few seconds, sometimes with only an advertisement at the top.
        long start = SystemClock.uptimeMillis(), scrolled = 0;
        Screen sc = null;
        List<Screen.Item> l = new ArrayList<>();
        Hands.nap(700);
        while (SystemClock.uptimeMillis() - start < 12000) {
            sc = hands.read();
            if (sc.systemGate) return new Hands.Done("YouTube is asking for a permission first. The owner must answer it.", sc);
            l = videos(sc);
            boolean ad = sc.text().contains("Sponsored");
            if (!l.isEmpty()) break;
            if (ad && SystemClock.uptimeMillis() - Math.max(start + 1500, scrolled) > 1200) { hands.swipeUp(0.45f); scrolled = SystemClock.uptimeMillis(); }
            Hands.nap(200);
        }
        if (l.isEmpty()) return new Hands.Done(sc != null && sc.text().toLowerCase().contains("problem")
                ? "YouTube says there is a problem. Try again." : "YouTube has not shown any results yet. Use read_screen to look again.", sc);
        if (choose) {
            found.clear();
            for (Screen.Item it : l) if (!found.contains(it.label)) found.add(it.label);
            for (int i = 0; i < 4 && found.size() < 4; i++) {      // only one or two fit on a phone screen
                hands.swipeUp(0.5f);
                Hands.nap(500);
                sc = hands.read();
                for (Screen.Item it : videos(sc)) if (!found.contains(it.label) && found.size() < 5) found.add(it.label);
            }
            StringBuilder b = new StringBuilder("Found these. Offer them, then call play_youtube with pick:");
            for (int i = 0; i < found.size(); i++) b.append("\n").append(i + 1).append(". ").append(Times.brief(found.get(i)));
            return new Hands.Done(b.toString(), sc);
        }
        Screen.Item best = l.get(0);
        double top = -1;
        for (int i = 0; i < l.size(); i++) {
            double f = Times.fit(l.get(i).label, q) - i * 0.12;            // YouTube's own order counts too
            if (f > top) { top = f; best = l.get(i); }
        }
        return open(best);
    }

    private Hands.Done open(Screen.Item it) {
        String name = Times.brief(it.label);
        if (playing()) { key(KeyEvent.KEYCODE_MEDIA_PAUSE); waitPlaying(false, 800); }     // so the check below is about the new video
        if (!hands.press(it, false).startsWith("Tapped")) return new Hands.Done("The video did not open. Try another one.", hands.read());
        long end = SystemClock.uptimeMillis() + 9000;
        String state = "Opened " + name + ", but it has not started yet.";
        Hands.nap(500);
        while (SystemClock.uptimeMillis() < end) {
            Screen sc = hands.read();
            Screen.Item skip = label(sc, SKIP);
            if (skip != null) { hands.press(skip, false); Hands.nap(500); continue; }
            if (sc.text().contains("isn’t available") || sc.text().contains("isn't available") || sc.text().contains("Video unavailable"))
                return new Hands.Done("YouTube says this video is not available. Try the next one.", sc);
            if (playing()) {
                String real = Media.title(Media.of(s, "com.google.android.youtube"));                     // what is really playing, if Android tells
                if (!real.isEmpty()) name = real;
                state = (sc.text().contains("Sponsored ·") ? "An advertisement is playing first, then: " : "Playing now: ") + name;
                return new Hands.Done(state, sc);
            }
            Hands.nap(200);
        }
        return new Hands.Done(state, hands.read());
    }

    // ---- the player -------------------------------------------------------------------------

    Hands.Done video(String action, int seconds) {
        Hands.Done direct = direct(action, seconds);
        if (direct != null) return direct;
        Screen sc = hands.steady();
        boolean seen = sc.privateApp == null;
        switch (action) {
            case "play": return new Hands.Done(playPause(sc, true), null);
            case "pause": case "stop": return new Hands.Done(playPause(sc, false), null);
            case "next": case "previous": return next(sc, action.equals("next"));
        }
        if (!seen) return new Hands.Done("Not allowed here.", sc);
        switch (action) {
            case "forward": return jump(sc, Math.max(5, seconds > 0 ? seconds : 10));
            case "back": return jump(sc, -Math.max(5, seconds > 0 ? seconds : 10));
            case "seek_to": return seek(sc, Math.max(0, seconds));
            case "restart": return seek(sc, 0);
            case "skip_ad": {
                Screen.Item it = label(sc, SKIP);
                if (it != null) return new Hands.Done(hands.press(it, false).startsWith("Tapped") ? "Skipped the advertisement." : "Skipping did not work.", null);
                return new Hands.Done(sc.text().contains("Sponsored ·") ? "This advertisement cannot be skipped yet." : "No advertisement is showing.", sc);
            }
            case "fullscreen": case "exit_fullscreen": return full(sc, action.equals("fullscreen"));
            case "captions": return button(sc, CAPTIONS, "Switched the captions.", "There is no captions button here.");
            case "like": return button(sc, LIKE, "Liked it.", "There is no like button on the screen. Leave full screen first.");
        }
        return new Hands.Done("There is no such action.", sc);
    }

    /** Straight to the player, as the lock screen does. Null when that is not possible here. */
    private Hands.Done direct(String action, int seconds) {
        android.media.session.MediaController m = Media.now(s);
        if (m == null) return null;
        android.media.session.MediaController.TransportControls t = m.getTransportControls();
        long at = Media.at(m), all = Media.length(m);
        long by = Math.max(5, seconds > 0 ? seconds : 10) * 1000L;
        switch (action) {
            case "play": case "pause": case "stop": {
                boolean play = action.equals("play");
                if (Media.isPlaying(m) == play) return new Hands.Done(play ? "It is already playing: " + Media.title(m) : "Nothing is playing now.", null);
                if (play) t.play(); else t.pause();
                for (int i = 0; i < 20 && Media.isPlaying(m) != play; i++) Hands.nap(100);
                return Media.isPlaying(m) == play ? new Hands.Done(play ? "Playing. " + Media.title(m) : "Paused.", null) : null;
            }
            case "forward": case "back": case "seek_to": case "restart": {
                if (!Media.can(m, android.media.session.PlaybackState.ACTION_SEEK_TO) || at < 0) return null;
                long to = action.equals("restart") ? 0 : action.equals("seek_to") ? seconds * 1000L : action.equals("forward") ? at + by : at - by;
                to = Math.max(0, all > 0 ? Math.min(all - 1500, to) : to);
                t.seekTo(to);
                for (int i = 0; i < 20 && Math.abs(Media.at(m) - to) > 2500; i++) Hands.nap(100);
                if (Math.abs(Media.at(m) - to) > 4000) return null;
                String now = Times.clock((int) (to / 1000)) + (all > 0 ? " of " + Times.clock((int) (all / 1000)) : "") + ".";
                return new Hands.Done(action.equals("forward") || action.equals("back") ? "Jumped " + action + " " + by / 1000 + " seconds. Now at " + now : "Moved to " + now, null);
            }
            case "next": case "previous": {
                boolean next = action.equals("next");
                if (!Media.can(m, next ? android.media.session.PlaybackState.ACTION_SKIP_TO_NEXT : android.media.session.PlaybackState.ACTION_SKIP_TO_PREVIOUS)) return null;
                String was = Media.title(m);
                if (next) t.skipToNext(); else t.skipToPrevious();
                for (int i = 0; i < 40 && Media.title(Media.now(s)).equals(was); i++) Hands.nap(100);
                String is = Media.title(Media.now(s));
                return is.equals(was) ? null : new Hands.Done((next ? "Next: " : "Back to: ") + is, null);
            }
        }
        return null;
    }

    /** Songs: asks YouTube Music to play it, without touching the screen. */
    Hands.Done music(String q) {
        if (q.trim().isEmpty()) return new Hands.Done("Say what to play.", null);
        final String app = "com.google.android.apps.youtube.music";
        boolean exact = Media.allowed(s);
        String was = Media.title(Media.of(s, app));
        if (playing()) { key(KeyEvent.KEYCODE_MEDIA_PAUSE); waitPlaying(false, 800); }
        try {
            s.startActivity(new Intent(android.provider.MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH).setPackage("com.google.android.apps.youtube.music")
                    .putExtra(android.provider.MediaStore.EXTRA_MEDIA_FOCUS, "vnd.android.cursor.item/*").putExtra(SearchManager.QUERY, q).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (ActivityNotFoundException | SecurityException e) { return youtube(q, false, 0); }
        long end = SystemClock.uptimeMillis() + 10000;
        while (SystemClock.uptimeMillis() < end && !s.stopped()) {
            android.media.session.MediaController it = Media.of(s, app);
            if (exact && it != null && Media.isPlaying(it)) {              // only YouTube Music itself counts, not another player
                String is = "";
                for (int i = 0; i < 15; i++) { is = Media.title(Media.of(s, app)); if (!is.isEmpty() && !is.equals(was)) break; Hands.nap(200); }
                return new Hands.Done("Playing now in YouTube Music: " + (is.isEmpty() ? q : is), null);
            }
            if (!exact && playing()) return new Hands.Done("Something started playing after asking YouTube Music for " + q + ". Look at the screen before saying which song it is.", hands.read());
            Hands.nap(200);
        }
        return new Hands.Done("YouTube Music opened but did not start it. Use play_youtube instead.", hands.read());
    }

    private void key(int k) {
        am.dispatchMediaKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, k));
        am.dispatchMediaKeyEvent(new KeyEvent(KeyEvent.ACTION_UP, k));
    }

    private String playPause(Screen sc, boolean play) {
        if (playing() == play) return play ? "It is already playing." : "Nothing is playing now.";
        key(play ? KeyEvent.KEYCODE_MEDIA_PLAY : KeyEvent.KEYCODE_MEDIA_PAUSE);
        if (waitPlaying(play, 1300)) return play ? "Playing." : "Paused.";
        if (sc.privateApp != null) return "The player did not react.";
        if (!control(sc, play ? PLAY : PAUSE) && !play && frame(sc) != null) { Rect r = frame(sc); hands.taps(r.centerX(), r.centerY(), 1); }
        return waitPlaying(play, 1500) ? play ? "Playing." : "Paused." : "The player did not react.";
    }

    private Hands.Done next(Screen sc, boolean next) {
        if (sc.privateApp == null) {
            boolean shorts = false;
            for (Screen.Item i : sc.items) if (i.viewId != null && i.viewId.contains("reel")) shorts = true;
            if (shorts) { if (next) hands.swipeUp(0.6f); else hands.swipeUp(-0.6f); Hands.nap(700); return new Hands.Done(next ? "Next one." : "Previous one.", hands.read()); }
            Screen now = frame(sc) == null ? sc : reveal(sc);
            Screen.Item it = label(now, next ? NEXT : PREVIOUS);
            if (it != null && it.node.isEnabled() && hands.press(it, false).startsWith("Tapped")) { Hands.nap(1500); return new Hands.Done(next ? "Went to the next video." : "Went back one video.", hands.read()); }
        }
        key(next ? KeyEvent.KEYCODE_MEDIA_NEXT : KeyEvent.KEYCODE_MEDIA_PREVIOUS);
        Hands.nap(1200);
        return new Hands.Done("Asked the player for the " + (next ? "next" : "previous") + " one.", hands.read());
    }

    /** Double taps on the side of the picture, ten seconds each, as a finger would. Long jumps use the time line. */
    private Hands.Done jump(Screen sc, int by) {
        Rect r = frame(sc);
        if (r == null) return new Hands.Done("There is no video on the screen.", sc);
        int[] t = time(sc);
        if (Math.abs(by) > 60 && (t != null || time(reveal(sc)) != null)) {
            int[] now = t != null ? t : time(hands.read());
            if (now != null) return seek(hands.read(), Math.max(0, now[0] + by));
        }
        int steps = Math.max(1, Math.min(18, Math.round(Math.abs(by) / 10f)));
        boolean ok = hands.taps(r.left + r.width() * (by > 0 ? 84 : 16) / 100, r.top + r.height() * 45 / 100, steps + 1);
        Hands.nap(500);
        int[] after = time(hands.read());
        return new Hands.Done(!ok ? "The jump did not work." : "Jumped " + (by > 0 ? "forward " : "back ") + steps * 10 + " seconds."
                + (after == null ? "" : " Now at " + Times.clock(after[0]) + " of " + Times.clock(after[1]) + "."), null);
    }

    private Hands.Done seek(Screen sc, int to) {
        if (frame(sc) == null) return new Hands.Done("There is no video on the screen.", sc);
        Screen now = reveal(sc);
        Screen.Item bar = bar(now);
        int[] t = bar == null ? null : Times.progress(bar.label);
        if (t == null) return new Hands.Done("The time line cannot be found. Use forward or back.", now);
        double part = Math.min(0.995, to / (double) t[1]);
        AccessibilityNodeInfo n = bar.node;
        AccessibilityNodeInfo.RangeInfo range = n.getRangeInfo();
        boolean ok = false;
        if (range != null && range.getMax() > range.getMin()) {
            Bundle b = new Bundle();
            b.putFloat(AccessibilityNodeInfo.ACTION_ARGUMENT_PROGRESS_VALUE, (float) (range.getMin() + part * (range.getMax() - range.getMin())));
            ok = n.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SET_PROGRESS.getId(), b);
        }
        if (!ok) ok = hands.taps(bar.at.left + (int) (bar.at.width() * Math.max(0.004, part)), bar.at.centerY(), 1);
        Hands.nap(700);
        int[] a = time(hands.read());
        return new Hands.Done(ok ? "Moved to " + Times.clock(a == null ? Math.min(to, t[1]) : a[0]) + " of " + Times.clock(t[1]) + "." : "Moving did not work.", null);
    }

    private Hands.Done full(Screen sc, boolean on) {
        Screen now = reveal(sc);
        Screen.Item in = label(now, INTO_FULL), out = label(now, OUT_OF_FULL);
        if (on && in == null && out != null) return new Hands.Done("It is already full screen.", null);
        if (!on && out == null && in != null) return new Hands.Done("It is not full screen.", null);
        boolean ok = control(now, on ? INTO_FULL : OUT_OF_FULL);
        if (!ok && !on) ok = s.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK);
        Hands.nap(900);
        return new Hands.Done(ok ? on ? "Full screen now." : "Left full screen." : "There is no full screen button here.", ok ? null : now);
    }

    private Hands.Done button(Screen sc, Pattern p, String done, String missing) {
        return control(sc, p) ? new Hands.Done(done, null) : new Hands.Done(missing, hands.read());
    }

    /** Presses one of the player's own buttons. They vanish after a few seconds, so it brings them back and tries again. */
    private boolean control(Screen sc, Pattern p) {
        for (int i = 0; i < 3; i++) {
            Screen now = label(sc, p) != null ? sc : reveal(sc);
            Screen.Item it = label(now, p);
            if (it != null && hands.press(it, false).startsWith("Tapped")) return true;
            Hands.nap(200);
            sc = hands.read();
        }
        return false;
    }

    /** Brings the player's hidden buttons up with one tap on the picture. */
    private Screen reveal(Screen sc) {
        if (label(sc, ANY) != null && !small(sc)) return sc;
        Rect r = frame(sc);
        if (r == null) return sc;
        hands.taps(r.centerX(), r.top + r.height() * 30 / 100, 1);
        Screen now = sc;
        for (int i = 0; i < 12; i++) { Hands.nap(130); now = hands.read(); if (label(now, ANY) != null) break; }
        return now;
    }

    private static Screen.Item label(Screen sc, Pattern p) {
        Screen.Item plain = null;
        for (Screen.Item it : sc.items) {
            if (!p.matcher(it.label).matches()) continue;
            if (!it.plain) return it;
            plain = it;
        }
        return plain;
    }

    private static Screen.Item bar(Screen sc) {
        Screen.Item best = null;
        for (Screen.Item it : sc.items) if (Times.progress(it.label) != null && (best == null || it.node.getRangeInfo() != null)) best = it;
        return best;
    }

    private static int[] time(Screen sc) { Screen.Item b = bar(sc); return b == null ? null : Times.progress(b.label); }

    /** The small player at the bottom of YouTube, not the real one. */
    private static boolean small(Screen sc) {
        for (Screen.Item it : sc.items) if (it.viewId != null && it.viewId.endsWith("/floaty_play_pause_button")) return true;
        return false;
    }

    /** Where the picture is. In other apps a full, sideways screen is taken as the picture. */
    private static Rect frame(Screen sc) {
        if (sc.privateApp != null) return null;
        Rect big = null;
        for (Screen.Item it : sc.items)
            if (it.viewId != null && it.viewId.endsWith("/watch_player") || it.label.equalsIgnoreCase("Video player"))
                if (big == null || it.at.width() * it.at.height() > big.width() * big.height()) big = it.at;
        if (big != null) return big;
        return sc.bounds.width() > sc.bounds.height() ? sc.bounds : null;
    }

    /** One line about the video for the model, or nothing. */
    String note(Screen sc) {
        int[] t = sc.privateApp != null ? null : time(sc);
        if (t == null) return "";
        return "(Video " + (playing() ? "playing" : "paused") + " at " + Times.clock(t[0]) + " of " + Times.clock(t[1]) + ")\n";
    }
}
