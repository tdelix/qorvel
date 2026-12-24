package io.github.zimbrel.qorvel.tv

import io.github.zimbrel.qorvel.tv.player.StreamGate
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.delay
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Quitting ends the process only where a connection to a provider may still be open. */
class QuitProcessTest {
    private val gate = StreamGate()
    private var ended = 0
    private val quit = QuitProcess(gate) { ended++ }

    @Test
    fun aTurnHeldAsUnknownEndsTheProcessOnceTheWritesAreDone() = runTest {
        val ticket = gate.ticket()
        gate.enter(ticket)
        gate.holdUnknown(ticket)
        val steps = mutableListOf<String>()
        val processQuit = QuitProcess(gate) { steps += "end" }
        processQuit.afterQuit { steps += "writes done" }
        assertEquals(listOf("writes done", "end"), steps)
    }

    @Test
    fun theRequestIsMadeOnceWhateverTheNumberOfQuits() = runTest {
        val ticket = gate.ticket()
        gate.enter(ticket)
        gate.holdUnknown(ticket)
        quit.afterQuit {}
        quit.afterQuit {}
        assertEquals(1, ended)
    }

    @Test
    fun aFreeGateNeverEndsTheProcess() = runTest {
        val ticket = gate.ticket()
        gate.enter(ticket)
        gate.leave(ticket)
        quit.afterQuit {}
        assertEquals(0, ended)
    }

    /** Quitting leaves the screen at once; the engine is given its time to stop, and only then is it known whether a connection stays open. */
    @Test
    fun theGuardOfTheEngineIsWaitedForBeforeDeciding() = runTest {
        val ticket = gate.ticket()
        gate.enter(ticket)
        val job = launch { quit.afterQuit {} }
        advanceTimeBy(3_000)
        runCurrent()
        assertEquals("nobody knows yet", 0, ended)
        gate.holdUnknown(ticket)
        advanceUntilIdle()
        job.join()
        assertEquals(1, ended)
    }

    @Test
    fun aStreamThatClosesWithinTheGuardNeverEndsTheProcess() = runTest {
        val ticket = gate.ticket()
        gate.enter(ticket)
        val job = launch { quit.afterQuit {} }
        advanceTimeBy(2_000)
        gate.leave(ticket)
        advanceUntilIdle()
        job.join()
        assertEquals(0, ended)
    }

    @Test
    fun aStreamStillOpenAfterTheGuardIsNotKnownToBeStuck() = runTest {
        val ticket = gate.ticket()
        gate.enter(ticket)
        quit.afterQuit {}
        assertEquals(0, ended)
    }

    @Test
    fun theProcessIsNotEndedUnderTheEyesOfWhoOpenedTheAppAgain() = runTest {
        val ticket = gate.ticket()
        gate.enter(ticket)
        gate.holdUnknown(ticket)
        var inFront = false
        val reopened = QuitProcess(gate, isInFront = { inFront }) { ended++ }
        reopened.afterQuit { inFront = true }
        assertEquals(0, ended)
    }

    @Test
    fun theProcessEndsWhenTheAppIsStillBehindOnceTheWritesAreDone() = runTest {
        val ticket = gate.ticket()
        gate.enter(ticket)
        gate.holdUnknown(ticket)
        val behind = QuitProcess(gate, isInFront = { false }) { ended++ }
        behind.afterQuit {}
        assertEquals(1, ended)
    }

    /** The player is stopped by the quit itself: the system calls onStop when it likes, seconds after, and nothing waits for it. */
    @Test
    fun thePlayersAreStoppedAtOnceAndAStopThatNeverReturnsEndsTheProcess() = runTest {
        val ticket = gate.ticket()
        gate.enter(ticket)
        var stopped = 0
        val quitting = QuitProcess(gate, stopPlayers = {
            stopped++
            // Known stuck after the five seconds libVLC is given, and a little more for the stop to reach it.
            backgroundScope.launch {
                delay(6_500)
                gate.holdUnknown(ticket)
            }
        }) { ended++ }
        quitting.afterQuit {}
        assertEquals(1, stopped)
        assertEquals(1, ended)
    }

    @Test
    fun theWritesAreGivenAMomentToReachTheDatabaseBeforeTheProcessEnds() = runTest {
        val ticket = gate.ticket()
        gate.enter(ticket)
        gate.holdUnknown(ticket)
        quit.afterQuit {}
        assertEquals(1, ended)
        assertTrue("a write started just before quitting is not lost", testScheduler.currentTime >= 300)
    }
}
