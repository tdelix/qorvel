package io.github.zimbrel.qorvel.tv.series

import android.view.Surface
import io.github.zimbrel.qorvel.core.db.BegunMovie
import io.github.zimbrel.qorvel.core.db.MoviePage
import io.github.zimbrel.qorvel.core.db.MovieResume
import io.github.zimbrel.qorvel.core.db.MoviesHeld
import io.github.zimbrel.qorvel.core.series.SeriesEpisodes
import io.github.zimbrel.qorvel.core.sources.EpisodeEntry
import io.github.zimbrel.qorvel.core.sources.MovieEntry
import io.github.zimbrel.qorvel.tv.logo.Logo
import io.github.zimbrel.qorvel.tv.movies.CatalogueState
import io.github.zimbrel.qorvel.tv.movies.CategoryOrganizer
import io.github.zimbrel.qorvel.tv.movies.MovieCategory
import io.github.zimbrel.qorvel.tv.movies.OwnLists
import io.github.zimbrel.qorvel.tv.movies.MoviePlayerSource
import io.github.zimbrel.qorvel.tv.movies.MoviePosters
import io.github.zimbrel.qorvel.tv.movies.MoviesLoad
import io.github.zimbrel.qorvel.tv.movies.SampleSorting
import io.github.zimbrel.qorvel.tv.organize.GestureEnd
import io.github.zimbrel.qorvel.tv.player.FakePlaybackEngine
import io.github.zimbrel.qorvel.tv.player.PlaybackItem
import kotlin.time.Duration
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf

/** A catalogue of fictive series, and what is asked of it. */
internal class SampleSeries(private val posters: MoviePosters) {
    val alpha = MovieEntry("11", "FR - Alpha", "1", "")
    val beta = MovieEntry("12", "Beta", "1", "")
    var all = listOf(alpha, beta)
    var categories = listOf(MovieCategory("1", "Drames"), MovieCategory("2", "Policiers"))
    var catalogue = CatalogueState(MoviesHeld.Whole(null), MoviesLoad.LOADED)
    var begun = emptyList<BegunMovie>()
    var lists: OwnLists? = null

    var episodes = listOf(
        EpisodeEntry("s1", 0, 1, "Alpha - S00E01 - Les coulisses", null, "mkv"),
        EpisodeEntry("101", 1, 1, "Alpha - S01E01 - Le départ", 2_520_000, "mkv"),
        EpisodeEntry("102", 1, 2, "Alpha S01E02", 2_400_000, "mkv"),
        EpisodeEntry("103", 1, 3, "La nuit la plus longue du monde entier et des environs", 2_460_000, "mkv"),
        EpisodeEntry("201", 2, 1, "Le retour", 2_520_000, "mp4"),
        EpisodeEntry("202", 2, 2, "La fin", 4_020_000, "mp4"),
    )

    /** What each request for the episodes gives, the last one again and again; [episodes] when there is none. */
    val answers = ArrayDeque<Flow<SeriesEpisodes.Known>>()
    var asks = 0
    var insisted = 0
    /** In the place of [resumes], when it is not read at once. */
    var slowResumes: Flow<Map<String, MovieResume>>? = null
    val resumes = MutableStateFlow(emptyMap<String, MovieResume>())
    val seen = MutableStateFlow(emptySet<String>())

    /** What another device told just now of the series. */
    var elsewhere: MovieResume? = null
    val missed = MutableStateFlow<MissedEpisode?>(null)
    var last: String? = null

    /** How long what is kept of an episode takes to be there. */
    var writesIn = Duration.ZERO
    private var writes = 100L

    /** The addresses of the images of the episodes, by their keys, and those that were asked for. */
    var images = emptyMap<String, String>()
    val imagesAsked = mutableListOf<String>()

    /** What is told of the series, by their keys. */
    var summaries = emptyMap<String, String>()

    /** What was asked to play, and from where. */
    val played = mutableListOf<String>()
    var engine = FakePlaybackEngine<Surface>()

    /** What sorts them, null for nothing. */
    var sorts: SampleSorting? = null

    fun source() = SeriesTitles(
        catalogue = flowOf(catalogue),
        categories = { categories },
        inCategory = { key, _ -> all.filter { it.categoryKey == key }.let { its -> sorts?.pages(its) ?: flowOf(MoviePage(its, isWhole = true)) } },
        sorting = sorts?.sorting,
        begun = flowOf(begun),
        posters = posters,
        episodes = { _, isAskedAgain ->
            flow {
                asks++
                if (isAskedAgain) insisted++
                emitAll((if (answers.size > 1) answers.removeFirst() else answers.firstOrNull()) ?: flowOf(SeriesEpisodes.Known(episodes, isReading = false)))
            }
        },
        resumes = { slowResumes ?: resumes },
        seen = { seen },
        last = { last },
        missed = { missed },
        imageOf = { series, key ->
            imagesAsked += "${series.key} $key"
            Logo.of(images[key])
        },
        summaryOf = { summaries[it.key] },
        lists = lists,
        organizer = object : CategoryOrganizer {
            override suspend fun hidesSome() = false
            override suspend fun hide(names: Map<String, String>) = GestureEnd.Failed
            override suspend fun show(keys: Set<String>) = GestureEnd.Failed
            override suspend fun move(key: String, after: String?, before: String?) = GestureEnd.Failed
        },
        player = { series ->
            MoviePlayerSource(
                engine = { FakePlaybackEngine<Surface>().also { engine = it } },
                itemOf = { episode, from ->
                    played += "${series.key} ${episode.key} ${episode.extension} $from"
                    PlaybackItem("http://stream.invalid/1", isRecording = true, startMs = from, isMovable = true)
                },
                keep = { episode, position, duration ->
                    delay(writesIn)
                    resumes.value += episode.key to MovieResume(position, duration, writes++)
                    last = episode.key
                },
                resumeOf = { resumes.value[it.key] },
                trackLanguages = emptyFlow(),
                elsewhere = { elsewhere },
                seen = {
                    last = it.key
                    resumes.value -= it.key
                    seen.value += it.key
                },
            )
        },
    )
}
