package dev.madhyam

import java.text.Normalizer

/**
 * The language of a channel, film or series, guessed from the country or language tag playlists
 * put in front of categories and names ("DE| JOYN", "EN - ACTION", "FR - Le Dîner"), else from a
 * language word in the category ("PERSIAN MOVIES", "IN - HINDI 4K"). Null when nothing says.
 */
object Language {
    const val OTHER = "Other"

    private val CODES: Map<String, String> = buildMap {
        fun lang(name: String, vararg codes: String) = codes.forEach { put(it, name) }
        lang("English", "EN", "ENG", "US", "USA", "UK", "GB", "CA", "AU", "NZ", "IE")
        lang("German", "DE", "GER", "AT", "CH")
        lang("French", "FR", "FRA", "QC", "BE")
        lang("Spanish", "ES", "SPA", "LA", "LAT", "MX", "VE", "CO", "BO")
        lang("Portuguese", "PT", "BR", "PT/BR")
        lang("Italian", "IT", "ITA")
        lang("Dutch", "NL", "SU")
        lang("Greek", "GR", "CY")
        lang("Persian", "IR", "FA")
        lang("Arabic", "AR", "ARA")
        lang("Turkish", "TR", "TUR")
        lang("Albanian", "AL")
        lang("Polish", "PL")
        lang("Russian", "RU")
        lang("Romanian", "RO")
        lang("Hindi", "IN", "HI")
        lang("Bengali", "BN")
        lang("Urdu", "PK", "UR")
        lang("Kurdish", "KU")
        lang("Filipino", "PH")
        lang("Bulgarian", "BG")
        lang("Hebrew", "IL", "HE")
        lang("Swedish", "SE")
        lang("Danish", "DK")
        lang("Norwegian", "NO")
        lang("Finnish", "FI")
        lang("Czech", "CZ")
        lang("Hungarian", "HU")
        lang("Serbian", "SR", "RS")
        lang("Croatian", "HR")
        lang("Bosnian", "BH", "BA")
        lang("Montenegrin", "CG", "ME")
        lang("Macedonian", "MK")
        lang("Slovenian", "SI")
        lang("Indonesian", "ID")
        lang("Thai", "TH")
        lang("Korean", "KR", "KO")
        lang("Japanese", "JP", "JA")
        lang("Vietnamese", "VI", "VN")
        lang("Chinese", "CN", "ZH", "HK", "TW", "TN")
        lang("Armenian", "AM")
        lang("Azerbaijani", "AZ")
        lang("Georgian", "GE")
        lang("Lithuanian", "LT")
        lang("Kazakh", "KZ")
        lang("Uzbek", "UZ")
        lang("Afghan", "AG")
        lang("Somali", "SO")
        lang("Maltese", "MT")
        lang("Nordic", "SC")
        lang("Icelandic", "IS")
        lang("Ukrainian", "UA")
    }

    // A language named in words ("PERSIAN", "HINDI", "LATINO").
    private val WORDS: Map<String, String> = buildMap {
        for (name in CODES.values.toSet()) put(name.uppercase(), name)
        put("FARSI", "Persian"); put("LATINO", "Spanish"); put("PUNJABI", "Punjabi"); put("TAMIL", "Tamil")
        put("TELUGU", "Telugu"); put("MALAYALAM", "Malayalam"); put("KANNADA", "Kannada"); put("MARATHI", "Marathi")
        put("NEPALI", "Nepali"); put("SORANI", "Kurdish"); put("BADINI", "Kurdish"); put("DEUTSCH", "German")
        put("FRANCAIS", "French"); put("ESPANOL", "Spanish"); put("ITALIANO", "Italian")
        put("NORDIC", "Nordic"); put("SCANDINAVIAN", "Nordic")
        put("TELEGU", "Telugu"); put("GUJARATI", "Gujarati"); put("BHOJPURI", "Bhojpuri"); put("SINHALA", "Sinhala")
        put("NEPAL", "Nepali"); put("INDIA", "Hindi"); put("INDIAN", "Hindi"); put("PAKISTAN", "Urdu")
        put("BANGLADESH", "Bengali"); put("BANGAL", "Bengali"); put("MALAYSIA", "Malay"); put("CHINA", "Chinese")
        put("PHILIPPINES", "Filipino"); put("TAGALOG", "Filipino"); put("SOMALIA", "Somali"); put("UKRAINE", "Ukrainian")
        put("GERMANY", "German"); put("FRANCE", "French"); put("QUEBEC", "French"); put("ITALY", "Italian")
        put("ESPANA", "Spanish"); put("SPAIN", "Spanish"); put("NETHERLANDS", "Dutch"); put("GREECE", "Greek")
        put("POLSKA", "Polish"); put("POLAND", "Polish"); put("SVENSK", "Swedish"); put("SVENSKA", "Swedish")
        put("DANSK", "Danish"); put("DANSKE", "Danish"); put("NORSK", "Norwegian"); put("NORGE", "Norwegian")
        put("SUOMI", "Finnish"); put("SUOMEN", "Finnish"); put("ISLANDS", "Icelandic"); put("ALBANIA", "Albanian")
        put("BULGARIA", "Bulgarian"); put("BULGARIYA", "Bulgarian"); put("RUSSIA", "Russian"); put("RUSSAIN", "Russian")
        put("TURKEY", "Turkish"); put("TURKSIH", "Turkish"); put("MALTA", "Maltese"); put("CROATIA", "Croatian")
    }

    // Category tags that hold more than one language, or that two countries share: the words that
    // say so ("UK| UKRAINE", "US| TELEMUNDO", "CA| NEWS FR", "CH| CHINA"), and the language when
    // none does (null: not known).
    private class Mixed(val default: String?, val words: Map<String, String>)

    private val MIXED: Map<String, Mixed> = buildMap {
        val ends = mapOf("EN" to "English", "FR" to "French", "NL" to "Dutch")
        val asia = WORDS + ("BOLLYWOOD" to "Hindi")
        put("UK", Mixed("English", WORDS.filterKeys { it.startsWith("UKRAIN") }))
        put("US", Mixed("English", listOf("TELEMUNDO", "UNIVISION", "LATINO", "SPANISH", "ESPANOL", "DEPORTES").associateWith { "Spanish" }))
        put("CA", Mixed("English", ends + WORDS.filterValues { it == "French" }))
        put("BE", Mixed("Dutch / French", ends))
        put("CH", Mixed("German", WORDS.filterValues { it == "Chinese" }))
        put("MA", Mixed(null, WORDS))
        put("HR", Mixed(null, WORDS.filterValues { it == "Croatian" }))
        put("IN", Mixed("Hindi", asia))
        put("ASIA", Mixed(null, asia))
        put("AFR", Mixed("African", WORDS + ("SOM" to "Somali")))
    }

    // "|EN|", "[EN]", "EN|", "EN:", "EN -", "PT/BR -" at the start.
    private const val CODE = "([A-Z]{2,4}(?:/[A-Z]{2})?)"
    private val TAG = Regex("""^\s*(?:\|\s*$CODE\s*\||\[\s*$CODE\s*]|$CODE\s*(?:\||:|\s-|-\s))""")
    private val LAST = Regex("""\((EN|FR|NL|DE)\)\s*$""") // "VIDEOLAND SERIES (NL)"
    private val MARKS = Regex("\\p{M}+")
    private val WORD = Regex("[A-Z]+")

    private fun plain(text: String) =
        Normalizer.normalize(text, Normalizer.Form.NFKD).replace(MARKS, "").uppercase()

    private fun code(text: String): String? = TAG.find(text)?.groupValues?.drop(1)?.firstOrNull { it.isNotEmpty() }

    private fun tag(text: String): String? = code(text)?.let { CODES[it] }

    /** A category's tag, except where a word after it knows better. */
    private fun categoryTag(text: String): String? {
        val code = code(text) ?: return null
        val mixed = MIXED[code] ?: return CODES[code]
        val named = WORD.findAll(text, text.indexOf(code) + code.length).mapNotNull { mixed.words[it.value] }.toList()
        // "IN - KOREAN HINDI DUBBED" is in Hindi.
        return if ("Hindi" in named) "Hindi" else named.firstOrNull() ?: mixed.default
    }

    /** A category without a tag: a language or country word, "(NL)" at the end, or its script. */
    private fun untagged(plain: String, raw: String): String? =
        CODES[plain.trim().substringBefore(' ')].takeIf { '/' in plain.trim().substringBefore(' ') } // "PT/BR SERIE"
            ?: word(plain) ?: LAST.find(plain)?.let { CODES[it.groupValues[1]] } ?: script(raw)

    /** The language of a category, from its name alone. */
    fun ofCategory(name: String): String = plain(name).let { p ->
        if (code(p)?.let { it in CODES || it in MIXED } == true) categoryTag(p) else untagged(p, name)
    } ?: OTHER

    /** The language a single word names ("GERMANY", "Hindi", "مسلسلات"), or null. */
    fun ofWord(word: String): String? = word(plain(word)) ?: script(word)

    fun isTag(code: String): Boolean = code in CODES

    private fun word(text: String): String? = WORD.findAll(text).firstNotNullOfOrNull { WORDS[it.value] }

    // Written in a script only one language here uses ("مسلسلات مصريه" → Arabic).
    private fun script(text: String): String? {
        for (ch in text) {
            when (Character.UnicodeScript.of(ch.code)) {
                Character.UnicodeScript.ARABIC -> return "Arabic"
                Character.UnicodeScript.GREEK -> return "Greek"
                Character.UnicodeScript.CYRILLIC -> return "Russian"
                Character.UnicodeScript.HEBREW -> return "Hebrew"
                Character.UnicodeScript.THAI -> return "Thai"
                Character.UnicodeScript.HANGUL -> return "Korean"
                Character.UnicodeScript.HIRAGANA, Character.UnicodeScript.KATAKANA -> return "Japanese"
                Character.UnicodeScript.HAN -> return "Chinese"
                Character.UnicodeScript.DEVANAGARI -> return "Hindi"
                else -> Unit
            }
        }
        return null
    }

    /** The category's tag wins (it names the country), then the name's, then a language word. */
    fun of(item: Item): String {
        val group = plain(item.group)
        val name = plain(item.name)
        return categoryTag(group) ?: tag(name) ?: untagged(group, item.group) ?: OTHER
    }
}
