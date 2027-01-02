package io.github.zimbrel.qorvel.ui.movies

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.graphics.Color
import io.github.zimbrel.qorvel.core.db.MovieResume
import io.github.zimbrel.qorvel.core.movies.ShownSort
import io.github.zimbrel.qorvel.core.movies.TitleOrder
import io.github.zimbrel.qorvel.core.movies.TitleSort
import io.github.zimbrel.qorvel.core.movies.TitleSorting
import io.github.zimbrel.qorvel.core.sources.MovieDetails
import io.github.zimbrel.qorvel.core.sources.MovieEntry
import io.github.zimbrel.qorvel.tv.movies.CategoryOrganizer
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf

/** A catalogue of movies that do not exist, which tells what the screens ask of it. */
internal class SampleMovies {
    val categories = listOf("Aventure", "Comédie", "Drame", "Policier", "Science-fiction", "Documentaire").mapIndexed { index, name -> MovieCategory("source", "$index", name) }
    private val titles = listOf(
        "Le Phare oublié", "Les Marées du nord", "Une très longue histoire de cartographes perdus dans la brume", "Trois hivers", "La Dernière Écluse",
        "Rue des Tilleuls", "Contretemps", "L’Horloger", "Sous la verrière", "Quai 12",
    )

    fun of(category: MovieCategory) = List(40) { MovieTitle(category.sourceId, MovieEntry("${category.key}-$it", titles[(it + category.key!!.toInt() * 3) % titles.size] + if (it < titles.size) "" else " ${it / titles.size + 1}", category.key, "mkv")) }

    val movie = of(categories[0]).first()
    val shown = MutableStateFlow(MoviesShown(categories))
    val begun = MutableStateFlow(listOf(BegunTitle(movie, MovieResume(2_580_000, 6_720_000, 2)), BegunTitle(of(categories[2])[4], MovieResume(600_000, 5_400_000, 1))))
    val sources = MutableStateFlow(setOf("source"))

    /** Where another device stopped [movie], heard of too late. */
    val missed = MutableStateFlow<MovieResume?>(null)
    var details: MovieDetails? = MovieDetails(
        "Au bout d’une île que les cartes ont cessé de nommer, un gardien reçoit chaque nuit le même appel. Quand la lampe s’éteint, il part chercher celui qui parle.", 112.minutes, 2019,
    )

    /** The movies whose details were asked for. */
    val detailed = CopyOnWriteArrayList<MovieTitle>()

    /** How they are sorted, null for nothing that sorts them: the last one of a category was added last, and came out first. */
    var sort: MutableStateFlow<ShownSort>? = null
    var canKeep = true

    /** The categories read, and by what they were sorted. */
    val read = CopyOnWriteArrayList<Triple<MovieCategory, Int?, TitleSort?>>()

    /** What a newer catalogue has of a category. */
    val now = ConcurrentHashMap<MovieCategory, List<MovieTitle>>()

    private fun sorted(category: MovieCategory, sort: TitleSort?): List<MovieTitle> {
        if (sort == null) return of(category)
        return when (sort.order) {
            TitleOrder.ADDED -> of(category).asReversed()
            TitleOrder.NAME -> of(category).sortedBy { it.title }.let { if (sort.isReversed) it.asReversed() else it }
            TitleOrder.YEAR -> if (sort.isReversed) of(category).asReversed() else of(category)
            TitleOrder.RATING, TitleOrder.PROVIDER -> of(category)
        }
    }

    /** What the viewer makes of them, null for a viewer who has no lists; what arranges the categories of a source, by its identifier; the names of the sources, where there are several. */
    var lists: OwnTitles? = null
    val organizers = ConcurrentHashMap<String, CategoryOrganizer>()
    val names = MutableStateFlow(emptyMap<String, String>())

    /** The last categories are of another source. */
    fun ofTwoSources() = apply {
        shown.value = MoviesShown(categories.mapIndexed { index, one -> if (index < 3) one.copy(source = "Hexa") else one.copy(sourceId = "other", source = "Ponant") })
        sources.value = setOf("source", "other")
        names.value = mapOf("source" to "Hexa", "other" to "Ponant")
    }

    fun source(shown: Flow<MoviesShown> = this.shown) = MoviesSource(
        shown, inCategory = { category, first, by -> read += Triple(category, first, by); (now[category] ?: sorted(category, by)).let { if (first == null) it else it.take(first) } }, begun,
        detailsOf = { detailed += it; details },
        finder = { { query, count -> FoundMovies(categories.flatMap(::of).filter { movie -> query.words.all { it in movie.title.lowercase() } }.take(count)) } },
        sources = sources,
        sorting = sort?.let { now -> TitleSorting(now) { chosen -> canKeep.also { if (it) now.value = now.value.copy(inUse = chosen) } } },
        missed = { if (it == movie) missed else flowOf(null) },
        names = names, lists = lists, organizerOf = { organizers[it] }, hidesSome = { organizers.values.any { it.hidesSome() } },
    )

    /** Nothing plays. */
    fun still(open: (MovieTitle, Long?) -> Unit = { _, _ -> }) = MoviePlaying(null, {}, open, {})

    fun playing(session: MovieSession, close: () -> Unit = {}, isAlone: Boolean = false) =
        MoviePlaying(session, { modifier -> Box(modifier.background(Color(0xFF31506E))) }, { _, _ -> }, close, isAlone)
}
