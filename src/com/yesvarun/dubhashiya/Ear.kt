package com.yesvarun.dubhashiya

import android.content.Context
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.util.Log
import com.k2fsa.sherpa.onnx.*
import java.util.concurrent.atomic.AtomicInteger

/** Turns sound into words on the phone. Sound goes in with [feed]; words come out on the ear's own thread. */
class Ear(private val c: Context, private val brisk: Boolean, private val said: (text: String, final: Boolean, sound: FloatArray?) -> Unit, private val trouble: (String) -> Unit) {
    private val thread = HandlerThread("ear").apply { start() }
    private val h = Handler(thread.looper)
    private val waiting = AtomicInteger(0)          // samples still in the queue
    private var omni: OfflineRecognizer? = null
    private var sense: OfflineRecognizer? = null
    private var senseLang = ""                      // the sharper pack is told the language when it is opened
    private var vad: Vad? = null
    @Volatile var lang: String? = null              // null while the language is not known yet
    @Volatile private var closed = false

    private var buf = FloatArray(16000 * 30)
    private var n = 0
    private var seen = 0                            // samples of buf the voice detector has had
    private var from = 0
    private var speaking = false
    private var lastPart = 0L
    private var cost = 0L                           // how long the last hearing took, ms

    fun open(ready: () -> Unit) = h.post {
        try {
            if (vad == null) vad = Vad(c.assets, VadModelConfig(sileroVadModelConfig = SileroVadModelConfig(
                model = "silero_vad.onnx", threshold = 0.4f,
                // Shorter pieces when a proofreader joins them up again: its lines then come sooner.
                minSilenceDuration = if (brisk) 0.4f else 0.55f, minSpeechDuration = 0.2f, windowSize = W, maxSpeechDuration = if (brisk) 7f else 12f)))
            if (omni == null && Packs.ready(c, Packs.omni)) omni = load(Packs.omni)
            if (omni == null && sense == null && Packs.ready(c, Packs.sense)) sense = load(Packs.sense)
            if (omni == null && sense == null) trouble("Download the listening pack first.") else ready()
        } catch (e: Throwable) { Log.e("Dubhashiya", "open", e); trouble("The listening pack could not be opened. Delete it and download it again.") }
    }

    private fun load(p: Pack): OfflineRecognizer {
        val m = Packs.file(c, p, "model.onnx").path
        val mc = OfflineModelConfig(tokens = Packs.file(c, p, "tokens.txt").path, numThreads = 4)
        if (p === Packs.omni) mc.omnilingual = OfflineOmnilingualAsrCtcModelConfig(m) else mc.senseVoice = OfflineSenseVoiceModelConfig(model = m, language = senseLang)
        return OfflineRecognizer(null, OfflineRecognizerConfig(modelConfig = mc))
    }

    private fun mouth(): OfflineRecognizer {
        val l = lang
        if (l in CJK && (sense == null || senseLang != l) && Packs.ready(c, Packs.sense)) { sense?.release(); senseLang = l!!; sense = try { load(Packs.sense) } catch (e: Throwable) { null } }
        return (if (l in CJK) sense else null) ?: omni ?: sense!!
    }

    fun hear(s: FloatArray): String {
        val t = SystemClock.elapsedRealtime(); val r = mouth(); val st = r.createStream()
        try { st.acceptWaveform(s, 16000); r.decode(st); return r.getResult(st).text.trim() }
        finally { st.release(); cost = SystemClock.elapsedRealtime() - t }
    }

    fun feed(s: FloatArray) {
        if (closed) return
        waiting.addAndGet(s.size)
        h.post { waiting.addAndGet(-s.size); if (!closed && vad != null) try { take(s) } catch (e: Throwable) { Log.e("Dubhashiya", "hear", e); again() } }
    }

    private var falls = 0
    /** Hearing failed, most likely for want of memory: start with fresh models, and give up only if that keeps failing. */
    private fun again() {
        n = 0; seen = 0; from = 0; speaking = false
        omni?.release(); sense?.release(); omni = null; sense = null; senseLang = ""
        if (++falls > 3) { closed = true; trouble("Listening stopped: the phone is short of memory. Close other apps and tap Start again."); return }
        try { if (Packs.ready(c, Packs.omni)) omni = load(Packs.omni) } catch (e: Throwable) { Log.e("Dubhashiya", "again", e) }
        if (omni == null) { closed = true; trouble("The listening pack could not be opened. Delete it and download it again.") }
    }

    private fun take(s: FloatArray) {
        val v = vad!!
        if (n + s.size > buf.size) buf = buf.copyOf(maxOf(buf.size * 2, n + s.size))
        s.copyInto(buf, n); n += s.size
        while (seen + W <= n) {
            v.acceptWaveform(buf.copyOfRange(seen, seen + W)); seen += W
            if (!speaking && v.isSpeechDetected()) { speaking = true; from = maxOf(0, seen - 14 * W); lastPart = SystemClock.elapsedRealtime() }
        }
        if (!speaking && n > 20 * W) { val drop = seen - 14 * W; if (drop > 0) { buf.copyInto(buf, 0, drop, n); n -= drop; seen -= drop } }
        while (!v.empty()) {
            val seg = v.front().samples; v.pop()
            speaking = false; n = 0; seen = 0; from = 0
            if (seg.size >= 4000) { val t = hear(seg); if (t.count { it.isLetter() } > 1) said(t, true, if (brisk) seg else null) }
        }
        val now = SystemClock.elapsedRealtime()
        // Words so far, while the sentence is still going. Skipped when the phone is falling behind.
        if (speaking && n - from >= 14000 && now - lastPart >= maxOf(700L, cost * 2) && waiting.get() < 16000) {
            val t = hear(buf.copyOfRange(from, n)); lastPart = SystemClock.elapsedRealtime()
            if (t.count { it.isLetter() } > 1) said(t, false, null)
        }
    }

    /** Forget half-heard sound, after a jump in the video or a stop. */
    fun clear() = h.post { vad?.reset(); vad?.clear(); n = 0; seen = 0; from = 0; speaking = false }

    fun close() { closed = true; h.post { omni?.release(); sense?.release(); vad?.release(); omni = null; sense = null; vad = null; thread.quitSafely() } }

    companion object { const val W = 512; val CJK = setOf("ko", "ja", "zh") }
}
