package io.github.zimbrel.qorvel.core.movies

import io.github.zimbrel.qorvel.core.net.NetException
import io.github.zimbrel.qorvel.core.sources.MovieDetails
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.testTimeSource

/** How often a provider is asked of the movies the remote rests on, in virtual time. Fictive values only. */
@OptIn(ExperimentalCoroutinesApi::class)
class BrowsedMovieDetailsTest {
    private val told = MovieDetails("A fictive story", 90.minutes, 2019)

    /** When each request was made, in milliseconds. */
    private val made = mutableListOf<Long>()
    private var running = 0
    private var most = 0
    private var answer: suspend () -> MovieDetails = { told }

    private inner class Wall(private val scope: TestScope) {
        val held = HeldMovieDetails(scope.testTimeSource)
        val browsed = BrowsedMovieDetails(scope.testTimeSource)

        suspend fun rest(key: String, source: String = "source", alone: suspend (suspend () -> MovieDetails) -> MovieDetails = { it() }) = browsed.of(held, source, key, alone) {
            made += scope.currentTime
            most = maxOf(most, ++running)
            try {
                delay(200)
                answer()
            } finally {
                running--
            }
        }
    }

    private fun mostInAMinute() = made.maxOf { start -> made.count { it in start until start + 60_000 } }

    /** Two hundred posters, a second and a half on each: no minute has more than ten requests, and none is beside another. */
    @Test
    fun twoHundredPostersAreNotTwoHundredRequests() = runTest {
        val wall = Wall(this)
        repeat(200) { at ->
            val rests = launch { wall.rest("$at") }
            delay(1_500)
            rests.cancelAndJoin()
        }
        assertEquals(10, mostInAMinute())
        assertEquals(1, most)
        assertTrue(made.size <= 60, "${made.size} in five minutes")
    }

    /** Stopped as it was on its way, the provider was asked all the same. */
    @Test
    fun aRequestThatIsStoppedCounts() = runTest {
        val wall = Wall(this)
        repeat(30) { at ->
            val rests = launch { wall.rest("$at") }
            delay(100)
            rests.cancelAndJoin()
        }
        assertEquals(10, made.size)
        assertEquals(told, wall.rest("one more"))
        assertEquals(60_000, made.last() - made.first())
    }

    @Test
    fun theOneTheRemoteStaysOnWaitsForItsPlaceAndTheOneLeftDoesNot() = runTest {
        val wall = Wall(this)
        repeat(10) { wall.rest("$it") }
        val left = launch { wall.rest("left") }
        delay(1_000)
        left.cancelAndJoin()
        assertEquals(told, wall.rest("stays"))
        assertEquals(11, made.size)
        assertEquals(60_000, made.last() - made.first())
    }

    /** What is kept is given at once, whatever the count, and the sheet that opens after asks nothing. */
    @Test
    fun whatIsKeptIsAskedOfNobody() = runTest {
        val wall = Wall(this)
        wall.held.of("source", "sheet") { told }
        repeat(10) { wall.rest("$it") }
        val since = currentTime
        assertEquals(told, wall.rest("sheet"))
        assertEquals(told, wall.rest("3"))
        assertEquals(told, wall.held.of("source", "3") { error("asked again") })
        assertEquals(since, currentTime)
        assertEquals(10, made.size)
    }

    /** One failure, whatever it is, and this provider is left alone; the sheet of that very movie is still asked for. */
    @Test
    fun theFirstFailureSilencesTheWallAndNoSheet() = runTest {
        for (failure in listOf(NetException.HttpStatus(403), NetException.HttpStatus(500), NetException.RequestTimeout(), NetException.Transport("Fictive"))) {
            val wall = Wall(this)
            made.clear()
            answer = { throw failure }
            assertNull(wall.rest("1"))
            answer = { told }
            repeat(20) { assertNull(wall.rest("$it")) }
            assertEquals(1, made.size, "$failure")
            assertEquals(told, wall.held.of("source", "1") { told }, "$failure")
            assertEquals(told, wall.rest("1"), "$failure")
            assertEquals(told, wall.rest("1", source = "other"), "$failure")
            delay(BrowsedMovieDetails.SILENCE + 1.seconds)
            assertEquals(told, wall.rest("2"), "$failure")
        }
    }

    @Test
    fun anUnknownMovieSilencesNothing() = runTest {
        val wall = Wall(this)
        answer = { throw NetException.HttpStatus(404) }
        assertEquals(MovieDetails.NONE, wall.rest("1"))
        answer = { told }
        assertEquals(told, wall.rest("2"))
        assertEquals(MovieDetails.NONE, wall.rest("1"))
        assertEquals(2, made.size)
    }

    /** The app behind another, or a server that rests: the wall is told nothing, and asks at its next movie. */
    @Test
    fun whatWasNotSentSilencesNothing() = runTest {
        val wall = Wall(this)
        for (failure in listOf(NetException.Behind(), NetException.Resting())) {
            answer = { throw failure }
            assertNull(wall.rest("1"))
        }
        answer = { told }
        assertEquals(told, wall.rest("1"))
    }

    /** What waits for the end of what plays makes no request, and counts none. */
    @Test
    fun whatWaitsToBeAloneIsNotCounted() = runTest {
        val wall = Wall(this)
        val isOver = CompletableDeferred<Unit>()
        val rests = launch { wall.rest("1") { ask -> isOver.await(); ask() } }
        delay(120_000)
        assertEquals(emptyList(), made)
        isOver.complete(Unit)
        rests.join()
        assertEquals(1, made.size)
        val left = launch { wall.rest("2") { awaitCancellation() } }
        runCurrent()
        left.cancelAndJoin()
        assertEquals(told, wall.rest("3"))
    }
}
