package io.github.zimbrel.qorvel.ui.movies

import io.github.zimbrel.qorvel.core.catchup.ReplaySlot
import io.github.zimbrel.qorvel.core.db.BegunMovie
import io.github.zimbrel.qorvel.core.db.DeviceSettingStore
import io.github.zimbrel.qorvel.core.db.MoviePage
import io.github.zimbrel.qorvel.core.db.MoviesHeld
import io.github.zimbrel.qorvel.core.db.TitleListStore
import io.github.zimbrel.qorvel.core.db.TitleLists
import io.github.zimbrel.qorvel.core.movies.ShownSort
import io.github.zimbrel.qorvel.core.movies.TitleOrder
import io.github.zimbrel.qorvel.core.movies.TitleSort
import io.github.zimbrel.qorvel.core.movies.TitleSortStore
import io.github.zimbrel.qorvel.core.overlay.CategoryArrangement
import io.github.zimbrel.qorvel.core.overlay.ProfileOverlay
import io.github.zimbrel.qorvel.core.overlay.TitleKind
import io.github.zimbrel.qorvel.core.search.MovieNames
import io.github.zimbrel.qorvel.core.search.SearchQuery
import io.github.zimbrel.qorvel.core.sources.MovieEntry
import io.github.zimbrel.qorvel.core.sources.ReadCategory
import io.github.zimbrel.qorvel.core.sources.ReadChannel
import io.github.zimbrel.qorvel.core.sources.SourceReader
import io.github.zimbrel.qorvel.core.sources.SourceSecrets
import io.github.zimbrel.qorvel.core.sources.StreamRef
import io.github.zimbrel.qorvel.tv.organize.GestureEnd
import io.github.zimbrel.qorvel.tv.sources.SourcePlayback
import io.github.zimbrel.qorvel.tv.work.PlaybackPriority
import io.github.zimbrel.qorvel.ui.OnceClosed
import io.github.zimbrel.qorvel.ui.TestAppData
import io.github.zimbrel.qorvel.ui.Viewer
import kotlin.coroutines.ContinuationInterceptor
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

/** How the titles are sorted while what tells it cannot be read. */
@OptIn(ExperimentalCoroutinesApi::class)
class TitleCatalogueTest {
    private val support = TestAppData()
    private val warned = mutableListOf<String>()

    /** What it gives each time it is followed; the last one goes on. */
    private val sortable = ArrayDeque<Flow<Set<TitleOrder>>>()

    /** How the profile has the categories, each time it is asked. */
    private var arranged: Flow<CategoryArrangement> = flowOf(CategoryArrangement())

    private inner class Store : TitleStore {
        override suspend fun held(sourceId: String) = MoviesHeld.Whole(null)
        override suspend fun categories(sourceId: String) = listOf(ReadCategory("1", "Action", 0), ReadCategory("2", "Drama", 1))
        override suspend fun inCategory(sourceId: String, key: String?, limit: Int?, sort: TitleSort, isShown: (MovieEntry) -> Boolean) =
            MoviePage(listOf(MovieEntry("1", sort.order.name, key, "mkv")), isWhole = true)
        override suspend fun sortable(sourceId: String) = if (sortable.size > 1) sortable.removeFirst() else sortable.first()
        override suspend fun names(sourceId: String): MovieNames = error("not looked through")
        override suspend fun find(sourceId: String, names: MovieNames, query: SearchQuery, count: Int, isShown: (MovieEntry) -> Boolean) = emptyList<MovieEntry>()
        override suspend fun title(sourceId: String, key: String): MovieEntry? = null
        override suspend fun begun(profileId: String, sourceId: String): Flow<List<BegunMovie>> = emptyFlow()
        override suspend fun kept(profileId: String, sourceId: String): Flow<TitleLists<MovieEntry>> = emptyFlow()
        override suspend fun keptOfAll(profileId: String): Flow<TitleLists<MovieTitle>> = emptyFlow()
    }

    private object NotRead : SourceReader {
        override suspend fun categories(secrets: SourceSecrets) = error("not read")
        override fun channels(secrets: SourceSecrets) = error("not read")
        override suspend fun replayUrl(channel: ReadChannel, slot: ReplaySlot, secrets: SourceSecrets) = null
        override suspend fun playbackUrl(stream: StreamRef, secrets: SourceSecrets) = error("not read")
    }

    @AfterTest
    fun stop() = support.close()

    /** Whether the source is there, each time it is asked. */
    private var hasSource: suspend () -> Boolean = { true }

    /** Who watches, for what is done with the lists. */
    private val viewer = MutableStateFlow<Viewer?>(null)

    /** Held while a gesture is written, and what was asked for. */
    private val organizing = Mutex()
    private val asked = mutableListOf<Deferred<GestureEnd>>()

    /** As the app does: one gesture after the other, each to its end whoever asked. */
    private suspend fun TestScope.arrange(profile: String, write: suspend ProfileOverlay.() -> GestureEnd): GestureEnd =
        backgroundScope.async(start = CoroutineStart.UNDISPATCHED) { organizing.withLock { support.data.overlayEditor.await().profile(profile).write() } }.also { asked += it }.await()

    private suspend fun TestScope.source(): MoviesSource {
        val data = support.data
        data.viewers.id()
        viewer.value = data.viewers.current.value
        val id = data.sources.await().add("List", null, SourceSecrets.M3u("http://list.invalid/a.m3u"))
        val playback = SourcePlayback(id, Duration.ZERO, NotRead, SourceSecrets.M3u("http://list.invalid/a.m3u"), data.channels.await(), data.movies.await(), data.series.await())
        val settings = DeviceSettingStore(data.database.await(), Clock.System)
        val parts = TitleParts(
            backgroundScope, checkNotNull(coroutineContext[ContinuationInterceptor]), Clock.System, OnceClosed(PlaybackPriority()) {}, MutableStateFlow(true), warned::add,
            sources = { flowOf(listOf("source" to "Fictive")) }, playbackOf = { playback }, streamsFrom = {}, beforePlaying = {},
            viewer = viewer, hasSource = { hasSource() }, lists = { error("not read") }, arrange = { profile, write -> arrange(profile, write) },
        )
        val catalogue = TitleCatalogue("movies", TitleKind.MOVIES, parts, Store(), { _, _ -> arranged }, { TitleSortStore(settings) }, { true }, { _, _ -> null })
        return catalogue.shownTo(checkNotNull(data.viewers.current.value)) { null }
    }

    private fun followed(vararg each: Flow<Set<TitleOrder>>) = sortable.addAll(each)

    private val broken = flow<Set<TitleOrder>> { error("cannot be read") }
    private val byDate = ShownSort.of(null, setOf(TitleOrder.ADDED))

    /** The one the profile hid is not there for a minute because that could not be read, and it goes as soon as it is hidden. */
    @Test
    fun theCategoriesAreThoseOfTheProfileOnceThatIsReadThenAsItChanges() = runTest {
        var attempts = 0
        val now = MutableStateFlow(CategoryArrangement(hidden = setOf("1")))
        arranged = flow { if (attempts++ == 0) error("cannot be read"); now.collect { emit(it) } }
        val source = source()
        val told = mutableListOf<MoviesShown>()
        backgroundScope.launch { source.shown.collect(told::add) }
        fun keys() = told.last().categories.map { it.key }
        runCurrent()
        assertEquals(emptyList(), keys())
        assertEquals(MoviesNotice.FAILED, told.last().notice, "not that there is none")
        advanceTimeBy(1.minutes)
        runCurrent()
        assertEquals(listOf("2", null), keys())
        assertEquals(null, told.last().notice)
        now.value = CategoryArrangement(hidden = setOf("2"))
        runCurrent()
        assertEquals(listOf("1", null), keys())
    }

    private val movie = MovieTitle("source", MovieEntry("1", "Alpha Road", "1", "mkv"))

    private suspend fun kept() = TitleListStore(support.data.database.await(), Dispatchers.IO).let { store ->
        // Without a catalogue none of them is there: a list that has some is then away.
        store.moviesOfAll(checkNotNull(viewer.value).profile.id).first()
    }

    /** The source is looked for in the database meanwhile, and what is asked next waits for its turn. */
    @Test
    fun aGestureGoesToItsEndThoughItsScreenClosesAndBeforeThoseAskedAfterIt() = runTest {
        val own = checkNotNull(source().lists)
        val line = own.make("Evening", null).line
        val answer = CompletableDeferred<Boolean>()
        hasSource = { answer.await() }
        val screen = launch(start = CoroutineStart.UNDISPATCHED) { own.setFavourite(movie, isFavourite = true) }
        val other = launch(start = CoroutineStart.UNDISPATCHED) { own.add(line, movie) }
        val last = launch(start = CoroutineStart.UNDISPATCHED) { own.delete(line) }
        listOf(screen, other, last).forEach { it.cancel() }
        answer.complete(true)
        assertEquals(List(4) { GestureEnd.Done }, asked.awaitAll(), "the list was there to be added to")
        assertTrue(kept().favourites.isAway)
        assertEquals(emptyList(), kept().playlists)
    }

    @Test
    fun noEmptyPlaylistIsLeftOfASourceThatGoesAsItIsMade() = runTest {
        val own = checkNotNull(source().lists)
        val answers = ArrayDeque(listOf(true, false))
        hasSource = { answers.removeFirst() }
        assertEquals(GestureEnd.Failed, own.make("Evening", movie).end)
        assertEquals(emptyList(), answers.toList())
        assertEquals(emptyList(), kept().playlists)
    }

    /** It was asked for before, and its turn comes after. */
    @Test
    fun aGestureThatWaitsIsNotWrittenOnceTheProfileIsAChilds() = runTest {
        val own = checkNotNull(source().lists)
        organizing.lock()
        val ends = listOf(async(start = CoroutineStart.UNDISPATCHED) { own.setFavourite(movie, isFavourite = true) }, async(start = CoroutineStart.UNDISPATCHED) { own.make("Evening", null).end })
        viewer.update { it?.copy(profile = it.profile.copy(isChild = true)) }
        organizing.unlock()
        assertEquals(List(2) { GestureEnd.Failed }, ends.awaitAll())
        assertFalse(kept().favourites.isAway)
        assertEquals(emptyList(), kept().playlists)
    }

    private fun TestScope.told(source: MoviesSource) = mutableListOf<ShownSort>().also { told ->
        backgroundScope.launch { checkNotNull(source.sorting).shown.collect(told::add) }
        runCurrent()
    }

    @Test
    fun aSortThatCannotBeReadIsByNameUntilItCan() = runTest {
        followed(broken, flowOf(setOf(TitleOrder.ADDED)))
        val told = told(source())
        assertEquals(listOf(ShownSort.of(null, emptySet())), told)
        advanceTimeBy(1.minutes)
        runCurrent()
        assertEquals(listOf(ShownSort.of(null, emptySet()), byDate), told)
    }

    /** Nothing is sorted anew because a read failed. */
    @Test
    fun aSortThatIsKnownStaysWhileItCannotBeRead() = runTest {
        followed(flow { emit(setOf(TitleOrder.ADDED)); delay(1); error("cut") }, flow { emit(setOf(TitleOrder.ADDED, TitleOrder.YEAR)); awaitCancellation() })
        val told = told(source())
        assertEquals(listOf(byDate), told)
        advanceTimeBy(2.minutes)
        runCurrent()
        assertEquals(listOf(byDate, ShownSort.of(null, setOf(TitleOrder.ADDED, TitleOrder.YEAR))), told)
    }

    /** By the sort the screen shows, without looking for it again for each category. */
    @Test
    fun aCategoryIsReadByTheSortItIsAskedForWhateverBecomesOfTheOneKept() = runTest {
        followed(broken)
        val source = source()
        val category = MovieCategory("source", "1", "Action")
        assertEquals(listOf("YEAR"), source.inCategory(category, null, TitleSort(TitleOrder.YEAR)).map { it.title })
        assertEquals(listOf("NAME"), source.inCategory(category, null, null).map { it.title })
        assertEquals(emptyList(), warned)
    }
}
