package io.github.zimbrel.qorvel.core.db

import io.github.zimbrel.qorvel.core.classify.AdultDetector
import io.github.zimbrel.qorvel.core.overlay.EpisodeName
import io.github.zimbrel.qorvel.core.overlay.Title
import io.github.zimbrel.qorvel.core.overlay.TitleKind
import io.github.zimbrel.qorvel.core.overlay.keptName

/**
 * What the titles are called for the records of the household, as the catalogues of this device have them, and which ones are never to be: those for adults, by their name or by that of their
 * category. Every call is to run in a transaction of its caller, and one of these is not to outlive it: it keeps what it reads.
 */
internal class TitleNames(private val database: QorvelDatabase, private val adults: AdultDetector) {
    private class Known(val name: String, val category: String?)

    private val titles = HashMap<Title, Known?>()
    private val categories = HashMap<Triple<TitleKind, String, String>, Boolean>()

    /** Whether [title] is for adults, by its catalogue or by [told], what else it is called. */
    fun isAdult(title: Title, told: String? = null): Boolean =
        adults.isAdult(told) || known(title)?.let { adults.isAdult(it.name) || (it.category != null && isAdultCategory(title, it.category)) } == true

    /** Null when no catalogue has it, and for one that is for adults. */
    fun of(title: Title): String? = known(title)?.takeUnless { isAdult(title) }?.let { keptName(it.name) }?.ifEmpty { null }

    /** The same for the episode [key] of [series], without its own title when that one alone is for adults. */
    fun ofEpisode(series: Title, key: String): String? {
        if (isAdult(series)) return null
        val episode = database.episodeQueries.selectByKey(series.sourceId, series.key, key).executeAsOneOrNull() ?: return null
        return EpisodeName.given(episode.season.toInt(), episode.number?.toInt(), episode.title.takeUnless(adults::isAdult)).encode()
    }

    /** [told] without its title, when that is for adults; null when there is nothing to take out. */
    fun withoutAdultTitle(told: String): String? = EpisodeName.decode(told)?.takeIf { adults.isAdult(it.title) }?.copy(title = null)?.encode()

    private fun known(title: Title): Known? = titles.getOrPut(title) {
        when (title.kind) {
            TitleKind.MOVIES -> database.movieQueries.selectByKey(title.sourceId, title.key).executeAsOneOrNull()?.let { Known(it.name, it.category_key) }
            TitleKind.SERIES -> database.seriesQueries.selectByKey(title.sourceId, title.key).executeAsOneOrNull()?.let { Known(it.name, it.category_key) }
        }
    }

    private fun isAdultCategory(title: Title, key: String): Boolean = categories.getOrPut(Triple(title.kind, title.sourceId, key)) {
        when (title.kind) {
            TitleKind.MOVIES -> database.movieQueries.selectCategoryName(title.sourceId, key).executeAsOneOrNull()
            TitleKind.SERIES -> database.seriesQueries.selectCategoryName(title.sourceId, key).executeAsOneOrNull()
        }.let(adults::isAdult)
    }
}
