package com.yesvarun.ishara;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.print.PrintAttributes;
import android.print.PrintManager;
import android.view.Gravity;
import android.view.View;
import android.webkit.WebResourceRequest;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/** One finished report, full screen. */
public final class ReportActivity extends Activity {
    private Team.Order order;
    private WebView web;
    private long shown;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        LinearLayout all = new LinearLayout(this);
        all.setOrientation(LinearLayout.VERTICAL);
        all.setFitsSystemWindows(true);
        LinearLayout bar = new LinearLayout(this);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(px(8), px(4), px(8), px(4));
        bar.addView(item("‹  Orders", v -> orders(0)));
        bar.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1));
        bar.addView(item("Team", v -> { if (order != null) orders(order.id); }));
        bar.addView(item("PDF", v -> pdf()));
        bar.addView(item("Share", v -> { if (order != null) startActivity(Intent.createChooser(new Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, order.result), null)); }));
        all.addView(bar);
        web = new WebView(this);
        web.getSettings().setJavaScriptEnabled(false);
        web.getSettings().setAllowFileAccess(false);
        web.getSettings().setAllowContentAccess(false);
        web.getSettings().setBlockNetworkLoads(true);                  // everything it shows is already on the phone
        web.setBackgroundColor(getColor(R.color.bg));
        web.setVerticalScrollBarEnabled(false);
        web.setWebViewClient(new WebViewClient() {
            @Override public boolean onRenderProcessGone(WebView v, android.webkit.RenderProcessGoneDetail d) { finish(); return true; }
            @Override public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
                Uri u = r.getUrl();
                if (u.toString().startsWith("about:blank#") || u.toString().startsWith("data:") && u.getFragment() != null) return false;      // a chapter of the same page
                if ("https".equals(u.getScheme()) || "http".equals(u.getScheme())) try { startActivity(new Intent(Intent.ACTION_VIEW, u)); } catch (android.content.ActivityNotFoundException e) { Toast.makeText(ReportActivity.this, "No browser found", Toast.LENGTH_SHORT).show(); }
                return true;
            }
        });
        all.addView(web, new LinearLayout.LayoutParams(-1, 0, 1));
        nextBar = new LinearLayout(this);
        nextBar.setPadding(px(14), px(10), px(14), px(12));
        nextBar.setBackgroundColor(getColor(R.color.card));
        android.widget.Button go = new android.widget.Button(this);
        go.setText("What should I do now?"); go.setAllCaps(false); go.setTextSize(17); go.setTextColor(getColor(R.color.on_accent)); go.setBackgroundResource(R.drawable.btn); go.setStateListAnimator(null);
        go.setOnClickListener(v -> { if (order != null && order.next != null) startActivity(new Intent(this, FormActivity.class).putExtra("id", order.id).putExtra("next", true)); });
        nextBar.addView(go, new LinearLayout.LayoutParams(-1, px(50)));
        all.addView(nextBar);
        setContentView(all);
        show(getIntent());
    }

    private LinearLayout nextBar;
    @Override protected void onNewIntent(Intent i) { super.onNewIntent(i); show(i); }
    @Override protected void onDestroy() { web.destroy(); super.onDestroy(); }

    private void show(Intent i) {
        long id = i.getLongExtra("id", 0);
        if (BuildConfig.DEBUG && id == 0) for (Team.Order o : Team.get(this).orders()) if (o.report != null) { id = o.id; break; }
        order = Team.get(this).order(id);
        if (order == null || order.report == null) { orders(id); finish(); return; }
        if (shown == id) return;
        shown = id;
        web.loadDataWithBaseURL(null, Report.page(order, !getResources().getBoolean(R.bool.light), new SimpleDateFormat("d MMMM yyyy, h:mm a", Locale.ENGLISH).format(new Date(order.id))), "text/html", "utf-8", null);
    }

    private void orders(long id) { startActivity(new Intent(this, TeamActivity.class).putExtra("id", id).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP)); }

    /** Android's own print screen can save it as a PDF. */
    private void pdf() {
        if (order == null) return;
        WebView paper = new WebView(this);
        paper.setWebViewClient(new WebViewClient() {
            @Override public boolean onRenderProcessGone(WebView v, android.webkit.RenderProcessGoneDetail d) { return true; }
            @Override public void onPageFinished(WebView v, String u) {
                ((PrintManager) getSystemService(Context.PRINT_SERVICE)).print(order.title, v.createPrintDocumentAdapter(order.title), new PrintAttributes.Builder().setMediaSize(PrintAttributes.MediaSize.ISO_A4).build());
            }
        });
        paper.loadDataWithBaseURL(null, Report.page(order, false, new SimpleDateFormat("d MMMM yyyy", Locale.ENGLISH).format(new Date(order.id))), "text/html", "utf-8", null);
        web.setTag(paper);                                                 // keeps it alive until it is printed
    }

    @Override protected void onResume() {
        super.onResume();
        nextBar.setVisibility(order != null && order.next != null ? View.VISIBLE : View.GONE);
    }

    private int px(float v) { return Math.round(v * getResources().getDisplayMetrics().density); }
    @SuppressLint("SetTextI18n")
    private TextView item(String s, View.OnClickListener go) {
        TextView t = new TextView(this);
        t.setText(s); t.setTextSize(16); t.setTextColor(getColor(R.color.accent)); t.setTypeface(android.graphics.Typeface.create("sans-serif-medium", 0));
        t.setPadding(px(12), px(13), px(12), px(13)); t.setOnClickListener(go);
        return t;
    }
}
