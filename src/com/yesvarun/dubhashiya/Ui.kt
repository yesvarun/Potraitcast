package com.yesvarun.dubhashiya

import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

const val INK = 0xFF0D1110.toInt(); const val PANEL = 0xFF161D1B.toInt(); const val RAISED = 0xFF212B28.toInt(); const val EDGE = 0xFF33403B.toInt()
const val TEXT = 0xFFEEF2EC.toInt(); const val DIM = 0xFF9AA8A2.toInt(); const val YELLOW = 0xFFFFE14D.toInt(); const val GREEN = 0xFF86D6A6.toInt(); const val RED = 0xFFFF9580.toInt()
const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT; const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT

fun Context.dp(v: Number) = (v.toFloat() * resources.displayMetrics.density + 0.5f).toInt()
fun Context.shape(fill: Int, radius: Number, edge: Int = 0) = GradientDrawable().apply { setColor(fill); cornerRadius = dp(radius).toFloat(); if (edge != 0) setStroke(dp(1), edge) }
fun Context.press(fill: Int, radius: Number, edge: Int = 0) = RippleDrawable(ColorStateList.valueOf(0x33FFFFFF), shape(fill, radius, edge), shape(-1, radius))
fun lp(w: Int, h: Int, weight: Float = 0f) = LinearLayout.LayoutParams(w, h, weight)
fun LinearLayout.LayoutParams.pad(l: Int = 0, t: Int = 0, r: Int = 0, b: Int = 0) = apply { setMargins(l, t, r, b) }

fun Context.text(s: CharSequence, size: Number = 15, color: Int = TEXT, bold: Boolean = false) = TextView(this).apply {
    text = s; setTextSize(TypedValue.COMPLEX_UNIT_SP, size.toFloat()); setTextColor(color)
    typeface = if (bold) Typeface.create("sans-serif-medium", Typeface.NORMAL) else Typeface.create("sans-serif", Typeface.NORMAL)
}
/** Sets text only when it differs, so nothing is redrawn for no reason. */
fun TextView.put(s: CharSequence) { if (text.toString() != s.toString()) text = s }
/** Every button is at least 48dp tall and says what it does. */
fun Context.button(s: String, main: Boolean = false, tap: () -> Unit) = text(s, 15, if (main) INK else TEXT, true).apply {
    gravity = Gravity.CENTER; minHeight = dp(48); setPadding(dp(16), dp(6), dp(16), dp(6))
    background = press(if (main) YELLOW else RAISED, 12, if (main) 0 else EDGE); setOnClickListener { tap() }
}
fun Context.row(vararg v: View, gap: Int = 8) = LinearLayout(this).apply {
    gravity = Gravity.CENTER_VERTICAL
    v.forEachIndexed { i, x -> addView(x, (x.layoutParams as? LinearLayout.LayoutParams ?: lp(WRAP, WRAP)).apply { if (i > 0) marginStart = dp(gap) }) }
}
fun Context.column(vararg v: View) = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; v.forEach { addView(it, it.layoutParams ?: lp(MATCH, WRAP)) } }
fun <T : View> T.w(p: LinearLayout.LayoutParams): T = apply { layoutParams = p }

/** A panel that comes up from the bottom. */
fun Activity.sheet(title: String, body: (LinearLayout, Dialog) -> Unit): Dialog {
    val d = Dialog(this, R.style.Sheet)
    val box = column().apply { setPadding(dp(20), dp(18), dp(20), dp(20)); background = shape(PANEL, 20, EDGE) }
    box.addView(text(title, 18, TEXT, true).apply { setPadding(0, 0, 0, dp(10)) })
    body(box, d)
    d.setContentView(ScrollView(this).apply { addView(box) })
    d.window!!.apply { setGravity(Gravity.BOTTOM); setLayout(minOf(resources.displayMetrics.widthPixels - dp(16), dp(520)), WRAP); attributes = attributes.apply { y = dp(8) } }
    d.show(); return d
}
