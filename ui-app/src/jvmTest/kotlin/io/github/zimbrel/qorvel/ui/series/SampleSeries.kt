package io.github.zimbrel.qorvel.ui.series

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.graphics.Color
import io.github.zimbrel.qorvel.core.db.MovieResume
import io.github.zimbrel.qorvel.core.movies.ShownSort
import io.github.zimbrel.qorvel.core.movies.TitleOrder
import io.github.zimbrel.qorvel.core.movies.TitleSorting
import io.github.zimbrel.qorvel.core.overlay.ResumeTarget
import io.github.zimbrel.qorvel.core.overlay.SharedRecord
import io.github.zimbrel.qorvel.core.resume.Missed
import io.github.zimbrel.qorvel.core.series.SeriesEpisodes
import io.github.zimbrel.qorvel.core.sources.EpisodeEntry
import io.github.zimbrel.qorvel.core.sources.MovieEntry
import io.github.zimbrel.qorvel.tv.movies.CategoryOrganizer
import io.github.zimbrel.qorvel.ui.movies.BegunTitle
import io.github.zimbrel.qorvel.ui.movies.EndedTitle
import io.github.zimbrel.qorvel.ui.movies.FoundMovies
import io.github.zimbrel.qorvel.ui.movies.MovieCategory
import io.github.zimbrel.qorvel.ui.movies.MoviePlaying
import io.github.zimbrel.qorvel.ui.movies.MovieSession
import io.github.zimbrel.qorvel.ui.movies.MovieTitle
import io.github.zimbrel.qorvel.ui.movies.MoviesShown
import io.github.zimbrel.qorvel.ui.movies.MoviesSource
import io.github.zimbrel.qorvel.ui.movies.OwnTitles
import io.github.zimbrel.qorvel.ui.movies.TakeBack
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf

/** A catalogue of series that do not exist, which tells what the screens ask of it. */
internal class SampleSeries {
    val categories = listOf("Drame", "Comédie", "Policier", "Jeunesse", "Documentaire").mapIndexed { index, name -> MovieCategory("source", "$index", name) }
    private val titles = listOf(
        "Les Gardiens du canal", "La Maison aux volets clos", "Brigade des brumes", "Une saison chez les derniers fabricants de cerfs-volants", "Marée basse",
        "Le Bureau des objets perdus", "Station Polaire", "Rue des Tilleuls", "Contrechamp", "Les Deux Rives",
    )

    fun of(category: MovieCategory) = List(30) { MovieTitle(category.sourceId, MovieEntry("${category.key}-$it", titles[(it + category.key!!.toInt() * 3) % titles.size] + if (it < titles.size) "" else " ${it / titles.size + 1}", category.key, "")) }

    val one = of(categories[0]).first()

    private val names = listOf("L’Écluse", "Deux lanternes", "Le Courrier du soir", "Ce que disait la rivière quand personne ne l’écoutait plus", "", "Hautes eaux", "Le Passeur", "Dernier convoi")
    val episodes = (1..3).flatMap { season -> List(8) { at -> EpisodeEntry("$season-${at + 1}", season, at + 1, names[(at + season - 1) % names.size], 48 * 60_000L, "mkv") } } +
        EpisodeEntry("0-1", 0, 1, "Le Making-of", 22 * 60_000L, "mkv")

    val shown = MutableStateFlow(MoviesShown(categories))
    val begun = MutableStateFlow(listOf(BegunTitle(one, MovieResume(1_122_000, 2_880_000, 2)), BegunTitle(of(categories[2])[6], MovieResume(0, null, 1))))
    val known = MutableStateFlow(SeriesEpisodes.Known(episodes, isReading = false))

    /** The first season seen, and the fourth episode of the second one stopped. */
    val watched = MutableStateFlow(WatchedSeries("2-4", EpisodeMarks(mapOf("2-4" to MovieResume(1_122_000, 2_880_000, 2)), episodes.filter { it.season == 1 }.map { it.key }.toSet() + setOf("2-1", "2-2", "2-3"))))
    var summary: String? = "Au bord d’un canal que plus aucune carte ne mentionne, une famille d’éclusiers tient le compte des bateaux qui passent. Chaque saison en amène un de trop, et avec lui une question que personne ne veut poser. Il faudra bien, pourtant, ouvrir la dernière porte."

    /** The series whose episodes were asked for, and whether that was insisted on. */
    val asked = CopyOnWriteArrayList<Pair<MovieTitle, Boolean>>()
    val sources = MutableStateFlow(setOf("source"))
    private val missed = MutableStateFlow<Missed?>(null)

    /** Another device stopped the episode [key] of [one], which is heard of too late. */
    fun misses(key: String, resume: MovieResume) {
        missed.value = Missed(SharedRecord.Resume("profile", ResumeTarget.Episode(one.sourceId, one.entry.key, key)), resume)
    }

    /** The titles whose picture was asked for. */
    val pictured = CopyOnWriteArrayList<MovieTitle>()
    /** How they are sorted, null for nothing that sorts them: the last one of a category was added last, the others are in their own order. */
    var sort: MutableStateFlow<ShownSort>? = null
    var leave: suspend (MovieTitle) -> TakeBack? = { null }

    /** What the viewer makes of them, null for a viewer who has no lists. */
    var lists: OwnTitles? = null

    /** What arranges their categories, null for a viewer who may not. */
    var organizer: CategoryOrganizer? = null

    fun source(shown: Flow<MoviesShown> = this.shown) = SeriesTitles(
        MoviesSource(
            shown, inCategory = { category, first, by -> of(category).let { if (by?.order == TitleOrder.ADDED) it.asReversed() else it }.let { if (first == null) it else it.take(first) } }, begun, detailsOf = { null },
            finder = { { query, count -> FoundMovies(categories.flatMap(::of).filter { series -> query.words.all { it in series.title.lowercase() } }.take(count)) } },
            sources = sources,
            leaveBegun = { leave(it) },
            sorting = sort?.let { now -> TitleSorting(now) { chosen -> now.value = now.value.copy(inUse = chosen); true } },
            lists = lists, organizerOf = { id -> organizer.takeIf { id == "source" } }, hidesSome = { organizer?.hidesSome() == true },
        ),
        episodes = { series, isAskedAgain -> asked += series to isAskedAgain; known },
        watched = { watched },
        summaryOf = { summary },
        posterOf = { title -> pictured += title; null },
        seriesOf = { episode -> categories.flatMap(::of).firstOrNull { it.entry.key == episode.seriesKey } },
        missed = { if (it == one) missed else flowOf(null) },
    )

    fun played(episode: EpisodeEntry) = MovieTitle(one.sourceId, MovieEntry(episode.key, episode.playedName(one.title, one.entry.name), null, episode.extension), seriesKey = one.entry.key)

    /** Nothing plays. */
    fun still(ended: EpisodeEntry? = null, positionMs: Long = 2_870_000, open: (MovieTitle, Long?) -> Unit = { _, _ -> }) =
        MoviePlaying(null, {}, open, {}, ended = ended?.let { EndedTitle(played(it), positionMs, 2_880_000, wasFullscreen = false) })

    fun playing(session: MovieSession, open: (MovieTitle, Long?) -> Unit = { _, _ -> }, close: () -> Unit = {}) = MoviePlaying(session, { modifier -> Box(modifier.background(Color(0xFF31506E))) }, open, close)
}
