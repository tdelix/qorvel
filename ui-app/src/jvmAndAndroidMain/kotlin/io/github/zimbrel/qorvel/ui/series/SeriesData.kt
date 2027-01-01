package io.github.zimbrel.qorvel.ui.series

import io.github.zimbrel.qorvel.core.db.BegunMovie
import io.github.zimbrel.qorvel.core.db.EpisodeResumeStore
import io.github.zimbrel.qorvel.core.db.MoviePage
import io.github.zimbrel.qorvel.core.db.MovieResume
import io.github.zimbrel.qorvel.core.db.SeriesStore
import io.github.zimbrel.qorvel.core.movies.TitleSort
import io.github.zimbrel.qorvel.core.movies.TitleSortStore
import io.github.zimbrel.qorvel.core.net.NetException
import io.github.zimbrel.qorvel.core.overlay.CategoryArrangement
import io.github.zimbrel.qorvel.core.overlay.ResumeTarget
import io.github.zimbrel.qorvel.core.overlay.SharedRecord
import io.github.zimbrel.qorvel.core.overlay.TitleKind
import io.github.zimbrel.qorvel.core.overlay.WatchedNames
import io.github.zimbrel.qorvel.core.resume.Missed
import io.github.zimbrel.qorvel.core.search.MovieNames
import io.github.zimbrel.qorvel.core.search.SearchQuery
import io.github.zimbrel.qorvel.core.series.SeriesEpisodes
import io.github.zimbrel.qorvel.core.sources.MovieEntry
import io.github.zimbrel.qorvel.core.sources.SeriesEntry
import io.github.zimbrel.qorvel.tv.Opening
import io.github.zimbrel.qorvel.tv.movies.CategoryOrganizer
import io.github.zimbrel.qorvel.tv.movies.OwnLists
import io.github.zimbrel.qorvel.tv.sources.MovieUnavailable
import io.github.zimbrel.qorvel.tv.sources.SourcePlayback
import io.github.zimbrel.qorvel.ui.Viewer
import io.github.zimbrel.qorvel.ui.movies.MoviePlayerSource
import io.github.zimbrel.qorvel.ui.movies.MoviePosters
import io.github.zimbrel.qorvel.ui.movies.MovieShelf
import io.github.zimbrel.qorvel.ui.movies.MovieTitle
import io.github.zimbrel.qorvel.ui.movies.MoviesSource
import io.github.zimbrel.qorvel.ui.movies.OwnTitles
import io.github.zimbrel.qorvel.ui.movies.TakeBack
import io.github.zimbrel.qorvel.ui.movies.TitleCatalogue
import io.github.zimbrel.qorvel.ui.movies.TitleParts
import io.github.zimbrel.qorvel.ui.movies.TitleStore
import io.github.zimbrel.qorvel.ui.orElse
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

/**
 * What the screens of the series ask of the app, for one viewer.
 *
 * @param titles their catalogue, as that of the movies: a series is a [MovieTitle] there. One that was begun has where its last episode
 *   stopped, or its start for one that was seen to its end.
 * @param episodes those of a series, asked of its provider if they are due as this is collected; `isAskedAgain` when the viewer asks for them after a failure.
 * @param watched what the profile did with them, then each time that changes.
 * @param summaryOf what the provider told of a series, null for nothing.
 * @param posterOf the address of the poster of a series, or of the image of an episode, as [MoviePosters] asks for it.
 * @param seriesOf the series of an episode that plays, null when it is there no more.
 * @param missed the episode of a series that another device stopped, and where, heard of too late to go on from there, then each time that changes.
 */
class SeriesTitles(
    val titles: MoviesSource,
    val episodes: (series: MovieTitle, isAskedAgain: Boolean) -> Flow<SeriesEpisodes.Known>,
    val watched: (series: MovieTitle) -> Flow<WatchedSeries>,
    val summaryOf: suspend (series: MovieTitle) -> String?,
    val posterOf: suspend (title: MovieTitle) -> String?,
    val seriesOf: suspend (episode: MovieTitle) -> MovieTitle?,
    val missed: (series: MovieTitle) -> Flow<Missed?> = { flowOf(null) },
)

/**
 * The series of all the sources that have some, as each viewer is shown them, and what plays their episodes, which are asked of a provider
 * for the series that is opened alone. All the rest but their catalogues comes from the database.
 */
class SeriesData internal constructor(
    private val parts: TitleParts,
    private val store: suspend () -> SeriesStore,
    private val resumes: suspend () -> EpisodeResumeStore,
    private val names: suspend () -> WatchedNames,
    arrangements: (profileId: String, sourceId: String) -> Flow<CategoryArrangement>,
    sorts: suspend () -> TitleSortStore,
) {
    private val warn = parts.warn
    private val catalogue = TitleCatalogue("series", TitleKind.SERIES, parts, Titles(), arrangements, sorts, SourcePlayback::hasSeries, SourcePlayback::loadSeries)
    private val episodes = Opening(parts.scope) { SeriesEpisodes(store(), parts.clock) { warn("episodes failed: ${it::class.simpleName}") } }

    /** The viewer asked for [sourceId] to be read again: its series and their episodes are, the next time they are watched. */
    internal suspend fun expire(sourceId: String) {
        store().expire(sourceId)
        forget(sourceId)
    }

    /** [sourceId] changed, or is gone. */
    internal suspend fun forget(sourceId: String) = episodes.await().forget(sourceId)

    /** The series as [viewer] is shown them, for as long as it is the one who watches; null for one that is shown none. */
    fun shownTo(viewer: Viewer): SeriesTitles? {
        if (MovieShelf.of(viewer).isNoneShown) return null
        val profile = viewer.profile.id
        return SeriesTitles(
            // What is told of one is in the catalogue: nothing is asked for it.
            catalogue.shownTo(viewer, leaveBegun = { leaveBegun(profile, it) }) { null },
            ::episodesOf,
            watched = { series -> watched(profile, series) },
            summaryOf = { series -> orElse(warn, "summary of a series", null) { store().summary(series.sourceId, series.entry.key) } },
            ::posterUrl,
            seriesOf = { episode ->
                orElse(warn, "series of an episode", null) { store().series(episode.sourceId, checkNotNull(episode.seriesKey))?.let { MovieTitle(episode.sourceId, it.asTitle()) } }
            },
            // Whichever its episode.
            missed = { series -> parts.heard.missed(SharedRecord.Resume(profile, ResumeTarget.Episode(series.sourceId, series.entry.key, ""))) },
        )
    }

    /** As they are kept, then as the provider gives them if they are due: beside neither what plays nor a catalogue being read. */
    private fun episodesOf(series: MovieTitle, isAskedAgain: Boolean): Flow<SeriesEpisodes.Known> = flow {
        emitAll(
            episodes.await().of(series.sourceId, series.entry.key, isAskedAgain) { isInsisted ->
                // Not sent beside a stream that stays open: the viewer may ask again at once.
                catalogue.aside(NetException::Behind) { parts.playbackOf(series.sourceId).episodes(series.entry.key, isInsisted) }
            },
        )
    }.catch { e ->
        warn("episodes failed: ${e::class.simpleName}")
        emit(SeriesEpisodes.Known(null, isReading = false, hasFailed = true))
    }.flowOn(parts.ioContext)

    private fun watched(profile: String, series: MovieTitle): Flow<WatchedSeries> = flow {
        val kept = resumes()
        val key = series.entry.key
        // Read again with the rest: the one watched last changes with where it stopped, or with those that were seen.
        emitAll(
            combine(kept.ofSeries(profile, series.sourceId, key), kept.seenOf(profile, series.sourceId, key), ::EpisodeMarks)
                .map { WatchedSeries(kept.last(profile, series.sourceId, key), it) },
        )
    }.catch { e ->
        warn("episodes watched could not be read: ${e::class.simpleName}")
        emit(WatchedSeries(null, EpisodeMarks(emptyMap(), emptySet())))
    }.flowOn(parts.ioContext)

    /** What was seen of its episodes stays, and where they stopped. */
    private suspend fun leaveBegun(profile: String, series: MovieTitle): TakeBack? = orElse(warn, "series begun", null) {
        resumes().take(profile, series.sourceId, series.entry.key)?.let { taken ->
            suspend { orElse(warn, "series begun", false) { resumes().putBack(profile, series.sourceId, series.entry.key, taken); true } }
        }
    }

    /** The favourites and the playlists that [viewer] makes of the series of [sourceId]; null for one that is shown none. */
    fun listsOf(viewer: Viewer, sourceId: String): OwnLists? = catalogue.listsOf(viewer, sourceId)

    /** The same of the series of all the sources at once, whoever [viewer] is: it says by itself when there is nothing to show. */
    fun ownTitles(viewer: Viewer): OwnTitles = catalogue.ownTitles(viewer)

    /** What arranges the categories of the series of [sourceId] for [viewer]; null for one that is shown none. */
    fun organizerOf(viewer: Viewer, sourceId: String): CategoryOrganizer? = catalogue.organizerOf(viewer, sourceId)

    /** Whether the series of [episode] may stay over the other apps: never one for adults, nor one that cannot be told. */
    suspend fun isOrdinary(episode: MovieTitle): Boolean = orElse(warn, "category of a series", false) {
        val series = withContext(parts.ioContext) { store().series(episode.sourceId, checkNotNull(episode.seriesKey)) }
        series != null && catalogue.isOrdinary(episode.sourceId, series.asTitle()) && catalogue.isOrdinary(episode.sourceId, episode.entry)
    }

    /** The address of the poster of [series], or of the image of an episode, null when it has none. It may bear the account: for the loader alone. */
    private suspend fun posterUrl(series: MovieTitle): String? = orElse(warn, "poster", null) {
        val of = series.seriesKey ?: return@orElse store().poster(series.sourceId, series.entry.key)
        store().episodeImage(series.sourceId, of, series.entry.key)
    }

    /** What plays the episodes of [seriesKey] for [viewer], and keeps where it stops them. That of a series it is not shown does not play. */
    fun player(viewer: Viewer, sourceId: String, seriesKey: String): MoviePlayerSource {
        val shelf = MovieShelf.of(viewer)
        val profile = viewer.profile.id
        suspend fun stopped() = orElse(warn, "place in an episode", emptyMap()) {
            resumes().ofSeries(profile, sourceId, seriesKey).first().mapKeys { (key, _) -> SharedRecord.Resume(profile, ResumeTarget.Episode(sourceId, seriesKey, key)) }
        }
        suspend fun named(episode: MovieEntry) = orElse(warn, "name of an episode", Unit) { names().episodeWatched(profile, sourceId, seriesKey, episode.key) }
        return MoviePlayerSource(
            itemOf = { episode, startMs ->
                if (!catalogue.isShown(shelf, sourceId, seriesKey)) throw MovieUnavailable()
                parts.item(startMs) { parts.playbackOf(sourceId).episode(seriesKey, episode.key) }
            },
            keep = { episode, position, duration -> orElse(warn, "place in an episode", Unit) { resumes().write(profile, sourceId, seriesKey, episode.key, position, duration) }; named(episode) },
            seen = { episode -> orElse(warn, "place in an episode", Unit) { resumes().writeSeen(profile, sourceId, seriesKey, episode.key) }; named(episode); parts.heard.ended(SharedRecord.Resume(profile, ResumeTarget.Episode(sourceId, seriesKey, episode.key))) },
            resumeOf = { episode -> orElse(warn, "place in an episode", null) { resumes().read(profile, sourceId, seriesKey, episode.key) } },
            announcedOf = { episode -> orElse(warn, "length of an episode", null) { store().episode(sourceId, seriesKey, episode.key)?.durationMs } },
            // Whichever of its episodes: it is one account, and the device goes on from one to the next.
            elsewhere = { parts.heard.playing(stopped()) },
            answered = { parts.heard.answer(stopped()) },
            endedAt = { episode -> orElse(warn, "end of an episode", null) { resumes().seenAt(profile, sourceId, seriesKey, episode.key) } },
            opened = { episode, late -> parts.heard.opened(SharedRecord.Resume(profile, ResumeTarget.Episode(sourceId, seriesKey, episode.key)), stopped(), late) },
            untilHeard = parts.untilHeard,
            awaitingNews = parts.awaitingNews,
        )
    }

    private inner class Titles : TitleStore {
        override suspend fun held(sourceId: String) = store().held(sourceId)
        override suspend fun categories(sourceId: String) = store().categories(sourceId)
        override suspend fun inCategory(sourceId: String, key: String?, limit: Int?, sort: TitleSort, isShown: (MovieEntry) -> Boolean) =
            store().inCategory(sourceId, key, limit, sort) { isShown(it.asTitle()) }.let { page -> MoviePage(page.series.map { it.asTitle() }, page.isWhole) }
        override suspend fun sortable(sourceId: String) = store().sortable(sourceId)
        override suspend fun names(sourceId: String) = store().names(sourceId)
        override suspend fun find(sourceId: String, names: MovieNames, query: SearchQuery, count: Int, isShown: (MovieEntry) -> Boolean) =
            store().find(sourceId, names, query, count) { isShown(it.asTitle()) }.map { it.asTitle() }
        override suspend fun title(sourceId: String, key: String) = store().series(sourceId, key)?.asTitle()
        override suspend fun begun(profileId: String, sourceId: String) =
            resumes().begun(profileId, sourceId).map { began -> began.map { BegunMovie(it.series.asTitle(), it.resume ?: MovieResume(0, null, it.watchedAt)) } }
        override suspend fun kept(profileId: String, sourceId: String) = parts.lists().series(profileId, sourceId).map { all -> all.mapped { it.asTitle() } }
        override suspend fun keptOfAll(profileId: String) = parts.lists().seriesOfAll(profileId).map { all -> all.mapped { MovieTitle(it.sourceId, it.entry.asTitle()) } }
    }

    private companion object {
        /** As a wall shows it. */
        fun SeriesEntry.asTitle() = MovieEntry(key, name, categoryKey, extension = "")
    }
}
