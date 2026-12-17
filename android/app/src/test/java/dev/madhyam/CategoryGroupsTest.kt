package dev.madhyam

import org.junit.Assert.assertEquals
import org.junit.Test

class CategoryGroupsTest {
    private fun lang(name: String) = Language.ofCategory(name)

    @Test fun `words after a misleading tag win`() {
        assertEquals("English", lang("UK| SPORT ᴴᴰ"))
        assertEquals("Ukrainian", lang("UK| UKRAINE HD/4K"))
        assertEquals("Spanish", lang("US| TELEMUNDO NETWORK ᴴᴰ/ᴿᴬᵂ ⁶⁰ᶠᵖˢ"))
        assertEquals("French", lang("CA| NEWS FR"))
        assertEquals("English", lang("CA| NEWS EN"))
        assertEquals("Chinese", lang("CH| CHINA"))
        assertEquals("German", lang("CH| SWITZERLAND HD/4K"))
        assertEquals("Maltese", lang("MA| MALTA VIP"))
        assertEquals("Malay", lang("MA| MALAYSIA"))
        assertEquals("Other", lang("HR| HORSE RACING HD/4K"))
        assertEquals("Croatian", lang("HR| CROATIA ⱽᴵᴾ ᴿᴬᵂ"))
    }

    @Test fun `asian categories go by their language`() {
        assertEquals("Hindi", lang("ASIA| HINDI"))
        assertEquals("Hindi", lang("ASIA| 24/7 BOLLYWOOD"))
        assertEquals("Nepali", lang("ASIA| NEPAL"))
        assertEquals("Telugu", lang("ASIA| 24/7 TELEGU"))
        assertEquals("Other", lang("ASIA| SPORTS"))
        assertEquals("Tamil", lang("IN - TAMIL"))
        assertEquals("Hindi", lang("IN - KOREAN HINDI DABBLING"))
        assertEquals("Hindi", lang("IN - NEW RELEASE"))
    }

    @Test fun `categories without a tag`() {
        assertEquals("German", lang("GERMANY SERIE"))
        assertEquals("Spanish", lang("ESPAÑA SERIES NOVELA TURCAS"))
        assertEquals("Portuguese", lang("PT/BR - SHOWTIME"))
        assertEquals("Dutch", lang("VIDEOLAND SERIES (NL)"))
        assertEquals("Arabic", lang("مسلسلات مصريه"))
        assertEquals("Other", lang("NETFLIX SERIES"))
    }

    @Test fun `groups are prefixes, then languages, then shared first words`() {
        val keys = CategoryGroups.of(
            listOf(
                "US| NEWS", "|US| SPORT", "EN - ACTION", "PT/BR - DRAMA", "PT/BR SERIE", "4K| RELAX", "GERMANY SERIE",
                "NETFLIX MOVIES", "NETFLIX KIDS", "SHOWTIME", "FOR ADULTS", "United States", "United Kingdom",
            ),
        )
        assertEquals(
            listOf("US", "US", "EN", "PT/BR", "PT/BR", "4K", "German", "NETFLIX", "NETFLIX", "Other", "Other", "Other", "Other"),
            keys.values.toList(),
        )
    }

    @Test fun `a refresh hides new categories only in groups that are still hidden`() {
        val before = setOf("US| NEWS", "DE| A", "DE| B", "FR| A", "FR| B", "FR| C")
        val after = before + listOf("DE| NEW", "FR| NEW", "US| NEW", "PL| NEW")
        val rule = KeepRule(byLanguage = false, hid = setOf("DE", "FR"))
        // FR was mostly brought back by hand; US is kept; PL did not exist.
        assertEquals(setOf("DE| NEW"), CategoryGroups.newToHide(before, after, setOf("DE| A", "DE| B", "FR| A"), rule))
        assertEquals(emptySet<String>(), CategoryGroups.newToHide(emptySet(), after, emptySet(), rule))
        val byLanguage = KeepRule(byLanguage = true, hid = setOf("German", "French"))
        assertEquals(setOf("DE| NEW"), CategoryGroups.newToHide(before, after, setOf("DE| A", "DE| B", "FR| A"), byLanguage))
    }
}
