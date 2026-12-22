package io.github.zimbrel.qorvel.tv.movies

import android.content.Context
import android.view.Surface
import io.github.zimbrel.qorvel.core.classify.AdultDetector
import io.github.zimbrel.qorvel.core.db.MovieResume
import io.github.zimbrel.qorvel.core.sources.ReadCategory
import io.github.zimbrel.qorvel.core.sources.ReadMovie
import io.github.zimbrel.qorvel.tv.player.PlaybackEngine
import io.github.zimbrel.qorvel.tv.player.PlaybackItem
import io.github.zimbrel.qorvel.tv.ui.language.TrackLanguages
import kotlinx.coroutines.flow.Flow

/** What reading the catalogue of the source ended with. */
enum class MoviesLoad {
    /** The catalogue is there, read now or earlier in this session. */
    LOADED,

    /** The source has no movies at all: an M3U list, a portal. */
    UNSUPPORTED,

    /** The provider did not answer, or answered what cannot be read: the catalogue of before, if any, stays. */
    FAILED,
}

/** A line of the column of categories; [key] is null for the movies the provider put in none. */
data class MovieCategory(val key: String?, val name: String)

/**
 * What the screen of the movies asks of the app: all of it local but [load], which asks the provider, once for a session.
 *
 * @param load reads the catalogue, or tells that it was read already.
 * @param categories the categories to show, the provider's order, those it put no movie in left out.
 * @param inCategory the movies to show of one, by name.
 * @param search the movies whose name holds the text.
 * @param resumeOf where the profile in use stopped [ReadMovie], null if it did not or began it only.
 * @param player what plays one.
 */
class MoviesSource(
    val load: suspend () -> MoviesLoad,
    val categories: suspend () -> List<MovieCategory>,
    val inCategory: suspend (key: String?) -> List<ReadMovie>,
    val search: suspend (text: String) -> List<ReadMovie>,
    val resumeOf: suspend (movie: ReadMovie) -> MovieResume?,
    val player: MoviePlayerSource,
)

/**
 * What plays a movie.
 *
 * @param engine builds the one engine of the screen.
 * @param itemOf the item to play [ReadMovie] from [startMs]: the connection of the stream before is closed, and the address composed now.
 * @param keep tells where the movie stopped; [forget] that it does not hold any more.
 */
class MoviePlayerSource(
    val engine: (Context) -> PlaybackEngine<Surface>,
    val itemOf: suspend (movie: ReadMovie, startMs: Long) -> PlaybackItem,
    val keep: suspend (movie: ReadMovie, positionMs: Long, durationMs: Long?) -> Unit,
    val forget: suspend (movie: ReadMovie) -> Unit,
    val resumeOf: suspend (movie: ReadMovie) -> MovieResume?,
    val trackLanguages: Flow<TrackLanguages>,
)

/**
 * What a profile is shown of a catalogue. The provider gives no age of a movie that can be trusted, so a profile with an age cap, as a
 * child's, is shown none: [isRestricted] leaves the catalogue empty, and nothing of it is to play. Any other profile is shown no adult
 * category and no adult title until the adults are shown, as for the channels.
 */
class MovieShelf(private val isRestricted: Boolean, private val showsAdults: Boolean, private val detector: AdultDetector) {

    /** Whether nothing is shown of any catalogue: it is not even to be asked for. */
    val isNoneShown: Boolean get() = isRestricted

    /** The keys of the categories that are not shown. */
    fun hidden(all: List<ReadCategory>): Set<String> =
        if (isRestricted) all.mapTo(mutableSetOf()) { it.key } else if (showsAdults) emptySet() else all.filter { detector.isAdult(it.name) }.mapTo(mutableSetOf()) { it.key }

    fun categories(all: List<ReadCategory>, hasUncategorised: Boolean, uncategorisedName: String): List<MovieCategory> {
        if (isRestricted) return emptyList()
        val hidden = hidden(all)
        val shown = all.filter { it.key !in hidden }.map { MovieCategory(it.key, it.name) }
        return if (hasUncategorised) shown + MovieCategory(null, uncategorisedName) else shown
    }

    /** What of [all] is shown, those of the categories [hidden] and the adult titles left out. */
    fun movies(all: List<ReadMovie>, hidden: Set<String>): List<ReadMovie> =
        if (isRestricted) emptyList() else all.filter { it.categoryKey !in hidden && (showsAdults || !detector.isAdult(it.name)) }
}
