package io.github.zimbrel.qorvel.core.overlay

import io.github.zimbrel.qorvel.core.classify.PrefixCode
import io.github.zimbrel.qorvel.core.model.ListGrouping

/** What tells lines shown by one name apart, wherever the list is made. */
object SameNames {
    /** Between a name and the code of the country prefix that tells it from another of the same name. */
    private const val CODE_SEPARATOR = " · "

    /** The groupings where two lines of the same name stand side by side; a theme mixes countries, the code would say little. */
    private val PARTED_IN = listOf(ListGrouping.PROVIDER, ListGrouping.COUNTRY, ListGrouping.COUNTRY_THEME)

    /**
     * Gives back what tells apart the lines [same], shown by the same name, in one group of the provider, of a country or of a country
     * and theme: the mark of their [quality] when that differs, the code of their country prefix when that does (`Beta · ARG`); nothing
     * when they are alike in all (the number does). A line keeps all it needs in any of them, wherever it is shown.
     *
     * @param groupOf the group a line shows in, null for one that only those of the user show.
     * @param nameOf the name a line is shown by.
     * @param part is told the name and the mark of each line that needs another name, or a mark.
     */
    fun <L : Any> part(same: List<L>, groupOf: (L, ListGrouping) -> Any?, nameOf: (L) -> String, deliveredNameOf: (L) -> String, quality: (L) -> String?, part: (L, String, String?) -> Unit) {
        if (same.size < 2) return
        val byQuality = HashSet<L>()
        val byCode = HashMap<L, String>()
        PARTED_IN.forEach { grouping ->
            same.filter { groupOf(it, grouping) != null }.groupBy { groupOf(it, grouping) }.values.forEach { together ->
                if (together.size < 2) return@forEach
                if (together.mapTo(HashSet()) { quality(it) }.size > 1) byQuality += together
                val codes = together.map { PrefixCode.of(deliveredNameOf(it)) }
                if (codes.toSet().size > 1) together.forEachIndexed { index, line -> codes[index]?.let { byCode[line] = it } }
            }
        }
        (byQuality + byCode.keys).forEach { line ->
            val code = byCode[line]
            part(line, if (code == null) nameOf(line) else "${nameOf(line)}$CODE_SEPARATOR$code", if (line in byQuality) quality(line) else null)
        }
    }
}
