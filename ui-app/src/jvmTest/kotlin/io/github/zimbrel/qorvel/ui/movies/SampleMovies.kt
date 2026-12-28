package io.github.zimbrel.qorvel.ui.movies

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.graphics.Color
import io.github.zimbrel.qorvel.core.db.MovieResume
import io.github.zimbrel.qorvel.core.sources.MovieDetails
import io.github.zimbrel.qorvel.core.sources.MovieEntry
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow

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
    var details: MovieDetails? = MovieDetails(
        "Au bout d’une île que les cartes ont cessé de nommer, un gardien reçoit chaque nuit le même appel. Quand la lampe s’éteint, il part chercher celui qui parle.", 112.minutes, 2019,
    )

    /** The movies whose details were asked for. */
    val detailed = CopyOnWriteArrayList<MovieTitle>()

    fun source(shown: Flow<MoviesShown> = this.shown) = MoviesSource(
        shown, inCategory = { category, first -> of(category).let { if (first == null) it else it.take(first) } }, begun,
        detailsOf = { detailed += it; details },
        finder = { { query, count -> FoundMovies(categories.flatMap(::of).filter { movie -> query.words.all { it in movie.title.lowercase() } }.take(count)) } },
        sources = sources,
    )

    /** Nothing plays. */
    fun still(open: (MovieTitle, Long) -> Unit = { _, _ -> }) = MoviePlaying(null, {}, open, {})

    fun playing(session: MovieSession, close: () -> Unit = {}, isAlone: Boolean = false) =
        MoviePlaying(session, { modifier -> Box(modifier.background(Color(0xFF31506E))) }, { _, _ -> }, close, isAlone)
}
