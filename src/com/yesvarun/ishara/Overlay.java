package com.yesvarun.ishara;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.List;
import java.util.function.Consumer;

/** The blue button, the captions, and the cards with choices or a Yes and No. */
@SuppressLint({"ViewConstructor", "SetTextI18n"})
final class Overlay {
    private static final int INK = 0xFFEFF2FF, SOFT = 0xFFB4BEDD, PANEL = 0xF8141B33, BLUE = 0xFF2B47C9, MARIGOLD = 0xFFFFC94D;

    private final IsharaService s;
    private final Store store;
    private final WindowManager wm;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final float dp;

    private final Bubble bubble;
    private final WindowManager.LayoutParams bubbleAt;
    private boolean bubbleShown, bubbleWanted;
    private volatile boolean isLive;
    private volatile boolean passing;       // Ishara itself is touching the screen, so a touch on its own button means nothing

    private final TextView caption;
    private final WindowManager.LayoutParams captionAt;
    private boolean captionShown;
    private final Runnable hideCaption = this::dropCaption;

    private volatile LinearLayout card;
    private WindowManager.LayoutParams cardAt;
    private Consumer<Boolean> answer;
    private final Runnable noAnswer = () -> reply(false);

    Overlay(IsharaService service, Store st) {
        s = service;
        store = st;
        wm = s.getSystemService(WindowManager.class);
        dp = s.getResources().getDisplayMetrics().density;

        bubble = new Bubble(s);
        bubble.setContentDescription("Ishara: tap to start or stop listening");
        bubbleAt = params(px(68), px(68));
        bubbleAt.gravity = Gravity.TOP | Gravity.START;
        bubble.setOnTouchListener(new Drag());
        if (BuildConfig.DEBUG) where("BUBBLE", bubble);

        caption = text(11, INK, 1);
        caption.setIncludeFontPadding(false);
        caption.setSingleLine(true);
        caption.setPadding(px(12), 0, px(12), 0);
        caption.setBackgroundColor(0x73101628);
        caption.setShadowLayer(px(2), 0, 0, 0xFF000000);
        caption.setGravity(Gravity.CENTER);
        captionAt = params(-1, px(17));
        captionAt.flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN;
        captionAt.setFitInsetsTypes(0);                                        // the very bottom edge, below the app
        captionAt.gravity = Gravity.BOTTOM;
        if (BuildConfig.DEBUG) where("CAPTION", caption);
    }

    private static void where(String name, View v) {
        v.getViewTreeObserver().addOnGlobalLayoutListener(() -> {
            int[] at = new int[2];
            v.getLocationOnScreen(at);
            if (v.isShown()) android.util.Log.i("IsharaAt", name + " " + (at[0] + v.getWidth() / 2) + " " + (at[1] + v.getHeight() / 2));
        });
    }

    private WindowManager.LayoutParams params(int w, int h) {
        return new WindowManager.LayoutParams(w, h, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS, PixelFormat.TRANSLUCENT);
    }

    private int px(float v) { return Math.round(v * dp); }
    private Rect screen() { return wm.getMaximumWindowMetrics().getBounds(); }
    private static int clamp(int v, int max) { return Math.max(0, Math.min(v, Math.max(0, max))); }

    private GradientDrawable plate(int radius) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(PANEL);
        g.setCornerRadius(px(radius));
        g.setStroke(px(1), 0x33FFFFFF);
        return g;
    }

    private TextView text(int sp, int color, int lines) {
        TextView t = new TextView(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        t.setMaxLines(lines);
        t.setEllipsize(TextUtils.TruncateAt.START);
        t.setLineSpacing(0, 1.08f);
        return t;
    }

    private Button button(String label, int fill, int ink) {
        Button b = new Button(s);
        b.setText(label);
        b.setTextColor(ink);
        b.setTextSize(16);
        b.setAllCaps(false);
        b.setStateListAnimator(null);
        b.setPadding(px(12), 0, px(12), 0);
        GradientDrawable g = new GradientDrawable();
        g.setColor(fill);
        g.setCornerRadius(px(14));
        b.setBackground(new RippleDrawable(ColorStateList.valueOf(0x33000000), g, null));
        return b;
    }

    // ---- the blue button -------------------------------------------------------------------

    void showBubble(boolean want) { main.post(() -> { bubbleWanted = want; syncBubble(); }); }

    void live(boolean on) {
        isLive = on;
        main.post(() -> {
            bubble.live = on;
            bubble.level = 0;
            bubble.invalidate();
            bubble.performHapticFeedback(on ? HapticFeedbackConstants.CONFIRM : HapticFeedbackConstants.REJECT);
            if (!on) dropCaption();
            syncBubble();
        });
    }

    void level(float v) { main.post(() -> { bubble.target = v; bubble.invalidate(); }); }

    private void syncBubble() {
        boolean show = bubbleWanted || isLive;                  // while listening, the way to stop is always visible
        if (show == bubbleShown) return;
        if (show) {
            put();
            wm.addView(bubble, bubbleAt);
        } else wm.removeView(bubble);
        bubbleShown = show;
    }

    private boolean sideways() { Rect d = screen(); return d.width() > d.height(); }

    /** Where the person left it. On a sideways screen, at the right edge and half see-through, clear of the picture. */
    private void put() {
        Rect d = screen();
        boolean side = sideways();
        bubbleAt.x = side ? d.width() - px(112) : clamp(store.bubbleX(d.width() - px(72)), d.width() - px(68));
        bubbleAt.y = side ? d.height() / 2 - px(34) : clamp(store.bubbleY(d.height() * 58 / 100), d.height() - px(120));
        bubble.setAlpha(side ? 0.45f : 1f);
    }

    /** The screen was turned. */
    void turned() { main.postDelayed(() -> { put(); if (bubbleShown) wm.updateViewLayout(bubble, bubbleAt); }, 250); }

    /** While Ishara makes a finger movement, its own button and cards let it pass. */
    void letThrough(boolean on) {
        if (on) passing = true;
        else main.postDelayed(() -> passing = false, 220);
        Runnable r = () -> {
            flag(bubbleAt, on);
            if (bubbleShown) wm.updateViewLayout(bubble, bubbleAt);
        };
        if (!on) { main.post(r); return; }
        java.util.concurrent.CountDownLatch done = new java.util.concurrent.CountDownLatch(1);
        main.post(() -> { r.run(); done.countDown(); });
        try { done.await(500, java.util.concurrent.TimeUnit.MILLISECONDS); Thread.sleep(70); } catch (InterruptedException ignored) {}
    }

    private static void flag(WindowManager.LayoutParams p, boolean on) {
        if (on) p.flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
        else p.flags &= ~WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
    }

    private final class Drag implements View.OnTouchListener {
        float dx, dy, ox, oy;
        boolean moved;
        final Runnable hold = () -> { moved = true;
            if (s.hush()) return;                                   // held while Ishara talks: be quiet and listen
            s.startActivity(new Intent(s, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); };
        @SuppressLint("ClickableViewAccessibility")
        @Override public boolean onTouch(View v, MotionEvent e) {
            if (passing) { main.removeCallbacks(hold); moved = true; return true; }
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    ox = e.getRawX(); oy = e.getRawY();
                    dx = bubbleAt.x - ox; dy = bubbleAt.y - oy;
                    moved = false;
                    main.postDelayed(hold, 650);
                    return true;
                case MotionEvent.ACTION_MOVE:
                    if (!moved && Math.hypot(e.getRawX() - ox, e.getRawY() - oy) > ViewConfiguration.get(s).getScaledTouchSlop()) {
                        moved = true;
                        main.removeCallbacks(hold);
                    }
                    if (moved && bubbleShown) {
                        Rect d = screen();
                        bubbleAt.x = clamp((int) (e.getRawX() + dx), d.width() - px(68));
                        bubbleAt.y = clamp((int) (e.getRawY() + dy), d.height() - px(120));
                        wm.updateViewLayout(bubble, bubbleAt);
                    }
                    return true;
                case MotionEvent.ACTION_UP:
                    main.removeCallbacks(hold);
                    if (moved) {
                        Rect d = screen();
                        bubbleAt.x = bubbleAt.x + px(34) < d.width() / 2 ? px(4) : d.width() - px(72);
                        if (bubbleShown) wm.updateViewLayout(bubble, bubbleAt);
                        if (!sideways()) store.bubbleAt(bubbleAt.x, bubbleAt.y);
                    } else s.toggle();
                    return true;
                case MotionEvent.ACTION_CANCEL: main.removeCallbacks(hold);
            }
            return false;
        }
    }

    /** Microphone when resting. While listening: a stop square, and a marigold ring that moves with the voice. */
    private static final class Bubble extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Drawable mic;
        boolean live;
        float level, target;
        Bubble(Context c) { super(c); mic = c.getDrawable(R.drawable.ic_mic); }
        @Override protected void onDraw(Canvas c) {
            float r = getWidth() / 2f, core = r * 0.72f;
            level += (target - level) * 0.35f;
            if (live) {
                p.setStyle(Paint.Style.FILL);
                p.setColor(0x55FFC94D);
                c.drawCircle(r, r, core + r * (0.10f + 0.18f * Math.min(1, level * 2.2f)), p);
            }
            p.setStyle(Paint.Style.FILL);
            p.setColor(BLUE);
            c.drawCircle(r, r, core, p);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(r * 0.08f);
            p.setColor(live ? MARIGOLD : 0xF2FFFFFF);
            c.drawCircle(r, r, core, p);
            if (live) {
                p.setStyle(Paint.Style.FILL);
                p.setColor(0xFFFFFFFF);
                float h = r * 0.21f;
                c.drawRoundRect(r - h, r - h, r + h, r + h, h * 0.35f, h * 0.35f, p);
                if (Math.abs(target - level) > 0.01f) postInvalidateOnAnimation();
            } else {
                int m = Math.round(r * 0.62f), w = getWidth();
                mic.setBounds(m, m, w - m, w - m);
                mic.draw(c);
            }
        }
    }

    // ---- captions --------------------------------------------------------------------------

    /** The last words of the owner (soft) or of Ishara (bright). */
    void caption(String t, boolean owner) {
        main.post(() -> {
            if (!isLive || t.isEmpty()) { if (t.isEmpty()) dropCaption(); return; }
            if (store.captionSize() == 0) return;
            show(t, owner ? MARIGOLD : INK, 5000);
        });
    }

    /** A message outside a conversation, such as a problem. */
    void notice(String t) { main.post(() -> { show(t, MARIGOLD, 12000); android.widget.Toast.makeText(s, t, android.widget.Toast.LENGTH_LONG).show(); }); }

    private void show(String t, int color, int ms) {
        main.removeCallbacks(hideCaption);
        int bar = wm.getMaximumWindowMetrics().getWindowInsets()
                .getInsetsIgnoringVisibility(android.view.WindowInsets.Type.navigationBars()).bottom;
        // Between the app and the swipe line or buttons: mostly in the system's own strip, 6 dp over the app.
        boolean whole = color == MARIGOLD && !isLive;                           // a problem: two lines, nothing cut off
        caption.setSingleLine(!whole);
        caption.setMaxLines(whole ? 2 : 1);
        caption.setEllipsize(whole ? TextUtils.TruncateAt.END : TextUtils.TruncateAt.START);
        boolean large = store.captionSize() == 2;
        caption.setTextSize(large ? 17 : 11);
        captionAt.height = px(whole ? large ? 52 : 34 : large ? 27 : 17);
        captionAt.y = bar >= px(16) ? bar - px(11) : 0;
        caption.setText(t);
        caption.setTextColor(color);
        if (!captionShown) { wm.addView(caption, captionAt); captionShown = true; } else wm.updateViewLayout(caption, captionAt);
        main.postDelayed(hideCaption, ms);
    }

    private void dropCaption() {
        main.removeCallbacks(hideCaption);
        if (captionShown) { wm.removeView(caption); captionShown = false; }
    }

    // ---- cards -----------------------------------------------------------------------------

    private void openCard(String question) {
        closeCard();
        card = new LinearLayout(s);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(px(18), px(16), px(18), px(16));
        card.setBackground(plate(22));
        TextView q = text(18, INK, 12);
        q.setEllipsize(TextUtils.TruncateAt.END);
        q.setText(question);
        card.addView(q);
        cardAt = params(Math.min(screen().width() - px(24), px(480)), -2);
        // On the other half of the screen from the blue button, so stopping is always possible.
        boolean top = bubbleShown && bubbleAt.y > screen().height() * 45 / 100;
        cardAt.gravity = (top ? Gravity.TOP : Gravity.BOTTOM) | Gravity.CENTER_HORIZONTAL;
        cardAt.y = px(top ? 72 : 64);
    }

    void ask(String question, Consumer<Boolean> then) {
        main.post(() -> {
            openCard(question);
            answer = then;
            LinearLayout row = new LinearLayout(s);
            Button no = button("No", 0x26FFFFFF, INK), yes = button("Yes, do it", MARIGOLD, 0xFF2A1E00);
            LinearLayout.LayoutParams a = new LinearLayout.LayoutParams(0, px(56), 1), b = new LinearLayout.LayoutParams(0, px(56), 1);
            b.leftMargin = px(10);
            row.addView(no, a);
            row.addView(yes, b);
            LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(-1, -2);
            rp.topMargin = px(16);
            card.addView(row, rp);
            no.setOnClickListener(v -> reply(false));
            yes.setFilterTouchesWhenObscured(true);
            yes.setOnClickListener(v -> reply(true));
            if (BuildConfig.DEBUG) { where("NO", no); where("YES", yes); }
            wm.addView(card, cardAt);
            main.postDelayed(noAnswer, 90000);
        });
    }

    private void reply(boolean yes) {
        Consumer<Boolean> a = answer;
        closeCard();
        if (a != null) a.accept(yes);
    }

    void options(String question, List<String> options, Consumer<String> then) {
        main.post(() -> {
            openCard(question);
            for (int i = 0; i < options.size(); i++) {
                String o = options.get(i);
                Button b = button(o, 0x26FFFFFF, INK);
                b.setMaxLines(2);
                b.setEllipsize(TextUtils.TruncateAt.END);
                LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, px(sideways() ? 44 : 54));
                p.topMargin = px(i == 0 ? 14 : 8);
                card.addView(b, p);
                b.setOnClickListener(v -> { closeCard(); then.accept(o); });
                if (BuildConfig.DEBUG) where("OPTION" + (i + 1), b);
            }
            wm.addView(card, cardAt);
            LinearLayout mine = card;
            main.postDelayed(() -> { if (card == mine) closeCard(); }, 60000);
        });
    }

    void clearQuestion() { main.post(() -> { if (offered == null) closeCard(); }); }      // the TV questions stay

    static final int NO = 0, YES = 1, NO_ANSWER = 2, PUSHED_ASIDE = 3;
    private java.util.function.IntConsumer offered;

    boolean isAsking() { return card != null; }

    /** A question from the phone itself, not from the conversation. Always answers exactly once. */
    void offer(String question, String no, String yes, java.util.function.IntConsumer then) {
        main.post(() -> {
            openCard(question);
            offered = then;
            LinearLayout row = new LinearLayout(s);
            Button n = button(no, 0x26FFFFFF, INK), y = button(yes, MARIGOLD, 0xFF2A1E00);
            LinearLayout.LayoutParams a = new LinearLayout.LayoutParams(0, px(56), 1), b = new LinearLayout.LayoutParams(0, px(56), 1);
            b.leftMargin = px(10);
            row.addView(n, a);
            row.addView(y, b);
            LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(-1, -2);
            rp.topMargin = px(16);
            card.addView(row, rp);
            n.setOnClickListener(v -> settle(NO));
            y.setOnClickListener(v -> settle(YES));
            if (BuildConfig.DEBUG) { where("NO", n); where("YES", y); }
            wm.addView(card, cardAt);
            LinearLayout mine = card;
            main.postDelayed(() -> { if (card == mine) settle(NO_ANSWER); }, 60000);
        });
    }

    private void settle(int how) {
        java.util.function.IntConsumer o = offered;
        offered = null;
        closeCard();
        if (o != null) o.accept(how);
    }

    void closeOffer() { main.post(() -> { if (offered != null) settle(NO_ANSWER); }); }

    private void closeCard() {
        main.removeCallbacks(noAnswer);
        answer = null;
        if (card != null && card.isAttachedToWindow()) wm.removeView(card);
        card = null;
        if (offered != null) { java.util.function.IntConsumer o = offered; offered = null; o.accept(PUSHED_ASIDE); }
    }

    void removeAll() {
        main.post(() -> { isLive = false; bubbleWanted = false; closeCard(); dropCaption(); syncBubble(); });
    }
}
