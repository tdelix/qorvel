package io.github.zimbrel.qorvel.core.db

import app.cash.sqldelight.Query
import io.github.zimbrel.qorvel.core.classify.MovieTitles
import io.github.zimbrel.qorvel.core.movies.TitleOrder
import io.github.zimbrel.qorvel.core.movies.TitleSort
import io.github.zimbrel.qorvel.core.search.MovieNames
import io.github.zimbrel.qorvel.core.search.SearchQuery
import io.github.zimbrel.qorvel.core.secret.SecretVault
import io.github.zimbrel.qorvel.core.secret.decryptOrNull
import io.github.zimbrel.qorvel.core.sources.EpisodeEntry
import io.github.zimbrel.qorvel.core.sources.ReadCategory
import io.github.zimbrel.qorvel.core.sources.ReadEpisodes
import io.github.zimbrel.qorvel.core.sources.ReadSeries
import io.github.zimbrel.qorvel.core.sources.SeriesEntry
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import kotlin.coroutines.CoroutineContext
import kotlin.time.Clock
import kotlin.time.Instant

/** Some of the series asked for: all of them when [isWhole]. */
data class SeriesPage(val series: List<SeriesEntry>, val isWhole: Boolean)

/** The episodes kept of a series, by season then by number, read at [readAt]; null when they are to be read again whatever their age. */
data class EpisodesHeld(val episodes: List<EpisodeEntry>, val readAt: Instant?)

/**
 * The cached series of the sources (tables `series_category`, `series` and `series_summary`), written and read as the movies are in [MovieStore], and the
 * episodes of those that were opened (tables `episode`, `episode_list` and `episode_summary`). It holds no address but those of the posters and
 * of the images of the episodes, encrypted.
 *
 * Whether the catalogue of a source is whole, and when it was read, is kept in `device_setting`: this device only, as the catalogue itself.
 */
class SeriesStore(
    private val database: QorvelDatabase,
    private val vault: SecretVault,
    private val clock: Clock,
    private val ioContext: CoroutineContext,
) {
    private val queries = database.seriesQueries
    private val kept = database.episodeQueries
    private val summaries = database.seriesSummaryQueries
    private val told = database.episodeSummaryQueries
    private val catalogue = CatalogueWriter(database, vault, clock, ioContext, Tables())

    /** What is there of the series of [sourceId]. */
    suspend fun held(sourceId: String): MoviesHeld = catalogue.held(sourceId)

    /** The catalogue of [sourceId] and the episodes of its series are to be read again, whatever their age; they stay meanwhile. */
    suspend fun expire(sourceId: String) {
        catalogue.expire(sourceId)
        withContext(ioContext) { kept.forgetReads(sourceId) }
    }

    /** Brings the catalogue of [sourceId] to [categories] and [series]: see [CatalogueWriter.write]. The episodes of a series that is gone go with it. */
    suspend fun write(sourceId: String, categories: List<ReadCategory>, series: Flow<ReadSeries>, onStored: () -> Unit = {}): MovieWrite? =
        catalogue.write(sourceId, categories, series, onStored)

    /** The series categories of [sourceId], in delivery order. */
    suspend fun categories(sourceId: String): List<ReadCategory> = withContext(ioContext) {
        queries.selectCategories(sourceId) { key, name, order -> ReadCategory(key, name, order.toInt()) }.executeAsList()
    }

    /** The series of [categoryKey] (null: those without one) of [sourceId], as [MovieStore.movies] gives the movies. */
    suspend fun inCategory(sourceId: String, categoryKey: String?, limit: Int? = null, sort: TitleSort = TitleSort.BY_NAME, isShown: (SeriesEntry) -> Boolean = { true }): SeriesPage = withContext(ioContext) {
        val read = sorted(sort, sourceId, categoryKey, limit?.toLong() ?: NO_LIMIT).executeAsList()
        SeriesPage(read.filter(isShown), isWhole = limit == null || read.size < limit)
    }

    private fun sorted(sort: TitleSort, sourceId: String, categoryKey: String?, limit: Long): Query<SeriesEntry> = when (sort.order) {
        TitleOrder.ADDED -> queries.selectByAdded(sourceId, categoryKey, limit, ::SeriesEntry)
        TitleOrder.NAME -> if (sort.isReversed) queries.selectByNameDown(sourceId, categoryKey, limit, ::SeriesEntry) else queries.selectByCategory(sourceId, categoryKey, limit, ::SeriesEntry)
        TitleOrder.YEAR -> if (sort.isReversed) queries.selectByYear(sourceId, categoryKey, limit, ::SeriesEntry) else queries.selectByYearDown(sourceId, categoryKey, limit, ::SeriesEntry)
        TitleOrder.RATING -> queries.selectByRating(sourceId, categoryKey, limit, ::SeriesEntry)
        TitleOrder.PROVIDER -> queries.selectByRank(sourceId, categoryKey, limit, ::SeriesEntry)
    }

    /** What the series of [sourceId] can be sorted by beside their names and the order of their provider, now, then each time it changes. */
    fun sortable(sourceId: String): Flow<Set<TitleOrder>> = catalogue.sortable(sourceId)

    /** The names of all the series of [sourceId], as [MovieStore.names] gives those of the movies. */
    suspend fun names(sourceId: String): MovieNames = withContext(ioContext) { MovieNames(queries.selectNames(sourceId, MovieNames::Name).executeAsList()) }

    /** The first [count] series of [sourceId] that [query] finds in its [names], as [MovieStore.find] finds the movies. */
    suspend fun find(sourceId: String, names: MovieNames, query: SearchQuery, count: Int, isShown: (SeriesEntry) -> Boolean = { true }): List<SeriesEntry> = withContext(ioContext) {
        names.find(query).mapNotNull { queries.selectByKey(sourceId, it, ::SeriesEntry).executeAsOneOrNull() }.filter(isShown).take(count).toList()
    }

    /** The series [key] of [sourceId], null when the catalogue has none. */
    suspend fun series(sourceId: String, key: String): SeriesEntry? = withContext(ioContext) { queries.selectByKey(sourceId, key, ::SeriesEntry).executeAsOneOrNull() }

    /** The poster address of the series [key] of [sourceId], as [MovieStore.poster] gives that of a movie. */
    suspend fun poster(sourceId: String, key: String): String? = withContext(ioContext) {
        queries.selectPoster(sourceId, key).executeAsOneOrNull()?.poster_cipher?.let { vault.decryptOrNull(it) }
    }

    /** What is kept of the episodes of [seriesKey], null when they were never read. */
    suspend fun episodes(sourceId: String, seriesKey: String): EpisodesHeld? = withContext(ioContext) {
        val readAt = kept.selectRead(sourceId, seriesKey).executeAsOneOrNull()
        val episodes = kept.selectBySeries(sourceId, seriesKey, ::episodeOf).executeAsList()
        if (readAt == null && episodes.isEmpty()) null else EpisodesHeld(episodes, readAt?.let(Instant::fromEpochMilliseconds))
    }

    /** The episode [key] of [seriesKey], null when it is not kept. */
    suspend fun episode(sourceId: String, seriesKey: String, key: String): EpisodeEntry? =
        withContext(ioContext) { kept.selectByKey(sourceId, seriesKey, key, ::episodeOf).executeAsOneOrNull() }

    /** The address of the image of the episode [key] of [seriesKey], as [poster]. */
    suspend fun episodeImage(sourceId: String, seriesKey: String, key: String): String? = withContext(ioContext) {
        kept.selectImage(sourceId, seriesKey, key).executeAsOneOrNull()?.image_cipher?.let { vault.decryptOrNull(it) }
    }

    /** What the provider told of the episode [key] of [seriesKey], null for nothing. */
    suspend fun episodeSummary(sourceId: String, seriesKey: String, key: String): String? =
        withContext(ioContext) { told.selectOne(sourceId, seriesKey, key).executeAsOneOrNull() }

    /** What the provider told of [seriesKey], null for nothing: with its episodes, else in the catalogue, where it is cut shorter. */
    suspend fun summary(sourceId: String, seriesKey: String): String? =
        episodeSummary(sourceId, seriesKey, OF_THE_SERIES) ?: withContext(ioContext) { summaries.selectOne(sourceId, seriesKey).executeAsOneOrNull() }

    /**
     * Keeps the episodes of [seriesKey] that [read] gives in the place of those of before, and returns them. None takes the place of none
     * alone: those of before stay, as old as they are, and are what is returned. Null, and nothing kept, when it
     * gives none, or when the source no longer exists or changed meanwhile. A failure of [read] is raised, those of before staying.
     */
    suspend fun readEpisodes(sourceId: String, seriesKey: String, read: suspend () -> ReadEpisodes?): EpisodesHeld? {
        val source = withContext(ioContext) { database.stampOf(sourceId) } ?: return null
        val answer = read() ?: return null
        val episodes = answer.map { it.copy(entry = it.entry.copy(title = it.entry.title.take(ChannelLimits.MAX_OTHER_LENGTH))) }
        return withContext(ioContext) {
            if (episodes.isEmpty()) episodes(sourceId, seriesKey)?.takeIf { it.episodes.isNotEmpty() }?.let { return@withContext it }
            val sealed = episodes.map { it to it.imageUrl?.takeIf { url -> url.length <= ChannelLimits.MAX_ADDRESS_LENGTH }?.let { url -> vault.encrypt(url) } }
            val now = clock.now().toEpochMilliseconds()
            val isKept = database.inPlace(sourceId, source) {
                kept.deleteBySeries(sourceId, seriesKey)
                told.deleteBySeries(sourceId, seriesKey)
                answer.summary?.let { told.write(sourceId, seriesKey, OF_THE_SERIES, it) }
                sealed.forEachIndexed { index, (episode, image) ->
                    val it = episode.entry
                    kept.insert(sourceId, seriesKey, it.key, it.season.toLong(), it.number?.toLong(), it.title, it.durationMs, it.extension, image, index.toLong())
                    episode.summary?.let { summary -> told.write(sourceId, seriesKey, it.key, summary) }
                }
                kept.noteRead(sourceId, seriesKey, now)
            }
            if (isKept) EpisodesHeld(episodes.map { it.entry }, Instant.fromEpochMilliseconds(now)) else null
        }
    }

    private fun episodeOf(key: String, season: Long, number: Long?, title: String, durationMs: Long?, extension: String) =
        EpisodeEntry(key, season.toInt(), number?.toInt(), title, durationMs, extension)

    /** Forgets every staged series, those a killed process left; only while no write runs. */
    suspend fun clearStaged() = catalogue.clearStaged()

    private inner class Tables : CatalogueTables<ReadSeries> {
        override fun readKey(sourceId: String) = SeriesStore.readKey(sourceId)
        override fun keys(sourceId: String, limit: Long) = queries.selectKeys(sourceId, limit).executeAsList()
        override fun withoutPoster(title: ReadSeries) = title.copy(posterUrl = null)
        override fun stage(sourceId: String, title: ReadSeries, poster: ByteArray?, rank: Long) {
            queries.insertStaged(sourceId, title.key, title.name, title.categoryKey, poster, title.facts.addedAt?.toEpochMilliseconds(), title.facts.year?.toLong(), title.facts.rating, rank, MovieTitles.sortKey(title.name))
            tell(sourceId, title)
        }

        override fun count(sourceId: String) = queries.countBySource(sourceId).executeAsOne()
        override fun countStaged(sourceId: String) = queries.countStaged(sourceId).executeAsOne()

        override fun promoteStaged(sourceId: String) {
            queries.deleteBySource(sourceId)
            queries.promoteStaged(sourceId)
        }

        override fun clearStaged(sourceId: String?) {
            if (sourceId == null) queries.deleteAllStaged() else queries.deleteStagedBySource(sourceId)
        }

        override fun put(sourceId: String, title: ReadSeries, poster: ByteArray?, rank: Long) {
            queries.replace(sourceId, title.key, title.name, title.categoryKey, poster, title.facts.addedAt?.toEpochMilliseconds(), title.facts.year?.toLong(), title.facts.rating, rank, MovieTitles.sortKey(title.name))
            tell(sourceId, title)
        }

        /** At once, even beside a catalogue being replaced: it is of the same series there. */
        private fun tell(sourceId: String, title: ReadSeries) {
            title.summary?.let { summaries.write(sourceId, title.key, it) } ?: summaries.deleteOne(sourceId, title.key)
        }

        override fun remove(sourceId: String, key: String) {
            queries.deleteOne(sourceId, key)
        }

        override fun writeCategories(sourceId: String, categories: List<ReadCategory>) {
            queries.deleteCategoriesBySource(sourceId)
            categories.forEach { queries.insertCategory(sourceId, it.key, it.name, it.order.toLong()) }
        }

        override fun onWhole(sourceId: String) {
            kept.deleteLeft(sourceId)
            told.deleteLeft(sourceId)
            summaries.deleteLeft(sourceId)
            kept.forgetReadsLeft(sourceId)
        }
    }

    internal companion object {
        private const val NO_LIMIT = -1L

        /** In the place of the key of an episode, which is never empty: never to be changed. */
        private const val OF_THE_SERIES = ""

        /** The key in `device_setting` of when the series of source [id] were read, in UTC milliseconds: never to be renamed. */
        fun readKey(id: String) = "series_read:$id"
    }
}
