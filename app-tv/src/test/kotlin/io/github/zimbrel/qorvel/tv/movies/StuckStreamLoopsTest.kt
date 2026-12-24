package io.github.zimbrel.qorvel.tv.movies

import io.github.zimbrel.qorvel.core.db.MoviesHeld
import io.github.zimbrel.qorvel.tv.player.StreamGate
import io.github.zimbrel.qorvel.tv.work.PlaybackPriority
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.time.Clock
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

/**
 * A stream that libVLC reads by itself and that nobody will tell closed refuses at once, which a loop that tries again takes for a place
 * given way: it must wait for something to play instead, and ask nothing of the provider meanwhile.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class StuckStreamLoopsTest {

    private val scope = TestScope()
    private var tries = 0

    /** Refuses at once, as the gate does; a loop that spins reaches [MOST_TRIES] and fails the test instead of hanging it. */
    private val unknown = MutableStateFlow(true)
    private val priority = PlaybackPriority(closed = {
        if (++tries > MOST_TRIES) throw AssertionError("$MOST_TRIES tries without a pause")
        if (unknown.value) throw StreamGate.StillOpenForGoodException()
    }, unknownStreams = unknown)

    private val clock = object : Clock {
        override fun now(): Instant = Instant.parse("2026-10-01T12:00:00Z")
    }

    private fun catalogues() = MovieCatalogues(
        scope.backgroundScope, { MoviesHeld.Nothing }, priority, MutableStateFlow(true), clock, {}, Mutex(),
    )

    @Test
    fun whatIsAskedAsideWaitsForTheNextPlaybackRatherThanTryAgain() = scope.runTest {
        backgroundScope.launch { catalogues().aside { "told" } }
        runCurrent()
        advanceTimeBy(1.minutes)
        assertTrue("$tries tries", tries <= 1)
    }

    @Test
    fun theReadOfACatalogueWaitsForTheNextPlaybackRatherThanTryAgain() = scope.runTest {
        backgroundScope.launch { catalogues().watch("one") { null }.collect {} }
        runCurrent()
        advanceTimeBy(1.minutes)
        assertTrue("$tries tries", tries <= 1)
    }

    @Test
    fun thePostersWaitForTheNextPlaybackRatherThanTryAgain() = scope.runTest {
        backgroundScope.launch { posterGate(priority).run {} }
        runCurrent()
        advanceTimeBy(1.minutes)
        assertTrue("$tries tries", tries <= 1)
    }

    /** The stop that was stuck comes back: nobody plays, and the connection is known closed. */
    @Test
    fun theyTryAgainOnceNoConnectionIsUnknownAnyMore() = scope.runTest {
        backgroundScope.launch { posterGate(priority).run {} }
        runCurrent()
        advanceTimeBy(1.minutes)
        assertEquals(1, tries)
        unknown.value = false
        runCurrent()
        assertEquals("one more try, and one only", 2, tries)
    }

    @Test
    fun theyTryAgainOnceSomethingHasPlayed() = scope.runTest {
        backgroundScope.launch { posterGate(priority).run {} }
        runCurrent()
        assertEquals(1, tries)
        val playing = backgroundScope.launch { priority.playing() }
        runCurrent()
        playing.cancel()
        runCurrent()
        assertEquals("one more try after the playback", 2, tries)
    }

    private companion object {
        const val MOST_TRIES = 100
    }
}
