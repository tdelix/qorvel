package io.github.zimbrel.qorvel.tv

import io.github.zimbrel.qorvel.tv.player.StreamGate
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** The app is opened anew only once this process holds nothing any more: an account of one connection has no room for two. */
class RestartOnceClosedTest {
    private val gate = StreamGate()
    private val steps = mutableListOf<String>()
    private var isShown = true

    private fun CoroutineScope.restart() = launch {
        restartOnceClosed(gate, isShown = { isShown }, end = { steps += "end" }, reopen = { steps += "open" }) { steps += "written" }
    }

    @Test
    fun nothingIsOpenedAsLongAsAStreamIsOpen() = runTest {
        val ticket = gate.ticket()
        gate.enter(ticket)
        restart()
        advanceTimeBy(5_000)
        runCurrent()
        assertEquals("the stream is still open", emptyList<String>(), steps)
        gate.leave(ticket)
        advanceUntilIdle()
        assertEquals(listOf("written", "open"), steps)
        assertTrue("it is not waited for once closed: ${testScheduler.currentTime}", testScheduler.currentTime < 6_000)
    }

    @Test
    fun aStreamThatDoesNotCloseIsWaitedForSevenSecondsAtMost() = runTest {
        gate.enter(gate.ticket())
        restart()
        advanceTimeBy(6_900)
        runCurrent()
        assertEquals(emptyList<String>(), steps)
        advanceUntilIdle()
        assertEquals("the end of the process closes it", listOf("written", "open"), steps)
        assertTrue("${testScheduler.currentTime}", testScheduler.currentTime < 8_000)
    }

    /** Nobody will tell that it closes: the end of the process does it, before the next one starts. */
    @Test
    fun aStreamKnownToBeStuckIsNotWaitedFor() = runTest {
        val ticket = gate.ticket()
        gate.enter(ticket)
        gate.holdUnknown(ticket)
        restart()
        advanceUntilIdle()
        assertEquals(listOf("written", "open"), steps)
        assertTrue("${testScheduler.currentTime}", testScheduler.currentTime < 1_000)
    }

    @Test
    fun noStreamOpensWhileTheAppCloses() = runTest {
        val late = gate.ticket()
        restart()
        runCurrent()
        assertThrows(StreamGate.ReplacedException::class.java) { gate.enter(late) }
    }

    /** Left meanwhile for another app, it shows no screen over it: its next opening starts anew all the same. */
    @Test
    fun theAppLeftMeanwhileEndsAndOpensNothing() = runTest {
        restart()
        isShown = false
        advanceUntilIdle()
        assertEquals(listOf("written", "end"), steps)
    }

}
