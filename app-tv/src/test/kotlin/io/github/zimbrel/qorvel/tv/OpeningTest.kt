package io.github.zimbrel.qorvel.tv

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

/** One opening shared by all, made again only once it failed. */
@OptIn(ExperimentalCoroutinesApi::class)
class OpeningTest {

    private var openings = 0
    private var step: suspend () -> Unit = {}

    /** In a scope of its own, as the graph's: a failure there reaches no test scope. */
    private fun TestScope.opening() = Opening(CoroutineScope(StandardTestDispatcher(testScheduler) + SupervisorJob())) {
        openings++
        step()
        Any()
    }

    @Test
    fun nothingOpensBeforeItIsAsked() = runTest {
        val opening = opening()
        runCurrent()
        assertEquals(0, openings)

        opening.start()
        runCurrent()
        assertEquals(1, openings)
    }

    @Test
    fun aFailedOpeningIsMadeAgainThenKept() = runTest {
        step = { throw IOException("full") }
        val opening = opening()
        assertTrue(runCatching { opening.await() }.exceptionOrNull() is IOException)

        step = {}
        val opened = opening.await()

        assertSame(opened, opening.await())
        assertEquals(2, openings)
    }

    @Test
    fun aFailureAtStartupIsNotTheLastWord() = runTest {
        step = { throw IOException("full") }
        val opening = opening()
        opening.start()
        runCurrent()

        step = {}
        opening.await()

        assertEquals(2, openings)
    }

    @Test
    fun simultaneousCallersShareOneOpeningAndItsFailure() = runTest {
        val gate = CompletableDeferred<Unit>()
        step = { gate.await() }
        val opening = opening()
        val callers = List(3) { async { runCatching { opening.await() } } }
        runCurrent()
        gate.completeExceptionally(IOException("full"))
        assertTrue(callers.awaitAll().all { it.exceptionOrNull() is IOException })
        assertEquals(1, openings)

        step = {}
        val values = List(3) { async { opening.await() } }.awaitAll()

        assertEquals(1, values.toSet().size)
        assertEquals(2, openings)
    }

    @Test
    fun openingAnewAfterAFailureRunsTheStepGivenFirst() = runTest {
        val order = mutableListOf<String>()
        step = { throw IOException("damaged") }
        val opening = opening()
        runCatching { opening.await() }
        assertFalse(opening.isOpen)

        step = { order += "open" }
        opening.reopen { order += "first" }

        assertEquals(listOf("first", "open"), order)
        assertTrue(opening.isOpen)
    }

    /** The step moves the file away: nothing may have it open then. */
    @Test
    fun theStepGivenFirstWaitsForTheOpeningUnderWayAndHoldsTheNextOnes() = runTest {
        val order = mutableListOf<String>()
        val failing = CompletableDeferred<Unit>()
        step = { failing.await() }
        val opening = opening()
        val before = async { runCatching { opening.await() } }
        runCurrent()
        val gate = CompletableDeferred<Unit>()
        val anew = async { opening.reopen { order += "first"; gate.await() } }
        runCurrent()
        assertEquals(emptyList<String>(), order)

        step = { order += "open" }
        failing.completeExceptionally(IOException("damaged"))
        runCurrent()
        val after = async { opening.await() }
        runCurrent()
        assertTrue(before.await().isFailure)
        assertEquals(listOf("first"), order)

        gate.complete(Unit)
        anew.await()
        after.await()
        assertEquals(listOf("first", "open"), order)
    }

    @Test
    fun aValueOpenedMeanwhileIsKeptWithoutTheStep() = runTest {
        val opening = opening()
        val opened = opening.await()

        opening.reopen { throw AssertionError("what is open was moved away") }

        assertSame(opened, opening.await())
    }

    @Test
    fun aStepGivenFirstThatFailsOpensNothing() = runTest {
        step = { throw IOException("damaged") }
        val opening = opening()
        runCatching { opening.await() }

        val failure = runCatching { opening.reopen { throw IllegalStateException() } }.exceptionOrNull()

        assertTrue("$failure", failure is IllegalStateException)
        assertEquals(1, openings)
    }

    @Test
    fun aCallerThatLeavesDoesNotStopTheOpeningOfTheOthers() = runTest {
        val gate = CompletableDeferred<Unit>()
        step = { gate.await() }
        val opening = opening()
        val leaving = launch { opening.await() }
        val staying = async { opening.await() }
        runCurrent()

        leaving.cancel()
        runCurrent()
        gate.complete(Unit)

        assertSame(opening.await(), staying.await())
        assertEquals(1, openings)
    }
}
