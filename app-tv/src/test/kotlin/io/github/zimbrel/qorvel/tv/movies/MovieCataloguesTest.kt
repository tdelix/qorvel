package io.github.zimbrel.qorvel.tv.movies

import io.github.zimbrel.qorvel.core.db.MovieWrite
import io.github.zimbrel.qorvel.core.db.MoviesHeld
import io.github.zimbrel.qorvel.core.net.NetException
import io.github.zimbrel.qorvel.tv.player.StreamGate
import io.github.zimbrel.qorvel.tv.sources.MovieUnavailable
import io.github.zimbrel.qorvel.tv.work.PlaybackPriority
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

/** When a catalogue is asked for, and what is told of it meanwhile. */
@OptIn(ExperimentalCoroutinesApi::class)
class MovieCataloguesTest {

    private val scope = TestScope()
    private var now = Instant.parse("2026-10-01T12:00:00Z")
    private val held = mutableMapOf<String, MoviesHeld>()
    private val priority = PlaybackPriority()
    private val inFront = MutableStateFlow(true)
    private val failures = mutableListOf<Exception>()
    private var asked = 0
    private val catalogues = MovieCatalogues(scope.backgroundScope, { held[it] ?: MoviesHeld.Nothing }, priority, inFront, object : Clock { override fun now() = now }, failures::add)

    /** Answers at once: the catalogue is whole then. */
    private val answers: MoviesLoader = {
        asked++
        held[ONE] = MoviesHeld.Whole(now)
        MovieWrite(1, 0)
    }

    private fun play() = scope.backgroundScope.launch { priority.playing() }.also { scope.runCurrent() }

    private fun test(body: suspend TestScope.() -> Unit) = scope.runTest { body() }

    /** What a screen is told as long as it is there. */
    private inner class Screen(source: String, load: MoviesLoader) {
        val told = mutableListOf<CatalogueState>()
        private val job = scope.backgroundScope.launch { catalogues.watch(source, load).collect(told::add) }

        init {
            scope.runCurrent()
        }

        fun close() {
            job.cancel()
            scope.runCurrent()
        }
    }

    @Test
    fun aCatalogueOfLessThanADayIsNotAskedForAnOlderOneIsBehindWhatIsThere() = test {
        held[ONE] = MoviesHeld.Whole(now)
        now += 23.hours
        val screen = Screen(ONE, answers)
        assertEquals(0, asked)
        assertEquals(MoviesLoad.LOADED, screen.told.single().end)
        screen.close()

        now += 1.hours
        val later = Screen(ONE, answers)
        assertEquals(1, asked)
        assertEquals(MoviesHeld.Whole(now), later.told.last().held)
        assertEquals("there is no more of it", 1, later.told.map { it.stored }.distinct().size)
        assertEquals("another one is there", listOf(0, 1), later.told.map { it.replaced }.distinct())
        later.close()
        assertEquals("nor is it another each time it is watched", 1, Screen(ONE, answers).told.last().replaced)
    }

    @Test
    fun aCatalogueThatCouldNotBeReadAgainOrIsTheFirstOneReplacesNone() = test {
        Screen(ONE, answers).run { assertEquals(0, told.last().replaced); close() }
        now += 25.hours
        assertEquals(0, Screen(ONE) { throw IOException("cut") }.told.last().replaced)
    }

    @Test
    fun aDateToComeOrNoneIsNoDate() = test {
        held[ONE] = MoviesHeld.Whole(now + 1.minutes)
        Screen(ONE, answers).close()
        held[ONE] = MoviesHeld.Whole(null)
        Screen(ONE, answers).close()
        assertEquals(2, asked)
    }

    @Test
    fun aFirstReadTellsEachTimeThereIsMore() = test {
        val rest = CompletableDeferred<Unit>()
        val screen = Screen(ONE) { onStored ->
            onStored()
            rest.await()
            onStored()
            answers(onStored)
        }
        assertEquals(CatalogueState(MoviesHeld.Part, end = null, stored = 1), screen.told.last())
        rest.complete(Unit)
        runCurrent()
        assertEquals(CatalogueState(MoviesHeld.Whole(now), MoviesLoad.LOADED, stored = 3), screen.told.last())
    }

    /** Two screens, two sources: one request at a time, and one read for those that ask for the same. */
    @Test
    fun aSingleReadRunsAtATime() = test {
        val rest = CompletableDeferred<Unit>()
        var running = 0
        var most = 0
        val slow: MoviesLoader = {
            asked++
            most = maxOf(most, ++running)
            rest.await()
            running--
            MovieWrite(0, 0)
        }
        listOf(ONE, ONE, "two").forEach { Screen(it, slow) }
        assertEquals(1, asked)
        rest.complete(Unit)
        runCurrent()
        assertEquals(2, asked)
        assertEquals(1, most)
    }

    /** What is asked beside the catalogues waits for the one being read, gives way to what plays, and is asked again after. */
    @Test
    fun whatIsAskedAsideIsAloneAndGivesWayToWhatPlays() = test {
        val catalogue = CompletableDeferred<Unit>()
        Screen(ONE) { catalogue.await(); answers(it) }
        val answer = CompletableDeferred<String>()
        var asides = 0
        val aside = backgroundScope.async { catalogues.aside { asides++; answer.await() } }
        runCurrent()
        assertEquals("beside the catalogue", 0, asides)
        catalogue.complete(Unit)
        runCurrent()
        assertEquals(1, asides)

        val playing = backgroundScope.launch { priority.playing() }
        runCurrent()
        priority.awaitYield()
        assertTrue(aside.isActive)
        answer.complete("told")
        runCurrent()
        assertEquals("beside what plays", 1, asides)
        playing.cancel()
        runCurrent()
        assertEquals(2 to "told", asides to aside.await())
    }

    @Test
    fun aReadGivesWayToWhatPlaysAndStartsAgainOnceTheMoviesAreWatchedAgain() = test {
        val cut = Screen(ONE) { asked++; awaitCancellation() }
        assertEquals(1, asked)
        cut.close()
        val playing = backgroundScope.launch { priority.playing() }
        runCurrent()
        assertTrue(cut.told.last().isReading)
        playing.cancel()
        runCurrent()
        assertEquals("nobody watches the movies", 1, asked)

        val back = Screen(ONE, answers)
        assertEquals(2, asked)
        assertEquals(MoviesLoad.LOADED, back.told.last().end)
        assertEquals(emptyList<Exception>(), failures)
    }

    @Test
    fun aReadStoppedBehindAnotherAppStartsAgainInFront() = test {
        val screen = Screen(ONE) {
            if (asked++ == 0) {
                inFront.value = false
                throw NetException.Behind()
            }
            answers(it)
        }
        assertEquals(1, asked)
        assertTrue(screen.told.last().isReading)
        inFront.value = true
        runCurrent()
        assertEquals(MoviesLoad.LOADED, screen.told.last().end)
        assertEquals(emptyList<Exception>(), failures)
    }

    @Test
    fun aFailureIsToldAndTheNextScreenAsksAgain() = test {
        held[ONE] = MoviesHeld.Part
        val screen = Screen(ONE) { throw IllegalStateException("cut") }
        assertEquals(MoviesHeld.Part to MoviesLoad.FAILED, screen.told.last().let { it.held to it.end })
        assertEquals(1, failures.size)
        screen.close()
        assertEquals(MoviesLoad.LOADED, Screen(ONE, answers).told.last().end)
        assertEquals(MoviesLoad.UNSUPPORTED, Screen("m3u") { throw MovieUnavailable() }.told.last().end)
        assertEquals(1, failures.size)
    }

    /** Told of a failure, a screen may ask again at once: that read is over, however little of it is left to run. */
    @Test
    fun askedAgainTheInstantAReadFailsItIsReadAgain() = test {
        val ends = mutableListOf<MoviesLoad?>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            ends += catalogues.watch(ONE) { throw IllegalStateException("cut") }.first { !it.isReading }.end
            ends += catalogues.watch(ONE, answers).first { !it.isReading }.end
        }
        runCurrent()
        assertEquals(listOf(MoviesLoad.FAILED, MoviesLoad.LOADED), ends)
        assertEquals(1, asked)
    }

    /** The movies and the series are two catalogues of one provider. */
    @Test
    fun twoCataloguesUnderOneReadingAreReadOneAfterTheOther() = test {
        val reading = Mutex()
        val asked = mutableListOf<String>()
        val answer = CompletableDeferred<Unit>()
        fun catalogue() = MovieCatalogues(backgroundScope, { MoviesHeld.Nothing }, priority, inFront, object : Clock { override fun now() = now }, failures::add, reading)
        backgroundScope.launch { catalogue().watch(ONE) { asked += "movies"; answer.await(); MovieWrite(1, 0) }.collect {} }
        runCurrent()
        backgroundScope.launch { catalogue().watch(ONE) { asked += "series"; MovieWrite(1, 0) }.collect {} }
        runCurrent()
        assertEquals(listOf("movies"), asked)
        answer.complete(Unit)
        runCurrent()
        assertEquals(listOf("movies", "series"), asked)
    }

    /** What a screen waits for is asked again after what took its place, and only then. */
    @Test
    fun whatIsAskedBetweenTwoPlaybacksIsAskedAgainOnceTheyAreOver() = test {
        val before = play()
        var asked = 0
        val answer = CompletableDeferred<String>()
        val given = async { catalogues.aside { asked++; answer.await() } }
        runCurrent()
        assertEquals("beside what plays", 0, asked)
        before.cancelAndJoin()
        runCurrent()
        assertEquals(1, asked)

        val over = play()
        answer.complete("told")
        runCurrent()
        assertFalse(given.isCompleted)
        assertEquals(1, asked)
        over.cancelAndJoin()
        assertEquals("told", given.await())
        assertEquals(2, asked)
    }

    @Test
    fun aFailureBetweenPlaybacksIsNotAskedAgain() = test {
        var asked = 0
        val failure = runCatching { catalogues.aside<String> { asked++; throw IOException("refused") } }.exceptionOrNull()
        assertTrue(failure is IOException)
        assertEquals(1, asked)
    }

    /** A provider sends one thing at a time, for its movies or its series. */
    @Test
    fun whatIsAskedAsideWaitsForTheCatalogueBeingRead() = test {
        val read = CompletableDeferred<Unit>()
        Screen(ONE) { read.await(); answers(it) }
        var asked = 0
        val given = async { catalogues.aside { asked++; "told" } }
        runCurrent()
        assertEquals(0, asked)
        read.complete(Unit)
        assertEquals("told", given.await())
    }

    /** The stream of the player that was left, open for [stays]: a wait for it ends after ten seconds at most, as that of [StreamGate]. */
    private inner class Closing(private val stays: Duration, reading: Mutex = Mutex()) {
        val priority = PlaybackPriority(closed = {
            val left = stays - scope.testScheduler.currentTime.milliseconds
            delay(left.coerceIn(Duration.ZERO, 10.seconds))
            if (left > 10.seconds) throw StreamGate.StillOpenException()
        })
        val told = mutableListOf<CatalogueState>()

        init {
            val catalogues = MovieCatalogues(scope.backgroundScope, { held[it] ?: MoviesHeld.Nothing }, priority, inFront, object : Clock { override fun now() = now }, failures::add, reading)
            scope.backgroundScope.launch { catalogues.watch(ONE, answers).collect(told::add) }
            scope.runCurrent()
        }
    }

    @Test
    fun aStreamThatStaysOpenIsToldAndTheReadIsTriedStill() = test {
        val closing = Closing(stays = 25.seconds)
        advanceTimeBy(9.seconds)
        assertEquals(listOf(CatalogueState(MoviesHeld.Nothing, end = null)), closing.told)
        advanceTimeBy(2.seconds)
        assertEquals(CatalogueState(MoviesHeld.Nothing, end = null, isHeldBack = true), closing.told.last())
        assertEquals("beside the stream", 0, asked)

        advanceTimeBy(15.seconds)
        assertEquals(1, asked)
        assertEquals(CatalogueState(MoviesHeld.Whole(now), MoviesLoad.LOADED, stored = 1), closing.told.last())
        assertEquals("it is no failure", emptyList<Exception>(), failures)
    }

    @Test
    fun aStreamThatClosesInTimeIsNotTold() = test {
        val closing = Closing(stays = 9.seconds)
        advanceTimeBy(10.seconds)
        assertEquals(MoviesLoad.LOADED, closing.told.last().end)
        assertTrue(closing.told.none { it.isHeldBack })
    }

    /** What was told is of the wait before the playback: the one after has its ten seconds. */
    @Test
    fun aPlaybackEndsWhatWasToldOfTheStreamBefore() = test {
        val closing = Closing(stays = 60.seconds)
        advanceTimeBy(11.seconds)
        assertTrue(closing.told.last().isHeldBack)
        val playing = backgroundScope.launch { closing.priority.playing() }
        runCurrent()
        assertFalse(closing.told.last().isHeldBack)
        playing.cancelAndJoin()
        advanceTimeBy(9.seconds)
        assertFalse(closing.told.last().isHeldBack)
        advanceTimeBy(2.seconds)
        assertTrue(closing.told.last().isHeldBack)
    }

    /** The stream is closed: what is waited for is the catalogue read before, as that of the series for that of the movies. */
    @Test
    fun anotherCatalogueReadBeforeEndsWhatWasTold() = test {
        val reading = Mutex()
        val closing = Closing(stays = 12.seconds, reading)
        val others = MovieCatalogues(backgroundScope, { MoviesHeld.Nothing }, closing.priority, inFront, object : Clock { override fun now() = now }, failures::add, reading)
        backgroundScope.launch { others.watch(ONE) { delay(60.seconds); null }.collect {} }
        advanceTimeBy(11.seconds)
        assertTrue(closing.told.last().isHeldBack)
        advanceTimeBy(2.seconds)
        assertFalse(closing.told.last().isHeldBack)
        assertEquals("it waits still", 0, asked)
    }

    private companion object {
        const val ONE = "one"
    }
}
