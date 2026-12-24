package io.github.zimbrel.qorvel.tv

import io.github.zimbrel.qorvel.tv.player.StreamGate
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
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
}
