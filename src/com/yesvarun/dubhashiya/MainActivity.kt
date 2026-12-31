package com.yesvarun.dubhashiya

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.media.projection.MediaProjectionConfig
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.text.InputType
import android.text.TextUtils
import android.view.*
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.webkit.*
import android.widget.*
import androidx.webkit.JavaScriptReplyProxy
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder

/** The browser: links on top, the video in the middle, subtitle controls at the bottom. */
@SuppressLint("SetJavaScriptEnabled")
class MainActivity : Activity() {
    private lateinit var root: FrameLayout
    private lateinit var web: WebView
    private lateinit var subs: SubtitleView
    private lateinit var address: EditText
    private lateinit var bar: ProgressBar
    private lateinit var home: View
    private lateinit var recents: LinearLayout
    private lateinit var homeState: TextView
    private lateinit var full: FrameLayout
    private lateinit var fullToggle: TextView
    private lateinit var srcChip: TextView
    private lateinit var tgtChip: TextView
    private lateinit var go: TextView
    private lateinit var find: TextView
    private lateinit var note: TextView
    private lateinit var noteAct: TextView
    private lateinit var noteRow: View
    private var fullView: View? = null
    private var fullDone: WebChromeClient.CustomViewCallback? = null
    private val frames = LinkedHashSet<JavaScriptReplyProxy>()
    private val prefs by lazy { getSharedPreferences("app", 0) }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        Session.init(this)
        build()
        Session.onChange = { draw() }
        Session.onLine = { x, y, z, k -> subs.show(x, y, z, k) }
        Session.askKey = { proofSheet { draw() } }
        Session.askPage = { tellPage() }
        Session.askSound = { askSound() }
        Session.stopSound = { ListenService.stop(this) }
        val opened = take(intent)
        if (!prefs.getBoolean("met", false)) startActivity(Intent(this, LanguagesActivity::class.java))
        if (!opened) showHome(true)
        draw()
    }

    override fun onNewIntent(i: Intent) { super.onNewIntent(i); take(i) }

    /** A link shared from another app, or tapped with "Open with Dubhashiya". */
    private fun take(i: Intent?): Boolean {
        val s = when (i?.action) { Intent.ACTION_SEND -> i.getStringExtra(Intent.EXTRA_TEXT); Intent.ACTION_VIEW -> i.dataString; else -> null } ?: return false
        val url = Regex("https?://\\S+").find(s)?.value ?: s
        open(url); return true
    }

    // ---- the screen

    private fun build() {
        web = WebView(this); setUpWeb()
        address = EditText(this).apply {
            setSingleLine(); hint = "Paste a video link or search"; setHintTextColor(DIM); setTextColor(TEXT); textSize = 15f; background = shape(RAISED, 12)
            setPadding(dp(14), 0, dp(14), 0); inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI; imeOptions = EditorInfo.IME_ACTION_GO; setSelectAllOnFocus(true)
            setOnEditorActionListener { _, _, _ -> if (text.isNotBlank()) open(text.toString()); true }
        }
        val top = row(icon("⌂", "Home") { showHome(true) }.w(lp(dp(44), dp(48))), address.w(lp(0, dp(44), 1f)), icon("↻", "Reload") { web.reload() }.w(lp(dp(44), dp(48))), gap = 4)
            .apply { setPadding(dp(6), dp(4), dp(6), dp(4)) }
        bar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply { max = 100; visibility = View.INVISIBLE }
        home = homeView()
        val middle = FrameLayout(this).apply { addView(web, MATCH, MATCH); addView(home, MATCH, MATCH); addView(bar, FrameLayout.LayoutParams(MATCH, dp(3), Gravity.TOP)) }

        note = text("", 14, TEXT); noteAct = text("", 14, YELLOW, true).apply { gravity = Gravity.CENTER; minHeight = dp(44); setPadding(dp(12), 0, dp(4), 0) }
        noteRow = row(note.w(lp(0, WRAP, 1f)), noteAct, gap = 4).apply { minimumHeight = dp(44) }
        srcChip = chip { chooseSource() }; tgtChip = chip { chooseTarget() }
        val chips = row(srcChip.w(lp(0, dp(48), 1.25f)), text("→", 18, DIM), tgtChip.w(lp(0, dp(48), 1f)), icon("Aa", "Subtitle look") { look() }.apply { background = press(RAISED, 12, EDGE); textSize = 16f }.w(lp(dp(52), dp(48))))
        find = button("Detect language") { if (!noVideo()) Session.detect() }; go = button("Start subtitles", true) { toggle() }
        val dock = column(noteRow, chips, row(find.w(lp(0, dp(50), 1f)), go.w(lp(0, dp(50), 1.25f))).w(lp(MATCH, WRAP).pad(t = dp(8))))
            .apply { setPadding(dp(12), dp(6), dp(12), dp(10)); setBackgroundColor(PANEL) }

        val page = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; addView(top, lp(MATCH, WRAP)); addView(middle, lp(MATCH, 0, 1f)); addView(dock, lp(MATCH, WRAP)) }
        // The system bars are handled by the window; only a camera cutout at the side needs room, and never in full screen.
        page.setOnApplyWindowInsetsListener { v, i -> val k = if (fullView == null) i.displayCutout else null; v.setPadding(k?.safeInsetLeft ?: 0, 0, k?.safeInsetRight ?: 0, 0); i }
        full = FrameLayout(this).apply { setBackgroundColor(0xFF000000.toInt()); visibility = View.GONE }
        fullToggle = text("", 13, TEXT, true).apply { gravity = Gravity.CENTER; setPadding(dp(14), 0, dp(14), 0); background = shape(0x99000000.toInt(), 22, 0x55FFFFFF); setOnClickListener { toggle() }; visibility = View.GONE; alpha = 0.75f }
        subs = SubtitleView(this) { transcript() }
        root = FrameLayout(this).apply {
            setBackgroundColor(INK); addView(page, MATCH, MATCH); addView(full, MATCH, MATCH); addView(subs, MATCH, MATCH)
            addView(fullToggle, FrameLayout.LayoutParams(WRAP, dp(44), Gravity.TOP or Gravity.END).apply { setMargins(0, dp(14), dp(20), 0) })
        }
        setContentView(root)
        // Subtitles stay between the address bar and the controls while the page is upright.
        middle.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> fit(middle) }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    private var hole: View? = null
    private fun fit(m: View? = hole) {
        hole = m; m ?: return
        val l = subs.layoutParams as FrameLayout.LayoutParams
        var t = 0; var b = 0
        if (fullView == null) { val a = IntArray(2); val r = IntArray(2); m.getLocationInWindow(a); root.getLocationInWindow(r); t = a[1] - r[1]; b = maxOf(0, root.height - t - m.height) }
        if (l.topMargin != t || l.bottomMargin != b) { l.topMargin = t; l.bottomMargin = b; root.post { subs.requestLayout() } }
    }

    private fun icon(s: String, what: String, tap: () -> Unit) = text(s, 22, TEXT, true).apply { gravity = Gravity.CENTER; contentDescription = what; background = press(0, 12); setOnClickListener { tap() } }
    private fun chip(tap: () -> Unit) = text("", 15, TEXT, true).apply { gravity = Gravity.CENTER; maxLines = 1; ellipsize = TextUtils.TruncateAt.END; setPadding(dp(10), 0, dp(10), 0); background = press(RAISED, 12, EDGE); setOnClickListener { tap() } }

    private fun homeView(): View {
        recents = column(); homeState = text("", 14, DIM)
        val col = column(
            text("दुभाषिया", 44, YELLOW, true),
            text("Open a video in any language. Read it in yours.", 17, TEXT).apply { setPadding(0, dp(2), 0, dp(20)) },
            button("Paste the copied link", true) { paste() },
            row(button("YouTube") { open("https://m.youtube.com") }.w(lp(0, WRAP, 1f)), button("Google") { open("https://www.google.com") }.w(lp(0, WRAP, 1f))).w(lp(MATCH, WRAP).pad(t = dp(10))),
            text("Or press Share in any app and pick Dubhashiya.", 14, DIM).apply { setPadding(0, dp(12), 0, dp(24)) },
            row(column(text("Languages", 16, TEXT, true), homeState).w(lp(0, WRAP, 1f)), button("Manage") { Session.openLanguages() }).apply { setPadding(dp(16), dp(12), dp(12), dp(12)); background = shape(PANEL, 14, EDGE) },
            recents).apply { setPadding(dp(20), dp(28), dp(20), dp(24)) }
        return ScrollView(this).apply { setBackgroundColor(INK); addView(col) }
    }

    private fun showHome(on: Boolean) {
        home.visibility = if (on) View.VISIBLE else View.GONE
        if (!on) return
        address.setText(""); Session.stop(); web.onPause()
        recents.removeAllViews()
        val l = JSONArray(prefs.getString("recent", "[]"))
        if (l.length() > 0) recents.addView(text("Opened before", 16, TEXT, true).apply { setPadding(0, dp(26), 0, dp(6)) })
        for (i in 0 until l.length()) {
            val o = l.getJSONObject(i)
            recents.addView(column(text(o.optString("t"), 15).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END }, text(Uri.parse(o.optString("u")).host ?: "", 13, DIM))
                .apply { minimumHeight = dp(56); gravity = Gravity.CENTER_VERTICAL; background = press(INK, 8); setOnClickListener { open(o.optString("u")) } })
        }
    }

    private fun remember(u: String, t: String) {
        if (!u.startsWith("http") || u.length > 1500) return
        val old = JSONArray(prefs.getString("recent", "[]")); val l = JSONArray().put(JSONObject().put("u", u).put("t", t.ifBlank { u }))
        for (i in 0 until old.length()) if (l.length() < 8 && old.getJSONObject(i).optString("u") != u) l.put(old.getJSONObject(i))
        prefs.edit().putString("recent", l.toString()).apply()
    }

    private fun paste() {
        val s = getSystemService(ClipboardManager::class.java).primaryClip?.getItemAt(0)?.coerceToText(this)?.toString().orEmpty()
        val u = Regex("https?://\\S+").find(s)?.value
        if (u != null) open(u) else { address.requestFocus(); getSystemService(InputMethodManager::class.java).showSoftInput(address, 0); Toast.makeText(this, "No link is copied. Type or paste one on top.", Toast.LENGTH_LONG).show() }
    }

    private fun open(what: String) {
        val s = what.trim()
        val url = when {
            s.startsWith("http://") || s.startsWith("https://") -> s
            !s.contains(' ') && Regex("^[^/]+\\.[a-zA-Z]{2,}(/.*)?$").matches(s) -> "https://$s"
            else -> "https://www.google.com/search?q=" + URLEncoder.encode(s, "UTF-8")
        }
        showHome(false); web.onResume(); address.setText(url); address.clearFocus(); getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(address.windowToken, 0)
        web.loadUrl(url)
    }

    private fun toggle() { if (Session.mode != Session.Mode.OFF) Session.stop() else if (!noVideo()) Session.start() }
    private fun noVideo() = (home.visibility == View.VISIBLE).also { if (it) Toast.makeText(this, "Open a video link first.", Toast.LENGTH_SHORT).show() }

    private fun draw() {
        val f = Session.found
        srcChip.text = if (Session.source == "auto") (if (f == null) "Any language" else "Auto: ${Langs.name(f)}") else Langs.name(Session.source)
        srcChip.contentDescription = "Video language: ${srcChip.text}"
        val t = Langs.of(Session.target)!!; tgtChip.text = t.own; tgtChip.contentDescription = "Subtitles in ${t.en}"
        val on = Session.mode != Session.Mode.OFF
        go.text = if (on) "Stop subtitles" else "Start subtitles"
        go.background = press(if (on) RAISED else YELLOW, 12, if (on) EDGE else 0); go.setTextColor(if (on) TEXT else INK)
        find.text = if (Session.detecting) "Detecting" else "Detect language"
        val n = Session.note
        noteRow.visibility = if (n == null) View.GONE else View.VISIBLE
        note.text = n?.text ?: ""; noteAct.text = n?.action ?: ""; noteAct.visibility = if (n?.action == null) View.GONE else View.VISIBLE
        noteAct.setOnClickListener { n?.run?.invoke() }
        fullToggle.text = n?.text?.takeIf { on && it.length < 48 } ?: if (on) "Subtitles on" else "Subtitles off"
        val have = Tr.ready.filter { it != "en" && it != t.code }.map { Langs.name(it) }.sorted()
        homeState.text = if (have.isEmpty()) "None downloaded yet" else have.joinToString(", ") + " to " + t.en
    }

    private fun choices(l: List<Pair<String, String>>, cur: String, title: String, pick: (String) -> Unit) = sheet(title) { b, d ->
        for ((k, n) in l) b.addView(text(n, 17, if (k == cur) YELLOW else TEXT, k == cur).apply { gravity = Gravity.CENTER_VERTICAL; minHeight = dp(50); background = press(PANEL, 8); setOnClickListener { d.dismiss(); pick(k) } })
        b.addView(button("Download more languages") { d.dismiss(); Session.openLanguages() }.w(lp(MATCH, WRAP).pad(t = dp(10))))
    }
    private fun mine() = Langs.all.filter { it.code in Tr.ready }.map { it.code to if (it.own == it.en) it.en else "${it.en}  ${it.own}" }
    private fun chooseSource() = choices(listOf("auto" to "Any language (recognise it)") + mine(), Session.source, "The video is in") { Session.source = it }
    private fun chooseTarget() = choices(mine(), Session.target, "Show subtitles in") { Session.target = it }

    private fun look() = sheet("Subtitles") { b, _ ->
        fun slider(name: String, key: String, def: Int, lo: Int, hi: Int) {
            b.addView(text(name, 15).apply { setPadding(0, dp(8), 0, 0) })
            b.addView(SeekBar(this).apply { min = lo; max = hi; progress = prefs.getInt(key, def); minimumHeight = dp(44); contentDescription = name
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener { override fun onProgressChanged(s: SeekBar?, v: Int, u: Boolean) { prefs.edit().putInt(key, v).apply(); subs.style() }; override fun onStartTrackingTouch(s: SeekBar?) {}; override fun onStopTrackingTouch(s: SeekBar?) {} }) })
        }
        slider("Size", "size", 20, 14, 40); slider("Dark background", "shade", 80, 0, 100)
        fun tick(name: String, get: Boolean, set: (Boolean) -> Unit) = b.addView(Switch(this).apply { text = name; textSize = 15f; setTextColor(TEXT); isChecked = get; minHeight = dp(52); setOnCheckedChangeListener { _, v -> set(v) } })
        tick("Show the original words too", prefs.getBoolean("orig", !Proof.active)) { prefs.edit().putBoolean("orig", it).apply(); subs.style() }
        tick("Use the video's own captions when it has them", Session.useCaptions) { Session.useCaptions = it }
        b.addView(button(if (Proof.key.isEmpty()) "Proofread live with Gemini" else "Live proofreading: " + if (Proof.active) "on" else "off", Proof.key.isEmpty()) { proofSheet { draw() } }.w(lp(MATCH, WRAP).pad(t = dp(6))))
        b.addView(row(button("Put subtitles back in place") { subs.home() }.w(lp(0, WRAP, 1f)), button("All lines") { transcript() }).w(lp(MATCH, WRAP).pad(t = dp(10))))
    }

    /** Everything said so far, to read back or copy. */
    private fun transcript() {
        val l = Session.history.toList()
        sheet("What was said") { b, d ->
            if (l.isEmpty()) b.addView(text("Lines appear here once subtitles have run.", 15, DIM))
            for (x in l.takeLast(150)) b.addView(column(text(x.text, 16), text(x.original, 13, DIM)).apply { setPadding(0, dp(6), 0, dp(6)) })
            if (l.isNotEmpty()) b.addView(button("Copy all", true) {
                getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Subtitles", l.joinToString("\n\n") { it.text + "\n" + it.original })); d.dismiss()
            }.w(lp(MATCH, WRAP).pad(t = dp(10))))
        }
    }

    // ---- hearing the video

    private fun askSound() {
        val want = arrayListOf(Manifest.permission.RECORD_AUDIO); if (Build.VERSION.SDK_INT >= 33) want.add(Manifest.permission.POST_NOTIFICATIONS)
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) requestPermissions(want.toTypedArray(), 7) else askCapture()
    }
    override fun onRequestPermissionsResult(r: Int, p: Array<out String>, g: IntArray) {
        if (r != 7) return
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) askCapture() else Session.refused()
    }
    private fun askCapture() {
        val m = getSystemService(MediaProjectionManager::class.java)
        startActivityForResult(if (Build.VERSION.SDK_INT >= 34) m.createScreenCaptureIntent(MediaProjectionConfig.createConfigForDefaultDisplay()) else m.createScreenCaptureIntent(), 8)
    }
    @Deprecated("Deprecated in Java") override fun onActivityResult(r: Int, code: Int, data: Intent?) {
        super.onActivityResult(r, code, data)
        if (r == 8) { if (code == RESULT_OK && data != null) { if (Session.mode == Session.Mode.LISTENING) ListenService.start(this, code, data) } else Session.refused() }
    }

    // ---- the web page

    private fun setUpWeb() {
        web.setBackgroundColor(INK)
        web.settings.apply {
            javaScriptEnabled = true; domStorageEnabled = true; useWideViewPort = true; loadWithOverviewMode = true; builtInZoomControls = true; displayZoomControls = false
            setSupportMultipleWindows(true); javaScriptCanOpenWindowsAutomatically = false; mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
            userAgentString = userAgentString.replace("; wv", "").replace(Regex("Version/\\S+ "), "")
        }
        CookieManager.getInstance().setAcceptThirdPartyCookies(web, true)
        if (WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER) && WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
            WebViewCompat.addWebMessageListener(web, "dubBridge", setOf("*")) { _, m, _, mainFrame, reply -> fromPage(m.data ?: return@addWebMessageListener, mainFrame, reply) }
            WebViewCompat.addDocumentStartJavaScript(web, assets.open("captions.js").bufferedReader().readText(), setOf("*"))
        }
        web.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(v: WebView, r: WebResourceRequest): Boolean {
                val u = r.url.toString()
                if (u.startsWith("http")) return false
                // Links that try to open another app: stay here when the page offers a web address too.
                if (u.startsWith("intent:")) try { Intent.parseUri(u, 0).getStringExtra("browser_fallback_url")?.takeIf { it.startsWith("http") }?.let { v.loadUrl(it) } } catch (_: Exception) {}
                return true
            }
            override fun onPageStarted(v: WebView, u: String, f: android.graphics.Bitmap?) { // The page's script can speak up before this call arrives, so its frames are kept and simply asked again.
                subs.under = 0f; Session.playing = false; bar.visibility = View.VISIBLE; Session.newPage(); tellPage() }
            override fun doUpdateVisitedHistory(v: WebView, u: String, again: Boolean) { if (!address.hasFocus() && home.visibility != View.VISIBLE) address.setText(u) }
            override fun onPageFinished(v: WebView, u: String) { bar.visibility = View.INVISIBLE; remember(v.url ?: u, v.title ?: "") }
            override fun onRenderProcessGone(v: WebView, d: RenderProcessGoneDetail): Boolean { Session.stop(); (v.parent as? ViewGroup)?.removeView(v); v.destroy(); recreate(); return true }
        }
        web.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(v: WebView, p: Int) { bar.progress = p; if (p >= 100) bar.visibility = View.INVISIBLE }
            override fun onReceivedTitle(v: WebView, t: String?) { Proof.title = t ?: ""; v.url?.let { remember(it, t ?: "") } }
            override fun onShowCustomView(v: View, cb: CustomViewCallback) { if (fullView != null) { cb.onCustomViewHidden(); return }; wide(v, cb) }
            override fun onHideCustomView() = upright()
            override fun onPermissionRequest(r: PermissionRequest) { if (r.resources.all { it == PermissionRequest.RESOURCE_PROTECTED_MEDIA_ID }) r.grant(r.resources) else r.deny() }
            override fun onCreateWindow(v: WebView, dialog: Boolean, tapped: Boolean, msg: android.os.Message): Boolean {
                // New windows open here when a finger asked for them on the same site; others are usually ads.
                if (!tapped) return false
                val probe = WebView(this@MainActivity)
                probe.webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(p: WebView, r: WebResourceRequest): Boolean { arrive(r.url); p.post { p.destroy() }; return true }
                }
                (msg.obj as WebView.WebViewTransport).webView = probe; msg.sendToTarget(); return true
            }
        }
        web.setDownloadListener { u, _, _, _, _ -> Toast.makeText(this, "This link is a file, not a page: ${Uri.parse(u).lastPathSegment}", Toast.LENGTH_LONG).show() }
    }

    private fun arrive(u: Uri) {
        if (u.scheme != "http" && u.scheme != "https") return
        fun site(h: String?) = (h ?: "").split('.').takeLast(2).joinToString(".")
        if (site(u.host) == site(Uri.parse(web.url ?: "").host) || web.url?.contains("google.") == true) { web.loadUrl(u.toString()); return }
        sheet("Open another site?") { b, d ->
            b.addView(text("This page wants to open ${u.host}. It may be an ad.", 15, DIM).apply { setPadding(0, 0, 0, dp(14)) })
            b.addView(row(button("Open it") { d.dismiss(); web.loadUrl(u.toString()) }.w(lp(0, WRAP, 1f)), button("Stay here", true) { d.dismiss() }.w(lp(0, WRAP, 1f))))
        }
    }

    private fun fromPage(s: String, mainFrame: Boolean, reply: JavaScriptReplyProxy) {
        val o = try { JSONObject(s) } catch (_: Exception) { return }
        when (o.optString("t")) {
            "hello" -> { frames.add(reply); while (frames.size > 40) frames.remove(frames.first()); tell(reply) }
            "caps" -> Session.captions(o.optString("lang"), o.optString("label").take(40))
            "cap" -> Session.caption(o.optString("text").take(600), o.optString("lang"), o.optBoolean("roll"))
            "ahead" -> o.optJSONArray("lines")?.let { a -> Session.ahead((0 until minOf(a.length(), 60)).map { a.optString(it).take(600) }) }
            "ack" -> if (mainFrame) Session.pageLooks()
            "seek" -> Session.jumped()
            "playing" -> Session.playing = true
            "paused" -> Session.playing = false
            "rect" -> if (mainFrame) subs.under = o.optDouble("y", 0.0).toFloat().let { if (it in 0.1f..0.8f) it else 0f }
        }
    }
    private fun tell(r: JavaScriptReplyProxy) = try {
        val on = Session.mode == Session.Mode.LOOKING || Session.mode == Session.Mode.CAPTIONS
        r.postMessage(JSONObject().put("on", on).put("src", Session.source).put("tgt", Session.target).toString()); true
    } catch (_: Throwable) { false }
    private fun tellPage() { frames.toList().forEach { if (!tell(it)) frames.remove(it) } }

    private fun wide(v: View, cb: WebChromeClient.CustomViewCallback) {
        fullView = v; fullDone = cb; full.addView(v, MATCH, MATCH); full.visibility = View.VISIBLE; fullToggle.visibility = View.VISIBLE
        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        window.insetsBars(false); subs.wide = true; fit()
    }
    private fun upright() {
        val v = fullView ?: return
        fullView = null; full.removeView(v); full.visibility = View.GONE; fullToggle.visibility = View.GONE; fullDone?.onCustomViewHidden(); fullDone = null
        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        window.insetsBars(true); subs.wide = false; root.requestApplyInsets(); fit()
    }
    @Suppress("DEPRECATION")
    private fun Window.insetsBars(show: Boolean) {
        decorView.systemUiVisibility = if (show) 0 else View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or
            View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_LAYOUT_STABLE
    }

    override fun onConfigurationChanged(n: Configuration) { super.onConfigurationChanged(n); root.post { fit() } }
    @Deprecated("Deprecated in Java") override fun onBackPressed() {
        when { fullView != null -> upright(); home.visibility == View.VISIBLE -> { @Suppress("DEPRECATION") super.onBackPressed() }; web.canGoBack() -> web.goBack(); else -> showHome(true) }
    }
    private val packs = { draw() }
    override fun onResume() { super.onResume(); Tr.watchers.add(packs); Tr.refresh(); if (home.visibility != View.VISIBLE) web.onResume(); draw() }
    override fun onPause() { super.onPause(); Tr.watchers.remove(packs) }
    override fun onDestroy() { if (isFinishing) Session.stop(); super.onDestroy() }
}
