package io.github.zimbrel.qorvel.core.movies

import io.github.zimbrel.qorvel.core.net.NetException
import io.github.zimbrel.qorvel.core.sources.MovieDetails
import io.github.zimbrel.qorvel.core.sources.xtream.XtreamException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TestTimeSource
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

/** When a provider is asked of a movie again, and when it is not. Fictive values only. */
@OptIn(ExperimentalCoroutinesApi::class)
class HeldMovieDetailsTest {
    private val time = TestTimeSource()
    private val held = HeldMovieDetails(time)
    private val told = MovieDetails("A fictive story", 90.minutes, 2019)
    private var asked = 0
    private var answer: suspend () -> MovieDetails? = { told }

    private suspend fun open(key: String = "1", source: String = "source") = held.of(source, key) { asked++; answer() }

    @Test
    fun aSheetOpenedAgainAsksNothing() = runTest {
        repeat(3) { assertEquals(told, open()) }
        time += 600.minutes
        assertEquals(told, open())
        assertEquals(1, asked)
    }

    @Test
    fun aMovieOfWhichNothingIsToldIsNotAskedForAgain() = runTest {
        answer = { MovieDetails.NONE }
        repeat(2) { assertEquals(MovieDetails.NONE, open()) }
        assertEquals(1, asked)
    }

    @Test
    fun anUnknownMovieIsNotAskedForAgain() = runTest {
        listOf(NetException.HttpStatus(404), NetException.HttpStatus(410)).forEachIndexed { index, failure ->
            asked = 0
            answer = { throw failure }
            repeat(2) { assertEquals(MovieDetails.NONE, open("$index")) }
            time += HeldMovieDetails.REST + 1.seconds
            open("$index")
            assertEquals(1, asked, "$failure")
        }
    }

    @Test
    fun afterAFailureAMovieIsLeftAloneForAWhile() = runTest {
        val failures = listOf(
            NetException.HttpStatus(500), NetException.HttpStatus(429), XtreamException.AuthRefused(), XtreamException.InvalidResponse(), NetException.RequestTimeout(), NetException.Transport("Fictive"),
        )
        failures.forEachIndexed { index, failure ->
            asked = 0
            answer = { throw failure }
            assertNull(open("$index"))
            answer = { told }
            time += HeldMovieDetails.REST - 1.seconds
            assertNull(open("$index"))
            assertEquals(1, asked, "$failure")
            time += 2.seconds
            assertEquals(told, open("$index"))
            assertEquals(2, asked, "$failure")
        }
    }

    @Test
    fun whatWasNotSentIsAskedTheNextTime() = runTest {
        for (notSent in listOf<suspend () -> MovieDetails?>({ null }, { throw NetException.Behind() }, { throw NetException.Resting() })) {
            answer = notSent
            assertNull(open())
        }
        answer = { told }
        assertEquals(told, open())
        assertEquals(4, asked)
    }

    @Test
    fun aSheetThatClosesStopsItsRequestAndIsAskedForTheNextTime() = runTest {
        var isStopped = false
        answer = {
            try {
                CompletableDeferred<MovieDetails>().await()
            } finally {
                isStopped = true
            }
        }
        val sheet = launch { open() }
        runCurrent()
        sheet.cancel()
        runCurrent()
        assertTrue(isStopped)
        answer = { told }
        assertEquals(told, open())
        assertEquals(2, asked)
    }

    @Test
    fun aMovieOpenedTwiceAtOnceIsAskedForOnce() = runTest {
        val gate = CompletableDeferred<Unit>()
        answer = { gate.await(); told }
        val sheets = List(2) { async { open() } }
        runCurrent()
        gate.complete(Unit)
        assertEquals(listOf(told, told), sheets.awaitAll())
        assertEquals(1, asked)
    }

    /** The key is that of a provider: two of them give the same one to other movies. */
    @Test
    fun theSameKeyOfAnotherSourceIsAnotherMovie() = runTest {
        open(source = "one")
        open(source = "two")
        assertEquals(2, asked)
        held.forget("one")
        open(source = "two")
        assertEquals(2, asked)
        open(source = "one")
        assertEquals(3, asked)
    }

    @Test
    fun theMovieOpenedTheLongestAgoGoesFirst() = runTest {
        repeat(HeldMovieDetails.KEPT) { open("$it") }
        open("0")
        assertEquals(HeldMovieDetails.KEPT, asked)
        open("one more")
        open("0")
        assertEquals(HeldMovieDetails.KEPT + 1, asked)
        open("1")
        assertEquals(HeldMovieDetails.KEPT + 2, asked)
    }
}
