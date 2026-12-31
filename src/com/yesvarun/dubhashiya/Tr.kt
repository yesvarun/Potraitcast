package com.yesvarun.dubhashiya

import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.common.model.RemoteModelManager
import com.google.mlkit.nl.languageid.LanguageIdentification
import com.google.mlkit.nl.languageid.LanguageIdentificationOptions
import com.google.mlkit.nl.translate.TranslateRemoteModel
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.Translator
import com.google.mlkit.nl.translate.TranslatorOptions

/** Offline translation packs and the translator. Everything here is called, and calls back, on the main thread. */
object Tr {
    private val models by lazy { RemoteModelManager.getInstance() }
    private val guess by lazy { LanguageIdentification.getClient(LanguageIdentificationOptions.Builder().setConfidenceThreshold(0.2f).build()) }
    val ready = HashSet<String>().apply { add("en") }
    val busy = HashSet<String>()
    val failed = HashMap<String, String>()
    val watchers = LinkedHashSet<() -> Unit>()
    private var client: Translator? = null
    private var pair = ""

    private fun tell() = watchers.toList().forEach { it() }
    private fun model(code: String) = TranslateRemoteModel.Builder(code).build()

    fun refresh(done: () -> Unit = {}) {
        models.getDownloadedModels(TranslateRemoteModel::class.java)
            .addOnSuccessListener { ready.clear(); ready.add("en"); it.forEach { m -> ready.add(m.language) }; tell(); done() }
            .addOnFailureListener { done() }
    }

    fun download(code: String, done: (Boolean) -> Unit = {}) {
        if (code in ready) return done(true)
        if (!busy.add(code)) return
        failed.remove(code); tell()
        models.download(model(code), DownloadConditions.Builder().build())
            .addOnSuccessListener { busy.remove(code); ready.add(code); tell(); done(true) }
            .addOnFailureListener { busy.remove(code); failed[code] = it.message ?: "Download failed"; tell(); done(false) }
    }

    fun delete(code: String) {
        if (pair.split('>').contains(code)) close()
        models.deleteDownloadedModel(model(code)).addOnCompleteListener { refresh() }
    }

    fun close() { client?.close(); client = null; pair = "" }

    fun translate(text: String, from: String, to: String, done: (String?) -> Unit) {
        if (from == to) return done(text)
        // Urdu speech is written down in Hindi letters by the listening pack: already readable.
        if (to == "hi" && Character.UnicodeScript.of(text.firstOrNull { it.isLetter() }?.code ?: 32) == Character.UnicodeScript.DEVANAGARI && from == "ur") return done(text)
        if (from !in ready || to !in ready) return done(null)
        val p = "$from>$to"
        if (p != pair || client == null) {
            close(); pair = p
            client = Translation.getClient(TranslatorOptions.Builder().setSourceLanguage(from).setTargetLanguage(to).build())
        }
        client!!.translate(text).addOnSuccessListener { done(it) }.addOnFailureListener { done(null) }
    }

    /** Best language for a piece of text and how sure we are, 0 to 1. */
    fun identify(text: String, done: (String?, Float) -> Unit) {
        Langs.byScript(text)?.let { return done(it, 1f) }
        guess.identifyPossibleLanguages(text).addOnSuccessListener { l ->
            val b = l.firstOrNull { Langs.of(it.languageTag) != null }
            val code = b?.let { Langs.norm(it.languageTag) }
            // Hindi and Urdu speech is easily taken for Marathi, which shares the letters: only a clear Marathi counts.
            if (code == "mr" && b.confidence < 0.95f) done("hi", 0.9f) else done(code, b?.confidence ?: 0f)
        }.addOnFailureListener { done(null, 0f) }
    }
}
