package io.github.zimbrel.qorvel.tv.movies

import android.content.Context
import android.view.Surface
import io.github.zimbrel.qorvel.core.classify.AdultDetector
import io.github.zimbrel.qorvel.core.db.BegunMovie
import io.github.zimbrel.qorvel.core.db.MoviePage
import io.github.zimbrel.qorvel.core.db.MovieResume
import io.github.zimbrel.qorvel.core.movies.TitleSorting
import io.github.zimbrel.qorvel.core.sources.MovieDetails
import io.github.zimbrel.qorvel.core.sources.MovieEntry
import io.github.zimbrel.qorvel.core.sources.ReadCategory
import io.github.zimbrel.qorvel.tv.logo.Logo
import io.github.zimbrel.qorvel.tv.logo.LogoFailures
import io.github.zimbrel.qorvel.tv.logo.LogoLoader
import kotlin.time.Duration
import io.github.zimbrel.qorvel.tv.player.PlaybackEngine
import io.github.zimbrel.qorvel.tv.player.PlaybackItem
import io.github.zimbrel.qorvel.tv.ui.language.TrackLanguages
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf

/** What reading the catalogue of the source ended with. */
enum class MoviesLoad {
    /** The catalogue is there, read now or not long ago. */
    LOADED,

    /** The source has no movies at all: an M3U list, a portal. */
    UNSUPPORTED,

    /** The provider did not answer, or answered what cannot be read: the catalogue of before, if any, stays. */
    FAILED,
}

/**
 * A line of the column of categories; [key] is null for the movies the provider put in none.
 *
 * @param isBegun it is no category of the provider, but the movies the profile began.
 * @param own nor is it one, but what the profile made: its [key] is null too, without being that of the movies of no category.
 */
data class MovieCategory(val key: String?, val name: String, val isBegun: Boolean = false, val own: OwnLine? = null) {
    val isOfProvider: Boolean get() = !isBegun && own == null
}

/** The line of these titles in the column. */
internal val OwnList.category: MovieCategory get() = MovieCategory(key = null, name, own = line)

/**
 * The posters of the movies.
 *
 * @param loader those of the render level in use: to be asked for again when it changes.
 * @param addressOf where that of a movie is, decrypted now: for a movie that shows alone. Null when it has none.
 */
class MoviePosters(val loader: suspend () -> LogoLoader, val addressOf: suspend (movie: MovieEntry) -> Logo?) {
    /** How long a poster that could not be had waits, while it shows, before it is asked for once more: not before its server may be. */
    var retryAfter: Duration = LogoFailures.REST
}

/** Puts back what was taken away; false when it could not be written. */
typealias TakeBack = suspend () -> Boolean

/**
 * What browsing a catalogue asks of the app, that of the movies or that of the series: all of it local but [catalogue], which asks the
 * provider when it is time to, and [posters]. A series is a [MovieEntry] there, without a container: it is its episodes that play.
 */
interface TitlesSource {
    /** What is known of the catalogue, read from its provider meanwhile if need be. */
    val catalogue: Flow<CatalogueState>

    /** The categories to show, in the order of the provider. */
    val categories: suspend () -> List<MovieCategory>

    /** The titles to show of one, as [sorting] has them, by name without it: the first ones, those of a screen, then all of them unless only the first ones are wanted. */
    val inCategory: (key: String?, onlyFirst: Boolean) -> Flow<MoviePage>

    /** How the titles of the [categories] are sorted for the profile in use; null where nothing sorts them. */
    val sorting: TitleSorting?

    /** Those the profile in use began, of those it is shown, the last one first, then each time that changes. */
    val begun: Flow<List<BegunMovie>>

    /** Takes one out of [begun], until it plays again; null when it could not be written. */
    val leaveBegun: suspend (title: MovieEntry) -> TakeBack?

    /** Changes how the profile in use arranges the [categories]; null where they are not its own to arrange. */
    val organizer: CategoryOrganizer?

    /** The favourites and the playlists of the profile in use; null where it has none. */
    val lists: OwnLists?
    val posters: MoviePosters

    /** What is told of a title the remote rests on, from what is there already: null when nothing is. */
    val toldOf: suspend (title: MovieEntry) -> MovieDetails?

    /** The same asked of its provider, which may be left alone: null then, and where a catalogue tells all it will. */
    val askedOf: suspend (title: MovieEntry) -> MovieDetails?
}

/**
 * What the screen of the movies asks of the app.
 *
 * @param resumeOf where the profile in use stopped [MovieEntry], null if it did not or began it only.
 * @param resumes the same, then each time that changes: another device of the household may stop it meanwhile.
 * @param missed where another device stopped it, heard of too late to go on from there, then each time that changes.
 * @param detailsOf what the provider tells of one, asked for the page of it that is open and stopped with it; null when it tells nothing.
 * @param player what plays one.
 * @param isShown whether the profile in use is shown [MovieEntry] now: a movie that was kept for the screen to open on again, once the
 *   adult ones were locked, is not played when it is not.
 */
class MoviesSource(
    override val catalogue: Flow<CatalogueState>,
    override val categories: suspend () -> List<MovieCategory>,
    override val inCategory: (key: String?, onlyFirst: Boolean) -> Flow<MoviePage>,
    override val begun: Flow<List<BegunMovie>>,
    val resumeOf: suspend (movie: MovieEntry) -> MovieResume?,
    override val posters: MoviePosters,
    val detailsOf: suspend (movie: MovieEntry) -> MovieDetails?,
    val player: MoviePlayerSource,
    val isShown: suspend (movie: MovieEntry) -> Boolean = { true },
    override val leaveBegun: suspend (movie: MovieEntry) -> TakeBack? = { null },
    override val organizer: CategoryOrganizer? = null,
    override val lists: OwnLists? = null,
    override val toldOf: suspend (movie: MovieEntry) -> MovieDetails? = { null },
    override val askedOf: suspend (movie: MovieEntry) -> MovieDetails? = { null },
    val resumes: (movie: MovieEntry) -> Flow<MovieResume?> = { movie -> flow { emit(resumeOf(movie)) } },
    override val sorting: TitleSorting? = null,
    val missed: (movie: MovieEntry) -> Flow<MovieResume?> = { flowOf(null) },
) : TitlesSource

/**
 * What plays a movie.
 *
 * @param engine builds the one engine of the screen.
 * @param itemOf the item to play [MovieEntry] from [startMs]: the connection of the stream before is closed, and the address composed now.
 * @param announcedOf how long [MovieEntry] was said to be, in milliseconds, by what is known of it already: nothing is asked for it. Null when it is not known.
 * @param keep tells where the movie stopped; [seen] that it was seen to its end. One that is hardly begun is told nowhere: what is kept of it stays.
 * @param chosen is told that a movie was just chosen, as its screen opens and before anything of it is made ready: its wait is counted from there.
 * @param opening runs while a movie opens and its first picture is awaited, cancelled as soon as it is there or the movie cannot play.
 * @param whileFree runs what opens a movie and plays it whenever its source is not being refreshed, what stops it being called first.
 * @param elsewhere what another device of the household told of [MovieEntry] so lately that it may still be playing it; null when none did, or none since the viewer [answered].
 * @param answered is told that the viewer plays it here all the same.
 * @param endedAt when [MovieEntry] was last seen to its end, on any device; null when it never was, or when nobody tells.
 * @param opened is told that the viewer has it play here, once it is known from where: what another device tells of an earlier time is then told of apart.
 * With it goes where another device stopped it, when that was heard of after the viewer had asked for its start.
 * @param awaitingNews runs while a movie has nothing open and waits for what the others tell, or for what the viewer answers to it; cancelled after.
 * @param untilHeard waits a moment for what the other devices did last; null when nothing of theirs comes here.
 */
class MoviePlayerSource(
    val engine: (Context) -> PlaybackEngine<Surface>,
    val itemOf: suspend (movie: MovieEntry, startMs: Long) -> PlaybackItem,
    val keep: suspend (movie: MovieEntry, positionMs: Long, durationMs: Long?) -> Unit,
    val seen: suspend (movie: MovieEntry) -> Unit,
    val resumeOf: suspend (movie: MovieEntry) -> MovieResume?,
    val trackLanguages: Flow<TrackLanguages>,
    val announcedOf: suspend (movie: MovieEntry) -> Long? = { null },
    val whileFree: suspend (stop: () -> Unit, play: suspend () -> Unit) -> Unit = { _, play -> play() },
    val chosen: () -> Unit = {},
    val opening: suspend () -> Unit = {},
    val elsewhere: suspend (movie: MovieEntry) -> MovieResume? = { null },
    val answered: suspend (movie: MovieEntry) -> Unit = {},
    val untilHeard: (suspend () -> Unit)? = null,
    val endedAt: suspend (movie: MovieEntry) -> Long? = { null },
    val opened: suspend (movie: MovieEntry, late: MovieResume?) -> Unit = { _, _ -> },
    val awaitingNews: suspend () -> Unit = {},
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
