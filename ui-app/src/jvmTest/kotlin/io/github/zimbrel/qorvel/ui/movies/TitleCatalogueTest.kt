package io.github.zimbrel.qorvel.ui.movies

import io.github.zimbrel.qorvel.core.catchup.ReplaySlot
import io.github.zimbrel.qorvel.core.db.BegunMovie
import io.github.zimbrel.qorvel.core.db.DeviceSettingStore
import io.github.zimbrel.qorvel.core.db.MoviePage
import io.github.zimbrel.qorvel.core.db.MoviesHeld
import io.github.zimbrel.qorvel.core.movies.ShownSort
import io.github.zimbrel.qorvel.core.movies.TitleOrder
import io.github.zimbrel.qorvel.core.movies.TitleSort
import io.github.zimbrel.qorvel.core.movies.TitleSortStore
import io.github.zimbrel.qorvel.core.overlay.CategoryArrangement
import io.github.zimbrel.qorvel.core.overlay.TitleKind
import io.github.zimbrel.qorvel.core.search.MovieNames
import io.github.zimbrel.qorvel.core.search.SearchQuery
import io.github.zimbrel.qorvel.core.sources.MovieEntry
import io.github.zimbrel.qorvel.core.sources.ReadCategory
import io.github.zimbrel.qorvel.core.sources.ReadChannel
import io.github.zimbrel.qorvel.core.sources.SourceReader
import io.github.zimbrel.qorvel.core.sources.SourceSecrets
import io.github.zimbrel.qorvel.core.sources.StreamRef
import io.github.zimbrel.qorvel.tv.sources.SourcePlayback
import io.github.zimbrel.qorvel.tv.work.PlaybackPriority
import io.github.zimbrel.qorvel.ui.OnceClosed
import io.github.zimbrel.qorvel.ui.TestAppData
import kotlin.coroutines.ContinuationInterceptor
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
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

    private inner class Store : TitleStore {
        override suspend fun held(sourceId: String) = MoviesHeld.Whole(null)
        override suspend fun categories(sourceId: String) = emptyList<ReadCategory>()
        override suspend fun inCategory(sourceId: String, key: String?, limit: Int?, sort: TitleSort, isShown: (MovieEntry) -> Boolean) =
            MoviePage(listOf(MovieEntry("1", sort.order.name, key, "mkv")), isWhole = true)
        override suspend fun sortable(sourceId: String) = if (sortable.size > 1) sortable.removeFirst() else sortable.first()
        override suspend fun names(sourceId: String): MovieNames = error("not looked through")
        override suspend fun find(sourceId: String, names: MovieNames, query: SearchQuery, count: Int, isShown: (MovieEntry) -> Boolean) = emptyList<MovieEntry>()
        override suspend fun title(sourceId: String, key: String): MovieEntry? = null
        override suspend fun begun(profileId: String, sourceId: String): Flow<List<BegunMovie>> = emptyFlow()
    }

    private object NotRead : SourceReader {
        override suspend fun categories(secrets: SourceSecrets) = error("not read")
        override fun channels(secrets: SourceSecrets) = error("not read")
        override suspend fun replayUrl(channel: ReadChannel, slot: ReplaySlot, secrets: SourceSecrets) = null
        override suspend fun playbackUrl(stream: StreamRef, secrets: SourceSecrets) = error("not read")
    }

    @AfterTest
    fun stop() = support.close()

    private suspend fun TestScope.source(): MoviesSource {
        val data = support.data
        data.viewers.id()
        val id = data.sources.await().add("List", null, SourceSecrets.M3u("http://list.invalid/a.m3u"))
        val playback = SourcePlayback(id, Duration.ZERO, NotRead, SourceSecrets.M3u("http://list.invalid/a.m3u"), data.channels.await(), data.movies.await(), data.series.await())
        val settings = DeviceSettingStore(data.database.await(), Clock.System)
        val parts = TitleParts(
            backgroundScope, checkNotNull(coroutineContext[ContinuationInterceptor]), Clock.System, OnceClosed(PlaybackPriority()) {}, MutableStateFlow(true), warned::add,
            sources = { flowOf(listOf("source" to "Fictive")) }, playbackOf = { playback }, streamsFrom = {}, beforePlaying = {},
        )
        val catalogue = TitleCatalogue("movies", TitleKind.MOVIES, parts, Store(), { _, _ -> CategoryArrangement() }, { TitleSortStore(settings) }, { true }, { _, _ -> null })
        return catalogue.shownTo(checkNotNull(data.viewers.current.value)) { null }
    }

    private fun followed(vararg each: Flow<Set<TitleOrder>>) = sortable.addAll(each)

    private val broken = flow<Set<TitleOrder>> { error("cannot be read") }
    private val byDate = ShownSort.of(null, setOf(TitleOrder.ADDED))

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
