package io.github.zimbrel.qorvel.tv.work

import io.github.zimbrel.qorvel.core.sync.Viewing
import io.github.zimbrel.qorvel.tv.player.StreamGate
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/** What plays goes before what is refreshed. */
@OptIn(ExperimentalCoroutinesApi::class)
class PlaybackPriorityTest {
    private val priority = PlaybackPriority()

    private fun TestScope.play() = backgroundScope.launch { priority.playing() }.also { runCurrent() }

    @Test
    fun aRefreshRunsWhenNothingPlays() = runTest {
        var ran = false

        assertTrue(priority.unlessPlaying { ran = true })

        assertTrue(ran)
    }

    /** Nothing is open yet: what is exchanged goes on, and no refresh starts all the same. */
    @Test
    fun aScreenThatAwaitsNewsLeavesTheExchangesAloneAndKeepsTheRefreshesAway() = runTest {
        val seen = mutableListOf<Viewing>()
        backgroundScope.launch { priority.viewing.collect { seen += it } }
        val screen = play()
        val wait = backgroundScope.launch { priority.awaitingNews() }
        runCurrent()
        assertEquals(Viewing.NOTHING, seen.last())
        assertFalse(priority.unlessPlaying { })
        wait.cancelAndJoin()
        runCurrent()
        assertEquals(Viewing.PLAYING, seen.last())
        screen.cancelAndJoin()
    }

    @Test
    fun aRefreshRunsOnceTheLastStreamIsClosed() = runTest {
        val priority = PlaybackPriority(closed = { delay(1.seconds) })

        assertTrue(priority.unlessPlaying { assertEquals(1_000, currentTime) })
    }

    /** It gave way, and did not fail: nothing was asked. */
    @Test
    fun aRefreshDoesNotRunBesideAStreamThatStaysOpen() = runTest {
        var ran = false
        val priority = PlaybackPriority(closed = { throw StreamGate.StillOpenException() })

        assertFalse(priority.unlessPlaying { ran = true })

        assertFalse(ran)
    }

    /** The two wait for the same stream to close, and the screen says that it plays a moment after the channel starts to wait. */
    @Test
    fun aRefreshThatWaitsForTheStreamHoldsNoChannelBack() = runTest {
        val priority = PlaybackPriority(closed = { delay(1.seconds) })
        val refresh = async { priority.unlessPlaying { } }
        runCurrent()

        val yielded = async { priority.awaitYield(); currentTime }
        delay(A_FRAME)
        backgroundScope.launch { priority.playing() }

        assertEquals(A_FRAME.inWholeMilliseconds, yielded.await())
        assertFalse(refresh.await())
    }

    /** The stream closes before the screen says that it plays: the refresh that waited for it must not run beside the channel. */
    @Test
    fun aRefreshThatWaitedForTheStreamDoesNotRunBesideTheChannel() = runTest {
        var isRunning = false
        val closed = launch { delay(100.milliseconds) }
        val priority = PlaybackPriority(closed = { closed.join() })
        val refresh = async {
            priority.unlessPlaying {
                isRunning = true
                try {
                    awaitCancellation()
                } finally {
                    isRunning = false
                }
            }
        }
        runCurrent()

        val isBeside = async { priority.awaitYield(); closed.join(); isRunning }
        delay(300.milliseconds)
        backgroundScope.launch { priority.playing() }

        assertFalse(isBeside.await())
        assertFalse(refresh.await())
    }

    @Test
    fun aRefreshDoesNotStartDuringAPlaybackButDoesAfter() = runTest {
        val first = play()
        val second = play()
        var runs = 0

        assertFalse(priority.unlessPlaying { runs++ })
        first.cancelAndJoin()
        assertFalse("another screen still plays", priority.unlessPlaying { runs++ })
        assertEquals(0, runs)

        second.cancelAndJoin()
        assertTrue(priority.unlessPlaying { runs++ })
        assertEquals(1, runs)
    }

    /** The channel waits for what the refresh has to clean up, its connection first. */
    @Test
    fun aPlaybackStopsTheRefreshAndWaitsForItsEnd() = runTest {
        var cleaned = false
        val refresh = async {
            priority.unlessPlaying {
                try {
                    awaitCancellation()
                } finally {
                    withContext(NonCancellable) { delay(1.seconds) }
                    cleaned = true
                }
            }
        }
        runCurrent()

        play()
        priority.awaitYield()

        assertTrue(cleaned)
        assertEquals(1_000, currentTime)
        assertFalse(refresh.await())
    }

    @Test
    fun aChannelDoesNotWaitLongForARefreshThatEndsSlowly() = runTest {
        backgroundScope.launch { priority.unlessPlaying { withContext(NonCancellable) { delay(60.seconds) } } }
        play()

        priority.awaitYield()

        assertEquals(2_000, currentTime)
    }

    @Test
    fun aChannelWaitsForNothingWithoutARefresh() = runTest {
        priority.awaitYield()

        assertEquals(0, currentTime)
    }

    @Test
    fun aRefreshCutHalfwayGaveWayWhateverItThrows() = runTest {
        val refresh = async {
            priority.unlessPlaying {
                try {
                    awaitCancellation()
                } finally {
                    throw IOException("fictive: closed")
                }
            }
        }
        runCurrent()

        play()

        assertFalse(refresh.await())
    }

    @Test
    fun aFailureIsTheCallersWhenNothingPlays() = runTest {
        val failure = runCatching { priority.unlessPlaying { throw IOException("fictive") } }.exceptionOrNull()

        assertTrue(failure is IOException)
        priority.awaitYield()
        assertEquals("it holds no channel back", 0, currentTime)
    }

    @Test
    fun itTellsWhetherSomethingPlays() = runTest {
        assertFalse(priority.isPlaying)
        val screen = play()
        assertTrue(priority.isPlaying)

        screen.cancelAndJoin()
        assertFalse(priority.isPlaying)
    }

    @Test
    fun whatOpensGoesBeforeWhatPlays() = runTest {
        assertEquals(Viewing.NOTHING, priority.viewing.first())
        val screen = play()
        assertEquals(Viewing.PLAYING, priority.viewing.first())

        val opening = launch { priority.opening() }.also { runCurrent() }
        assertEquals(Viewing.OPENING, priority.viewing.first())
        opening.cancelAndJoin()
        assertEquals(Viewing.PLAYING, priority.viewing.first())

        screen.cancelAndJoin()
        assertEquals(Viewing.NOTHING, priority.viewing.first())
    }

    @Test
    fun whatWaitsForWhatOpensDoesNotWaitForWhatPlays() = runTest {
        val screen = play()
        val opening = launch { priority.opening() }.also { runCurrent() }
        val waiting = launch { priority.awaitOpened() }.also { runCurrent() }
        assertTrue(waiting.isActive)

        opening.cancelAndJoin()
        runCurrent()
        assertTrue(waiting.isCompleted && priority.isPlaying)
        screen.cancelAndJoin()
    }

    /** A stream that never says that it started must not keep the exchanges with the storage waiting. */
    @Test
    fun anOpeningThatNeverEndsBlocksNothingForLong() = runTest {
        backgroundScope.launch { priority.opening() }
        runCurrent()
        assertEquals(Viewing.OPENING, priority.viewing.first())

        advanceTimeBy(30_001)

        assertEquals(Viewing.NOTHING, priority.viewing.first())
    }

    /** Android stops the task while it gives way: it is not to go on and plan itself again. */
    @Test
    fun aTaskStoppedStaysStopped() = runTest {
        var wentOn = false
        val task = launch {
            priority.unlessPlaying {
                try {
                    awaitCancellation()
                } finally {
                    withContext(NonCancellable) { delay(1.seconds) }
                }
            }
            wentOn = true
        }
        runCurrent()
        play()

        task.cancelAndJoin()

        assertFalse(wentOn)
    }

    /** The list being put in place when the channel starts. */
    @Test
    fun whatCannotBeStoppedGoesToItsEnd() = runTest {
        var stored = false
        val refresh = async {
            priority.unlessPlaying { withContext(NonCancellable) { delay(1.seconds); stored = true } }
        }
        runCurrent()

        play()
        refresh.await()

        assertTrue(stored)
    }

    private companion object {
        val A_FRAME = 16.milliseconds
    }
}
