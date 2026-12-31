package com.yesvarun.dubhashiya

import android.app.Activity
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Test only: downloads everything through the app's own code, then hears real clips, names the language and translates to Hindi. */
class LabActivity : Activity() {
    private val main = Handler(Looper.getMainLooper())
    private fun log(s: String) { Log.i("DubLab", s) }
    override fun onCreate(b: Bundle?) {
        super.onCreate(b); Session.init(this)
        getSharedPreferences("app", 0).edit().putBoolean("met", true).apply()
        // A stand-in for Gemini on the test computer
        intent.getStringExtra("gbase")?.let { getSharedPreferences("app", 0).edit().putString("gbase", it).putString("gkey", intent.getStringExtra("gkey")).commit(); log("DONE"); return }
        val langs = intent.getStringExtra("langs")!!.split(',')
        for (p in listOf(Packs.omni, Packs.sense)) if (!Packs.ready(this, p)) log("start ${p.id} ${Packs.start(this, p)}")
        val left = (langs + "hi").toMutableSet()
        for (l in left.toList()) Tr.download(l) { ok -> log("pack $l $ok"); left.remove(l) }
        fun wait() {
            val a = Packs.state(this, Packs.omni); val c = Packs.state(this, Packs.sense)
            log("wait ${a.s} ${a.part} ${c.s} ${c.part} ${a.why}${c.why} left $left")
            if (left.isEmpty() && a.s == Packs.S.READY && c.s == Packs.S.READY) { if (intent.getBooleanExtra("hear", true)) hear() else log("DONE") } else main.postDelayed({ wait() }, 3000)
        }
        wait()
    }
    private fun hear() {
        val dir = File(cacheDir, "clips").apply { mkdirs() }
        Thread {
            val names = java.net.URL("http://10.0.2.2:8000/clips/list.txt").readText().trim().lines().filter { it.substringBefore('_') in intent.getStringExtra("langs")!!.split(',') + "en" }
            val clips = names.map { n -> File(dir, n).apply { writeBytes(java.net.URL("http://10.0.2.2:8000/clips/$n").readBytes()) } }
            main.post { go(clips) }
        }.start()
    }
    private fun go(clips: List<File>) {
        val ear = Ear(this, false, { _, _, _ -> }, { log("trouble $it") })
        fun next(i: Int) {
            if (i >= clips.size) { log("DONE"); return }
            val f = clips[i]; val want = f.name.substringBefore('_'); val sb = ByteBuffer.wrap(f.readBytes()).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
            val s = FloatArray(sb.remaining()) { sb.get(it) / 32768f }
            Thread {
                ear.lang = null; val first = ear.hear(s.copyOf(minOf(s.size, 16000 * 6)))
                main.post { Tr.identify(first) { code, conf ->
                    Thread {
                        ear.lang = want; val t0 = System.currentTimeMillis(); val t = ear.hear(s); val dt = System.currentTimeMillis() - t0
                        main.post { Tr.translate(t, want, "hi") { hi -> run {
                            log("CLIP ${f.name.removeSuffix(".pcm")} guess=$code ${"%.2f".format(conf)} ${dt}ms/${s.size / 16}ms | $t | $hi"); next(i + 1) } } }
                    }.start()
                } }
            }.start()
        }
        ear.open { main.post { next(0) } }
    }
}
