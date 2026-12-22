package io.github.zimbrel.qorvel.core.classify

/**
 * The title shown of an episode, made from what its provider delivers: many write the series, the season and the number before it, as
 * `Alpha - S01E02 - The Return`, all of which the screen of the series says already.
 */
object EpisodeTitles {
    private val PLACE = Regex("""(?<![\p{L}\p{N}])(?:[Ss]\d{1,3} ?[Ee]\d{1,4}|\d{1,2}[Xx]\d{1,3})(?![\p{L}\p{N}])""")

    /** The title shown for [title]; empty when it holds no more than the place of the episode. */
    fun shown(title: String): String {
        val place = PLACE.find(title) ?: return MovieTitles.shown(title.trim())
        return title.substring(place.range.last + 1).trim(' ', '-', '–', '—', ':', '.', '|', '_')
    }
}
