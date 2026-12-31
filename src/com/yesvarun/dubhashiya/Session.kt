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
    class Line(val at: Long, val original: String, var text: String)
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
    var onLine: (before: String, now: String, original: String, checked: Boolean) -> Unit = { _, _, _, _ -> }   // checked: "before" is proofread and "now" is only a draft
    var askKey: () -> Unit = {}
    var askPage: () -> Unit = {}                      // tell the page's script to start or stop
    var askSound: () -> Unit = {}                     // ask Android for the video's sound
    var stopSound: () -> Unit = {}

    @Volatile private var ear: Ear? = null
    private var evidence = StringBuilder()
    private var rival: String? = null; private var rivalHits = 0
    private var seg = 0
    private var busy = false
    private class Job(val text: String, val final: Boolean, val seg: Int, val from: String, val id: Int = 0)
    private val finals = ArrayDeque<Job>(); private var live: Job? = null
    private var before = ""; private var now = ""; private var orig = ""
    private var capText = ""; private var capPart = ""

    private fun prefs() = c.getSharedPreferences("app", 0)
    var source: String get() = prefs().getString("src", "auto")!!; set(v) { prefs().edit().putString("src", v).apply(); relearn(); askPage(); change() }
    var target: String get() = prefs().getString("tgt", "hi")!!; set(v) { prefs().edit().putString("tgt", v).apply(); wipe(); askPage(); change() }
    var useCaptions: Boolean get() = prefs().getBoolean("caps", true); set(v) = prefs().edit().putBoolean("caps", v).apply()
    val lang: String? get() = if (source == "auto") found else source

    fun init(ctx: Context) {
        c = ctx.applicationContext; Tr.refresh(); Proof.init(c)
        Proof.onChecked = { checked(it) }; Proof.onFailed = { unchecked(it) }; Proof.onAhead = { capNow() }
        Proof.onTrouble = { why, key -> if (mode != Mode.OFF) { if (key) say(why, "Fix the key") { askKey() } else { say(why); val n = note; main.postDelayed({ if (note === n) say(null) }, 8000) } } }
    }
    /** A proofreader is at work on this language. */
    private val proof get() = Proof.active && lang != target
    private fun change() = onChange()
    private fun say(t: String?, action: String? = null, run: (() -> Unit)? = null) { note = t?.let { Note(it, action, run) }; if (BuildConfig.DEBUG) android.util.Log.i("DubNote", "$t [$action]"); change() }

    // ---- starting and stopping

    fun start() {
        if (mode != Mode.OFF) return
        wipe(); relearn()
        if (target !in Tr.ready) return needPack(target)
        if (!useCaptions) return listen()
        if (!Proof.active && !offered) { offered = true; main.postDelayed({ if (mode != Mode.OFF && note == null && !Proof.active) { say("Rough translation? Gemini can proofread it live.", "Set up") { askKey() }; val n = note; main.postDelayed({ if (note === n) say(null) }, 15000) } }, 14000) }
        mode = Mode.LOOKING; say("Looking for captions on the page"); askPage()
        main.postDelayed(looked, 8000)
    }
    private var offered = false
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
        val e = Ear(c, Proof.active, { t, f, s -> main.post { heard(t, f, s) } }, { why -> main.post { stop(); say(why, "Languages") { openLanguages() } } })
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
        stopSound(); Proof.forget(false); wipe(); say(null)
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

    fun heard(text: String, final: Boolean, sound: FloatArray?) {
        if (mode != Mode.LISTENING) return
        learn(text, final)
        val l = lang
        if (proof) { take(text, final, sound, l == null || Langs.fits(text, l)); if (note?.text?.startsWith("Listening to") == true) say(null); return }
        checkedLook = false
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

    // ---- the proofread way: the draft is small and quick, the checked line is the one to read

    private var lastId = 0; private var firstId = 1
    private val lines = HashMap<Int, Line>()            // lines that wait for the proofreader
    private var shown = 0                               // newest checked line on the screen
    private var checkedLook = false

    /** One piece of speech. [clear] is false when the ear wrote it in the wrong letters: no draft then, but the proofreader can still hear it. */
    private fun take(text: String, final: Boolean, sound: FloatArray?, clear: Boolean) {
        checkedLook = true
        if (!final) { if (clear) translate(text, false); return }
        if (!clear && sound == null) return
        val id = ++lastId
        lines[id] = Line(System.currentTimeMillis(), text, "").also { history.add(it) }
        if (clear) { draftId = id; translate(text, true, id) } else seg++
        Proof.add(Proof.Line(id, text, sound))
    }

    private fun checked(l: List<Pair<Int, String>>) {
        if (mode == Mode.OFF) { l.forEach { (id, t) -> put(id, t) }; return }
        val good = l.filter { it.first >= firstId && it.second.isNotEmpty() }
        l.forEach { (id, t) -> put(id, t) }
        if (l.any { it.first == capId && it.second.isNotEmpty() } && mode == Mode.CAPTIONS && !rolling) { shown = capId; now = l.first { it.first == capId }.second; orig = capText.replace('\n', ' '); show(); return }
        if (rolling || mode == Mode.LISTENING) {
            if (l.isNotEmpty()) shown = maxOf(shown, l.last().first)
            if (shown == lastId && draftId != 0) { now = ""; draftId = 0 }
            if (good.isNotEmpty()) before = good.takeLast(2).joinToString(" ") { it.second }
            show()
        }
    }
    private fun put(id: Int, t: String) { val x = lines.remove(id) ?: return; if (t.isNotEmpty()) x.text = t else if (x.text.isEmpty()) history.remove(x) }

    /** No answer from the proofreader: the draft has to do. */
    private fun unchecked(ids: List<Int>) {
        for (id in ids) { if (lines[id]?.text?.isEmpty() == true) { late.add(id); continue }; val x = lines.remove(id) ?: continue
            if (id >= firstId && id > shown && x.text.isNotEmpty() && mode != Mode.OFF && (rolling || mode == Mode.LISTENING)) { shown = id; before = x.text; if (draftId == id) { now = ""; draftId = 0 }; show() } }
    }
    private val late = HashSet<Int>()                   // the proofreader failed before the draft was there
    private var draftId = 0                             // the finished line whose draft is on the screen, 0 while it is still being said

    // Captions that roll on word by word, as YouTube draws them: a line is done once another follows it or it stands still.
    private var rolling = false
    private val rolled = ArrayDeque<String>()
    private var tail = ""
    private val still = Runnable { if (tail.isNotEmpty() && mode == Mode.CAPTIONS) { val t = tail; tail = ""; lineDone(t) } }
    private fun lineDone(t: String) { if (t in rolled) return; rolled.addLast(t); if (rolled.size > 6) rolled.removeFirst(); take(t, true, null, true) }
    private fun roll(text: String) {
        val l = text.lines().map { it.trim() }.filter { it.isNotEmpty() }; if (l.isEmpty()) return
        l.dropLast(1).forEach { lineDone(it) }
        main.removeCallbacks(still)
        if (l.last() in rolled) return
        tail = l.last(); take(tail, false, null, true); main.postDelayed(still, 900)
    }

    private var capId = 0
    /** The caption on the screen now, proofread beforehand if the page gave its captions in advance. */
    private fun capNow(): Boolean {
        val flat = capText.replace('\n', ' '); if (flat.isBlank() || mode != Mode.CAPTIONS || rolling) return false
        val t = Proof.ready(flat) ?: return false
        if (now != t) { before = ""; now = t; orig = flat; live = null; seg++; show() }
        return true
    }
    /** Captions of the coming minutes. */
    fun ahead(l: List<String>) { if ((mode == Mode.CAPTIONS || mode == Mode.LOOKING) && proof) Proof.ahead(l.map { it.trim().replace('\n', ' ') }.filter { it.isNotBlank() }) }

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

    fun caption(text: String, lang: String, roll: Boolean) {
        if (mode == Mode.LOOKING && text.isNotBlank()) captions(lang, "")
        if (mode != Mode.CAPTIONS || text == capText) return
        rolling = roll && proof
        if (rolling) { capText = text; if (text.isBlank()) { main.postDelayed(clearSoon, 4000); return }; capSeen = true; if (note?.text == NOPLAY) say(null); learn(text.replace('\n', ' '), false); roll(text); return }
        checkedLook = false
        // Captions that grow word by word are one sentence; anything else starts a new one.
        val grows = text.startsWith(capText) && capText.isNotEmpty()
        if (!grows && capText.isNotEmpty()) { remember(capText); seg++; before = "" ; now = "" }
        capText = text
        if (text.isBlank()) { main.postDelayed(clearSoon, 700); return }
        capSeen = true; if (note?.text == NOPLAY) say(null)
        val flat = text.replace('\n', ' ')
        learn(flat, !grows); capId = 0
        if (proof) {
            if (capNow()) return
            if (!Proof.coming(flat)) { capId = ++lastId; Proof.add(Proof.Line(capId, flat, null)) }
        }
        translate(flat, false)
    }
    private fun remember(t: String) { if (now.isNotEmpty()) keep(t.replace('\n', ' '), now) }
    private fun keep(o: String, t: String) { history.add(Line(System.currentTimeMillis(), o, t)); if (history.size > 2000) history.removeAt(0) }

    /** The page changed or the viewer jumped: what was half said no longer counts. */
    fun jumped() { ear?.clear(); Proof.forget(false); wipe() }
    fun newPage() {
        Proof.forget(true); wipe(); if (source == "auto") relearn()
        if (mode == Mode.CAPTIONS) { mode = Mode.LOOKING; main.removeCallbacks(looked); main.postDelayed({ if (mode == Mode.LOOKING) say("No captions found on this page.", "Listen instead") { listen() } }, 6000) }
    }

    // ---- translating, one at a time: whole sentences always, half sentences only the newest

    private fun translate(text: String, final: Boolean, id: Int = 0) {
        main.removeCallbacks(clearSoon)
        val from = lang
        if (from == null) { orig = text; show(); if (final) seg++; return }
        val j = Job(text, final, seg, from, id)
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
                if (j.id != 0) {        // a draft: it stays small until the proofreader's line comes
                    lines[j.id]?.let { if (t != null && it.text.isEmpty()) it.text = t }
                    if (late.remove(j.id)) unchecked(listOf(j.id))
                    else if (j.id > shown && j.seg == seg - 1) { if (t != null) now = t; draftId = j.id; orig = j.text }
                }
                else if (checkedLook && proof) { if (t != null) now = t; draftId = 0; orig = j.text }
                else if (!checkedLook && proof && Proof.ready(j.text) != null) {}      // the proper line got there first
                else if (j.final) { if (t != null) { before = t; keep(j.text, t) }; if (j.seg == seg - 1) { now = ""; orig = j.text } }
                else { if (t != null) now = t; orig = j.text }
                show()
            }
            pump()
        }
    }

    private fun show() {
        if (BuildConfig.DEBUG) android.util.Log.i("DubLine", "$mode $lang${if (checkedLook) " checked" else ""} | $before | $now | $orig")
        onLine(before, now, orig, checkedLook)
        main.removeCallbacks(clearSoon)
        if (mode == Mode.LISTENING) main.postDelayed(clearSoon, if (checkedLook) 10000 else 7000)
    }
    private val clearSoon = Runnable { wipeLines() }
    private fun wipeLines() { before = ""; now = ""; orig = ""; draftId = 0; onLine("", "", "", checkedLook) }
    private fun wipe() { main.removeCallbacks(flush); carry = ""; finals.clear(); live = null; seg++; capText = ""; firstId = lastId + 1; shown = lastId; tail = ""; rolled.clear(); main.removeCallbacks(still); checkedLook = false; wipeLines() }
}
