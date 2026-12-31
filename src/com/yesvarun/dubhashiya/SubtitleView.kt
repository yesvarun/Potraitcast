package com.yesvarun.dubhashiya

import android.annotation.SuppressLint
import android.content.Context
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.widget.FrameLayout
import android.widget.LinearLayout
import kotlin.math.abs

/** The subtitle box. Drag it up or down; the place is remembered for upright and for full screen separately. */
@SuppressLint("ViewConstructor", "ClickableViewAccessibility")
class SubtitleView(c: Context, private val tapped: () -> Unit) : FrameLayout(c) {
    private val p = c.getSharedPreferences("app", 0)
    private val orig = c.text("", 14, 0xFFD5DBD6.toInt())
    private val before = c.text("", 20, 0xCCFFE14D.toInt(), true)
    private val now = c.text("", 20, YELLOW, true)
    private val box = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL; setPadding(c.dp(12), c.dp(7), c.dp(12), c.dp(8)); addView(before); addView(now); addView(orig) }
    var wide = false; set(v) { field = v; place() }
    /** Bottom edge of the video, as a share of this view's height; 0 when unknown. */
    var under = 0f; set(v) { field = v; if (!moved()) place() }

    init {
        for (t in listOf(before, now, orig)) { t.gravity = Gravity.CENTER; t.layoutParams = LinearLayout.LayoutParams(MATCH, WRAP) }
        addView(box, LayoutParams(WRAP, WRAP, Gravity.TOP or Gravity.CENTER_HORIZONTAL))
        box.visibility = View.GONE; style()
        var y0 = 0f; var t0 = 0f; var drag = false; val slop = ViewConfiguration.get(c).scaledTouchSlop
        box.setOnTouchListener { _, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { y0 = e.rawY; t0 = box.translationY; drag = false }
                MotionEvent.ACTION_MOVE -> { if (abs(e.rawY - y0) > slop) drag = true; if (drag) box.translationY = (t0 + e.rawY - y0).coerceIn(0f, maxOf(0, height - box.height).toFloat()) }
                MotionEvent.ACTION_UP -> if (drag) p.edit().putFloat(key(), (box.translationY + box.height) / maxOf(1, height)).apply() else tapped()
            }
            true
        }
        box.addOnLayoutChangeListener { _, _, t, _, b, _, ot, _, ob -> if (b - t != ob - ot) post { place() } }
    }

    private fun key() = if (wide) "ywide" else "ytall"
    private fun moved() = p.contains(key())
    fun home() { p.edit().remove("ywide").remove("ytall").apply(); place() }

    private var checked = false
    /** The original words show unless switched off; beside a proofread line and its draft they only show when switched on. */
    private fun wantsOriginal() = p.getBoolean("orig", !checked)

    fun style() {
        val s = p.getInt("size", 20).toFloat()
        before.setTextSize(TypedValue.COMPLEX_UNIT_SP, s); now.setTextSize(TypedValue.COMPLEX_UNIT_SP, if (checked) maxOf(12f, s * 0.7f) else s); now.setTextColor(if (checked) 0xFFB4BFBA.toInt() else YELLOW); orig.setTextSize(TypedValue.COMPLEX_UNIT_SP, maxOf(12f, s * 0.68f))
        box.background = context.shape((p.getInt("shade", 80) * 255 / 100 shl 24), 10)
        orig.visibility = if (wantsOriginal() && orig.text.isNotEmpty()) View.VISIBLE else View.GONE
    }

    fun show(b: String, n: String, o: String, c: Boolean) {
        if (c != checked) { checked = c; style() }
        before.text = b; now.text = n; orig.text = if (o.length > 110) "…" + o.takeLast(105).substringAfter(' ') else o
        before.visibility = if (b.isEmpty()) View.GONE else View.VISIBLE
        before.setTextColor(if (n.isEmpty() || c) YELLOW else 0xB3FFE14D.toInt())
        now.visibility = if (n.isEmpty()) View.GONE else View.VISIBLE
        orig.visibility = if (o.isEmpty() || !wantsOriginal() && (b + n).isNotEmpty()) View.GONE else View.VISIBLE
        box.visibility = if ((b + n + o).isEmpty()) View.GONE else View.VISIBLE
        contentDescription = "$b $n".trim()
    }

    override fun onLayout(ch: Boolean, l: Int, t: Int, r: Int, b: Int) { super.onLayout(ch, l, t, r, b); if (ch) place() }

    /** The box hangs from its bottom edge, so longer lines grow upwards, except right under a video, where they grow down. */
    private fun place() {
        if (height == 0) return
        (box.layoutParams as LayoutParams).let { val m = width / 30; if (it.leftMargin != m) { it.setMargins(m, 0, m, 0); box.requestLayout() } }
        val room = maxOf(0, height - box.height).toFloat()
        val y = when {
            moved() -> p.getFloat(key(), 0.9f) * height - box.height
            wide -> height * 0.95f - box.height
            under > 0f -> under * height + context.dp(6)
            else -> height * 0.97f - box.height
        }
        box.translationY = y.coerceIn(0f, room)
    }
}
