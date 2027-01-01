package io.github.zimbrel.qorvel.ui.movies

import io.github.zimbrel.qorvel.core.db.BegunMovie
import io.github.zimbrel.qorvel.core.db.KeptTitles
import io.github.zimbrel.qorvel.core.db.MoviePage
import io.github.zimbrel.qorvel.core.db.MovieResume
import io.github.zimbrel.qorvel.core.db.MovieWrite
import io.github.zimbrel.qorvel.core.db.MoviesHeld
import io.github.zimbrel.qorvel.core.db.TitleListStore
import io.github.zimbrel.qorvel.core.db.TitleLists
import io.github.zimbrel.qorvel.core.model.Channel
import io.github.zimbrel.qorvel.core.movies.ShownSort
import io.github.zimbrel.qorvel.core.movies.TitleOrder
import io.github.zimbrel.qorvel.core.movies.TitleSort
import io.github.zimbrel.qorvel.core.movies.TitleSortStore
import io.github.zimbrel.qorvel.core.movies.TitleSorting
import io.github.zimbrel.qorvel.core.net.NetException
import io.github.zimbrel.qorvel.core.overlay.CategoryArrangement
import io.github.zimbrel.qorvel.core.overlay.ProfileOverlay
import io.github.zimbrel.qorvel.core.overlay.Title
import io.github.zimbrel.qorvel.core.overlay.TitleKind
import io.github.zimbrel.qorvel.core.resume.HeardElsewhere
import io.github.zimbrel.qorvel.core.search.MovieNames
import io.github.zimbrel.qorvel.core.search.SearchQuery
import io.github.zimbrel.qorvel.core.sources.MovieDetails
import io.github.zimbrel.qorvel.core.sources.MovieEntry
import io.github.zimbrel.qorvel.core.sources.ReadCategory
import io.github.zimbrel.qorvel.tv.movies.CategoryOrganizer
import io.github.zimbrel.qorvel.tv.movies.ListedTitle
import io.github.zimbrel.qorvel.tv.movies.MadePlaylist
import io.github.zimbrel.qorvel.tv.movies.OwnLine
import io.github.zimbrel.qorvel.tv.movies.OwnList
import io.github.zimbrel.qorvel.tv.movies.OwnLists
import io.github.zimbrel.qorvel.tv.movies.TitleListWriter
import io.github.zimbrel.qorvel.tv.movies.categoryOrganizer
import io.github.zimbrel.qorvel.tv.movies.ownLists
import io.github.zimbrel.qorvel.tv.movies.shown
import io.github.zimbrel.qorvel.tv.organize.GestureEnd
import io.github.zimbrel.qorvel.tv.player.PlaybackItem
import io.github.zimbrel.qorvel.tv.player.StreamGate
import io.github.zimbrel.qorvel.tv.player.playbackHeaders
import io.github.zimbrel.qorvel.tv.sources.SourcePlayback
import io.github.zimbrel.qorvel.ui.OnceClosed
import io.github.zimbrel.qorvel.ui.Viewer
import io.github.zimbrel.qorvel.ui.orElse
import kotlin.coroutines.CoroutineContext
import kotlin.time.Clock
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.retryWhen
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Where the titles of the sources are kept, movies or series, a series being given as a movie. */
internal interface TitleStore {
    suspend fun held(sourceId: String): MoviesHeld
    suspend fun categories(sourceId: String): List<ReadCategory>
    suspend fun inCategory(sourceId: String, key: String?, limit: Int?, sort: TitleSort, isShown: (MovieEntry) -> Boolean): MoviePage

    /** What those of [sourceId] can be sorted by beside what they always can, now, then each time it changes. */
    suspend fun sortable(sourceId: String): Flow<Set<TitleOrder>>
    suspend fun names(sourceId: String): MovieNames
    suspend fun find(sourceId: String, names: MovieNames, query: SearchQuery, count: Int, isShown: (MovieEntry) -> Boolean): List<MovieEntry>
    suspend fun title(sourceId: String, key: String): MovieEntry?

    /** Those [profileId] began, the last one first, then each time that changes. */
    suspend fun begun(profileId: String, sourceId: String): Flow<List<BegunMovie>>

    /** Those [profileId] made favourites or put in its lists, as [sourceId] has them, then each time these or its catalogue change. */
    suspend fun kept(profileId: String, sourceId: String): Flow<TitleLists<MovieEntry>>

    /** The same as all the sources have them, in the one order that [profileId] gave them, read at once. */
    suspend fun keptOfAll(profileId: String): Flow<TitleLists<MovieTitle>>
}

/**
 * What the app gives the titles.
 *
 * @param sources the identifiers and the names of the sources kept, now and each time they change.
 * @param streamsFrom told the address of what is about to play.
 * @param beforePlaying waits for what must not be open beside a stream.
 * @param viewer who watches, null while nobody does.
 * @param hasSource whether a source is still there.
 * @param lists where the favourites and the lists of titles of the profiles are kept.
 * @param arrange runs what it is given on how a profile organises what it is shown, after the gestures before it, and to its end though the screen that asked goes.
 * @param reading held while a catalogue is read, of the movies or of the series: a provider sends one at a time.
 * @param heard what the other devices of the household may be playing.
 * @param untilHeard as [MoviePlayerSource.untilHeard], and [awaitingNews] as it is there.
 */
internal class TitleParts(
    val scope: CoroutineScope,
    val ioContext: CoroutineContext,
    val clock: Clock,
    val priority: OnceClosed,
    val inFront: StateFlow<Boolean>,
    val warn: (String) -> Unit,
    val sources: () -> Flow<List<Pair<String, String>>>,
    val playbackOf: suspend (sourceId: String) -> SourcePlayback,
    private val streamsFrom: (address: String) -> Unit,
    private val beforePlaying: suspend () -> Unit,
    val viewer: StateFlow<Viewer?>,
    val hasSource: suspend (sourceId: String) -> Boolean,
    val lists: suspend () -> TitleListStore,
    val arrange: suspend (profileId: String, write: suspend ProfileOverlay.() -> GestureEnd) -> GestureEnd,
    val reading: Mutex = Mutex(),
    val heard: HeardElsewhere = HeardElsewhere(clock),
    val untilHeard: (suspend () -> Unit)? = null,
    val awaitingNews: suspend () -> Unit = {},
) {
    /** What plays from [startMs] at the address [open] composes, once nothing else is open. */
    suspend fun item(startMs: Long, open: suspend () -> Channel): PlaybackItem {
        // Said before the address is asked for: no refresh starts any more, and no stream is open beside this one.
        priority.plays.first { it }
        beforePlaying()
        val played = open()
        streamsFrom(played.streamUrl)
        return PlaybackItem(played.streamUrl, playbackHeaders(played.attributes), isRecording = true, startMs = startMs, isMovable = true)
    }
}

/**
 * The titles of all the sources that have some, movies or series, as each viewer is shown them. Their catalogues are read from their providers
 * one at a time, once a day at most, while they are watched and nothing plays: see [MovieCatalogues]. All the rest comes from [store].
 *
 * @param what names them in the journal.
 * @param arrangements how a profile has the categories of a source now, then each time that changes.
 * @param sorts where the sort of each profile is kept, for the titles of [kind].
 * @param hasTitles whether a source is of a kind that has some, known without a request.
 * @param load reads the catalogue of a source from its provider.
 */
@OptIn(ExperimentalCoroutinesApi::class)
internal class TitleCatalogue(
    private val what: String,
    private val kind: TitleKind,
    private val parts: TitleParts,
    private val store: TitleStore,
    private val arrangements: (profileId: String, sourceId: String) -> Flow<CategoryArrangement>,
    private val sorts: suspend () -> TitleSortStore,
    private val hasTitles: (SourcePlayback) -> Boolean,
    private val load: suspend (SourcePlayback, onStored: () -> Unit) -> MovieWrite?,
) {
    private val warn = parts.warn
    private val ioContext = parts.ioContext
    private val catalogues = MovieCatalogues(parts.scope, store::held, parts.priority, parts.inFront, parts.clock, { warn("$what failed: ${it::class.simpleName}") }, parts.reading)

    /** What [ask] gives of a provider, beside no other request for a catalogue. Beside a stream that stays open nothing is sent, and it fails with [notSent]. */
    suspend fun <T : Any> aside(notSent: () -> NetException, ask: suspend () -> T): T = try {
        catalogues.aside(ask)
    } catch (_: StreamGate.StillOpenException) {
        throw notSent()
    }

    /** Those that have titles, known without a request. */
    private fun withTitles(): Flow<List<Pair<String, String>>> =
        flow { emitAll(parts.sources()) }.map { all -> all.filter { (id, _) -> orElse(warn, "a source", false) { hasTitles(parts.playbackOf(id)) } } }.distinctUntilChanged()

    /** The titles as [viewer] is shown them, for as long as it is the one who watches. */
    fun shownTo(
        viewer: Viewer, leaveBegun: (suspend (MovieTitle) -> TakeBack?)? = null, missed: (MovieTitle) -> Flow<MovieResume?> = { flowOf(null) }, detailsOf: suspend (MovieTitle) -> MovieDetails?,
    ): MoviesSource {
        val shelf = MovieShelf.of(viewer)
        val profile = viewer.profile.id
        if (shelf.isNoneShown) {
            return MoviesSource(flowOf(MoviesShown(emptyList(), MoviesNotice.EMPTY)), { _, _, _ -> emptyList() }, flowOf(emptyList()), { null }, { { _, _ -> null } }, flowOf(emptySet()))
        }
        return MoviesSource(
            shown = withTitles().flatMapLatest { all -> shown(all, shelf, profile) }.flowOn(ioContext),
            inCategory = { category, first, sort ->
                orElse(warn, what, emptyList()) { withContext(ioContext) { inCategory(shelf, category, first, sort ?: TitleSort.BY_NAME) } }
            },
            begun = withTitles().flatMapLatest { all -> begun(all.map { it.first }, shelf, profile) }.flowOn(ioContext),
            detailsOf = detailsOf,
            finder = { Finder(shelf, profile)::find },
            sources = flow { emitAll(parts.sources()) }.map { all -> all.mapTo(mutableSetOf()) { it.first } }.distinctUntilChanged().flowOn(ioContext),
            leaveBegun = leaveBegun,
            sorting = TitleSorting(
                shown = sortOf(profile).triedAgain("sort of $what", ShownSort.of(null, emptySet())).flowOn(ioContext),
                choose = { sort -> orElse(warn, "sort of $what", false) { withContext(ioContext) { sorts().save(profile, kind, sort) }; true } },
            ),
            missed = missed,
            names = withTitles().map { all -> if (all.size > 1) all.toMap() else emptyMap() }.flowOn(ioContext),
            lists = ownTitles(viewer),
            organizerOf = { sourceId -> organizerOf(viewer, sourceId) },
            hidesSome = { orElse(warn, "categories of $what", false) { withContext(ioContext) { withTitles().first().any { (id, _) -> organizerOf(viewer, id)?.hidesSome() == true } } } },
        )
    }

    /** How [profile] has the categories of [sourceId] now. */
    private suspend fun arrangement(profile: String, sourceId: String): CategoryArrangement = arrangements(profile, sourceId).first()

    /** The favourites and the playlists that [viewer] makes of the titles of [sourceId], with those of them it is shown; null for one that is shown none. */
    fun listsOf(viewer: Viewer, sourceId: String): OwnLists? {
        val profile = viewer.profile.id
        if (!showsMovies(viewer)) return null
        val all = whileShown(profile, listOf(OwnList(OwnLine.Favourites, name = "", titles = emptyList()))) { shelf ->
            store.kept(profile, sourceId).map { all ->
                val hidden = hiddenOf(shelf, profile, sourceId)
                all.shown { shelf.shows(it, hidden) }
            }
        }
        return ListsOfSource(profile, sourceId, all)
    }

    /** The same of all the sources at once, for as long as it is followed: whether [viewer] is shown any is looked at each time that it changes. */
    fun ownTitles(viewer: Viewer): OwnTitles = ListsOfAll(viewer.profile.id)

    /** What arranges the categories of [sourceId] for [viewer]; null for one that is shown none. */
    fun organizerOf(viewer: Viewer, sourceId: String): CategoryOrganizer? {
        val profile = viewer.profile.id
        return if (!showsMovies(viewer)) null else categoryOrganizer(
            kind, sourceId, arrangement = { arrangement(profile, sourceId) }, all = { store.categories(sourceId) },
            reading = { read -> orElse(warn, "categories of $what", false) { withContext(ioContext) { read() } } },
        ) { write -> arrangeOf(profile, sourceId, write = write) }
    }

    /** The one who watches, when it is the profile [profile] and is shown titles. */
    private fun inUse(profile: String, now: Viewer? = parts.viewer.value): Viewer? = now?.takeIf { it.profile.id == profile && showsMovies(it) }

    /** What [read] gives of the lists of [profile], and [none] as long as it is not [inUse], or as they cannot be read: it may be made a child's while they are followed. */
    private fun <T> whileShown(profile: String, none: T, read: suspend (MovieShelf) -> Flow<T>): Flow<T> =
        parts.viewer.map { inUse(profile, it) }.distinctUntilChangedBy { (it != null) to it?.adults }.flatMapLatest { viewer ->
            if (viewer == null) flowOf(none) else flow { emitAll(read(MovieShelf.of(viewer))) }.triedAgain("lists of $what", none).flowOn(ioContext)
        }

    private suspend fun hiddenOf(shelf: MovieShelf, profile: String, sourceId: String): Set<String> = shelf.hidden(store.categories(sourceId)) + arrangement(profile, sourceId).hidden

    /** Looked at as it is written, after all that was asked for before: a screen may have been left open. */
    private suspend fun arrange(profile: String, write: suspend ProfileOverlay.() -> GestureEnd): GestureEnd =
        parts.arrange(profile) { if (inUse(profile) == null) GestureEnd.Failed else write() }

    /**
     * As [arrange], for what is of [sourceId]: it fails if that one is gone, before it or meanwhile. Nothing is kept of what is written of it then, and [takeBack] takes back
     * the rest. That is looked at in its turn too: the screen that asked may be gone by then, and the gestures keep their order.
     */
    private suspend fun arrangeOf(profile: String, sourceId: String, takeBack: suspend ProfileOverlay.() -> Unit = {}, write: suspend ProfileOverlay.() -> GestureEnd): GestureEnd = arrange(profile) {
        suspend fun isThere() = orElse(warn, "a source", false) { parts.hasSource(sourceId) }
        if (!isThere()) return@arrange GestureEnd.Failed
        val end = write()
        if (end != GestureEnd.Done || isThere()) return@arrange end
        takeBack()
        GestureEnd.Failed
    }

    /** The lists of [profile], a gesture on a title of [sourceId] being as [arrangeOf] says; the others are of the playlists alone. */
    private inner class ListsOfSource(private val profile: String, private val sourceId: String, all: Flow<List<OwnList>>) :
        OwnLists by ownLists(kind, sourceId, all, { write -> arrangeOf(profile, sourceId, write = write) }) {
        private val whole = TitleListWriter(kind) { write -> arrange(profile) { titles.write() } }

        override suspend fun rename(playlist: OwnLine.Playlist, name: String) = whole.rename(playlist, name)
        override suspend fun delete(playlist: OwnLine.Playlist) = whole.delete(playlist)

        /** None is left, empty, of a source that goes meanwhile. */
        override suspend fun make(name: String, first: MovieEntry?): MadePlaylist {
            if (first == null) return whole.make(name, null)
            var line = OwnLine.Playlist("")
            val end = arrangeOf(profile, sourceId, takeBack = { titles.delete(line.id) }) {
                TitleListWriter(kind) { write -> titles.write() }.make(name, ListedTitle(Title(kind, sourceId, first.key), first.name)).also { line = it.line }.end
            }
            return MadePlaylist(line, end)
        }
    }

    /** What is done with a title is done by the lists of its source, and with a playlist as a whole, once. */
    private inner class ListsOfAll(private val profile: String) : OwnTitles {
        private val writer = TitleListWriter(kind) { write -> arrange(profile) { titles.write() } }

        override val all: Flow<List<OwnTitleList>?> = whileShown(profile, none = null) { shelf -> store.keptOfAll(profile).conflate().map { all -> shownOf(shelf, all) } }

        private suspend fun shownOf(shelf: MovieShelf, all: TitleLists<MovieTitle>): List<OwnTitleList> {
            val hidden = (all.favourites.titles + all.playlists.flatMap { it.titles.titles }).map { it.sourceId }.distinct().associateWith { hiddenOf(shelf, profile, it) }
            fun shown(line: OwnLine, name: String, kept: KeptTitles<MovieTitle>) =
                OwnTitleList(line, name, kept.titles.filter { shelf.shows(it.entry, hidden.getValue(it.sourceId)) }, kept.isAway)
            return listOf(shown(OwnLine.Favourites, name = "", all.favourites)) + all.playlists.map { shown(OwnLine.Playlist(it.id), it.name, it.titles) }
        }

        private fun listsWith(title: MovieTitle): OwnLists? = inUse(profile)?.let { listsOf(it, title.sourceId) }

        override suspend fun setFavourite(title: MovieTitle, isFavourite: Boolean) = listsWith(title)?.setFavourite(title.entry, isFavourite) ?: GestureEnd.Failed
        override suspend fun make(name: String, first: MovieTitle?) =
            if (first == null) writer.make(name, null) else listsWith(first)?.make(name, first.entry) ?: MadePlaylist(OwnLine.Playlist(""), GestureEnd.Failed)
        override suspend fun rename(playlist: OwnLine.Playlist, name: String) = writer.rename(playlist, name)
        override suspend fun delete(playlist: OwnLine.Playlist) = writer.delete(playlist)
        override suspend fun add(playlist: OwnLine.Playlist, title: MovieTitle) = listsWith(title)?.add(playlist, title.entry) ?: GestureEnd.Failed
        override suspend fun remove(playlist: OwnLine.Playlist, title: MovieTitle) = listsWith(title)?.remove(playlist, title.entry) ?: GestureEnd.Failed
        override suspend fun putBack(playlist: OwnLine.Playlist, title: MovieTitle) = listsWith(title)?.putBack(playlist, title.entry) ?: GestureEnd.Failed
    }

    /** One sort for all the sources: an order is offered as soon as one of them can be sorted by it. */
    private fun sortOf(profile: String): Flow<ShownSort> = withTitles().flatMapLatest { all ->
        val sortable = if (all.isEmpty()) flowOf(emptySet()) else combine(all.map { (id, _) -> store.sortable(id) }) { each -> each.fold(emptySet<TitleOrder>()) { some, more -> some + more } }
        combine(sorts().follow(profile, kind), sortable, ShownSort::of)
    }.distinctUntilChanged()

    /** What cannot be read, [what] in the journal, is read again: it is [onFailure] until then, or as it was already told to be. */
    private fun <T> Flow<T>.triedAgain(what: String, onFailure: T): Flow<T> = flow {
        var isKnown = false
        emitAll(
            this@triedAgain.onEach { isKnown = true }.retryWhen { failed, _ ->
                warn("$what failed: ${failed::class.simpleName}")
                if (!isKnown) emit(onFailure)
                delay(READ_RETRY)
                true
            },
        )
    }.distinctUntilChanged()

    private fun shown(all: List<Pair<String, String>>, shelf: MovieShelf, profile: String): Flow<MoviesShown> {
        if (all.isEmpty()) return flowOf(MoviesShown(emptyList(), MoviesNotice.UNSUPPORTED))
        val states = all.map { (id, _) -> catalogues.watch(id) { onStored -> load(parts.playbackOf(id), onStored) } }
        val arrangement = all.map { (id, _) -> flow<CategoryArrangement?> { emitAll(arrangements(profile, id)) }.triedAgain("categories of $what", null) }
        return combine(combine(states) { it.toList() }, combine(arrangement) { it.toList() }, ::Pair).conflate().map { (read, arranged) ->
            val categories = all.indices.flatMap { at ->
                val source = all[at]
                val state = read[at]
                // Without it, those the profile hid would show.
                val its = arranged[at]
                if (state.held is MoviesHeld.Nothing || its == null) emptyList()
                else orElse(warn, "categories of $what", emptyList()) {
                    categories(source.first, source.second.takeIf { all.size > 1 }, shelf, its)
                        // Their names come before the titles: while there is none in any of them, there is nothing to show.
                        .takeIf { named -> state.held is MoviesHeld.Whole || named.any { inCategory(shelf, it, first = 1).isNotEmpty() } }.orEmpty()
                }
            }
            val isUnread = all.indices.any { read[it].held !is MoviesHeld.Nothing && arranged[it] == null }
            MoviesShown(categories, noticeOf(read, isAnyShown = categories.isNotEmpty(), isUnread), read.sumOf { it.stored }, read.sumOf { it.replaced })
        }
    }

    private suspend fun categories(sourceId: String, source: String?, shelf: MovieShelf, arranged: CategoryArrangement): List<MovieCategory> {
        val all = store.categories(sourceId)
        val hidden = shelf.hidden(all) + arranged.hidden
        val named = arranged.sorted(all).filter { it.key !in hidden }.map { MovieCategory(sourceId, it.key, it.name, source) }
        val rest = MovieCategory(sourceId, key = null, name = null, source)
        return if (inCategory(shelf, rest, first = 1).isEmpty()) named else named + rest
    }

    /** The first ones may all be left out: the others are then read too. */
    private suspend fun inCategory(shelf: MovieShelf, category: MovieCategory, first: Int?, sort: TitleSort = TitleSort.BY_NAME): List<MovieTitle> {
        val hidden = shelf.hidden(store.categories(category.sourceId))
        suspend fun read(limit: Int?) = store.inCategory(category.sourceId, category.key, limit, sort) { shelf.shows(it, hidden) }
        val page = read(first).let { if (it.movies.isEmpty() && !it.isWhole) read(null) else it }
        return page.movies.let { if (first == null) it else it.take(first) }.map { MovieTitle(category.sourceId, it) }
    }

    /** Those of a category the viewer put away stay: it began them. */
    private fun begun(all: List<String>, shelf: MovieShelf, profile: String): Flow<List<BegunTitle>> {
        if (all.isEmpty()) return flowOf(emptyList())
        val each = all.map { id ->
            flow { emitAll(store.begun(profile, id)) }.map { begun ->
                if (begun.isEmpty()) return@map emptyList()
                val hidden = shelf.hidden(store.categories(id))
                begun.filter { shelf.shows(it.movie, hidden) }.map { BegunTitle(MovieTitle(id, it.movie), it.resume) }
            }
        }
        return combine(each) { lists -> lists.toList().flatten().sortedByDescending { it.resume.updatedAt } }
    }

    /** It keeps the names of the catalogues, made ready once for each state of them. */
    private inner class Finder(private val shelf: MovieShelf, private val profile: String) {
        private val reading = Mutex()
        private val kept = HashMap<String, Pair<MoviesHeld, MovieNames>>()

        suspend fun find(query: SearchQuery, count: Int): FoundMovies? = orElse(warn, "search of the $what", null) {
            withContext(ioContext) {
                val all = withTitles().first()
                if (all.isEmpty()) return@withContext null
                val found = all.map { (id, _) -> names(id)?.let { find(id, it, query, count) } }
                FoundMovies(found.filterNotNull().flatten().take(count), isRead = found.none { it == null })
            }
        }

        private suspend fun names(sourceId: String): MovieNames? = reading.withLock {
            val held = store.held(sourceId)
            if (held is MoviesHeld.Nothing) return null
            // One that is being read has more at each time.
            kept[sourceId]?.takeIf { held is MoviesHeld.Whole && it.first == held }?.second ?: store.names(sourceId).also { kept[sourceId] = held to it }
        }

        private suspend fun find(sourceId: String, names: MovieNames, query: SearchQuery, count: Int): List<MovieTitle> {
            val hidden = shelf.hidden(store.categories(sourceId)) + arrangement(profile, sourceId).hidden
            return store.find(sourceId, names, query, count) { shelf.shows(it, hidden) }.map { MovieTitle(sourceId, it) }
        }
    }

    /** Whether [title] may stay over the other apps: never one for adults, nor one that cannot be told. */
    suspend fun isOrdinary(sourceId: String, title: MovieEntry): Boolean = orElse(warn, "category of $what", false) {
        withContext(ioContext) { !adults.isAdult(title, store.categories(sourceId)) }
    }

    /** Whether the title [key] is in the catalogue of [sourceId], and is shown on [shelf]. */
    suspend fun isShown(shelf: MovieShelf, sourceId: String, key: String): Boolean = !shelf.isNoneShown && withContext(ioContext) {
        store.title(sourceId, key)?.let { shelf.shows(it, shelf.hidden(store.categories(sourceId))) } == true
    }

    private companion object {
        val adults by lazy { MovieShelf.telling() }
        val READ_RETRY = 1.minutes
    }
}

/** What the screen says of catalogues in the states [read], [isAnyShown] being whether they have something to show, and [isUnread] whether what the profile did with some of them is not known. */
internal fun noticeOf(read: List<CatalogueState>, isAnyShown: Boolean, isUnread: Boolean = false): MoviesNotice? {
    fun CatalogueState.isMissing() = held !is MoviesHeld.Whole
    val isReading = read.any { it.isReading && it.isMissing() }
    val isFailed = isUnread || read.any { it.end == MoviesLoad.FAILED && it.isMissing() }
    return when {
        isReading -> if (isAnyShown) MoviesNotice.COMING else MoviesNotice.LOADING
        isFailed -> if (isAnyShown) MoviesNotice.REST_FAILED else MoviesNotice.FAILED
        isAnyShown -> null
        read.all { it.end == MoviesLoad.UNSUPPORTED } -> MoviesNotice.UNSUPPORTED
        else -> MoviesNotice.EMPTY
    }
}
