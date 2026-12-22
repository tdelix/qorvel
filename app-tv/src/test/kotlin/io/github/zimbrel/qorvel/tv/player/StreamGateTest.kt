package io.github.zimbrel.qorvel.tv.player

import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.time.Duration.Companion.milliseconds

/** Never two streams at once: a panel may bar the account for it. Real threads. */
class StreamGateTest {
    private val gate = StreamGate()

    @Test
    fun aConnectionOfANewPlayWaitsUntilThoseBeforeAreClosed() {
        val first = gate.ticket()
        gate.enter(first)
        val next = gate.ticket()
        val opened = CountDownLatch(1)
        thread {
            gate.enter(next)
            opened.countDown()
        }
        assertFalse("opened beside the one before", opened.await(300, TimeUnit.MILLISECONDS))

        gate.leave(first)
        assertTrue(opened.await(2, TimeUnit.SECONDS))
    }

    @Test
    fun aConnectionOfAReplacedPlayNeverOpens() {
        val first = gate.ticket()
        gate.ticket()
        assertThrows(IOException::class.java) { gate.enter(first) }
    }

    @Test
    fun theConnectionsOfOnePlayGoTogether() {
        val play = gate.ticket()
        gate.enter(play)
        gate.enter(play)
        gate.leave(play)
        gate.leave(play)
        gate.enter(gate.ticket())
    }

    @Test
    fun aConnectionFailsRatherThanOpenBesideOneThatStaysOpen() {
        val gate = StreamGate(longestWait = 300.milliseconds)
        gate.enter(gate.ticket())
        val next = gate.ticket()
        assertThrows(StreamGate.StillOpenException::class.java) { gate.enter(next) }
    }

    @Test
    fun theEndOfEveryConnectionCanBeAwaited() {
        val play = gate.ticket()
        gate.enter(play)
        val closed = CountDownLatch(1)
        thread {
            gate.awaitClosed()
            closed.countDown()
        }
        assertFalse("none open any more", closed.await(300, TimeUnit.MILLISECONDS))

        gate.leave(play)
        assertTrue(closed.await(2, TimeUnit.SECONDS))
    }

    @Test
    fun awaitingAConnectionThatStaysOpenFails() {
        val gate = StreamGate(longestWait = 300.milliseconds)
        gate.enter(gate.ticket())
        assertThrows(StreamGate.StillOpenException::class.java) { gate.awaitClosed() }
    }
}
