package com.yesvarun.ishara;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import android.view.View;
import android.webkit.CookieManager;
import android.webkit.JsPromptResult;
import android.webkit.JsResult;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;

/**
 * A browser that nobody sees. Every helper can have one, so several websites are worked at the same time while the
 * owner uses the phone. It never pays and never fills in private fields. Where the owner has signed in himself, it may
 * only look and search, and his own pages there stay closed.
 */
@SuppressLint("SetJavaScriptEnabled")
final class Browser {
    static final class Page { String title = "", url = "", text = ""; final JSONArray pictures; Page(JSONArray p) { pictures = p; } }

    private static final int W = 1080, H = 2200;
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final String READ = "(function(){var n=0,o=[],v=function(e){var r=e.getBoundingClientRect(),s=getComputedStyle(e);return r.width>4&&r.height>4&&s.visibility!='hidden'&&s.display!='none'&&s.opacity!='0'};"
            + "document.querySelectorAll('[data-ishara]').forEach(function(e){e.removeAttribute('data-ishara')});"
            + "document.querySelectorAll('a[href],button,input,textarea,select,[role=button],[role=link],[role=tab],[onclick]').forEach(function(e){if(n>=70||!v(e))return;"
            + "var t=(e.getAttribute('aria-label')||e.innerText||e.value||e.placeholder||e.title||e.name||'').replace(/\\s+/g,' ').trim().slice(0,80);if(!t)return;n++;e.setAttribute('data-ishara',n);"
            + "var f=/^(INPUT|TEXTAREA)$/.test(e.tagName)&&!/^(button|submit|checkbox|radio|image|reset)$/.test(e.type);o.push(n+(f?' [box] ':e.tagName=='SELECT'?' [list] ':' ')+t)});"
            + "var p=[];document.querySelectorAll('img').forEach(function(i){if(p.length<6&&i.naturalWidth>=240&&i.naturalHeight>=180&&/^https?:/.test(i.currentSrc||i.src)&&v(i))p.push({src:i.currentSrc||i.src,about:(i.alt||'').slice(0,90)})});"
            + "var g=document.querySelector('meta[property=\"og:image\"]');if(g&&/^https?:/.test(g.content))p.unshift({src:g.content,about:document.title.slice(0,90)});"
            + "var k=0;document.querySelectorAll('[class*=skeleton i],[class*=shimmer i],[aria-busy=true],[class*=placeholder-loading i]').forEach(function(e){if(k<9&&v(e))k++});"
            + "var q=(document.body?document.body.innerText:'').trim();var w=k>=3||q.length<1500&&/please wait|loading|fetching|searching for|just a moment/i.test(q);"
            + "return JSON.stringify({busy:w,loads:performance.getEntriesByType('resource').length,title:document.title,url:location.href,ready:document.readyState,text:(document.body?document.body.innerText:'').replace(/[ \\t]+/g,' ').replace(/\\n\\s*\\n+/g,'\\n').slice(0,18000),things:o.join('\\n'),pictures:p})})()";

    private final Context c;
    private volatile WebView web;
    private volatile boolean dead;
    private JSONObject last;
    private final Store store;

    Browser(Context context) { c = context; store = new Store(c); }

    static String agent(WebSettings s) { return s.getUserAgentString().replace("; wv", "").replaceAll("Version/\\S+ ", ""); }
    boolean asOwner(String url) { return store.signedIn().contains(Sites.base(url)); }
    private void mayOpen(String url) throws IOException { if (asOwner(url) && Sites.closed(url)) throw new IOException("not allowed: this is the owner's own page or changes something. Stay on search and product pages"); }

    private static <T> T main(Supplier<T> what, long wait) {
        AtomicReference<T> got = new AtomicReference<>();
        CountDownLatch done = new CountDownLatch(1);
        MAIN.post(() -> { try { got.set(what.get()); } catch (RuntimeException e) { Log.w("Ishara", "browser", e); } finally { done.countDown(); } });
        try { done.await(wait, TimeUnit.MILLISECONDS); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        return got.get();
    }

    private WebView make() {
        WebView w = new WebView(c);
        WebSettings s = w.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setAllowFileAccess(false);
        s.setAllowContentAccess(false);
        s.setGeolocationEnabled(false);
        s.setSupportMultipleWindows(false);
        s.setUseWideViewPort(true);
        s.setUserAgentString(agent(s));
        w.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);      // saved details are only ever offered to the owner
        CookieManager.getInstance().setAcceptThirdPartyCookies(w, false);
        w.setWebViewClient(new WebViewClient() {
            @Override public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) { String u = r.getUrl().toString(); return !Web.looksPublic(u) || r.isForMainFrame() && asOwner(u) && Sites.closed(u); }        // apps, phone numbers and the like stay closed
            /** All browsers share one engine. When a page brings it down, only the pages are lost, not Ishara. */
            @Override public boolean onRenderProcessGone(WebView v, android.webkit.RenderProcessGoneDetail d) {
                Log.w("Ishara", "browser engine stopped, crashed=" + d.didCrash());
                dead = true;
                if (web == v) web = null;
                v.destroy();
                return true;
            }
            @Override public WebResourceResponse shouldInterceptRequest(WebView v, WebResourceRequest r) {
                String u = r.getUrl().toString();
                return u.startsWith("data:") || u.startsWith("blob:") || Web.looksPublic(u) ? null : new WebResourceResponse("text/plain", "utf-8", new ByteArrayInputStream(new byte[0]));
            }
        });
        w.setWebChromeClient(new WebChromeClient() {
            @Override public boolean onJsAlert(WebView v, String u, String m, JsResult r) { r.confirm(); return true; }
            @Override public boolean onJsConfirm(WebView v, String u, String m, JsResult r) { r.cancel(); return true; }
            @Override public boolean onJsPrompt(WebView v, String u, String m, String d, JsPromptResult r) { r.cancel(); return true; }
        });
        w.setDownloadListener((u, a, d, m, l) -> { });
        w.setLayerType(View.LAYER_TYPE_SOFTWARE, null);
        w.measure(View.MeasureSpec.makeMeasureSpec(W, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(H, View.MeasureSpec.EXACTLY));
        w.layout(0, 0, W, H);
        w.resumeTimers();
        return w;
    }

    private String js(String code) {
        AtomicReference<String> got = new AtomicReference<>("null");
        CountDownLatch done = new CountDownLatch(1);
        MAIN.post(() -> { if (web == null) done.countDown(); else web.evaluateJavascript(code, r -> { got.set(r); done.countDown(); }); });
        try { done.await(6, TimeUnit.SECONDS); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        return got.get();
    }

    /** Waits until the page stands still, then reads it. */
    private Page settle(int most) throws IOException {
        long end = SystemClock.elapsedRealtime() + most;
        String before = "";
        int still = 0, calm = 0, loads = -1;
        JSONObject now = null;
        while (SystemClock.elapsedRealtime() < end) {
            if (dead) throw new IOException("this page was too heavy for the phone. Take another one, or read_page");
            SystemClock.sleep(450);
            try {
                String r = js(READ);
                if (r == null || r.equals("null")) continue;
                now = new JSONObject(new JSONArray("[" + r + "]").getString(0));
                String t = now.optString("text");
                // Shops and ticket sites show an empty frame first. Wait until the prices are really there.
                String same = t.replaceAll("\\d", "#");                    // clocks and counters do not matter
                calm = same.equals(before) && t.length() > 60 && !now.optBoolean("busy") ? calm + 1 : 0;
                still = calm > 0 && now.optInt("loads") == loads ? still + 1 : 0;
                loads = now.optInt("loads");
                before = same;
                if ((still >= 2 || calm >= 8) && !now.optString("ready").equals("loading")) break;
            } catch (JSONException ignored) {}
        }
        if (now == null || now.optString("url").startsWith("about:") || now.optString("url").startsWith("chrome-error:")) throw new IOException("nothing loaded");
        if (asOwner(now.optString("url")) && Sites.closed(now.optString("url"))) { last = null; main(() -> { if (web != null) web.loadUrl("about:blank"); return 1; }, 3000); mayOpen(now.optString("url")); }
        last = now;
        Page p = new Page(now.optJSONArray("pictures"));
        p.title = now.optString("title"); p.url = now.optString("url");
        p.text = now.optString("text") + "\n\nThings to press:\n" + now.optString("things");
        return p;
    }

    Page open(String url) throws IOException {
        String u = Web.secure(url.matches("(?i)https?://.*") ? url : "https://" + url);
        Web.check(u);
        mayOpen(u);
        dead = false;
        if (web == null) web = main(this::make, 8000);
        if (web == null) throw new IOException("the browser did not start");
        main(() -> { web.loadUrl(u); return 1; }, 3000);
        if (BuildConfig.DEBUG && u.endsWith("/crash")) { SystemClock.sleep(1500); main(() -> { web.loadUrl("chrome://crash"); return 1; }, 3000); SystemClock.sleep(1500); }      // the tests bring it down on purpose
        Page p = settle(24000);
        // Long lists load while one scrolls.
        if (!"true".equals(js("document.documentElement.scrollHeight>innerHeight*1.5"))) return p;
        for (int i = 1; i <= 3 && !dead; i++) { js("window.scrollTo(0,innerHeight*" + i * 1.5 + ")"); SystemClock.sleep(500); }
        js("window.scrollTo(0,0)");
        return settle(8000);
    }

    private String label(int n) {
        for (String l : last == null ? new String[0] : last.optString("things").split("\n")) if (l.startsWith(n + " ")) return l.substring(String.valueOf(n).length() + 1);
        return null;
    }

    Page click(int n) throws IOException {
        String l = label(n);
        if (l == null) throw new IOException("there is no thing number " + n);
        if (Guard.spendsMoney(l, null, false) || Guard.riskyLabel(l)) throw new IOException("not allowed in the background: “" + Screen.cut(l, 40) + "”. Only the owner does that");
        if (asOwner(last.optString("url"))) {
            // A plain link is opened by its address, so nothing hidden behind it runs. A button must be one that only shows something.
            String to = "";
            try { to = new JSONArray("[" + js("(function(){var e=document.querySelector('[data-ishara=\"" + n + "\"]');return e&&e.tagName=='A'?e.href:''})()") + "]").optString(0); } catch (JSONException ignored) {}
            if (to.matches("(?i)https?://.*") && !to.replaceAll("#.*", "").equals(last.optString("url").replaceAll("#.*", ""))) return open(to);
            if (!Sites.onlyShows(l)) throw new IOException("not allowed: the owner is signed in here, so only looking and searching is possible, not “" + Screen.cut(l, 40) + "”");
        }
        js("(function(){var e=document.querySelector('[data-ishara=\"" + n + "\"]');if(e){e.scrollIntoView({block:'center'});if(e.target=='_blank')e.target='_self';e.click()}})()");
        return settle(14000);
    }

    Page type(int n, String text, boolean submit) throws IOException {
        String l = label(n);
        if (l == null) throw new IOException("there is no box number " + n);
        String kind = js("(function(){var e=document.querySelector('[data-ishara=\"" + n + "\"]');return e?(e.type||'')+' '+(e.name||'')+' '+(e.autocomplete||''):''})()");
        if (kind.contains("password") || kind.contains("tel") || kind.contains("cc-") || kind.contains("one-time") || Guard.isPrivateField(l, kind)) throw new IOException("not allowed: this box is private");
        if (asOwner(last.optString("url")) && !Sites.searchBox(l, kind)) throw new IOException("not allowed: the owner is signed in here, so only search boxes may be filled");
        js("(function(){var e=document.querySelector('[data-ishara=\"" + n + "\"]');if(!e)return;e.focus();var d=Object.getOwnPropertyDescriptor(e.tagName=='TEXTAREA'?HTMLTextAreaElement.prototype:HTMLInputElement.prototype,'value');"
                + "d.set.call(e," + JSONObject.quote(text) + ");e.dispatchEvent(new Event('input',{bubbles:true}));e.dispatchEvent(new Event('change',{bubbles:true}));"
                + (submit ? "['keydown','keypress','keyup'].forEach(function(k){e.dispatchEvent(new KeyboardEvent(k,{key:'Enter',code:'Enter',keyCode:13,which:13,bubbles:true}))});if(e.form){if(e.form.requestSubmit)e.form.requestSubmit();else e.form.submit()}" : "") + "})()");
        return settle(submit ? 20000 : 5000);
    }

    Page scroll() throws IOException { js("window.scrollBy(0,innerHeight*1.6)"); return settle(4000); }

    /** A picture of what the page looks like now. */
    boolean shot(File to) {
        if (web == null || last == null || asOwner(last.optString("url"))) return false;      // his name and address may stand on it
        Bitmap b = main(() -> { Bitmap x = Bitmap.createBitmap(W, H * 3 / 5, Bitmap.Config.ARGB_8888); Canvas v = new Canvas(x); v.drawColor(0xFFFFFFFF); v.translate(-web.getScrollX(), -web.getScrollY()); web.draw(v); return x; }, 5000);
        if (b == null) return false;
        try (FileOutputStream o = new FileOutputStream(to)) { return Bitmap.createScaledBitmap(b, 800, 800 * b.getHeight() / b.getWidth(), true).compress(Bitmap.CompressFormat.JPEG, 80, o); }
        catch (IOException e) { return false; }
    }

    void close() { MAIN.post(() -> { if (web != null) { web.stopLoading(); web.destroy(); web = null; } }); }
}
