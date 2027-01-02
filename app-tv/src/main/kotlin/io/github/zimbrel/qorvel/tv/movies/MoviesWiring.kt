package io.github.zimbrel.qorvel.tv.movies

import io.github.zimbrel.qorvel.core.classify.AdultDetector
import io.github.zimbrel.qorvel.core.classify.ClassifyDictionaries
import io.github.zimbrel.qorvel.core.db.BegunMovie
import io.github.zimbrel.qorvel.core.db.MoviePage
import io.github.zimbrel.qorvel.core.db.MoviesHeld
import io.github.zimbrel.qorvel.core.db.TitleLists
import io.github.zimbrel.qorvel.core.model.Channel
import io.github.zimbrel.qorvel.core.movies.TitleSort
import io.github.zimbrel.qorvel.core.movies.TitleSorting
import io.github.zimbrel.qorvel.core.overlay.CategoryArrangement
import io.github.zimbrel.qorvel.core.overlay.ResumeTarget
import io.github.zimbrel.qorvel.core.overlay.SharedRecord
import io.github.zimbrel.qorvel.core.overlay.TitleKind
import io.github.zimbrel.qorvel.core.profile.ViewerProfile
import io.github.zimbrel.qorvel.core.search.MovieNames
import io.github.zimbrel.qorvel.core.search.SearchQuery
import io.github.zimbrel.qorvel.core.sources.MovieEntry
import io.github.zimbrel.qorvel.core.sources.ReadCategory
import io.github.zimbrel.qorvel.tv.AppGraph
import io.github.zimbrel.qorvel.tv.live.liveEngine
import io.github.zimbrel.qorvel.tv.logged
import io.github.zimbrel.qorvel.tv.player.KeptName
import io.github.zimbrel.qorvel.tv.player.PlaybackItem
import io.github.zimbrel.qorvel.tv.player.playbackHeaders
import io.github.zimbrel.qorvel.tv.sources.MovieUnavailable
import io.github.zimbrel.qorvel.tv.sources.SourceState
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

private val adultDetector by lazy { AdultDetector(ClassifyDictionaries.bundled.adult) }

/** Whether the profile is shown no movie: the provider gives no age to trust, and a profile with an age cap is shown what can be trusted only. */
internal fun ViewerProfile.isShownNoMovie(): Boolean = isChild || ratingCap != null

internal fun shelfOf(graph: AppGraph, profile: ViewerProfile) = MovieShelf(isRestricted = profile.isShownNoMovie(), showsAdults = graph.adults.value != null, detector = adultDetector)

/** The movies of the source being watched as the search looks through them. */
internal fun movieSearch(graph: AppGraph, watching: SourceState.Watching, profile: ViewerProfile): MovieSearch {
    val sourceId = watching.source.id
    return catalogueSearch(
        graph, profile, "movies", movieLists(graph, profile, sourceId, shelvedMovies(graph, profile, sourceId, uncategorisedName = "")), arrangement = { graph.categoryArrangement(profile.id, TitleKind.MOVIES, sourceId) },
        hasTitles = { watching.playbacks.hasMovies(sourceId) && !graph.movieCatalogues.isKnownEmpty(sourceId) },
        object : CatalogueSearch.Store {
            override suspend fun held() = graph.movies.await().held(sourceId)
            override suspend fun categories() = graph.movies.await().categories(sourceId)
            override suspend fun names() = graph.movies.await().names(sourceId)
            override suspend fun find(names: MovieNames, query: SearchQuery, count: Int, isShown: (MovieEntry) -> Boolean) = graph.movies.await().find(sourceId, names, query, count, isShown)
        },
    )
}

/** That of the titles in [store], named [what] in the journal, off the main thread; what cannot be read is as if there were none. [lists] are those of the profile there. */
internal fun catalogueSearch(
    graph: AppGraph, profile: ViewerProfile, what: String, lists: OwnLists?, arrangement: suspend () -> CategoryArrangement, hasTitles: suspend () -> Boolean, store: CatalogueSearch.Store,
): MovieSearch {
    val search = CatalogueSearch(store, hasTitles, arrangement, shelf = { shelfOf(graph, profile) })
    return object : MovieSearch {
        override val lists = lists
        override suspend fun isThere() = graph.readingTitles(what, false) { search.isThere() }
        override suspend fun prepare() = graph.readingTitles(what, Unit) { search.prepare() }
        override suspend fun find(query: SearchQuery, count: Int) = graph.readingTitles(what, null) { search.find(query, count) }
    }
}

/**
 * What [read] gives of a list: its first movies, then all of them, unless they are there already or [onlyFirst] are wanted. First movies that
 * are all left out say nothing of the others: they are not told.
 */
private fun pages(onlyFirst: Boolean, read: suspend (limit: Int?) -> MoviePage): Flow<MoviePage> = flow {
    val first = read(FIRST_MOVIES)
    if (first.isWhole || first.movies.isNotEmpty()) emit(first)
    if (!first.isWhole && (!onlyFirst || first.movies.isEmpty())) emit(read(null))
}

/** More than a screen shows, whatever the size of its texts. */
private const val FIRST_MOVIES = 60

/**
 * The titles that [store] keeps of one source, as [shelf] shows them, their categories as [arrangement] has them. A category the profile hid is
 * only left out of these: what it began there stays with what it began. [uncategorisedName] names the line of those that have no category;
 * [sorting] is how those of a category are sorted, by name for none.
 * Hundreds of names go through the detector: never on the main thread.
 */
internal class ShelvedTitles(
    private val shelf: MovieShelf,
    private val uncategorisedName: String,
    private val ioContext: CoroutineContext,
    private val arrangement: suspend () -> CategoryArrangement,
    private val store: Store,
    private val sorting: TitleSorting? = null,
) {

    /** Where the titles are kept, movies or series. */
    interface Store {
        suspend fun categories(): List<ReadCategory>
        suspend fun inCategory(key: String?, limit: Int?, sort: TitleSort, isShown: (MovieEntry) -> Boolean): MoviePage
    }

    suspend fun categories(): List<MovieCategory> = withContext(ioContext) {
        val uncategorised = pages(onlyFirst = false) { store.inCategory(null, it, TitleSort.BY_NAME) { title -> shelf.shows(title, emptySet()) } }
        val arranged = arrangement()
        val shown = arranged.sorted(store.categories()).filter { it.key !in arranged.hidden }
        shelf.categories(shown, hasUncategorised = uncategorised.firstOrNull { it.movies.isNotEmpty() } != null, uncategorisedName)
    }

    /** One sort for all that a call gives, whatever is chosen meanwhile. */
    fun inCategory(key: String?, onlyFirst: Boolean): Flow<MoviePage> = flow {
        val sort = sorting?.shown?.first()?.inUse
        emitAll(pages(onlyFirst) { limit -> shown { isShown -> store.inCategory(key, limit, sort ?: TitleSort.BY_NAME, isShown) } }.map { it.copy(sort = sort) })
    }

    /** Those of [began] that are shown, nothing being read when none is there to be. */
    fun begun(began: () -> Flow<List<BegunMovie>>): Flow<List<BegunMovie>> =
        if (shelf.isNoneShown) flowOf(emptyList()) else began().map { all -> if (all.isEmpty()) all else shown { isShown -> all.filter { isShown(it.movie) } } }

    /** Those of [kept] that are shown: unlike those begun, none of a category the profile hid. */
    fun own(kept: Flow<TitleLists<MovieEntry>>): Flow<List<OwnList>> = kept.map { all ->
        val hidden = arrangement().hidden
        shown { isShown -> all.shown { it.categoryKey !in hidden && isShown(it) } }
    }.distinctUntilChanged()

    suspend fun isShown(title: MovieEntry): Boolean = shown { isShown -> isShown(title) }

    private suspend fun <T> shown(read: suspend (isShown: (MovieEntry) -> Boolean) -> T): T = withContext(ioContext) {
        val hidden = shelf.hidden(store.categories())
        read { title -> shelf.shows(title, hidden) }
    }
}

/** In the place of a catalogue that is not even to be asked for. */
internal val noCatalogue = flowOf(CatalogueState(MoviesHeld.Nothing, MoviesLoad.LOADED))

/** The movies of [sourceId] as [profile] is shown them, sorted by [sorting]. */
private fun shelvedMovies(graph: AppGraph, profile: ViewerProfile, sourceId: String, uncategorisedName: String, sorting: TitleSorting? = null) =
    ShelvedTitles(shelfOf(graph, profile), uncategorisedName, graph.ioDispatcher, { graph.categoryArrangement(profile.id, TitleKind.MOVIES, sourceId) }, object : ShelvedTitles.Store {
        override suspend fun categories() = graph.movies.await().categories(sourceId)
        override suspend fun inCategory(key: String?, limit: Int?, sort: TitleSort, isShown: (MovieEntry) -> Boolean) = graph.movies.await().movies(sourceId, key, limit, sort, isShown)
    }, sorting)

/** Those of profile [profileId] among the titles of [kind] of [sourceId], [all] being read from them. */
internal fun ownLists(graph: AppGraph, profileId: String, kind: TitleKind, sourceId: String, all: Flow<List<OwnList>>): OwnLists = ownLists(kind, sourceId, all) { write -> graph.arrange(profileId, write) }

/** That of the categories of [kind] of [sourceId], [all] of them, for profile [profileId]. */
internal fun categoryOrganizer(graph: AppGraph, profileId: String, kind: TitleKind, sourceId: String, all: suspend () -> List<ReadCategory>): CategoryOrganizer = categoryOrganizer(
    kind, sourceId, arrangement = { graph.categoryArrangement(profileId, kind, sourceId) }, all, reading = { read -> graph.readingTitles("categories", false, read) },
) { write -> graph.arrange(profileId, write) }

/** The favourites and the playlists that [profile] made of [titles], null where it is shown no movie: the same beside the wall and from the search. */
private fun movieLists(graph: AppGraph, profile: ViewerProfile, sourceId: String, titles: ShelvedTitles): OwnLists? =
    if (profile.isShownNoMovie()) null else ownLists(graph, profile.id, TitleKind.MOVIES, sourceId, titles.own(graph.keptMovies(profile.id, sourceId)))

/**
 * What the screen of the movies reads of the app for the source being watched, as the profile [profile] sees it. [uncategorisedName] names the
 * line of the movies that have no category.
 */
internal fun moviesSource(graph: AppGraph, watching: SourceState.Watching, profile: ViewerProfile, uncategorisedName: String): MoviesSource {
    val sourceId = watching.source.id
    val shelf = shelfOf(graph, profile)
    val sorting = graph.titleSorting(profile.id, TitleKind.MOVIES) { graph.movies.await().sortable(sourceId) }
    val titles = shelvedMovies(graph, profile, sourceId, uncategorisedName, sorting)
    fun recordOf(movie: MovieEntry) = SharedRecord.Resume(profile.id, ResumeTarget.Movie(sourceId, movie.key))
    suspend fun stopped(movie: MovieEntry) = listOfNotNull(graph.movieResume(profile.id, sourceId, movie.key)).associateBy { recordOf(movie) }
    return MoviesSource(
        catalogue = if (shelf.isNoneShown) noCatalogue else graph.movieCatalogues.watch(sourceId) { watching.playbacks.loadMovies(sourceId, it) },
        categories = titles::categories,
        inCategory = titles::inCategory,
        sorting = if (shelf.isNoneShown) null else sorting,
        begun = titles.begun { graph.begunMovies(profile.id, sourceId) },
        organizer = if (shelf.isNoneShown) null else categoryOrganizer(graph, profile.id, TitleKind.MOVIES, sourceId) { graph.movies.await().categories(sourceId) },
        lists = movieLists(graph, profile, sourceId, titles),
        leaveBegun = { movie -> graph.leaveBegunMovie(profile.id, sourceId, movie.key) },
        resumeOf = { movie -> graph.movieResume(profile.id, sourceId, movie.key) },
        missed = { movie -> graph.heard.missed(recordOf(movie)).map { it?.resume } },
        resumes = { movie -> graph.movieResumes(profile.id, sourceId, movie.key) },
        isShown = { movie -> !shelf.isNoneShown && graph.movies.await().movie(sourceId, movie.key)?.let { titles.isShown(it) } == true },
        posters = MoviePosters(loader = graph::posters, addressOf = { movie -> if (shelf.isNoneShown) null else graph.poster(sourceId, movie.key) }),
        toldOf = { movie -> if (shelf.isNoneShown) null else watching.playbacks.toldOfMovie(sourceId, movie.key) },
        askedOf = { movie -> if (shelf.isNoneShown) null else graph.browsedMovieDetails(watching.playbacks, sourceId, movie.key) },
        detailsOf = { movie -> if (shelf.isNoneShown) null else graph.movieDetails(watching.playbacks, sourceId, movie.key) },
        player = MoviePlayerSource(
            engine = { context -> graph.liveEngine(context) },
            itemOf = { movie, startMs -> itemToPlay(graph, shelf, startMs, graph.movieKept(sourceId, movie.key)) { watching.playbacks.movie(sourceId, movie.key) } },
            keep = { movie, position, duration -> graph.keepMovieResume(profile.id, sourceId, movie.key, position, duration) },
            seen = { movie -> graph.keepMovieSeen(profile.id, sourceId, movie.key); graph.heard.ended(recordOf(movie)) },
            resumeOf = { movie -> graph.movieResume(profile.id, sourceId, movie.key) },
            trackLanguages = graph.trackLanguagesInUse,
            announcedOf = { movie -> watching.playbacks.toldOfMovie(sourceId, movie.key)?.duration?.inWholeMilliseconds },
            whileFree = { stop, play -> graph.aside.whileFree(sourceId, stop, play) },
            chosen = graph.filmOpenings::chosen,
            opening = graph.priority::opening,
            elsewhere = { movie -> graph.heard.playing(stopped(movie)) },
            answered = { movie -> graph.heard.answer(stopped(movie)) },
            untilHeard = graph.untilHeard,
            endedAt = { movie -> graph.movieSeenAt(profile.id, sourceId, movie.key) },
            opened = { movie, late -> graph.heard.opened(recordOf(movie), stopped(movie), late) },
            awaitingNews = graph.priority::awaitingNews,
        ),
    )
}

/** What plays the movie or the episode [open] gives the address of, from [startMs], kept as [keptAs]. Fails with [MovieUnavailable] where [shelf] shows none. */
internal suspend fun itemToPlay(graph: AppGraph, shelf: MovieShelf, startMs: Long, keptAs: KeptName, open: suspend () -> Channel): PlaybackItem {
    if (shelf.isNoneShown) throw MovieUnavailable()
    graph.clearPosters()
    // Before the address, and before the stream: the connection of the one before is closed and the refreshes have yielded.
    graph.beforePlaying()
    return logged {
        val channel = open()
        PlaybackItem(channel.streamUrl, playbackHeaders(channel.attributes), isRecording = true, startMs = startMs, isMovable = true, keptAs = keptAs)
    }
}
