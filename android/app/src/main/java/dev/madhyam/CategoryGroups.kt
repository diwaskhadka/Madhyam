package dev.madhyam

import java.text.Normalizer

/** One row of Show and hide categories: the categories that share a prefix, a language or a first word. */
data class CategoryGroup(val key: String, val categories: List<Group>) {
    /** "English 84 · Spanish 1": what is really inside ("UK|" also holds Ukraine). */
    val languages: String = categories.groupingBy { Language.ofCategory(it.name) }.eachCount()
        .entries.sortedByDescending { it.value }
        .let { l -> if (l.singleOrNull()?.key == Language.OTHER) "" else l.take(3).joinToString(" · ") { "${it.key} ${it.value}" } + if (l.size > 3) " · …" else "" }
}

/**
 * What "Keep only…" hid in one list of categories, so that categories a refresh adds to the same
 * groups are hidden too. [hid]: languages when [byLanguage], else group keys.
 */
data class KeepRule(val byLanguage: Boolean, val hid: Set<String>)

/** The last hide or show: what it changed ("source:kind" → names) and the Keep only rules before it. */
data class HideUndo(val hid: Map<String, Set<String>>, val shown: Map<String, Set<String>>, val rules: Map<String, KeepRule>) {
    val label: String
        get() {
            val h = hid.values.sumOf { it.size }
            val s = shown.values.sumOf { it.size }
            fun n(k: Int) = if (k == 1) "1 category" else "$k categories"
            return if (h > 0 && s > 0) "Undo: ${n(h + s)}" else if (h > 0) "Undo: hid ${n(h)}" else "Undo: showed ${n(s)}"
        }
}

object CategoryGroups {
    const val OTHER = "Other"

    // "US| …", "|US| …", "[US] …", "EN - …", "PT/BR - …", "4K| …" at the start.
    private val TAG = Regex("""^\s*[|\[]?\s*([\p{L}\p{N}/+&]{1,8})\s*(?:[|\]:]|\s-\s|-\s)""")
    private val BRAND = Regex("[A-Z][A-Z0-9+]{2,}")

    /**
     * Each name's group: its prefix; without one, the language its first word names ("GERMANY
     * SERIE" → German) or a first word that several categories share ("NETFLIX"); else Other.
     */
    fun of(names: Collection<String>): Map<String, String> {
        val firstWords = HashMap<String, Int>()
        val keys = names.associateWithTo(LinkedHashMap<String, String?>()) { name ->
            val text = Normalizer.normalize(name, Normalizer.Form.NFKC).uppercase().trim()
            val first = text.substringBefore(' ')
            TAG.find(text)?.groupValues?.get(1)
                ?: first.takeIf { '/' in it && Language.isTag(it) } // "PT/BR SERIE"
                ?: Language.ofWord(first)
                // As written: "United States" and "United Kingdom" are no group, "NETFLIX …" is.
                ?: name.trim().substringBefore(' ').takeIf { BRAND.matches(it) }?.also { firstWords[it] = (firstWords[it] ?: 0) + 1 }
        }
        return keys.mapValues { (_, k) -> if (k == null || firstWords[k] == 1) OTHER else k }
    }

    /** The groups in the order their first category comes, Other last. */
    fun rows(categories: List<Group>): List<CategoryGroup> {
        val keys = of(categories.map { it.name })
        return categories.groupBy { keys.getValue(it.name) }.map { (k, l) -> CategoryGroup(k, l) }
            .sortedBy { it.key == OTHER }
    }

    /** Each name's language, or its group: what Keep only ticks. */
    fun keys(names: Collection<String>, byLanguage: Boolean): Map<String, String> =
        if (byLanguage) names.associateWith { Language.ofCategory(it) } else of(names)

    /**
     * The categories a refresh added to groups Keep only hid. A group of which the user has since
     * brought back half or more is left alone, and so is a group that did not exist then.
     */
    fun newToHide(before: Set<String>, after: Collection<String>, hidden: Set<String>, rule: KeepRule): Set<String> {
        val new = after.filter { it !in before }
        if (before.isEmpty() || new.isEmpty()) return emptySet()
        val keys = keys((before + after), rule.byLanguage)
        val wasIn = before.groupBy { keys.getValue(it) }
        return new.filter { n ->
            val k = keys.getValue(n)
            val old = wasIn[k].orEmpty()
            k in rule.hid && old.count { it in hidden } * 2 >= old.size
        }.toSet()
    }
}
