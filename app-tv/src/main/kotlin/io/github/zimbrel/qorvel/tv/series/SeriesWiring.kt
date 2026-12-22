package io.github.zimbrel.qorvel.tv.series

import io.github.zimbrel.qorvel.core.db.BegunMovie
import io.github.zimbrel.qorvel.core.db.MoviePage
import io.github.zimbrel.qorvel.core.db.MovieResume
import io.github.zimbrel.qorvel.core.profile.ViewerProfile
import io.github.zimbrel.qorvel.core.series.SeriesEpisodes
import io.github.zimbrel.qorvel.core.sources.MovieEntry
import io.github.zimbrel.qorvel.core.sources.SeriesEntry
import io.github.zimbrel.qorvel.tv.AppGraph
import io.github.zimbrel.qorvel.tv.live.liveEngine
import io.github.zimbrel.qorvel.tv.movies.MoviePlayerSource
import io.github.zimbrel.qorvel.tv.movies.MoviePosters
import io.github.zimbrel.qorvel.tv.movies.ShelvedTitles
import io.github.zimbrel.qorvel.tv.movies.itemToPlay
import io.github.zimbrel.qorvel.tv.movies.noCatalogue
import io.github.zimbrel.qorvel.tv.movies.shelfOf
import io.github.zimbrel.qorvel.tv.sources.SourceState
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map

/** As a wall shows it. */
private fun SeriesEntry.asTitle() = MovieEntry(key, name, categoryKey, extension = "")

/** In the place of the episodes of a series that is not shown: its provider is not asked. */
private val noEpisodes = flowOf(SeriesEpisodes.Known(emptyList(), isReading = false))

/** What the screen of the series reads of the app, as [io.github.zimbrel.qorvel.tv.movies.moviesSource] does for the movies, a profile being shown the ones as the others. */
internal fun seriesTitles(graph: AppGraph, watching: SourceState.Watching, profile: ViewerProfile, uncategorisedName: String): SeriesTitles {
    val sourceId = watching.source.id
    val shelf = shelfOf(graph, profile)
    val titles = ShelvedTitles(shelf, uncategorisedName, graph.ioDispatcher, object : ShelvedTitles.Store {
        override suspend fun categories() = graph.series.await().categories(sourceId)
        override suspend fun inCategory(key: String?, limit: Int?, isShown: (MovieEntry) -> Boolean) =
            graph.series.await().inCategory(sourceId, key, limit) { isShown(it.asTitle()) }.let { page -> MoviePage(page.series.map { it.asTitle() }, page.isWhole) }
        override suspend fun search(text: String, isShown: (MovieEntry) -> Boolean) =
            graph.series.await().search(sourceId, text) { isShown(it.asTitle()) }.map { it.asTitle() }
    })
    return SeriesTitles(
        catalogue = if (shelf.isNoneShown) noCatalogue else graph.seriesCatalogues.watch(sourceId) { watching.playbacks.loadSeries(sourceId, it) },
        categories = titles::categories,
        inCategory = titles::inCategory,
        search = titles::search,
        begun = titles.begun {
            graph.begunSeries(profile.id, sourceId).map { began -> began.map { BegunMovie(it.series.asTitle(), it.resume ?: MovieResume(0, null, 0)) } }
        },
        posters = MoviePosters(loader = graph::posters, addressOf = { series -> if (shelf.isNoneShown) null else graph.seriesPoster(sourceId, series.key) }),
        episodes = { series, isAskedAgain ->
            if (shelf.isNoneShown) noEpisodes else graph.episodes(sourceId, series.key, isAskedAgain) { isInsisted -> watching.playbacks.episodes(sourceId, series.key, isInsisted) }
        },
        resumes = { series -> if (shelf.isNoneShown) flowOf(emptyMap()) else graph.episodeResumes(profile.id, sourceId, series.key) },
        last = { series -> if (shelf.isNoneShown) null else graph.lastEpisode(profile.id, sourceId, series.key) },
        player = { series ->
            MoviePlayerSource(
                engine = { context -> graph.liveEngine(context) },
                itemOf = { episode, startMs -> itemToPlay(graph, shelf, startMs) { watching.playbacks.episode(sourceId, series.key, episode.key) } },
                keep = { episode, position, duration -> graph.keepEpisodeResume(profile.id, sourceId, series.key, episode.key, position, duration) },
                forget = { episode -> graph.forgetEpisodeResume(profile.id, sourceId, series.key, episode.key) },
                resumeOf = { episode -> if (shelf.isNoneShown) null else graph.episodeResume(profile.id, sourceId, series.key, episode.key) },
                trackLanguages = graph.trackLanguagesInUse,
            )
        },
    )
}
