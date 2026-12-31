package com.yesvarun.dubhashiya

import android.app.DownloadManager
import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import java.io.File
import java.security.MessageDigest
import kotlin.concurrent.thread

class PackFile(val url: String, val name: String, val size: Long, val sha: String?)
class Pack(val id: String, val title: String, val detail: String, val files: List<PackFile>) {
    val size = files.sumOf { it.size }
}

/** The listening packs: large files fetched by Android's own downloader, so they go on with the app closed. */
object Packs {
    private const val HF = "https://huggingface.co/csukuangfj/"
    private const val OMNI = HF + "sherpa-onnx-omnilingual-asr-1600-languages-300M-ctc-int8-2025-11-12/resolve/6abf1ece20cd2308bdb7d13cd78ec1c44fa4c094/"
    private const val SENSE = HF + "sherpa-onnx-sense-voice-zh-en-ja-ko-yue-2024-07-17/resolve/2365baeacb507f821a0c8120fcee3d484dba7a07/"

    val omni = Pack("all", "All languages", "Hears speech in every language below. Needed for videos without captions.", listOf(
        PackFile(OMNI + "tokens.txt", "tokens.txt", 86423, null),
        PackFile(OMNI + "model.int8.onnx", "model.onnx", 365352120, "e7c4e54ee4c4c47829cc6667d5d00ed8ea7bef1dcfeef0fce766f77752a2726c")))
    val sense = Pack("cjk", "Sharper Korean, Japanese and Chinese", "Optional. About four times fewer mistakes in Japanese and Chinese, and fewer in Korean.", listOf(
        PackFile(SENSE + "tokens.txt", "tokens.txt", 315894, null),
        PackFile(SENSE + "model.int8.onnx", "model.onnx", 239233841, "c71f0ce00bec95b07744e116345e33d8cbbe08cef896382cf907bf4b51a2cd51")))

    enum class S { NONE, LOADING, CHECKING, READY, FAILED }
    class State(val s: S, val part: Float = 0f, val why: String = "")

    private val checking = HashSet<String>()
    private val main = Handler(Looper.getMainLooper())

    private fun dir(c: Context, p: Pack) = File(c.getExternalFilesDir(null), "packs/" + p.id)
    fun file(c: Context, p: Pack, name: String) = File(dir(c, p), name)
    fun ready(c: Context, p: Pack) = p.files.all { file(c, p, it.name).length() == it.size }
    private fun prefs(c: Context) = c.getSharedPreferences("packs", 0)
    private fun dm(c: Context) = c.getSystemService(DownloadManager::class.java)

    /** Starts what is missing. Returns a problem in words, or null. */
    fun start(c: Context, p: Pack): String? {
        val d = dir(c, p); d.mkdirs()
        val need = p.files.filter { file(c, p, it.name).length() != it.size }
        if (d.usableSpace < need.sumOf { it.size } + 200_000_000L)
            return "Not enough space. Free up ${mb(need.sumOf { it.size } + 200_000_000L)} on the phone first."
        cancel(c, p)
        val e = prefs(c).edit()
        for (f in need) {
            val r = DownloadManager.Request(Uri.parse(f.url)).setTitle("Dubhashiya: " + p.title)
                .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE)
                .setDestinationInExternalFilesDir(c, null, "packs/${p.id}/${f.name}.part")
            e.putLong(p.id + "/" + f.name, dm(c).enqueue(r))
        }
        e.apply()
        return null
    }

    fun cancel(c: Context, p: Pack) {
        val e = prefs(c).edit()
        for (f in p.files) {
            val id = prefs(c).getLong(p.id + "/" + f.name, -1)
            if (id >= 0) dm(c).remove(id)
            e.remove(p.id + "/" + f.name); File(dir(c, p), f.name + ".part").delete()
        }
        e.apply()
    }

    fun delete(c: Context, p: Pack) { cancel(c, p); dir(c, p).deleteRecursively() }

    /** Where a pack stands. Also finishes files that have arrived, so call it now and then. */
    fun state(c: Context, p: Pack): State {
        if (ready(c, p)) return State(S.READY, 1f)
        var got = 0L; var active = false; var why = ""
        for (f in p.files) {
            if (file(c, p, f.name).length() == f.size) { got += f.size; continue }
            val key = p.id + "/" + f.name
            if (key in checking) { got += f.size; active = true; continue }
            val id = prefs(c).getLong(key, -1)
            if (id < 0) continue
            dm(c).query(DownloadManager.Query().setFilterById(id)).use { q ->
                if (!q.moveToFirst()) { prefs(c).edit().remove(key).apply(); return@use }
                val st = q.getInt(q.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS))
                val n = q.getLong(q.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR))
                val reason = q.getInt(q.getColumnIndexOrThrow(DownloadManager.COLUMN_REASON))
                when (st) {
                    DownloadManager.STATUS_SUCCESSFUL -> { got += f.size; active = true; finish(c.applicationContext, p, f) }
                    DownloadManager.STATUS_FAILED -> why = if (reason == DownloadManager.ERROR_INSUFFICIENT_SPACE) "The phone is full." else "The download stopped (code $reason)."
                    DownloadManager.STATUS_PAUSED -> { got += maxOf(0, n); active = true; if (reason == DownloadManager.PAUSED_WAITING_FOR_NETWORK) why = "Waiting for the internet." }
                    else -> { got += maxOf(0, n); active = true }
                }
            }
        }
        if (prefs(c).getBoolean(p.id + "/bad", false) && !active) why = "The file arrived damaged. Please download it again."
        return when {
            active && got >= p.size -> State(S.CHECKING, 1f)
            active -> State(S.LOADING, got.toFloat() / p.size, why)
            why.isNotEmpty() -> State(S.FAILED, 0f, why)
            else -> State(S.NONE)
        }
    }

    private fun finish(c: Context, p: Pack, f: PackFile) {
        val key = p.id + "/" + f.name
        if (!checking.add(key)) return
        thread {
            val part = File(dir(c, p), f.name + ".part")
            val ok = part.length() == f.size && (f.sha == null || sha(part) == f.sha) && part.renameTo(file(c, p, f.name))
            main.post {
                prefs(c).edit().remove(key).putBoolean(p.id + "/bad", !ok).apply()
                if (!ok) part.delete()
                checking.remove(key)
            }
        }
    }

    private fun sha(f: File): String {
        val d = MessageDigest.getInstance("SHA-256"); val b = ByteArray(1 shl 20)
        f.inputStream().use { while (true) { val n = it.read(b); if (n < 0) break; d.update(b, 0, n) } }
        return d.digest().joinToString("") { "%02x".format(it) }
    }

    fun mb(n: Long) = "${(n + 500_000) / 1_000_000} MB"
}
