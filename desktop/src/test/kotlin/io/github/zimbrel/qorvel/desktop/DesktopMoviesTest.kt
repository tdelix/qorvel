package io.github.zimbrel.qorvel.desktop

import androidx.compose.ui.input.key.Key
import io.github.zimbrel.qorvel.core.overlay.DEVICE_NAME
import io.github.zimbrel.qorvel.core.overlay.ResumeTarget
import io.github.zimbrel.qorvel.core.overlay.STOPPED_AT
import io.github.zimbrel.qorvel.core.overlay.SharedRecord
import io.github.zimbrel.qorvel.tv.player.FakePlaybackEngine
import io.github.zimbrel.qorvel.tv.player.PictureOutput
import io.github.zimbrel.qorvel.tv.player.PlaybackEngine
import io.github.zimbrel.qorvel.tv.player.PlaybackState
import io.github.zimbrel.qorvel.tv.sources.SourceChange
import io.github.zimbrel.qorvel.ui.AppData
import io.github.zimbrel.qorvel.ui.MissingPlayer
import io.github.zimbrel.qorvel.ui.movies.MovieScreenState
import java.sql.DriverManager
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout

/** The movies in the window of the PC, over simulated engines and a fictive panel. */
class DesktopMoviesTest {
    private val provider = MovieProvider()
    private val engines = CopyOnWriteArrayList<FakePlaybackEngine<PictureOutput>>()
    private var hasEngine = true
    private var missing: MissingPlayer = MissingPlayer.Absent(DesktopEngines.PACKAGE)
    private val engineIn: (AppData) -> PlaybackEngine<PictureOutput> = { if (hasEngine) FakePlaybackEngine<PictureOutput>().also { engines += it } else NoEngine(missing) }
    private var window = WindowOnScene(engineIn)
    private lateinit var source: String

    private val session get() = window.session
    private val movie get() = session.playing.movie
    private val engine get() = engines.last()
    private val busy get() = engines.count { it.state.value != PlaybackState.Idle }

    @AfterTest
    fun stop() {
        window.close()
        provider.close()
    }

    /** Where the movie was stopped, as it is kept. */
    private fun kept(): Long? = runBlocking {
        withTimeout(10_000) { session.data.movieData.shownTo(session.data.viewers.current.first { it != null }!!).begun.first() }.singleOrNull()?.resume?.positionMs
    }

    private fun toTheMovies() {
        source = window.launch(provider.source)!!
        window.waitFor("a channel plays") { engines.isNotEmpty() && engine.state.value == PlaybackState.Playing }
        window.menu(2)
        window.waitFor("the catalogue") { "get_vod_streams" in provider.asked }
        window.capture("movies-1280")
    }

    private fun openTheMovie() {
        toTheMovies()
        window.click(FIRST)
        window.waitFor("its details are asked for") { "get_vod_info" in provider.asked }
        window.capture("movie-sheet-1280")
        window.click(PLAY.first, PLAY.second)
        window.waitFor("it plays") { movie.session?.state?.value == MovieScreenState.PLAYING }
        engine.durationMs = 7_200_000
        engine.isSeekable = true
        window.moment()
    }

    private fun goesOnTo(positionMs: Long) {
        engine.positionMs = positionMs
        // The place is read every second.
        repeat(3) { window.moment() }
    }

    @Test
    fun aMoviePlaysInTheWindowOnceTheChannelIsClosed() {
        openTheMovie()
        window.capture("movie-1280")
        assertEquals(PlaybackState.Idle, engines.first().state.value, "the channel is over")
        assertNull(session.playing.live.session)
        assertEquals(1, busy)
        assertTrue(engine.item!!.url.endsWith("/2001.mkv"), "the first one")
        assertTrue(engine.surface != null, "it has the window to draw in")

        val its = engine
        window.menu(0)
        window.waitFor("the channel plays") { engine !== its && engine.state.value == PlaybackState.Playing }
        assertNull(movie.session)
        assertEquals(1, busy)
    }

    /** Nor once the window was minimised, nor by Back, which gives the movies again; the TV does. */
    @Test
    fun theSettingsAndTheSearchOpenedFromTheMoviesPlayNothingUntilTheTvIsGoneBackTo() {
        toTheMovies()
        window.waitFor("the channel is over") { session.playing.live.session == null }
        val before = engines.size
        window.menu(5)
        window.moment()
        window.onUi { session.inFront(false) }
        window.onUi { session.inFront(true) }
        window.moment()
        assertEquals(before to 0, engines.size to busy)
        window.press(Key.Escape)
        window.moment()
        assertEquals(before to 0, engines.size to busy, "back over the movies")
        window.menu(4)
        window.moment()
        assertEquals(before to 0, engines.size to busy, "the search")
        window.menu(5)
        window.menu(0)
        window.waitFor("the channel plays") { engines.size > before && engine.state.value == PlaybackState.Playing }
        val its = engine
        window.menu(5)
        window.moment()
        assertEquals(PlaybackState.Playing, its.state.value, "from the TV, it plays on")
        assertEquals(1, busy)
    }

    @Test
    fun theKeysAndTheMouseMoveInItAndGiveItTheScreen() {
        openTheMovie()
        window.press(Key.DirectionRight)
        window.waitFor("ten seconds further") { engine.positionMs == 10_000L }
        window.click(LINE.first, LINE.second)
        window.waitFor("the middle, by the mouse") { engine.positionMs in 3_000_000..4_200_000 }
        window.press(Key.Spacebar, ' ')
        window.waitFor("paused") { engine.state.value == PlaybackState.Paused }
        window.press(Key.Spacebar, ' ')
        window.waitFor("on again") { engine.state.value == PlaybackState.Playing }
        window.press(Key.F, 'f')
        window.waitFor("the whole screen") { window.isWhole }
        window.capture("movie-fullscreen-1280")
        window.press(Key.Escape)
        window.waitFor("back in the window") { !window.isWhole }
        assertEquals(MovieScreenState.PLAYING, movie.session?.state?.value)
        assertEquals(1, engine.preparations)
        window.press(Key.Escape)
        window.waitFor("its sheet") { movie.session == null }
        window.capture("movie-resume-1280")
        assertEquals(0, busy, "no channel plays beside the movies")
    }

    @Test
    fun minimisedItClosesTheStreamAndGoesOnFromThereOnceShownAgain() {
        openTheMovie()
        window.press(Key.F, 'f')
        window.waitFor("the whole screen") { window.isWhole }
        goesOnTo(600_000)
        window.onUi { session.inFront(false) }
        assertEquals(0, busy, "at once")
        window.moment()
        assertEquals(600_000L, kept())
        val before = engines.size
        window.saidWhole.clear()
        window.onUi { session.inFront(true) }
        window.waitFor("it plays again") { engines.size > before && engine.state.value == PlaybackState.Playing }
        window.moment()
        assertEquals(600_000L, engine.item?.startMs)
        assertEquals(before + 1, engines.size, "the movie alone")
        assertTrue(window.isWhole && false !in window.saidWhole, "as it was, all along")
    }

    @Test
    fun theComputerAwakeItGoesOnFromWhereItWasOnANewStream() {
        openTheMovie()
        goesOnTo(600_000)
        val before = engines.size
        window.onUi { session.asleep(true); session.asleep(false) }
        window.waitFor("it plays again") { engines.size > before && engine.state.value == PlaybackState.Playing }
        assertEquals(600_000L, engine.item?.startMs)
        assertEquals(1, busy)
    }

    @Test
    fun theWindowClosedKeepsWhereItWasForTheNextLaunch() {
        openTheMovie()
        goesOnTo(600_000)
        window.quit()
        assertEquals(0, busy)
        window.launch()
        assertEquals(600_000L, kept())
    }

    /** The disk may be slow as the window closes: the process that ends would take the place with it. */
    @Test
    fun theProcessWaitsForThePlaceToBeWrittenThoughNotForEver() {
        openTheMovie()
        goesOnTo(600_000)
        fun written() = DriverManager.getConnection("jdbc:sqlite:${window.folder.resolve(DesktopSession.DATABASE_FILE)}").use { database ->
            database.createStatement().use { it.executeQuery("SELECT max(position_ms) FROM movie_resume").use { row -> row.next(); row.getLong(1) } }
        }
        val slowness = CountDownLatch(1).also { window.slowness = it }
        window.quit {
            val closed = TimeSource.Monotonic.markNow()
            awaitTheEnd(session, DesktopEngines(), writtenWithin = 300.milliseconds)
            assertTrue(closed.elapsedNow() < 3.seconds, "not for ever: ${closed.elapsedNow()}")
            assertEquals(0L, written())
            slowness.countDown()
            awaitTheEnd(session, DesktopEngines())
            assertEquals(600_000L, written())
        }
    }

    /** After hours without a touch. */
    @Test
    fun leftByItsViewerItClosesTheStreamAndKeepsItsPlace() {
        openTheMovie()
        goesOnTo(600_000)
        window.onUi { session.playing.leave() }
        assertEquals(0, busy)
        window.moment()
        assertEquals(0, busy, "nothing opens by itself")
        assertEquals(600_000L, kept())
    }

    /** The window may still draw itself once, after what it shows is closed. */
    @Test
    fun closedAsAChannelPlaysNothingOpensAgainWhileTheWindowGoes() {
        window.launch(provider.source)
        window.waitFor("a channel plays") { engines.isNotEmpty() && engine.state.value == PlaybackState.Playing }
        val before = engines.size
        window.onUi { session.close() }
        window.moment()
        assertNull(session.playing.live.session)
        assertEquals(before to 0, engines.size to busy)
    }

    @Test
    fun aSourceDeletedStopsItsMovie() {
        openTheMovie()
        session.data.sourceManager.changeSource(source, SourceChange.Delete, null)
        window.waitFor("it stops") { movie.session == null }
        window.moment()
        assertEquals(0, busy)
    }

    @Test
    fun overItGivesItsPlaceBackToItsSheet() {
        openTheMovie()
        window.press(Key.F, 'f')
        window.waitFor("the whole screen") { window.isWhole }
        window.onUi { engine.end() }
        window.waitFor("back in the window") { movie.session == null && !window.isWhole }
        assertEquals(0, busy)
    }

    /** Nothing is asked for a stream, and what is to be installed is said over the channel and over the movie. */
    @Test
    fun withoutAnEngineAMovieSaysWhatToInstall() {
        hasEngine = false
        source = window.launch(provider.source)!!
        window.waitFor("the channel says it") { window.shows(DesktopEngines.PACKAGE) }
        assertFalse(window.onUi { window.shows("ne sait pas lire") || window.shows("Réessayer") }, "nothing of the channel is at fault")
        window.capture("without-engine-channel-1280")
        window.menu(2)
        window.waitFor("the catalogue") { window.shows("Alpha Road") }
        window.click(FIRST)
        window.waitFor("its sheet") { window.shows("A fictive story.") }
        window.click(PLAY.first, PLAY.second)
        window.waitFor("the movie says it") { movie.session?.state?.value == MovieScreenState.FAILED && window.shows(DesktopEngines.PACKAGE) }
        window.capture("without-engine-movie-1280")
        assertEquals(emptyList(), provider.streams)
    }

    /** Neither has a package to install: the one there is too old, or does not start. */
    @Test
    fun aPlayerTooOldOrBrokenIsNotOneToInstall() {
        hasEngine = false
        for ((why, said) in listOf(MissingPlayer.TooOld to "trop ancienne", MissingPlayer.Unusable to "ne démarre pas")) {
            missing = why
            if (why == MissingPlayer.TooOld) window.launch(provider.source) else { window.quit(); window.launch() }
            window.waitFor("the channel says it") { window.shows(said) }
            assertFalse(window.onUi { window.shows(DesktopEngines.PACKAGE) || window.shows("Réessayer") }, said)
            window.capture("engine-${if (why == MissingPlayer.TooOld) "too-old" else "unusable"}-1280")
        }
    }

    @Test
    fun aMovieFoundOpensOnItsSheetAndBackReturnsToTheSearchOnceItPlayed() {
        toTheMovies()
        window.menu(4)
        window.type("road")
        window.waitFor("found") { window.has("Beta Road") }
        window.click("Beta Road")
        window.waitFor("its sheet") { window.has("Lire") }
        window.click("Lire")
        window.waitFor("it plays") { movie.session?.state?.value == MovieScreenState.PLAYING }
        window.press(Key.Escape)
        window.waitFor("its sheet again") { movie.session == null && window.has("Lire") }
        window.press(Key.Escape)
        window.waitFor("the search as it was") { window.typed() == "road" && window.has("Alpha Road") && window.has("Beta Road") }
        assertEquals(0, busy)
    }

    /** As if the device named so had been the one that stopped it where it is kept. */
    private fun toldByAnotherDevice(name: String) = runBlocking {
        val viewer = checkNotNull(session.data.viewers.current.value)
        val begun = session.data.movieData.shownTo(viewer).begun.first().single()
        val record = SharedRecord.Resume(viewer.profile.id, ResumeTarget.Movie(begun.movie.sourceId, begun.movie.entry.key)).encode()
        val at = begun.resume.updatedAt
        val fields = session.data.database.await().overlayFieldQueries
        fields.replace(record, STOPPED_AT, null, at, at, 0, "another-device", null, null)
        fields.replace(record, DEVICE_NAME, name, null, at, 0, "another-device", null, null)
    }

    /** One account: two streams of it would be open at once. */
    @Test
    fun aMovieAnotherDeviceMayBePlayingIsNotOpenedBeforeTheViewerSaysSo() {
        openTheMovie()
        goesOnTo(600_000)
        window.press(Key.Escape)
        window.waitFor("its sheet") { movie.session == null }
        window.waitFor("its place") { kept() == 600_000L }
        toldByAnotherDevice("Bedroom")
        window.moment()
        window.click(PLAY.first, PLAY.second)
        window.waitFor("the question") { movie.session?.state?.value == MovieScreenState.ELSEWHERE }
        assertEquals(0, busy, "no stream")
        assertEquals(0, engine.preparations)
        window.onUi { checkNotNull(movie.session).playAnyway() }
        window.waitFor("it plays") { engine.state.value == PlaybackState.Playing }
        assertEquals(1, busy)
    }

    /** Nothing of it is asked for before; where no vault is offered, there is nobody to hear from. */
    @Test
    fun whatTheOtherDevicesToldIsAwaitedBeforeAMovieOpensWhereAVaultIsOffered() {
        for (isOffered in listOf(true, false)) {
            window.close()
            engines.clear()
            window = WindowOnScene(engineIn, offersVault = isOffered)
            openTheMovie()
            goesOnTo(600_000)
            val first = window.onUi {
                val title = checkNotNull(movie.session).movie
                movie.open(title, 600_000)
                checkNotNull(movie.session).state.value
            }
            assertEquals(if (isOffered) MovieScreenState.HEARING else MovieScreenState.OPENING, first)
            assertEquals(0, engine.preparations)
            window.waitFor("it plays") { engine.state.value == PlaybackState.Playing }
            assertEquals(600_000L, engine.item?.startMs)
        }
    }

    /** A child is shown no movie: the one that plays stops where it was, and the TV takes the place of the catalogue. */
    @Test
    fun aMovieStopsOnceTheProfileIsMadeAChildsElsewhere() {
        openTheMovie()
        goesOnTo(600_000)
        assertTrue(window.onUi { window.has(MOVIES) })
        val its = engine
        val profile = window.makeItAChildElsewhere()
        window.waitFor("the channel plays") { movie.session == null && session.playing.live.session != null && engine !== its && engine.state.value == PlaybackState.Playing }
        assertEquals(1, busy)
        val resumes = runBlocking { session.data.database.await() }.movieResumeQueries
        window.waitFor("where it was is written") { resumes.selectLatest(profile, 1).executeAsOneOrNull()?.position_ms == 600_000L }
        assertFalse(window.onUi { window.has(MOVIES) || window.has(FIRST) })
    }

    /** A child may watch it: its stream is not even asked for again. */
    @Test
    fun aChannelPlaysOnOnceTheProfileIsMadeAChildsElsewhere() {
        window.launch(provider.source)
        window.waitFor("a channel plays") { engines.isNotEmpty() && engine.state.value == PlaybackState.Playing }
        window.waitFor("the menu") { window.has(MOVIES) }
        val its = engine
        window.makeItAChildElsewhere()
        window.waitFor("no movies in the menu") { !window.has(MOVIES) }
        window.moment()
        assertTrue(engine === its && its.preparations == 1, "the same stream")
        assertEquals(PlaybackState.Playing, its.state.value)
    }

    private companion object {
        const val MOVIES = "Films"
        const val FIRST = "Alpha Road"
        val PLAY = 760 to 150
        val LINE = 404 to 425
    }
}
