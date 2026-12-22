package io.github.zimbrel.qorvel.tv.work

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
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

    /** What a screen waits for is asked again after what took its place, and only then. */
    @Test
    fun whatIsAskedBetweenTwoPlaybacksIsAskedAgainOnceTheyAreOver() = runTest {
        val before = play()
        var asked = 0
        val answer = CompletableDeferred<String>()
        val given = async { priority.betweenPlays { asked++; answer.await() } }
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
    fun aFailureBetweenPlaybacksIsNotAskedAgain() = runTest {
        var asked = 0
        val failure = runCatching { priority.betweenPlays<String> { asked++; throw IOException("refused") } }.exceptionOrNull()
        assertTrue(failure is IOException)
        assertEquals(1, asked)
    }
}
