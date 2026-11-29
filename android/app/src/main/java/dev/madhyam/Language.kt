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
        lang("Spanish", "ES", "SPA", "LA", "LAT", "MX", "VE", "CO")
        lang("Portuguese", "PT", "BR")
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
        lang("Afghan", "AG", "AF")
        lang("Somali", "SO")
        lang("Maltese", "MT")
        lang("Nordic", "SC")
    }

    // A language named in words ("PERSIAN", "HINDI", "LATINO").
    private val WORDS: Map<String, String> = buildMap {
        for (name in CODES.values.toSet()) put(name.uppercase(), name)
        put("FARSI", "Persian"); put("LATINO", "Spanish"); put("PUNJABI", "Punjabi"); put("TAMIL", "Tamil")
        put("TELUGU", "Telugu"); put("MALAYALAM", "Malayalam"); put("KANNADA", "Kannada"); put("MARATHI", "Marathi")
        put("NEPALI", "Nepali"); put("SORANI", "Kurdish"); put("BADINI", "Kurdish"); put("DEUTSCH", "German")
        put("FRANCAIS", "French"); put("ESPANOL", "Spanish"); put("ITALIANO", "Italian")
        put("NORDIC", "Nordic"); put("SCANDINAVIAN", "Nordic")
    }

    // "|EN|", "[EN]", "EN|", "EN:", "EN -" at the start.
    private val TAG = Regex("""^\s*(?:\|\s*([A-Z]{2,3})\s*\||\[\s*([A-Z]{2,3})\s*]|([A-Z]{2,3})\s*(?:\||:|\s-|-\s))""")
    private val WORD = Regex("[A-Z]+")

    private fun plain(text: String) =
        Normalizer.normalize(text, Normalizer.Form.NFKD).replace(Regex("\\p{M}+"), "").uppercase()

    private fun tag(text: String): String? =
        TAG.find(text)?.groupValues?.drop(1)?.firstOrNull { it.isNotEmpty() }?.let { CODES[it] }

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
        return tag(group) ?: tag(name) ?: word(group) ?: script(item.group) ?: OTHER
    }
}
