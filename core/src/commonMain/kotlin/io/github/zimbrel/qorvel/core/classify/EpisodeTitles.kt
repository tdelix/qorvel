package io.github.zimbrel.qorvel.core.classify

/**
 * The title shown of an episode, made from what its provider delivers: many write the series, the season and the number in it, as
 * `Alpha - S01E02 - The Return`, all of which the screen of the series says already.
 */
object EpisodeTitles {
    private const val AT = """(?:[Ss]\d{1,3} ?[Ee]\d{1,4}|\d{1,2}[Xx]\d{1,3})"""
    private val PLACE = Regex("""(?<![\p{L}\p{N}])$AT(?![\p{L}\p{N}])""")

    /** The place set apart from the title, which goes on around it. */
    private val PLACE_APART = Regex("""\s*(?:\($AT\)|\[$AT])""")
    private val YEAR = Regex("""[(\[](?:19|20)\d\d[)\]]""")

    /** The title shown for [title], of an episode of [series]; empty when it holds no more than the series and the place of the episode. */
    fun shown(title: String, series: String): String {
        val apart = PLACE_APART.find(title)
        val rest = if (apart != null) {
            title.removeRange(apart.range).trimmed()
        } else {
            val place = PLACE.find(title) ?: return MovieTitles.shown(title.trim())
            title.substring(place.range.last + 1).trimmed().ifEmpty { title.substring(0, place.range.first).trimmed() }
        }
        return MovieTitles.shown(rest).takeUnless { it.letters() == MovieTitles.shown(series).letters() }.orEmpty()
    }

    private fun String.trimmed() = trim(' ', '-', '–', '—', ':', '.', '|', '_')

    /** What two ways to write one name have in common. */
    private fun String.letters() = replace(YEAR, "").filter { it.isLetterOrDigit() }.lowercase()
}
