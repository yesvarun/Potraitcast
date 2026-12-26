package com.yesvarun.ishara;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.Intent;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.content.res.ColorStateList;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.TimeUnit;

/** The floating button, the status panel with Stop, and the Yes/No question. */
@SuppressLint({"ViewConstructor", "SetTextI18n"})
final class Overlay {
    private static final int INK = 0xFFEFF2FF, SOFT = 0xFFB4BEDD, PANEL = 0xF5141B33, BLUE = 0xFF2B47C9,
            MARIGOLD = 0xFFFFC94D, GREEN = 0xFF7FE0B2;

    private final IsharaService s;
    private final Store store;
    private final WindowManager wm;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final float dp;

    private final Bubble bubble;
    private final WindowManager.LayoutParams bubbleAt;
    private boolean bubbleShown, bubbleWanted;

    private final LinearLayout panel, buttons;
    private final TextView title, detail;
    private final Button stop;
    private final WindowManager.LayoutParams panelAt;
    private boolean panelShown;
    private volatile boolean atBottom;
    private volatile int panelHeight;
    private volatile BlockingQueue<Boolean> answer;
    private final Runnable hide = this::hidePanel;

    Overlay(IsharaService service, Store st) {
        s = service;
        store = st;
        wm = s.getSystemService(WindowManager.class);
        dp = s.getResources().getDisplayMetrics().density;

        bubble = new Bubble(s);
        bubbleAt = params(px(60), px(60));
        bubbleAt.gravity = Gravity.TOP | Gravity.START;
        bubble.setContentDescription("Ishara: tap and speak");

        panel = new LinearLayout(s);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(px(18), px(14), px(14), px(14));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(PANEL);
        bg.setCornerRadius(px(22));
        bg.setStroke(px(1), 0x33FFFFFF);
        panel.setBackground(bg);

        LinearLayout row = new LinearLayout(s);
        row.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout words = new LinearLayout(s);
        words.setOrientation(LinearLayout.VERTICAL);
        title = text(17, INK, 3);
        detail = text(14, SOFT, 2);
        words.addView(title);
        words.addView(detail);
        row.addView(words, new LinearLayout.LayoutParams(0, -2, 1));
        stop = button("Stop", 0xFFFFFFFF, 0xFF1A2140);
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(px(84), px(48));
        sp.leftMargin = px(12);
        row.addView(stop, sp);
        panel.addView(row, new LinearLayout.LayoutParams(-1, -2));
        stop.setOnClickListener(v -> { if (stop.getText().toString().equals("Stop")) { title("Stopping…"); s.stopTask(); } else hidePanel(); });

        buttons = new LinearLayout(s);
        buttons.setPadding(0, px(14), 0, 0);
        Button no = button("No", 0x26FFFFFF, INK), yes = button("Yes, do it", MARIGOLD, 0xFF2A1E00);
        LinearLayout.LayoutParams half = new LinearLayout.LayoutParams(0, px(54), 1);
        LinearLayout.LayoutParams other = new LinearLayout.LayoutParams(0, px(54), 1);
        other.leftMargin = px(10);
        buttons.addView(no, half);
        buttons.addView(yes, other);
        panel.addView(buttons, new LinearLayout.LayoutParams(-1, -2));
        no.setOnClickListener(v -> reply(false));
        yes.setFilterTouchesWhenObscured(true);
        yes.setOnClickListener(v -> reply(true));
        buttons.setVisibility(View.GONE);

        panelAt = params(-1, -2);
        panelAt.gravity = Gravity.TOP;
        panel.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> panelHeight = b - t);
        bubble.setOnTouchListener(new Drag());
        if (BuildConfig.DEBUG) { where("BUBBLE", bubble); where("STOP", stop); where("NO", no); where("YES", yes); }
    }

    /** Test builds log where the buttons are, so the automatic tests can press them. */
    private static void where(String name, View v) {
        v.getViewTreeObserver().addOnGlobalLayoutListener(() -> {
            int[] at = new int[2];
            v.getLocationOnScreen(at);
            if (v.isShown()) android.util.Log.i("IsharaAt", name + " " + (at[0] + v.getWidth() / 2) + " " + (at[1] + v.getHeight() / 2));
        });
    }

    private WindowManager.LayoutParams params(int w, int h) {
        return new WindowManager.LayoutParams(w, h, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT);
    }

    private int px(float v) { return Math.round(v * dp); }

    private TextView text(int sp, int color, int lines) {
        TextView t = new TextView(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        t.setMaxLines(lines);
        t.setEllipsize(TextUtils.TruncateAt.END);
        return t;
    }

    private Button button(String label, int fill, int ink) {
        Button b = new Button(s);
        b.setText(label);
        b.setTextColor(ink);
        b.setTextSize(16);
        b.setAllCaps(false);
        b.setStateListAnimator(null);
        b.setPadding(0, 0, 0, 0);
        GradientDrawable g = new GradientDrawable();
        g.setColor(fill);
        g.setCornerRadius(px(14));
        b.setBackground(new RippleDrawable(ColorStateList.valueOf(0x33000000), g, null));
        return b;
    }

    // ---- bubble ----------------------------------------------------------------------------

    void showBubble(boolean want) { bubbleWanted = want; main.post(this::syncBubble); }

    private void syncBubble() {
        boolean show = bubbleWanted && !panelShown;
        if (show == bubbleShown) return;
        if (show) {
            Rect d = wm.getMaximumWindowMetrics().getBounds();
            bubbleAt.x = clamp(store.bubbleX(d.width() - px(68)), d.width() - px(60));
            bubbleAt.y = clamp(store.bubbleY(d.height() * 58 / 100), d.height() - px(120));
            wm.addView(bubble, bubbleAt);
        } else wm.removeView(bubble);
        bubbleShown = show;
    }

    private static int clamp(int v, int max) { return Math.max(0, Math.min(v, max)); }

    private final class Drag implements View.OnTouchListener {
        float dx, dy, ox, oy;
        boolean moved;
        final Runnable hold = () -> { moved = true;
            s.startActivity(new Intent(s, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); };
        @SuppressLint("ClickableViewAccessibility")
        @Override public boolean onTouch(View v, MotionEvent e) {
            int slop = ViewConfiguration.get(s).getScaledTouchSlop();
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    ox = e.getRawX(); oy = e.getRawY();
                    dx = bubbleAt.x - ox; dy = bubbleAt.y - oy;
                    moved = false;
                    main.postDelayed(hold, 650);
                    return true;
                case MotionEvent.ACTION_MOVE:
                    if (!moved && Math.hypot(e.getRawX() - ox, e.getRawY() - oy) > slop) { moved = true; main.removeCallbacks(hold); }
                    if (moved && bubbleShown) {
                        Rect d = wm.getMaximumWindowMetrics().getBounds();
                        bubbleAt.x = clamp((int) (e.getRawX() + dx), d.width() - px(60));
                        bubbleAt.y = clamp((int) (e.getRawY() + dy), d.height() - px(120));
                        wm.updateViewLayout(bubble, bubbleAt);
                    }
                    return true;
                case MotionEvent.ACTION_UP:
                    main.removeCallbacks(hold);
                    if (moved) {
                        Rect d = wm.getMaximumWindowMetrics().getBounds();
                        bubbleAt.x = bubbleAt.x + px(30) < d.width() / 2 ? px(8) : d.width() - px(68);
                        if (bubbleShown) wm.updateViewLayout(bubble, bubbleAt);
                        store.bubbleAt(bubbleAt.x, bubbleAt.y);
                    } else s.talk();
                    return true;
                case MotionEvent.ACTION_CANCEL: main.removeCallbacks(hold);
            }
            return false;
        }
    }

    private static final class Bubble extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Drawable mic;
        Bubble(Context c) { super(c); mic = c.getDrawable(R.drawable.ic_mic); }
        @Override protected void onDraw(Canvas c) {
            float r = getWidth() / 2f;
            p.setStyle(Paint.Style.FILL);
            p.setColor(BLUE);
            c.drawCircle(r, r, r * 0.88f, p);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(r * 0.09f);
            p.setColor(0xF2FFFFFF);
            c.drawCircle(r, r, r * 0.88f, p);
            int m = Math.round(r * 0.52f), w = getWidth();
            mic.setBounds(m, m, w - m, w - m);
            mic.draw(c);
        }
    }

    // ---- panel -----------------------------------------------------------------------------

    private void showPanel() {
        main.removeCallbacks(hide);
        panel.setAlpha(1);
        if (panelShown) return;
        panelShown = true;
        atBottom = false;
        place();
        wm.addView(panel, panelAt);
        syncBubble();
    }

    private void place() {
        Rect d = wm.getMaximumWindowMetrics().getBounds();
        panelAt.width = Math.min(d.width() - px(20), px(480));
        panelAt.gravity = (atBottom ? Gravity.BOTTOM : Gravity.TOP) | Gravity.CENTER_HORIZONTAL;
        panelAt.y = px(atBottom ? 56 : 40);
    }

    private void hidePanel() {
        main.removeCallbacks(hide);
        if (!panelShown) return;
        panelShown = false;
        wm.removeView(panel);
        syncBubble();
    }

    private void title(String t) { title.setText(t); }

    void listening(String t) {
        main.post(() -> {
            showPanel();
            title(t);
            title.setTextColor(MARIGOLD);
            detail.setText("Speak now. I stop when you stop.");
            detail.setVisibility(View.VISIBLE);
            stop.setText("Stop");
            stop.setVisibility(View.VISIBLE);
        });
    }

    void level(float v) {
        main.post(() -> {
            if (!panelShown) return;
            GradientDrawable g = (GradientDrawable) panel.getBackground();
            g.setStroke(px(1 + 4 * v), v > 0.02f ? MARIGOLD : 0x33FFFFFF);
        });
    }

    private void calm() { ((GradientDrawable) panel.getBackground()).setStroke(px(1), 0x33FFFFFF); }

    void heard(String t) {
        main.post(() -> {
            showPanel();
            calm();
            title.setTextColor(INK);
            title("Working…");
            detail.setText("“" + t + "”");
            detail.setVisibility(View.VISIBLE);
            stop.setText("Stop");
        });
    }

    void status(String t) {
        main.post(() -> { showPanel(); calm(); title.setTextColor(INK); title(t); stop.setText("Stop"); });
    }

    void result(String t, boolean ok) {
        main.post(() -> {
            showPanel();
            calm();
            buttons.setVisibility(View.GONE);
            stop.setVisibility(View.VISIBLE);
            title.setMaxLines(8);
            title.setTextColor(ok ? GREEN : INK);
            title(t);
            detail.setVisibility(View.GONE);
            stop.setText("Close");
        });
    }

    void fadeOut() { main.post(() -> { title.setMaxLines(3); main.removeCallbacks(hide); main.postDelayed(hide, 5000); }); }
    void idle() { main.post(this::hidePanel); }

    /** Out of the way, so screenshots show the app and not this panel. */
    void hidden(boolean h) { main.post(() -> panel.setAlpha(h ? 0 : 1)); }

    /** Moves the panel to the other edge if a finger movement would land on it. */
    boolean dodge(int y1, int y2) {
        if (!panelShown) return false;
        int h = wm.getMaximumWindowMetrics().getBounds().height(), reach = panelHeight + px(100);
        boolean top = Math.min(y1, y2) < reach, bottom = Math.max(y1, y2) > h - reach;
        boolean want = atBottom ? !(bottom && !top) : top && !bottom;
        if (want == atBottom) return false;
        atBottom = want;
        main.post(() -> { if (panelShown) { place(); wm.updateViewLayout(panel, panelAt); } });
        return true;
    }

    private void reply(boolean yes) {
        BlockingQueue<Boolean> q = answer;
        if (q != null) q.offer(yes);
    }

    /** Blocks the task until the person answers. No answer in a minute counts as No. */
    boolean confirm(String q) {
        BlockingQueue<Boolean> box = new ArrayBlockingQueue<>(1);
        answer = box;
        main.post(() -> {
            showPanel();
            title.setMaxLines(12);
            title.setTextColor(INK);
            title(q);
            detail.setVisibility(View.GONE);
            stop.setVisibility(View.GONE);
            buttons.setVisibility(View.VISIBLE);
        });
        try {
            Boolean a = box.poll(60, TimeUnit.SECONDS);
            return Boolean.TRUE.equals(a);
        } catch (InterruptedException e) {
            throw new Agent.Stopped();
        } finally {
            answer = null;
            main.post(() -> {
                title.setMaxLines(3);
                buttons.setVisibility(View.GONE);
                stop.setVisibility(View.VISIBLE);
                detail.setVisibility(View.VISIBLE);
                title("Working…");
            });
        }
    }

    void removeAll() {
        main.post(() -> {
            bubbleWanted = false;
            hidePanel();
            syncBubble();
        });
    }
}
