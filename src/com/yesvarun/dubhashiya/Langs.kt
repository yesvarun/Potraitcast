package com.yesvarun.dubhashiya

/** A language the offline translator knows. The all-languages listening pack hears every one of them. */
class Lang(val code: String, val en: String, val own: String, val group: String)

object Langs {
    val all: List<Lang> = """
        ko|Korean|한국어|East Asia
        ja|Japanese|日本語|East Asia
        zh|Chinese|中文|East Asia
        th|Thai|ไทย|East Asia
        vi|Vietnamese|Tiếng Việt|East Asia
        id|Indonesian|Indonesia|East Asia
        ms|Malay|Melayu|East Asia
        tl|Tagalog|Tagalog|East Asia
        hi|Hindi|हिन्दी|India
        ta|Tamil|தமிழ்|India
        te|Telugu|తెలుగు|India
        kn|Kannada|ಕನ್ನಡ|India
        bn|Bengali|বাংলা|India
        mr|Marathi|मराठी|India
        gu|Gujarati|ગુજરાતી|India
        ur|Urdu|اردو|India
        en|English|English|Europe
        es|Spanish|Español|Europe
        fr|French|Français|Europe
        de|German|Deutsch|Europe
        it|Italian|Italiano|Europe
        pt|Portuguese|Português|Europe
        ru|Russian|Русский|Europe
        uk|Ukrainian|Українська|Europe
        pl|Polish|Polski|Europe
        nl|Dutch|Nederlands|Europe
        sv|Swedish|Svenska|Europe
        no|Norwegian|Norsk|Europe
        da|Danish|Dansk|Europe
        fi|Finnish|Suomi|Europe
        el|Greek|Ελληνικά|Europe
        cs|Czech|Čeština|Europe
        sk|Slovak|Slovenčina|Europe
        hu|Hungarian|Magyar|Europe
        ro|Romanian|Română|Europe
        bg|Bulgarian|Български|Europe
        hr|Croatian|Hrvatski|Europe
        sl|Slovenian|Slovenščina|Europe
        mk|Macedonian|Македонски|Europe
        sq|Albanian|Shqip|Europe
        be|Belarusian|Беларуская|Europe
        lt|Lithuanian|Lietuvių|Europe
        lv|Latvian|Latviešu|Europe
        et|Estonian|Eesti|Europe
        is|Icelandic|Íslenska|Europe
        ca|Catalan|Català|Europe
        gl|Galician|Galego|Europe
        ga|Irish|Gaeilge|Europe
        cy|Welsh|Cymraeg|Europe
        mt|Maltese|Malti|Europe
        ar|Arabic|العربية|Middle East and Africa
        fa|Persian|فارسی|Middle East and Africa
        tr|Turkish|Türkçe|Middle East and Africa
        he|Hebrew|עברית|Middle East and Africa
        ka|Georgian|ქართული|Middle East and Africa
        sw|Swahili|Kiswahili|Middle East and Africa
        af|Afrikaans|Afrikaans|Middle East and Africa
        ht|Haitian Creole|Kreyòl|Middle East and Africa
        eo|Esperanto|Esperanto|Middle East and Africa
    """.trimIndent().lines().map { val p = it.split('|'); Lang(p[0], p[1], p[2], p[3]) }

    private val byCode = all.associateBy { it.code }
    fun of(code: String?): Lang? = byCode[norm(code)]
    fun name(code: String?) = of(code)?.en ?: (code ?: "")

    /** Turns any language tag (ko-KR, iw, fil, zh-Hans) into one of our codes. */
    fun norm(tag: String?): String {
        val t = (tag ?: "").lowercase().replace('_', '-')
        if (t.endsWith("-latn")) return ""
        return when (val b = t.substringBefore('-')) { "iw" -> "he"; "in" -> "id"; "fil" -> "tl"; "nb", "nn" -> "no"; "yue", "cmn" -> "zh"; else -> b }
    }

    /** Languages whose letters give them away. Null when the letters are shared, like Latin or Arabic. */
    fun byScript(text: String): String? {
        val n = HashMap<Character.UnicodeScript, Int>()
        var letters = 0
        text.codePoints().forEach { if (Character.isLetter(it)) { letters++; val s = Character.UnicodeScript.of(it); n[s] = (n[s] ?: 0) + 1 } }
        if (letters < 4) return null
        fun part(s: Character.UnicodeScript) = (n[s] ?: 0).toFloat() / letters
        val kana = part(Character.UnicodeScript.HIRAGANA) + part(Character.UnicodeScript.KATAKANA)
        if (kana > 0.12f) return "ja"
        for ((s, c) in scripts) if (part(s) > 0.5f) return c
        return null
    }

    /** False when words came out in letters this language is not written in: the ear misheard. */
    fun fits(text: String, code: String): Boolean {
        val letters = text.codePoints().toArray().filter { Character.isLetter(it) }.map { Character.UnicodeScript.of(it) }
        if (letters.isEmpty()) return false
        val ok: Set<Character.UnicodeScript> = when (code) {
            "ja" -> setOf(Character.UnicodeScript.HAN, Character.UnicodeScript.HIRAGANA, Character.UnicodeScript.KATAKANA)
            "hi", "mr" -> setOf(Character.UnicodeScript.DEVANAGARI)
            "ur" -> setOf(Character.UnicodeScript.DEVANAGARI, Character.UnicodeScript.ARABIC)
            "ar", "fa" -> setOf(Character.UnicodeScript.ARABIC)
            "ru", "uk", "bg", "mk", "be" -> setOf(Character.UnicodeScript.CYRILLIC)
            else -> setOf(scripts.firstOrNull { it.second == code }?.first ?: Character.UnicodeScript.LATIN)
        }
        return letters.count { it in ok } >= letters.size * 0.5
    }

    /** Heard sentences often lack a full stop; the translator does better with one. */
    fun stop(text: String, code: String) = if (text.last() in ".?!。？！।؟…,") text else text + when (code) { "ja", "zh" -> "。"; "hi", "mr" -> "।"; "ur" -> "۔"; else -> "." }

    private val scripts = listOf(
        Character.UnicodeScript.HANGUL to "ko", Character.UnicodeScript.HAN to "zh", Character.UnicodeScript.THAI to "th",
        Character.UnicodeScript.TAMIL to "ta", Character.UnicodeScript.TELUGU to "te", Character.UnicodeScript.KANNADA to "kn",
        Character.UnicodeScript.BENGALI to "bn", Character.UnicodeScript.GUJARATI to "gu", Character.UnicodeScript.GREEK to "el",
        Character.UnicodeScript.HEBREW to "he", Character.UnicodeScript.GEORGIAN to "ka")
}
