package com.yesvarun.dubhashiya

import android.annotation.SuppressLint
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock

/** The live job: takes words from the ear or from a page's captions, works out the language, translates, and hands lines to the screen. Main thread only, except [sound]. */
@SuppressLint("StaticFieldLeak")
object Session {
    enum class Mode { OFF, LOOKING, CAPTIONS, LISTENING }
    class Line(val at: Long, val original: String, val text: String)
    class Note(val text: String, val action: String? = null, val run: (() -> Unit)? = null)

    private val main = Handler(Looper.getMainLooper())
    private lateinit var c: Context
    var mode = Mode.OFF; private set
    var note: Note? = null; private set
    var found: String? = null; private set            // language worked out while on Auto
    var sure = 0f; private set
    var detecting = false; private set
    val history = ArrayList<Line>()
    var playing = false                               // as far as the page tells us
    private const val NOPLAY = "Press play. Subtitles start with the video."
    var onChange: () -> Unit = {}                     // buttons and status
    var onLine: (before: String, now: String, original: String) -> Unit = { _, _, _ -> }
    var askPage: () -> Unit = {}                      // tell the page's script to start or stop
    var askSound: () -> Unit = {}                     // ask Android for the video's sound
    var stopSound: () -> Unit = {}

    @Volatile private var ear: Ear? = null
    private var evidence = StringBuilder()
    private var rival: String? = null; private var rivalHits = 0
    private var seg = 0
    private var busy = false
    private class Job(val text: String, val final: Boolean, val seg: Int, val from: String)
    private val finals = ArrayDeque<Job>(); private var live: Job? = null
    private var before = ""; private var now = ""; private var orig = ""
    private var capText = ""; private var capPart = ""

    private fun prefs() = c.getSharedPreferences("app", 0)
    var source: String get() = prefs().getString("src", "auto")!!; set(v) { prefs().edit().putString("src", v).apply(); relearn(); askPage(); change() }
    var target: String get() = prefs().getString("tgt", "hi")!!; set(v) { prefs().edit().putString("tgt", v).apply(); wipe(); askPage(); change() }
    var useCaptions: Boolean get() = prefs().getBoolean("caps", true); set(v) = prefs().edit().putBoolean("caps", v).apply()
    val lang: String? get() = if (source == "auto") found else source

    fun init(ctx: Context) { c = ctx.applicationContext; Tr.refresh() }
    private fun change() = onChange()
    private fun say(t: String?, action: String? = null, run: (() -> Unit)? = null) { note = t?.let { Note(it, action, run) }; if (BuildConfig.DEBUG) android.util.Log.i("DubNote", "$t [$action]"); change() }

    // ---- starting and stopping

    fun start() {
        if (mode != Mode.OFF) return
        wipe(); relearn()
        if (target !in Tr.ready) return needPack(target)
        if (!useCaptions) return listen()
        mode = Mode.LOOKING; say("Looking for captions on the page"); askPage()
        main.postDelayed(looked, 8000)
    }
    /** The page is loaded and has started to look: give it a moment, YouTube lists its captions late. */
    fun pageLooks() { if (mode == Mode.LOOKING) { main.removeCallbacks(looked); main.postDelayed(looked, 2000) } }
    private val looked = Runnable { if (mode == Mode.LOOKING) listen() }

    /** Follows the sound of the video instead of its captions. */
    fun listen() {
        main.removeCallbacks(looked)
        if (!Packs.ready(c, Packs.omni) && !Packs.ready(c, Packs.sense)) {
            stop(); return say("This video has no captions, so the app has to listen. That needs the listening pack.", "Get it") { openLanguages() }
        }
        mode = Mode.LISTENING; askPage(); say("Waiting for Android's permission to hear the video"); askSound()
    }

    fun refused() { stop(); say("The app may not hear the video. Tap Start again and choose Start or Allow.") }

    /** Sound is flowing from now on. */
    fun hearing() {
        val e = Ear(c, { t, f -> main.post { heard(t, f) } }, { why -> main.post { stop(); say(why, "Languages") { openLanguages() } } })
        ear = e; say("Getting ready to listen")
        e.open { main.post { if (ear === e) { e.lang = lang; loudAt = 0; startedAt = SystemClock.elapsedRealtime(); say(waitingWords()); main.postDelayed(quiet, 9000) } } }
    }

    private fun waitingWords() = if (lang == null) "Listening for the language" else "Listening to ${Langs.name(lang)}"
    private var startedAt = 0L
    @Volatile private var loudAt = 0L
    private val quiet = Runnable { if (mode == Mode.LISTENING && loudAt == 0L) say(if (playing) "The video plays but no sound comes. Make sure it is not muted." else NOPLAY) }

    fun sound(s: FloatArray) {
        if (loudAt == 0L && s.any { it > 0.003f || it < -0.003f }) { loudAt = SystemClock.elapsedRealtime(); main.post { if (mode == Mode.LISTENING && note?.text?.let { it == NOPLAY || it.startsWith("The video plays") } == true) say(waitingWords()) } }
        ear?.feed(s)
    }

    fun stop() {
        main.removeCallbacks(looked); main.removeCallbacks(quiet)
        val was = mode; mode = Mode.OFF; detecting = false; ear?.close(); ear = null
        if (was != Mode.OFF) askPage()
        stopSound(); wipe(); say(null)
    }

    /** Android ended the sound capture (screen locked, or stopped from the notification). */
    fun soundEnded() { if (mode == Mode.LISTENING) { stop(); say("Listening stopped. Tap Start to go on.") } }

    fun openLanguages() = c.startActivity(android.content.Intent(c, LanguagesActivity::class.java).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))

    // ---- language

    private fun relearn() { found = null; sure = 0f; evidence.clear(); rival = null; rivalHits = 0; ear?.lang = lang; capPart = "" }

    /** The Detect button: forget the language and work it out from what is being said now. */
    fun detect() {
        prefs().edit().putString("src", "auto").apply(); relearn(); detecting = true
        if (mode == Mode.OFF) { start(); if (mode != Mode.OFF) detecting = true } else { say("Listening for the language"); if (mode == Mode.CAPTIONS && capText.isNotEmpty()) learn(capText, true) }
        change()
    }

    private fun learn(text: String, final: Boolean) {
        if (source != "auto") return
        val probe = if (found == null) (evidence.toString() + " " + text).trim() else text
        if (final && found == null) evidence.append(' ').append(text)
        val cjk = probe.any { Character.UnicodeScript.of(it.code) in DENSE }
        if (probe.count { it.isLetter() } < (if (cjk) 5 else 14)) return
        Tr.identify(probe) { code, conf ->
            if (code == null || source != "auto") return@identify
            // Letters like Tamil or Korean settle it at once; Latin or Arabic letters need more words unless it is very clear.
            if (found == null) { if (conf >= 0.9f || conf >= 0.6f && probe.length >= 150) settle(code, conf) }
            else if (final && code != found && !same(code, found!!) && conf >= 0.8f) {
                rivalHits = if (rival == code) rivalHits + 1 else 1; rival = code
                if (rivalHits >= 2) settle(code, conf)
            } else if (final) rivalHits = 0
        }
    }
    private val DENSE = setOf(Character.UnicodeScript.HAN, Character.UnicodeScript.HIRAGANA, Character.UnicodeScript.KATAKANA, Character.UnicodeScript.HANGUL)
    // Hindi and Urdu, written in the same letters, sound the same to the listening pack.
    private fun same(a: String, b: String) = setOf(a, b) == setOf("hi", "ur")

    private fun settle(code: String, conf: Float) {
        found = code; sure = conf; rival = null; rivalHits = 0; ear?.lang = code; detecting = false; evidence.clear()
        if (code != target && code !in Tr.ready) return needPack(code)
        if (orig.isNotEmpty() && now.isEmpty() && before.isEmpty()) translate(orig, false)
        val l = Langs.of(code)!!
        say("This is ${l.en}" + (if (l.own != l.en) " (${l.own})" else ""))
        val n = note; main.postDelayed({ if (note === n) say(null) }, 6000)
    }

    private fun needPack(code: String) {
        val l = Langs.name(code)
        if (code in Tr.busy) return say("Downloading $l")
        say((if (code == found) "This is $l. " else "") + "Its translation pack is not on the phone yet.", "Download $l") {
            say("Downloading $l"); Tr.download(code) { ok -> if (ok) { say("$l is ready"); main.postDelayed({ if (note?.text == "$l is ready") say(null) }, 4000) } else say("$l did not download. Check the internet.", "Try again") { needPack(code); note?.run?.invoke() } }
        }
    }

    // ---- words coming in

    private var carry = ""
    private val flush = Runnable { val t = carry; carry = ""; if (t.isNotEmpty() && mode == Mode.LISTENING) translate(t, true) }

    fun heard(text: String, final: Boolean) {
        if (mode != Mode.LISTENING) return
        learn(text, final)
        val l = lang
        if (l != null && !Langs.fits(text, l)) return
        val all = if (carry.isEmpty()) text else if (l == "ja" || l == "zh") carry + text else "$carry $text"
        main.removeCallbacks(flush)
        // A pause after a comma or a few words is not the end of the sentence. Wait for the rest: whole sentences translate far better.
        val words = all.count { it.isLetter() }
        if (final && l != null && all.length < 160 && (all.last() in ",，、،" || words < if (l in Ear.CJK) 8 else 16)) {
            carry = all; translate(all, false); main.postDelayed(flush, 2500)
        } else { if (final) carry = ""; translate(all, final) }
        if (note?.text?.startsWith("Listening to") == true) say(null)
    }

    /** From the page's script. */
    fun captions(lang: String, label: String) {
        if (mode == Mode.LOOKING) { mode = Mode.CAPTIONS; main.removeCallbacks(looked); capSeen = false
            say("Using the video's own captions" + if (label.isNotBlank()) " ($label)" else "")
            val n = note
            main.postDelayed({ if (note === n) { if (capSeen) say(null) else if (!playing) say(NOPLAY) else say("Using the video's own captions. None are showing yet.", "Listen instead") { listen() } } }, 9000) }
        if (mode == Mode.CAPTIONS) { val l = Langs.norm(lang); if (source == "auto" && Langs.of(l) != null && l != "" && !detecting) settleQuietly(l) }
    }
    private var capSeen = false
    private fun settleQuietly(l: String) { if (found == l) return; found = l; sure = 1f; if (l != target && l !in Tr.ready) needPack(l) else change() }

    fun caption(text: String, lang: String) {
        if (mode == Mode.LOOKING && text.isNotBlank()) captions(lang, "")
        if (mode != Mode.CAPTIONS || text == capText) return
        // Captions that grow word by word are one sentence; anything else starts a new one.
        val grows = text.startsWith(capText) && capText.isNotEmpty()
        if (!grows && capText.isNotEmpty()) { remember(capText); seg++; before = "" ; now = "" }
        capText = text
        if (text.isBlank()) { main.postDelayed(clearSoon, 700); return }
        capSeen = true; if (note?.text == NOPLAY) say(null)
        val flat = text.replace('\n', ' ')
        learn(flat, !grows); translate(flat, false)
    }
    private fun remember(t: String) { if (now.isNotEmpty()) keep(t.replace('\n', ' '), now) }
    private fun keep(o: String, t: String) { history.add(Line(System.currentTimeMillis(), o, t)); if (history.size > 2000) history.removeAt(0) }

    /** The page changed or the viewer jumped: what was half said no longer counts. */
    fun jumped() { ear?.clear(); wipe() }
    fun newPage() {
        wipe(); if (source == "auto") relearn()
        if (mode == Mode.CAPTIONS) { mode = Mode.LOOKING; main.removeCallbacks(looked); main.postDelayed({ if (mode == Mode.LOOKING) say("No captions found on this page.", "Listen instead") { listen() } }, 6000) }
    }

    // ---- translating, one at a time: whole sentences always, half sentences only the newest

    private fun translate(text: String, final: Boolean) {
        main.removeCallbacks(clearSoon)
        val from = lang
        if (from == null) { orig = text; show(); if (final) seg++; return }
        val j = Job(text, final, seg, from)
        if (final) { finals.addLast(j); live = null; seg++ } else live = j
        pump()
    }

    private fun pump() {
        if (busy) return
        val j = finals.removeFirstOrNull() ?: live?.also { live = null } ?: return
        busy = true
        Tr.translate(j.text, j.from, target) { t ->
            busy = false
            if (mode != Mode.OFF && (j.final || j.seg == seg)) {
                if (j.final) { if (t != null) { before = t; keep(j.text, t) }; if (j.seg == seg - 1) { now = ""; orig = j.text } }
                else { if (t != null) now = t; orig = j.text }
                show()
            }
            pump()
        }
    }

    private fun show() {
        if (BuildConfig.DEBUG) android.util.Log.i("DubLine", "$mode $lang | $before | $now | $orig")
        onLine(before, now, orig)
        main.removeCallbacks(clearSoon)
        if (mode == Mode.LISTENING) main.postDelayed(clearSoon, 7000)
    }
    private val clearSoon = Runnable { wipeLines() }
    private fun wipeLines() { before = ""; now = ""; orig = ""; onLine("", "", "") }
    private fun wipe() { main.removeCallbacks(flush); carry = ""; finals.clear(); live = null; seg++; capText = ""; wipeLines() }
}
