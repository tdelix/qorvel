package io.github.zimbrel.qorvel.core.classify

/**
 * What the title a provider delivers of an episode says of its version, `Alpha - S01E02 - The Return VOSTFR`, and what is left of it
 * without that: two versions of one episode have the same [rest]. A title says nothing on a doubt, `The French Kiss` no more than another.
 *
 * @param mark its language as the title writes it, `VFF` or `VOSTFR`, null when it does not tell.
 * @param rest the letters and the digits of the title, in lower case, without its version nor its place.
 * @param place its season and its number as the title writes them, null when it does not.
 */
class EpisodeVersion private constructor(val mark: String?, val rest: String, val place: Pair<Int, Int>?) {
    /** The language of [mark], whatever the way to write it. */
    private val language = LANGUAGES.entries.firstOrNull { mark in it.value }?.key ?: mark

    /** Whether [other] is in the same language, be it dubbed elsewhere. False when either title does not tell. */
    fun speaksAs(other: EpisodeVersion): Boolean = language != null && language == other.language

    /** Whether the title of [other] is the same but for its version: false when there is nothing in them to compare. */
    fun isTitledAs(other: EpisodeVersion): Boolean = rest == other.rest && !isElsewhereThan(other) && (rest.isNotEmpty() || place != null && place == other.place)

    /** Whether the titles give the two of them different places. */
    fun isElsewhereThan(other: EpisodeVersion): Boolean = place != null && other.place != null && place != other.place

    companion object {
        private val LANGUAGES = mapOf(
            "VF" to setOf("VF", "VFF", "VFQ", "VFI", "VF2", "TRUEFRENCH", "FRENCH", "FR", "FRE", "FRA"),
            "VO" to setOf("VO", "VOST", "VOSTA", "VOSTFR", "SUBFRENCH"),
            "EN" to setOf("EN", "ENG"),
            "DE" to setOf("DE", "GER"),
            "ES" to setOf("ES", "ESP", "SPA"),
        )
        private const val START = """(?<![\p{L}\p{N}])"""
        private const val END = """(?![\p{L}\p{N}])"""

        /** What is no word of a title, wherever it is. */
        private val SURE = Regex("""$START(?:VOST[ .-]?FR|VOSTA?|SUBFRENCH|TRUEFRENCH|VFF|VFQ|VFI)$END""", RegexOption.IGNORE_CASE)
        private val DUBBED = Regex("""${START}VF2?$END""")

        /** What may be one: only in capitals, and between brackets, at the end, or before the title. */
        private const val UNSURE = """(?:FRENCH|FRE|FRA|FR|MULTI|VO|ENG|EN|GER|DE|ESP|SPA|ES|IT|NL|PT|AR)"""
        private val APART = Regex("""[(\[|] ?$UNSURE ?[)\]|]""")
        private val LAST = Regex("""$START(?:FRENCH|FR|MULTI|VO)$""")
        private val FIRST = Regex("""^$UNSURE(?: ?[|:]| - )""")
        private val MARKS = listOf(SURE, DUBBED, APART, LAST, FIRST)
        private val PLACE = Regex("""$START(?:[Ss](\d{1,3}) ?[Ee](\d{1,4})|(\d{1,2})[Xx](\d{1,3}))$END""")

        /** Beyond, a text is no title. */
        private const val MAX_LENGTH = 512

        fun of(title: String): EpisodeVersion {
            var left = title.take(MAX_LENGTH).trim()
            var mark: String? = null
            for (kind in MARKS) {
                val found = kind.find(left) ?: continue
                if (mark == null) mark = found.value.filter { it.isLetterOrDigit() }.uppercase()
                left = left.replace(kind, " ").trim()
            }
            val place = PLACE.find(left)
            if (place != null) left = left.removeRange(place.range)
            val numbers = place?.groupValues?.drop(1)?.filter { it.isNotEmpty() }?.map { it.toInt() }
            return EpisodeVersion(mark, left.filter { it.isLetterOrDigit() }.lowercase(), numbers?.let { (season, number) -> season to number })
        }
    }
}
