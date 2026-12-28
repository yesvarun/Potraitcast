package com.yesvarun.ishara;

import android.app.Activity;
import android.content.pm.ActivityInfo;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioTrack;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.MotionEvent;
import android.view.View;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.SeekBar;

/** Behaves like YouTube's player for the automatic tests: hidden buttons, double tap to jump, takes the sound over. */
public final class PlayerActivity extends Activity {
    private static final int TOTAL = 600;
    private final Handler h = new Handler(Looper.getMainLooper());
    private FrameLayout frame;
    private LinearLayout controls;
    private Button pause, full;
    private SeekBar bar;
    private MediaSession session;
    private volatile AudioTrack track;
    private int pos = 5, taps;
    private boolean playing;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setFitsSystemWindows(true);
        frame = new FrameLayout(this);
        frame.setId(R.id.watch_player);
        frame.setBackgroundColor(0xFF203040);
        frame.setContentDescription("Video player");
        controls = new LinearLayout(this);
        controls.setOrientation(LinearLayout.VERTICAL);
        controls.setVisibility(View.GONE);
        LinearLayout row = new LinearLayout(this);
        pause = new Button(this); full = new Button(this);
        pause.setOnClickListener(v -> play(!playing));
        full.setOnClickListener(v -> { boolean in = full.getContentDescription().toString().startsWith("Enter");
            setRequestedOrientation(in ? ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE : ActivityInfo.SCREEN_ORIENTATION_PORTRAIT);
            full.setContentDescription(in ? "Exit fullscreen" : "Enter fullscreen"); Log.i("IsharaTest", "FULL " + in); });
        full.setContentDescription("Enter fullscreen");
        row.addView(pause); row.addView(full);
        bar = new SeekBar(this);
        bar.setMax(TOTAL);
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar s, int p, boolean user) { if (user) { pos = p; show(); } }
            @Override public void onStartTrackingTouch(SeekBar s) {}
            @Override public void onStopTrackingTouch(SeekBar s) {}
        });
        controls.addView(row); controls.addView(bar);
        frame.addView(controls, new FrameLayout.LayoutParams(-1, -2, android.view.Gravity.BOTTOM));
        page.addView(frame, new LinearLayout.LayoutParams(-1, 640));
        setContentView(page);
        frame.setOnTouchListener((v, e) -> {
            if (e.getActionMasked() != MotionEvent.ACTION_UP) return true;
            boolean right = e.getX() > frame.getWidth() / 2f;
            taps++;
            h.removeCallbacksAndMessages("tap");
            h.postDelayed(() -> { if (taps == 1) reveal(controls.getVisibility() != View.VISIBLE); else { pos = Math.max(0, Math.min(TOTAL, pos + (right ? 10 : -10) * (taps - 1))); show(); } taps = 0; }, "tap", 280);
            return true;
        });
        session = new MediaSession(this, "test");
        session.setCallback(new MediaSession.Callback() {
            @Override public void onPlay() { play(true); }
            @Override public void onPause() { play(false); }
            @Override public void onSeekTo(long ms) { pos = (int) (ms / 1000); Log.i("IsharaTest", "SEEKTO " + pos); show(); state(); }
        });
        session.setMetadata(new android.media.MediaMetadata.Builder().putString(android.media.MediaMetadata.METADATA_KEY_TITLE, "Test Song").putString(android.media.MediaMetadata.METADATA_KEY_ARTIST, "Test Singer").putLong(android.media.MediaMetadata.METADATA_KEY_DURATION, TOTAL * 1000L).build());
        session.setActive(true);
        play(true);
        h.postDelayed(new Runnable() { @Override public void run() { if (playing && pos < TOTAL) pos++; show(); h.postDelayed(this, 1000); } }, 1000);
    }

    private void reveal(boolean on) {
        controls.setVisibility(on ? View.VISIBLE : View.GONE);
        h.removeCallbacksAndMessages("hide");
        if (on) h.postDelayed(() -> controls.setVisibility(View.GONE), "hide", 3000);
    }

    private void show() {
        bar.setProgress(pos);
        bar.setContentDescription(pos / 60 + " minutes " + pos % 60 + " seconds of " + TOTAL / 60 + " minutes 0 seconds");
        pause.setContentDescription(playing ? "Pause video" : "Play video");
        Log.i("IsharaTest", "PLAYER " + pos + " " + playing);
    }

    private void play(boolean on) {
        if (on == playing) return;
        playing = on;
        AudioAttributes a = new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MOVIE).build();
        if (on) {
            getSystemService(AudioManager.class).requestAudioFocus(new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                    .setAudioAttributes(a).setOnAudioFocusChangeListener(c -> Log.i("IsharaTest", "FOCUS " + c)).build());
            AudioTrack t = new AudioTrack.Builder().setAudioAttributes(a).setAudioFormat(new AudioFormat.Builder().setSampleRate(24000)
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build()).setBufferSizeInBytes(9600).build();
            track = t;
            t.play();
            new Thread(() -> { byte[] z = new byte[4800]; while (track == t) if (t.write(z, 0, z.length) < 0) break; t.release(); }).start();
        } else track = null;
        state();
        show();
    }

    private void state() {
        session.setPlaybackState(new PlaybackState.Builder().setActions(PlaybackState.ACTION_PLAY | PlaybackState.ACTION_PAUSE | PlaybackState.ACTION_SEEK_TO)
                .setState(playing ? PlaybackState.STATE_PLAYING : PlaybackState.STATE_PAUSED, pos * 1000L, 1).build());
    }

    @Override protected void onDestroy() { track = null; playing = false; h.removeCallbacksAndMessages(null); session.release(); super.onDestroy(); }
}
