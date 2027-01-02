package io.github.zimbrel.qorvel.ui.series

import io.github.zimbrel.qorvel.core.db.MovieResume
import io.github.zimbrel.qorvel.core.overlay.HlcResult
import io.github.zimbrel.qorvel.core.overlay.OrderContainer
import io.github.zimbrel.qorvel.core.overlay.ProfileOverlay
import io.github.zimbrel.qorvel.core.overlay.ResumeTarget
import io.github.zimbrel.qorvel.core.overlay.SharedRecord
import io.github.zimbrel.qorvel.core.overlay.TitleCategory
import io.github.zimbrel.qorvel.core.overlay.TitleKind
import io.github.zimbrel.qorvel.core.profile.Pin
import io.github.zimbrel.qorvel.core.search.SearchQuery
import io.github.zimbrel.qorvel.core.series.SeriesEpisodes
import io.github.zimbrel.qorvel.core.sources.MovieEntry
import io.github.zimbrel.qorvel.tv.settings.SettingEnd
import io.github.zimbrel.qorvel.tv.sources.MovieUnavailable
import io.github.zimbrel.qorvel.tv.sources.SourceChange
import io.github.zimbrel.qorvel.ui.TestAppData
import io.github.zimbrel.qorvel.ui.Viewer
import io.github.zimbrel.qorvel.ui.movies.MoviePanel
import io.github.zimbrel.qorvel.ui.movies.MovieTitle
import io.github.zimbrel.qorvel.ui.movies.MoviesNotice
import io.github.zimbrel.qorvel.ui.movies.MoviesShown
import io.github.zimbrel.qorvel.ui.toldByAnotherDevice
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout

/** The series on the data of the apps, over a fictive panel. */
class SeriesDataTest {
    private val support = TestAppData()
    private val data get() = support.data
    private val panel = MoviePanel()

    @AfterTest
    fun stop() {
        support.close()
        panel.close()
    }

    private fun test(body: suspend CoroutineScope.() -> Unit) = runBlocking { withTimeout(60_000) { body() } }

    private suspend fun add(): String {
        val resolved = panel.source.resolve()
        return data.sources.await().add("Panel", resolved.addresses.single(), resolved.secrets)
    }

    private suspend fun viewer(): Viewer = data.viewers.id().let { checkNotNull(data.viewers.current.value) }

    private suspend fun series(): SeriesTitles = assertNotNull(data.seriesData.shownTo(viewer()))

    private suspend fun SeriesTitles.whole(): MoviesShown = titles.shown.first { it.notice != MoviesNotice.LOADING && it.notice != MoviesNotice.COMING }

    private suspend fun SeriesTitles.byCategory() = whole().categories.associate { it.name to titles.inCategory(it, null, null).map(MovieTitle::title) }

    private suspend fun SeriesTitles.one(title: String): MovieTitle = whole().categories.flatMap { titles.inCategory(it, null, null) }.first { it.title == title }

    private suspend fun SeriesTitles.read(series: MovieTitle, isAskedAgain: Boolean = false): SeriesEpisodes.Known = episodes(series, isAskedAgain).first { !it.isReading }

    private fun MovieTitle.episode(key: String) = MovieTitle(sourceId, MovieEntry(key, "", null, "mkv"), seriesKey = entry.key)

    private suspend fun arrange(gesture: suspend ProfileOverlay.() -> HlcResult) {
        val end = data.overlayEditor.await().profile(data.profileId()).gesture()
        assertTrue(end is HlcResult.Issued, "$end")
    }

    @Test
    fun theCatalogueIsReadOnceWhenItIsWatchedWithoutWhatIsForAdults() = test {
        add()
        data.movieData.shownTo(viewer()).shown.first { it.notice == null }
        assertEquals(emptyList(), panel.seriesAsked(), "nothing is asked before the series are opened")
        assertEquals(mapOf<String?, List<String>>("Police" to listOf("Alpha Harbour", "Beta Harbour"), "Drama" to listOf("Delta")), series().byCategory())
        series().whole()
        assertEquals(listOf("get_series_categories", "get_series"), panel.seriesAsked(), "and no episode of any")
    }

    @Test
    fun theAdultOnesAreShownWithThePinAloneAndNeverStayOverTheOtherApps() = test {
        add()
        val hidden = series().one("Delta").let { MovieTitle(it.sourceId, MovieEntry("3003", "Night Harbour", "32", "")) }
        assertFalse(data.isOrdinary(hidden.episode("4001")))
        assertTrue(data.isOrdinary(series().one("Delta").episode("4001")))
        assertFailsWith<MovieUnavailable> { data.playerOf(viewer(), hidden.episode("4001")).itemOf(hidden.episode("4001").entry, 0) }
        val pass = assertNotNull(data.viewers.createPin(checkNotNull(Pin.of("1234"))).await())
        data.viewers.showAdults(pass)
        assertEquals(setOf<String?>("Police", "XXX", "Drama"), series().byCategory().keys)
    }

    @Test
    fun aProfileWithAnAgeCapIsShownNoneAndPlaysNone() = test {
        add()
        val delta = series().one("Delta").episode("4001")
        assertTrue(data.viewers.source.cap(data.viewers.id(), 16, assertNotNull(data.viewers.createPin(checkNotNull(Pin.of("1234"))).await())).await())
        assertNull(data.seriesData.shownTo(viewer()))
        assertFailsWith<MovieUnavailable> { data.playerOf(viewer(), delta).itemOf(delta.entry, 0) }
    }

    @Test
    fun aCategoryThatIsHiddenIsNeitherListedNorSearchedAndOneThatIsMovedIsWhereItWasPut() = test {
        val id = add()
        assertEquals(listOf("Police", "Drama"), series().whole().categories.map { it.name })
        fun category(key: String) = TitleCategory(TitleKind.SERIES, id, key)
        arrange { place(OrderContainer.TitleCategories(TitleKind.SERIES), mapOf(category("33") to "A", category("31") to "B")) }
        assertEquals(listOf("Drama", "Police"), series().whole().categories.map { it.name })
        arrange { hide(mapOf(category("31") to "Police")) }
        assertEquals(listOf("Drama"), series().whole().categories.map { it.name })
        assertEquals(emptyList(), assertNotNull(series().titles.finder()(checkNotNull(SearchQuery.of("harbour")), 20)).movies)
    }

    @Test
    fun aSourceDeletedIsSaidGone() = test {
        val id = add()
        val titles = series().titles
        assertEquals(setOf(id), titles.sources.first())
        assertEquals(SettingEnd.DONE, data.sourceManager.changeSource(id, SourceChange.Delete, null).await())
        assertEquals(emptySet(), titles.sources.first { it.isEmpty() })
    }

    @Test
    fun theEpisodesAreAskedForTheSeriesThatOpensAndOnceADay() = test {
        add()
        val alpha = series().one("Alpha Harbour")
        assertEquals("From the catalogue.", series().summaryOf(alpha))
        val known = series().read(alpha)
        assertEquals(listOf("S1 E1", "S1 E2", "S2 E1"), known.episodes?.map { it.place })
        assertEquals("From the episodes.", series().summaryOf(alpha))
        repeat(3) { series().read(alpha) }
        assertEquals(1, panel.asked.count { it == "get_series_info" })
    }

    @Test
    fun afterAFailureOnlyTheViewerAsksAgainAndOnce() = test {
        add()
        val alpha = series().one("Alpha Harbour")
        panel.answers["get_series_info"] = null
        assertTrue(series().read(alpha).hasFailed)
        assertTrue(series().read(alpha).hasFailed)
        val asked = panel.asked.count { it == "get_series_info" }
        assertTrue(series().read(alpha, isAskedAgain = true).mustWait)
        val insisted = panel.asked.count { it == "get_series_info" }
        assertTrue(insisted > asked, "the viewer asked")
        assertTrue(series().read(alpha, isAskedAgain = true).mustWait)
        assertEquals(insisted, panel.asked.count { it == "get_series_info" })
    }

    @Test
    fun noEpisodeIsAskedForBesideWhatPlays() = test {
        add()
        val alpha = series().one("Alpha Harbour")
        val playing = launch(start = CoroutineStart.UNDISPATCHED) { data.whilePlaying() }
        val read = async { series().read(alpha) }
        delay(500)
        assertFalse("get_series_info" in panel.asked)
        playing.cancel()
        assertEquals(3, read.await().episodes?.size)
    }

    @Test
    fun whereAnEpisodeStopsIsKeptThenWhatFollowsItIsTheOneToWatch() = test {
        add()
        val alpha = series().one("Alpha Harbour")
        val delta = series().one("Delta")
        val episodes = checkNotNull(series().read(alpha).episodes)
        val first = alpha.episode("4001")
        val player = data.playerOf(viewer(), first)
        assertEquals("S1 E1", series().watched(alpha).first().next(episodes)?.place)
        player.keep(first.entry, 600_000, 2_880_000)
        delay(5)
        data.playerOf(viewer(), delta.episode("9")).keep(delta.episode("9").entry, 300_000, null)
        assertEquals(listOf("Delta", "Alpha Harbour"), series().titles.begun.first().map { it.movie.title })
        assertEquals(600_000L, player.resumeOf(first.entry)?.positionMs)
        assertEquals("S1 E1", series().watched(alpha).first().next(episodes)?.place)
        player.seen(first.entry)
        val after = series().watched(alpha).first { "4001" in it.marks.seen }
        assertEquals("S1 E2", after.next(episodes)?.place)
        assertEquals("Alpha Harbour", series().titles.begun.first().first().movie.title, "the series goes on, the one watched last first")
        assertEquals(2_880_000L, player.announcedOf(first.entry), "known without a request")
        assertNull(data.movieData.shownTo(viewer()).begun.first().firstOrNull(), "no movie was")
    }

    /** As on the TV: once this device is of a vault, the others are to know where it stopped an episode, which one it watched last and those it saw. */
    @Test
    fun whatIsWatchedOfASeriesIsNotedForTheOtherDevices() = test {
        add()
        val database = data.database.await()
        database.vaultQueries.insert(ByteArray(16) { 1 }, ByteArray(32) { 2 }, ByteArray(32) { 3 }, 0)
        val alpha = series().one("Alpha Harbour")
        // As its page does: an episode has a name once they were read.
        series().read(alpha)
        val first = alpha.episode("4001")
        val profile = viewer().profile.id
        val watched = SharedRecord.SeriesWatched(profile, first.sourceId, checkNotNull(first.seriesKey)).encode()
        val place = SharedRecord.Resume(profile, ResumeTarget.Episode(first.sourceId, checkNotNull(first.seriesKey), "4001")).encode()
        val seen = SharedRecord.EpisodesSeen(profile, first.sourceId, checkNotNull(first.seriesKey)).encode()
        fun noted() = database.outboxQueries.selectWaiting(0, 1000).executeAsList().mapTo(HashSet()) { it.record_id } intersect setOf(watched, place, seen)
        assertEquals(emptySet(), noted())
        data.playerOf(viewer(), first).keep(first.entry, 600_000, 2_880_000)
        assertEquals(setOf<String?>(watched, place), noted())
        fun named(field: String) = database.overlayFieldQueries.selectField("series_meta/${first.sourceId}/${first.seriesKey}", field).executeAsOneOrNull()?.value_text != null
        assertEquals(listOf(true, true, false), listOf("delivered_name", "episode/4001", "episode/4002").map(::named))
        data.playerOf(viewer(), first).seen(first.entry)
        assertTrue(seen in noted())
        val second = alpha.episode("4002")
        data.playerOf(viewer(), second).seen(second.entry)
        assertTrue(named("episode/4002"))
    }

    /** The question is of the series: the device may be at its next episode. */
    @Test
    fun aSeriesAnotherDeviceJustStoppedIsKnownByItsNameAndIsToBeAskedAbout() = test {
        add()
        val alpha = series().one("Alpha Harbour")
        val first = alpha.episode("4001")
        val player = data.playerOf(viewer(), first)
        player.keep(first.entry, 600_000, 2_880_000)
        val next = alpha.episode("4002").entry
        assertNull(player.elsewhere(next))
        val at = checkNotNull(player.resumeOf(first.entry)).updatedAt
        toldByAnotherDevice(data, SharedRecord.Resume(viewer().profile.id, ResumeTarget.Episode(alpha.sourceId, alpha.entry.key, "4001")), at, "Salon")
        assertEquals(listOf("Salon", "Salon"), listOf(series().watched(alpha).first().marks.resumes["4001"]?.stoppedOn, player.elsewhere(next)?.stoppedOn))
    }

    /** Whichever its episode, by the one that is opened next; only the end of that very one is of its place. */
    @Test
    fun whereAnotherDeviceLeftASeriesIsToldUntilItIsOpenedAgainOrThatEpisodeEnds() = test {
        add()
        val alpha = series().one("Alpha Harbour")
        val (first, next) = listOf("4001", "4002").map { alpha.episode(it).entry }
        val player = data.playerOf(viewer(), alpha.episode("4001"))
        val late = MovieResume(1_200_000, 2_880_000, 5, "Salon")
        suspend fun missed(of: MovieTitle = alpha) = series().missed(of).first()?.let { (it.record.target as ResumeTarget.Episode).key to it.resume }
        assertNull(missed())
        player.opened(first, late)
        assertEquals("4001" to late, missed())
        assertNull(missed(series().one("Beta Harbour")))
        player.opened(next, null)
        assertNull(missed(), "it was there to be chosen")
        player.opened(first, late)
        player.seen(next)
        assertEquals("4001" to late, missed())
        player.seen(first)
        assertNull(missed(), "it was seen to its end")
    }

    @Test
    fun eachProfileHasItsOwnPlaceInASeries() = test {
        add()
        val alpha = series().one("Alpha Harbour")
        val first = alpha.episode("4001")
        val id = viewer().profile.id
        assertTrue(data.viewers.source.create("Second", null, null).await().isMade)
        data.playerOf(viewer(), first).keep(first.entry, 600_000, 2_880_000)
        assertTrue(data.viewers.use(data.viewers.all.first { it.size == 2 }.first { it.id != id }.id).await())
        assertEquals(emptyList(), series().titles.begun.first())
        assertEquals(emptySet(), series().watched(alpha).first().marks.resumes.keys)
        assertNull(data.playerOf(viewer(), first).resumeOf(first.entry))
        data.playerOf(viewer(), first).seen(first.entry)
        assertTrue(data.viewers.use(id).await())
        assertEquals(600_000L, data.playerOf(viewer(), first).resumeOf(first.entry)?.positionMs)
        assertEquals(emptySet(), series().watched(alpha).first().marks.seen)
    }

    @Test
    fun aSeriesTakenOutOfThoseBegunIsPutBackAsItWas() = test {
        add()
        val alpha = series().one("Alpha Harbour")
        val first = alpha.episode("4001")
        data.playerOf(viewer(), first).keep(first.entry, 600_000, 2_880_000)
        val before = series().titles.begun.first()
        val putBack = assertNotNull(assertNotNull(series().titles.leaveBegun)(alpha))
        assertEquals(emptyList(), series().titles.begun.first())
        assertTrue(putBack())
        assertEquals(before, series().titles.begun.first())
        assertNull(assertNotNull(series().titles.leaveBegun)(series().one("Delta")), "nothing to take out")
    }

    @Test
    fun aRefreshTheViewerAsksForHasTheEpisodesReadAgain() = test {
        val id = add()
        val alpha = series().one("Alpha Harbour")
        series().read(alpha)
        data.sourceManager.refreshSource(id, null).await()
        series().read(series().one("Alpha Harbour"))
        assertEquals(2, panel.asked.count { it == "get_series_info" })
    }

    @Test
    fun theSeriesOfAnEpisodeIsFoundAgain() = test {
        add()
        val alpha = series().one("Alpha Harbour")
        assertEquals(alpha, series().seriesOf(alpha.episode("4001")))
        assertNull(series().seriesOf(alpha.copy(entry = alpha.entry.copy(key = "gone")).episode("4001")))
    }

    @Test
    fun theirImagesAreThoseOfTheCatalogueAndOfTheEpisodes() = test {
        add()
        val alpha = series().one("Alpha Harbour")
        series().read(alpha)
        assertEquals("http://pictures.invalid/s.jpg", series().posterOf(alpha))
        assertEquals("http://pictures.invalid/e.jpg", series().posterOf(alpha.episode("4001")))
        assertNull(series().posterOf(alpha.episode("4002")))
    }
}
