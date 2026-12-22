package io.github.zimbrel.qorvel.tv.movies

import android.content.Context
import android.view.Surface
import io.github.zimbrel.qorvel.core.classify.AdultDetector
import io.github.zimbrel.qorvel.core.db.MoviePage
import io.github.zimbrel.qorvel.core.db.MovieResume
import io.github.zimbrel.qorvel.core.sources.MovieEntry
import io.github.zimbrel.qorvel.core.sources.ReadCategory
import io.github.zimbrel.qorvel.tv.player.PlaybackEngine
import io.github.zimbrel.qorvel.tv.player.PlaybackItem
import io.github.zimbrel.qorvel.tv.ui.language.TrackLanguages
import kotlinx.coroutines.flow.Flow

/** What reading the catalogue of the source ended with. */
enum class MoviesLoad {
    /** The catalogue is there, read now or not long ago. */
    LOADED,

    /** The source has no movies at all: an M3U list, a portal. */
    UNSUPPORTED,

    /** The provider did not answer, or answered what cannot be read: the catalogue of before, if any, stays. */
    FAILED,
}

/** A line of the column of categories; [key] is null for the movies the provider put in none. */
data class MovieCategory(val key: String?, val name: String)

/**
 * What the screen of the movies asks of the app: all of it local but [catalogue], which asks the provider when it is time to.
 *
 * @param catalogue what is known of the catalogue, read from its provider meanwhile if need be.
 * @param categories the categories to show, in the order of the provider.
 * @param inCategory the movies to show of one, by name: the first ones, those of a screen, then all of them unless only the first ones are wanted.
 * @param search the movies whose name holds the text.
 * @param resumeOf where the profile in use stopped [MovieEntry], null if it did not or began it only.
 * @param player what plays one.
 */
class MoviesSource(
    val catalogue: Flow<CatalogueState>,
    val categories: suspend () -> List<MovieCategory>,
    val inCategory: (key: String?, onlyFirst: Boolean) -> Flow<MoviePage>,
    val search: suspend (text: String) -> List<MovieEntry>,
    val resumeOf: suspend (movie: MovieEntry) -> MovieResume?,
    val player: MoviePlayerSource,
)

/**
 * What plays a movie.
 *
 * @param engine builds the one engine of the screen.
 * @param itemOf the item to play [MovieEntry] from [startMs]: the connection of the stream before is closed, and the address composed now.
 * @param keep tells where the movie stopped; [forget] that it does not hold any more.
 */
class MoviePlayerSource(
    val engine: (Context) -> PlaybackEngine<Surface>,
    val itemOf: suspend (movie: MovieEntry, startMs: Long) -> PlaybackItem,
    val keep: suspend (movie: MovieEntry, positionMs: Long, durationMs: Long?) -> Unit,
    val forget: suspend (movie: MovieEntry) -> Unit,
    val resumeOf: suspend (movie: MovieEntry) -> MovieResume?,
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

    /** Whether [movie] is shown: neither of a category [hidden] nor of an adult title. */
    fun shows(movie: MovieEntry, hidden: Set<String>): Boolean = !isRestricted && movie.categoryKey !in hidden && (showsAdults || !detector.isAdult(movie.name))
}
