package com.yesvarun.ishara;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.provider.Settings;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.view.autofill.AutofillManager;
import android.webkit.CookieManager;
import android.webkit.RenderProcessGoneDetail;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebStorage;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

/**
 * Here the owner signs in to a site himself, once. The phone's own autofill offers what he has saved. Nothing on this
 * page is read, kept or sent by Ishara: no code of ours runs in it, and the window is hidden from pictures and video.
 */
@SuppressLint({"SetTextI18n", "SetJavaScriptEnabled"})
public final class SignInActivity extends Activity {
    private WebView web;
    private TextView where;
    private String site;

    static boolean autofill(Activity a) { AutofillManager m = a.getSystemService(AutofillManager.class); return m != null && m.isEnabled(); }

    /** The phone's own page for choosing who fills in: Google, Samsung Pass or another one. */
    static void chooseAutofill(Activity a) {
        for (Intent i : new Intent[]{new Intent(Settings.ACTION_REQUEST_SET_AUTOFILL_SERVICE, Uri.parse("package:none")), new Intent(Settings.ACTION_SETTINGS)})
            try { a.startActivity(i); return; } catch (RuntimeException e) { Log.i("Ishara", "no autofill page: " + e.getClass().getSimpleName()); }
    }

    static void signOut(Store store, Runnable then) {
        store.signedOut();
        WebStorage.getInstance().deleteAllData();
        CookieManager.getInstance().removeAllCookies(x -> { CookieManager.getInstance().flush(); Log.i("Ishara", "signed out, cookies left=" + CookieManager.getInstance().hasCookies()); then.run(); });
    }

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        if (!(BuildConfig.DEBUG && getIntent().getBooleanExtra("look", false))) getWindow().setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE);
        String url = String.valueOf(getIntent().getStringExtra("url"));
        site = Sites.base(url);
        LinearLayout all = new LinearLayout(this);
        all.setOrientation(LinearLayout.VERTICAL);
        all.setFitsSystemWindows(true);
        where = new TextView(this);
        where.setTextSize(16);
        where.setTextColor(getColor(R.color.ink));
        where.setTypeface(android.graphics.Typeface.create("sans-serif-medium", 0));
        where.setSingleLine();
        where.setEllipsize(android.text.TextUtils.TruncateAt.START);      // the end of the address says whose site it is
        where.setPadding(px(18), px(12), px(18), px(2));
        where.setText(site);
        all.addView(where);
        TextView tip = new TextView(this);
        tip.setText(autofill(this) ? "Tap a box and your phone offers your saved details." : "Autofill is off on this phone. Tap here to turn it on.");
        tip.setTextSize(14);
        tip.setTextColor(getColor(autofill(this) ? R.color.soft : R.color.accent));
        tip.setPadding(px(18), 0, px(18), px(10));
        if (!autofill(this)) tip.setOnClickListener(v -> chooseAutofill(this));
        all.addView(tip);
        web = new WebView(this);
        all.addView(web, new LinearLayout.LayoutParams(-1, 0, 1));
        LinearLayout bar = new LinearLayout(this);
        bar.setPadding(px(14), px(10), px(14), px(12));
        bar.setBackgroundColor(getColor(R.color.card));
        Button no = button("Close", R.drawable.chip, R.color.ink), yes = button("I am signed in", R.drawable.btn, R.color.on_accent);
        no.setOnClickListener(v -> finish());
        yes.setOnClickListener(v -> {
            CookieManager.getInstance().flush();
            new Store(this).signedIn(site);
            Log.i("Ishara", "signed in at " + site);
            Toast.makeText(this, "Aladin can now look at " + site + " as you", Toast.LENGTH_LONG).show();
            finish();
        });
        bar.addView(no, new LinearLayout.LayoutParams(0, px(50), 1));
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, px(50), 2);
        p.leftMargin = px(8);
        bar.addView(yes, p);
        all.addView(bar);
        setContentView(all);

        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setAllowFileAccess(false);
        s.setAllowContentAccess(false);
        s.setGeolocationEnabled(false);
        s.setBuiltInZoomControls(true);
        s.setDisplayZoomControls(false);
        s.setUserAgentString(Browser.agent(s));      // the same as the hidden browsers, or sites would sign him out again
        web.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_YES);
        web.setWebChromeClient(new WebChromeClient());
        web.setWebViewClient(new WebViewClient() {
            @Override public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
                String u = r.getUrl().toString();
                if (!Web.looksPublic(u)) return true;
                if (!r.isForMainFrame()) return false;
                return refused(u);
            }
            @Override public void onPageStarted(WebView v, String u, android.graphics.Bitmap i) { if (refused(u)) { v.stopLoading(); if (v.canGoBack()) v.goBack(); return; } where.setText((u.startsWith("https:") ? "" : "Not secure: ") + Sites.host(u)); }
            @Override public boolean onRenderProcessGone(WebView v, RenderProcessGoneDetail d) { Toast.makeText(SignInActivity.this, "The page stopped. Open it again.", Toast.LENGTH_LONG).show(); finish(); return true; }
        });
        if (BuildConfig.DEBUG) web.postDelayed(() -> { int[] a = new int[2]; web.getLocationOnScreen(a); Log.i("IsharaAt", "WEB " + a[0] + " " + a[1]); yes.getLocationOnScreen(a); Log.i("IsharaAt", "SIGNED " + (a[0] + yes.getWidth() / 2) + " " + (a[1] + yes.getHeight() / 2)); }, 1500);
        String to = Web.secure(url.matches("(?i)https?://.*") ? url : "https://" + url);
        if (!Web.looksPublic(to)) { Toast.makeText(this, "This is not a web address", Toast.LENGTH_LONG).show(); finish(); }
        else if (!refused(to)) web.loadUrl(to);
    }

    private boolean told;
    private boolean refused(String u) {
        boolean money = Sites.money(u), google = Sites.google(u);
        if (!money && !google) return false;
        if (told || isFinishing()) return true;
        told = true;
        new AlertDialog.Builder(this).setMessage(money ? "Banks, payment, government and password sites stay outside Ishara." : "Google does not allow signing in inside other apps. Use your phone number or email on this site instead.")
                .setPositiveButton("OK", null).setOnDismissListener(d -> { told = false; if (web.getUrl() == null) finish(); }).show();
        return true;
    }

    @Override public void onBackPressed() { if (web.canGoBack()) web.goBack(); else super.onBackPressed(); }
    @Override protected void onDestroy() { CookieManager.getInstance().flush(); web.destroy(); super.onDestroy(); }

    private Button button(String s, int back, int color) {
        Button b = new Button(this);
        b.setText(s); b.setAllCaps(false); b.setTextSize(16); b.setTextColor(getColor(color)); b.setBackgroundResource(back); b.setStateListAnimator(null);
        return b;
    }
    private int px(float v) { return Math.round(v * getResources().getDisplayMetrics().density); }
}
