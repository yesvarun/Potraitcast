package com.yesvarun.dubhashiya

import android.app.Activity
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView

/** First stop: pick the reading language, download the languages of the videos, get the listening pack. */
class LanguagesActivity : Activity() {
    private val h = Handler(Looper.getMainLooper())
    private lateinit var reads: TextView
    private lateinit var readState: TextView
    private lateinit var done: TextView
    private lateinit var missing: TextView
    private val rows = HashMap<String, TextView>()
    private val cards = ArrayList<() -> Unit>()
    private val redraw = { draw() }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        Session.init(this)
        val list = column().apply { setPadding(dp(20), dp(20), dp(20), dp(24)) }
        list.addView(text("Languages", 28, TEXT, true))
        list.addView(text("Download once. After that, the app hears and translates on the phone itself.", 15, DIM).apply { setPadding(0, dp(4), 0, 0) })

        head(list, "I read in")
        reads = text("", 18, YELLOW, true); readState = text("", 13, DIM)
        list.addView(row(column(reads, readState).w(lp(0, WRAP, 1f)), button("Change") { chooseRead() }).apply { setPadding(dp(16), dp(12), dp(12), dp(12)); background = shape(PANEL, 14, EDGE) })

        head(list, "Live proofreading")
        val ps = text("", 13, DIM); val pb = button("") { proofSheet { draw() } }
        cards.add { ps.put(if (Proof.active) "On. Gemini writes each line properly." else if (Proof.key.isNotEmpty()) "Off" else "Makes the subtitles far easier to follow. Needs your Gemini key and internet."); ps.setTextColor(if (Proof.active) GREEN else DIM); pb.put(if (Proof.key.isEmpty()) "Set up" else "Change") }
        list.addView(row(column(text("Gemini proofreader", 16, TEXT, true), ps).w(lp(0, WRAP, 1f)), pb).apply { setPadding(dp(16), dp(12), dp(12), dp(12)); background = shape(PANEL, 14, EDGE) })

        head(list, "Listening packs")
        list.addView(card(Packs.omni)); list.addView(card(Packs.sense), lp(MATCH, WRAP).pad(t = dp(10)))

        head(list, "My videos are in")
        list.addView(text("About 30 MB each.", 13, DIM).apply { setPadding(0, 0, 0, dp(4)) })
        for ((g, l) in Langs.all.groupBy { it.group }) {
            list.addView(text(g, 13, DIM, true).apply { setPadding(0, dp(16), 0, dp(4)) })
            for (x in l) list.addView(langRow(x))
        }
        missing = text("", 13, DIM).apply { gravity = Gravity.CENTER; setPadding(0, 0, 0, dp(8)) }
        done = button("Open the browser", true) { finish() }
        val foot = column(missing, done).apply { setPadding(dp(20), dp(12), dp(20), dp(12)); setBackgroundColor(PANEL) }
        setContentView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setBackgroundColor(INK); fitsSystemWindows = true
            addView(ScrollView(context).apply { addView(list) }, lp(MATCH, 0, 1f)); addView(foot, lp(MATCH, WRAP))
        })
    }

    private fun head(to: LinearLayout, s: String) = to.addView(text(s, 18, TEXT, true).apply { setPadding(0, dp(28), 0, dp(10)) })

    private fun langRow(x: Lang): View {
        val act = text("", 14, YELLOW, true).apply { gravity = Gravity.CENTER_VERTICAL or Gravity.END; setPadding(dp(12), 0, dp(4), 0) }
        rows[x.code] = act
        val names = column(text(x.en, 16), text(x.own, 13, DIM).apply { if (x.own == x.en) visibility = View.GONE })
        return row(names.w(lp(0, WRAP, 1f)), act.w(lp(WRAP, dp(48)))).apply {
            minimumHeight = dp(56); background = press(INK, 8)
            setOnClickListener {
                when (x.code) {
                    in Tr.busy -> {}
                    in Tr.ready -> if (x.code != "en") sheet("Remove ${x.en}?") { b, d ->
                        b.addView(text("It frees about 30 MB. You can download it again.", 15, DIM).apply { setPadding(0, 0, 0, dp(14)) })
                        b.addView(row(button("Keep") { d.dismiss() }.w(lp(0, WRAP, 1f)), button("Remove", true) { d.dismiss(); Tr.delete(x.code) }.w(lp(0, WRAP, 1f))))
                    }
                    else -> { Tr.download(x.code); if (Session.target !in Tr.ready) Tr.download(Session.target) }
                }
            }
        }
    }

    private fun card(p: Pack): View {
        val state = text("", 13, DIM); val bar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply { max = 1000 }
        var act: () -> Unit = {}
        val b = button("", true) { act() }
        cards.add {
            val s = Packs.state(this, p)
            bar.visibility = if (s.s == Packs.S.LOADING) View.VISIBLE else View.GONE; bar.progress = (s.part * 1000).toInt()
            state.setTextColor(when (s.s) { Packs.S.READY -> GREEN; Packs.S.FAILED -> RED; else -> DIM })
            state.put(when (s.s) {
                Packs.S.READY -> "Ready, ${Packs.mb(p.size)}"
                Packs.S.LOADING -> s.why.ifEmpty { "${Packs.mb((p.size * s.part).toLong())} of ${Packs.mb(p.size)}. You can leave the app; it goes on." }
                Packs.S.CHECKING -> "Checking the file"; Packs.S.FAILED -> s.why; Packs.S.NONE -> Packs.mb(p.size)
            })
            b.put(when (s.s) { Packs.S.READY -> "Remove"; Packs.S.LOADING -> "Cancel"; Packs.S.FAILED -> "Try again"; else -> "Download" })
            b.visibility = if (s.s == Packs.S.CHECKING) View.GONE else View.VISIBLE
            val strong = s.s == Packs.S.FAILED || s.s == Packs.S.NONE && p === Packs.omni
            if (b.tag != strong) { b.tag = strong; b.background = press(if (strong) YELLOW else RAISED, 12, if (strong) 0 else EDGE); b.setTextColor(if (strong) INK else TEXT) }
            act = {
                when (s.s) {
                    Packs.S.READY -> sheet("Remove this pack?") { x, d ->
                        x.addView(text("It frees ${Packs.mb(p.size)}. You can download it again.", 15, DIM).apply { setPadding(0, 0, 0, dp(14)) })
                        x.addView(row(button("Keep") { d.dismiss() }.w(lp(0, WRAP, 1f)), button("Remove", true) { d.dismiss(); Packs.delete(this, p); draw() }.w(lp(0, WRAP, 1f))))
                    }
                    Packs.S.LOADING -> Packs.cancel(this, p)
                    else -> Packs.start(this, p)?.let { why -> sheet("Not enough space") { x, d -> x.addView(text(why, 15, DIM).apply { setPadding(0, 0, 0, dp(14)) }); x.addView(button("OK", true) { d.dismiss() }) } }
                }
                draw()
            }
        }
        return column(text(p.title, 16, TEXT, true), text(p.detail, 14, DIM).apply { setPadding(0, dp(3), 0, dp(10)) }, bar,
            row(state.w(lp(0, WRAP, 1f)), b)).apply { setPadding(dp(16), dp(14), dp(12), dp(12)); background = shape(PANEL, 14, EDGE) }
    }

    private fun chooseRead() = sheet("I read in") { b, d ->
        val first = listOf("hi", "en", "ur"); val l = first.map { Langs.of(it)!! } + Langs.all.filter { it.code !in first }
        for (x in l) b.addView(text(if (x.own == x.en) x.en else "${x.en}  ${x.own}", 17, if (x.code == Session.target) YELLOW else TEXT).apply {
            gravity = Gravity.CENTER_VERTICAL; minHeight = dp(50); background = press(PANEL, 8)
            setOnClickListener { Session.target = x.code; Tr.download(x.code); d.dismiss(); draw() }
        })
    }

    private fun draw() {
        val t = Langs.of(Session.target)!!
        reads.text = if (t.own == t.en) t.en else "${t.own}  ${t.en}"
        readState.text = when (t.code) { in Tr.ready -> "Ready"; in Tr.busy -> "Downloading"; else -> "Downloads with your first video language" }
        readState.setTextColor(if (t.code in Tr.ready) GREEN else DIM)
        for ((c, v) in rows) {
            v.text = when (c) { in Tr.ready -> "Ready"; in Tr.busy -> "Downloading"; in Tr.failed -> "Try again"; else -> "Download" }
            v.setTextColor(when (c) { in Tr.ready -> GREEN; in Tr.busy -> DIM; in Tr.failed -> RED; else -> YELLOW })
        }
        cards.forEach { it() }
        val need = ArrayList<String>()
        if (t.code !in Tr.ready) need.add(t.en)
        if (Tr.ready.none { it != t.code && it != "en" }) need.add("a video language")
        if (!Packs.ready(this, Packs.omni)) need.add("the all-languages pack")
        missing.text = if (need.isEmpty()) "All set" else "Still to download: " + need.joinToString(", ")
        missing.setTextColor(if (need.isEmpty()) GREEN else DIM)
    }

    private val beat = object : Runnable { override fun run() { cards.forEach { it() }; if (Packs.ready(this@LanguagesActivity, Packs.omni) == (missing.text.contains("pack"))) draw(); h.postDelayed(this, 700) } }
    override fun onResume() { super.onResume(); getSharedPreferences("app", 0).edit().putBoolean("met", true).apply(); Tr.watchers.add(redraw); Tr.refresh(); draw(); h.post(beat) }
    override fun onPause() { super.onPause(); Tr.watchers.remove(redraw); h.removeCallbacks(beat) }
}
