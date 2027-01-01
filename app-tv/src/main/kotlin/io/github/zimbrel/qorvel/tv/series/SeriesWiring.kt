package io.github.zimbrel.qorvel.tv.series

import io.github.zimbrel.qorvel.core.db.BegunMovie
import io.github.zimbrel.qorvel.core.db.MoviePage
import io.github.zimbrel.qorvel.core.db.MovieResume
import io.github.zimbrel.qorvel.core.movies.TitleSort
import io.github.zimbrel.qorvel.core.movies.TitleSorting
import io.github.zimbrel.qorvel.core.overlay.ResumeTarget
import io.github.zimbrel.qorvel.core.overlay.SharedRecord
import io.github.zimbrel.qorvel.core.overlay.TitleKind
import io.github.zimbrel.qorvel.core.profile.ViewerProfile
import io.github.zimbrel.qorvel.core.search.MovieNames
import io.github.zimbrel.qorvel.core.search.SearchQuery
import io.github.zimbrel.qorvel.core.series.SeriesEpisodes
import io.github.zimbrel.qorvel.core.sources.MovieEntry
import io.github.zimbrel.qorvel.core.sources.SeriesEntry
import io.github.zimbrel.qorvel.tv.AppGraph
import io.github.zimbrel.qorvel.tv.live.liveEngine
import io.github.zimbrel.qorvel.tv.movies.CatalogueSearch
import io.github.zimbrel.qorvel.tv.movies.MoviePlayerSource
import io.github.zimbrel.qorvel.tv.movies.MoviePosters
import io.github.zimbrel.qorvel.tv.movies.MovieSearch
import io.github.zimbrel.qorvel.tv.movies.OwnLists
import io.github.zimbrel.qorvel.tv.movies.ShelvedTitles
import io.github.zimbrel.qorvel.tv.movies.catalogueSearch
import io.github.zimbrel.qorvel.tv.movies.categoryOrganizer
import io.github.zimbrel.qorvel.tv.movies.isShownNoMovie
import io.github.zimbrel.qorvel.tv.movies.itemToPlay
import io.github.zimbrel.qorvel.tv.movies.noCatalogue
import io.github.zimbrel.qorvel.tv.movies.ownLists
import io.github.zimbrel.qorvel.tv.movies.shelfOf
import io.github.zimbrel.qorvel.tv.sources.SourceState
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map

/** As a wall shows it. */
private fun SeriesEntry.asTitle() = MovieEntry(key, name, categoryKey, extension = "")

/** The series of the source being watched as the search looks through them, as [io.github.zimbrel.qorvel.tv.movies.movieSearch] does for the movies. */
internal fun seriesSearch(graph: AppGraph, watching: SourceState.Watching, profile: ViewerProfile): MovieSearch {
    val sourceId = watching.source.id
    return catalogueSearch(
        graph, profile, "series", seriesLists(graph, profile, sourceId, shelvedSeries(graph, profile, sourceId, uncategorisedName = "")), arrangement = { graph.categoryArrangement(profile.id, TitleKind.SERIES, sourceId) },
        hasTitles = { watching.playbacks.hasSeries(sourceId) && !graph.seriesCatalogues.isKnownEmpty(sourceId) },
        object : CatalogueSearch.Store {
            override suspend fun held() = graph.series.await().held(sourceId)
            override suspend fun categories() = graph.series.await().categories(sourceId)
            override suspend fun names() = graph.series.await().names(sourceId)
            override suspend fun find(names: MovieNames, query: SearchQuery, count: Int, isShown: (MovieEntry) -> Boolean) =
                graph.series.await().find(sourceId, names, query, count) { isShown(it.asTitle()) }.map { it.asTitle() }
        },
    )
}

/** In the place of the episodes of a series that is not shown: its provider is not asked. */
private val noEpisodes = flowOf(SeriesEpisodes.Known(emptyList(), isReading = false))

/** The series of [sourceId] as [profile] is shown them, sorted by [sorting]. */
private fun shelvedSeries(graph: AppGraph, profile: ViewerProfile, sourceId: String, uncategorisedName: String, sorting: TitleSorting? = null) =
    ShelvedTitles(shelfOf(graph, profile), uncategorisedName, graph.ioDispatcher, { graph.categoryArrangement(profile.id, TitleKind.SERIES, sourceId) }, object : ShelvedTitles.Store {
        override suspend fun categories() = graph.series.await().categories(sourceId)
        override suspend fun inCategory(key: String?, limit: Int?, sort: TitleSort, isShown: (MovieEntry) -> Boolean) =
            graph.series.await().inCategory(sourceId, key, limit, sort) { isShown(it.asTitle()) }.let { page -> MoviePage(page.series.map { it.asTitle() }, page.isWhole) }
    }, sorting)

/** The favourites and the playlists that [profile] made of [titles], null where it is shown no series: the same beside the wall and from the search. */
private fun seriesLists(graph: AppGraph, profile: ViewerProfile, sourceId: String, titles: ShelvedTitles): OwnLists? =
    if (profile.isShownNoMovie()) null else ownLists(graph, profile.id, TitleKind.SERIES, sourceId, titles.own(graph.keptSeries(profile.id, sourceId).map { kept -> kept.mapped { it.asTitle() } }))

/** What the screen of the series reads of the app, as [io.github.zimbrel.qorvel.tv.movies.moviesSource] does for the movies, a profile being shown the ones as the others. */
internal fun seriesTitles(graph: AppGraph, watching: SourceState.Watching, profile: ViewerProfile, uncategorisedName: String): SeriesTitles {
    val sourceId = watching.source.id
    val shelf = shelfOf(graph, profile)
    val sorting = graph.titleSorting(profile.id, TitleKind.SERIES) { graph.series.await().sortable(sourceId) }
    val titles = shelvedSeries(graph, profile, sourceId, uncategorisedName, sorting)
    fun recordOf(series: MovieEntry, episode: String) = SharedRecord.Resume(profile.id, ResumeTarget.Episode(sourceId, series.key, episode))
    suspend fun stopped(series: MovieEntry) = if (shelf.isNoneShown) emptyMap() else
        graph.episodeResumes(profile.id, sourceId, series.key).first().mapKeys { (key, _) -> recordOf(series, key) }
    return SeriesTitles(
        catalogue = if (shelf.isNoneShown) noCatalogue else graph.seriesCatalogues.watch(sourceId) { watching.playbacks.loadSeries(sourceId, it) },
        categories = titles::categories,
        inCategory = titles::inCategory,
        sorting = if (shelf.isNoneShown) null else sorting,
        begun = titles.begun {
            graph.begunSeries(profile.id, sourceId).map { began -> began.map { BegunMovie(it.series.asTitle(), it.resume ?: MovieResume(0, null, 0)) } }
        },
        organizer = if (shelf.isNoneShown) null else categoryOrganizer(graph, profile.id, TitleKind.SERIES, sourceId) { graph.series.await().categories(sourceId) },
        lists = seriesLists(graph, profile, sourceId, titles),
        leaveBegun = { series -> graph.leaveBegunSeries(profile.id, sourceId, series.key) },
        posters = MoviePosters(loader = graph::posters, addressOf = { series -> if (shelf.isNoneShown) null else graph.seriesPoster(sourceId, series.key) }),
        episodes = { series, isAskedAgain ->
            if (shelf.isNoneShown) noEpisodes else graph.episodes(sourceId, series.key, isAskedAgain) { isInsisted -> watching.playbacks.episodes(sourceId, series.key, isInsisted) }
        },
        resumes = { series -> if (shelf.isNoneShown) flowOf(emptyMap()) else graph.episodeResumes(profile.id, sourceId, series.key) },
        // Whichever of its episodes: what is told apart is told of the whole series.
        missed = { series ->
            if (shelf.isNoneShown) flowOf(null) else graph.heard.missed(recordOf(series, "")).map { late -> late?.let { MissedEpisode((it.record.target as ResumeTarget.Episode).key, it.resume) } }
        },
        seen = { series -> if (shelf.isNoneShown) flowOf(emptySet()) else graph.episodesSeen(profile.id, sourceId, series.key) },
        last = { series -> if (shelf.isNoneShown) null else graph.lastEpisode(profile.id, sourceId, series.key) },
        imageOf = { series, key -> if (shelf.isNoneShown) null else graph.episodeImage(sourceId, series.key, key) },
        summaryOf = { series -> if (shelf.isNoneShown) null else graph.seriesSummary(sourceId, series.key) },
        player = { series ->
            MoviePlayerSource(
                engine = { context -> graph.engineIn?.invoke(context) ?: graph.liveEngine(context) },
                itemOf = { episode, startMs -> itemToPlay(graph, shelf, startMs, graph.episodeKept(sourceId, series.key, episode.key)) { watching.playbacks.episode(sourceId, series.key, episode.key) } },
                keep = { episode, position, duration -> graph.keepEpisodeResume(profile.id, sourceId, series.key, episode.key, position, duration) },
                seen = { episode -> graph.keepEpisodeSeen(profile.id, sourceId, series.key, episode.key); graph.heard.ended(recordOf(series, episode.key)) },
                resumeOf = { episode -> if (shelf.isNoneShown) null else graph.episodeResume(profile.id, sourceId, series.key, episode.key) },
                trackLanguages = graph.trackLanguagesInUse,
                whileFree = { stop, play -> graph.aside.whileFree(sourceId, stop, play) },
                chosen = graph.filmOpenings::chosen,
                opening = graph.priority::opening,
                // Whichever of its episodes: it is one account, and the device goes on from one to the next.
                elsewhere = { graph.heard.playing(stopped(series)) },
                answered = { graph.heard.answer(stopped(series)) },
                untilHeard = graph.untilHeard,
                endedAt = { episode -> graph.episodeSeenAt(profile.id, sourceId, series.key, episode.key) },
                opened = { episode, late -> graph.heard.opened(recordOf(series, episode.key), stopped(series), late) },
                awaitingNews = graph.priority::awaitingNews,
            )
        },
    )
}
