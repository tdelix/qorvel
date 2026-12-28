package io.github.zimbrel.qorvel.tv.player

import io.github.zimbrel.qorvel.core.net.HostPacer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.Headers.Companion.headersOf
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.io.InterruptedIOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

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
    fun theUnknownConnectionsAreFollowedAsTheyChange() {
        val play = gate.ticket()
        gate.enter(play)
        assertFalse(gate.isUnknown.value)
        gate.holdUnknown(play)
        assertTrue(gate.isUnknown.value)
        gate.leave(play)
        assertFalse("the stop came back at last", gate.isUnknown.value)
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

    /** Not at each segment of a list: the requests made meanwhile would each open a connection again. */
    @Test
    fun theIdleConnectionsAreClosedOnceForEachPlayAfterTheStreamBeforeClosed() {
        val told = mutableListOf<String>()
        val gate = StreamGate(closeIdle = { told += "idle closed" })
        val first = gate.ticket()
        assertTrue("nothing opens yet", told.isEmpty())
        gate.enter(first)
        gate.enter(first)
        gate.leave(first)
        gate.leave(first)
        gate.enter(first)
        assertEquals(listOf("idle closed"), told)

        val next = gate.ticket()
        val entered = thread { gate.enter(next) }
        entered.join(300)
        assertEquals("while it waits", listOf("idle closed"), told)
        gate.leave(first)
        entered.join(2_000)
        assertEquals(listOf("idle closed", "idle closed"), told)
        assertThrows(StreamGate.ReplacedException::class.java) { gate.enter(first) }
        assertEquals("a play that does not open closes nothing", 2, told.size)
    }

    /** A list on one server, its segments on another: a panel may count the connections to both. */
    @Test
    fun theServersOfAPlayAreKnownUntilTheNextOneOpens() {
        val servers = listOf("list.invalid", "segments.invalid", "next.invalid")
        fun known() = servers.filter(gate.pacer::isStreaming)
        fun ask(play: Long, server: String) {
            gate.enter(play)
            runBlocking { gate.pacer.spaced(server, 80) }
            gate.leave(play)
        }
        val first = gate.ticket()
        ask(first, "list.invalid")
        ask(first, "segments.invalid")
        assertEquals(listOf("list.invalid", "segments.invalid"), known())
        ask(first, "list.invalid")
        assertEquals("the list is asked for again and again", listOf("list.invalid", "segments.invalid"), known())

        val next = gate.ticket()
        assertEquals("not open yet", listOf("list.invalid", "segments.invalid"), known())
        ask(next, "next.invalid")
        assertEquals(listOf("next.invalid"), known())
    }

    /** What ends between the closing of the idle connections and the start of the stream would stay beside it. */
    @Test
    fun theServerOfTheNextPlayIsKnownAllAlongWhenItIsTheSame() {
        val pacer = HostPacer()
        val known = mutableListOf<Boolean>()
        val gate = StreamGate(pacer, closeIdle = { known += pacer.isStreaming("panel.invalid") })
        val first = gate.ticket()
        gate.enter(first)
        runBlocking { pacer.spaced("panel.invalid", 80) }
        gate.leave(first)

        gate.enter(gate.ticket())
        known += pacer.isStreaming("panel.invalid")
        runBlocking { pacer.spaced("panel.invalid", 80) }
        known += pacer.isStreaming("panel.invalid")
        assertEquals("before the first play, then as the next one opens, before its request and after", listOf(false, true, true, true), known)
    }

    /** The streams before are closed all the same: the play goes on, and its turn is given back as any other. */
    @Test
    fun idleConnectionsThatCannotBeClosedStopNoPlay() {
        val gate = StreamGate(longestWait = 100.milliseconds, closeIdle = { throw IllegalStateException("not closed") })
        val first = gate.ticket()
        gate.enter(first)
        val next = gate.ticket()
        assertThrows("the first has its turn", StreamGate.StillOpenException::class.java) { gate.enter(next) }
        gate.leave(first)
        gate.enter(next)
        gate.leave(next)
        gate.awaitClosed()
    }

    @Test
    fun aPlayStoppedWhileTheIdleConnectionsAreClosedKeepsNoTurn() {
        listOf(CancellationException("left"), InterruptedIOException("left"), InterruptedException("left"), StackOverflowError()).forEach { stop ->
            var stops: Throwable? = stop
            val gate = StreamGate(longestWait = 100.milliseconds, closeIdle = { stops?.let { throw it } })
            assertSame("told to who asked", stop, assertThrows(Throwable::class.java) { gate.enter(gate.ticket()) })
            gate.awaitClosed()
            stops = null
            val next = gate.ticket()
            gate.enter(next)
            gate.leave(next)
        }
    }

    /** As an import that runs is: what it reads goes on, on its own connection, and what comes after is asked anew. */
    @Test
    fun aRequestUnderWayGoesOnWhileTheIdleConnectionsAreClosed() {
        val okHttp = OkHttpClient()
        MockWebServer().use { server ->
            server.enqueue(MockResponse(body = "short"))
            server.enqueue(MockResponse.Builder().body(LONG).throttleBody(LONG.length / 4L, 100, TimeUnit.MILLISECONDS).build())
            server.enqueue(MockResponse(body = "after"))
            server.start()
            fun ask() = okHttp.newCall(Request.Builder().url(server.url("/")).build()).execute()
            val short = ask()
            ask().use { long ->
                assertEquals("short", short.use { it.body.string() })
                assertEquals("one idle, one under way", 1 to 2, okHttp.connectionPool.idleConnectionCount() to okHttp.connectionPool.connectionCount())
                val gate = StreamGate(closeIdle = okHttp.connectionPool::evictAll)
                gate.enter(gate.ticket())
                assertEquals("the one under way alone", 0 to 1, okHttp.connectionPool.idleConnectionCount() to okHttp.connectionPool.connectionCount())
                assertEquals(LONG, long.body.string())
            }
            assertEquals("after", ask().use { it.body.string() })
        }
        okHttp.dispatcher.executorService.shutdown()
        okHttp.connectionPool.evictAll()
    }

    /** A logo of that server may wait there. Closed or not, the stream goes on. */
    @Test
    fun theIdleConnectionsAreClosedBeforeAStreamOpensToTheServerItIsRedirectedTo() {
        val pacer = HostPacer()
        val told = mutableListOf<String>()
        MockWebServer().use { server ->
            server.start()
            val gate = StreamGate(pacer, closeIdle = {
                told += "closed after ${server.requestCount}, known ${pacer.isStreaming("127.0.0.1")}"
                throw IllegalStateException("not closed")
            })
            val okHttp = OkHttpClient.Builder().addNetworkInterceptor(gate.redirects).build()
            fun ask() {
                server.enqueue(MockResponse(code = 302, headers = headersOf("Location", "http://127.0.0.1:${server.port}/live.ts")))
                server.enqueue(MockResponse(body = "stream"))
                val answer = okHttp.newCall(Request.Builder().url("http://localhost:${server.port}/").build()).execute().use { it.body.string() }
                assertEquals("stream", answer)
            }
            ask()
            assertEquals(listOf("closed after 1, known true"), told)
            ask()
            assertEquals("known already", 1, told.size)
            okHttp.dispatcher.executorService.shutdown()
            okHttp.connectionPool.evictAll()
        }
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

    /** What plays now is not to be waited for: it may last. */
    @Test
    fun theEndOfTheStreamsUpToOneCanBeAwaited() {
        val gate = StreamGate(longestWait = 300.milliseconds)
        val first = gate.ticket()
        gate.enter(first)
        assertEquals(first, gate.lastTicket)
        assertThrows(StreamGate.StillOpenException::class.java) { gate.awaitClosed(first) }
        gate.leave(first)
        val next = gate.ticket()
        gate.enter(next)
        gate.awaitClosed(first)
        gate.holdUnknown(next)
        gate.awaitClosed(first)
        assertThrows(StreamGate.StillOpenForGoodException::class.java) { gate.awaitClosed() }
    }

    @Test
    fun awaitingAConnectionThatStaysOpenFails() {
        val gate = StreamGate(longestWait = 300.milliseconds)
        gate.enter(gate.ticket())
        assertThrows(StreamGate.StillOpenException::class.java) { gate.awaitClosed() }
    }

    private companion object {
        val LONG = "0123456789".repeat(40_000)
    }

    @Test
    fun aStreamNotKnownToBeClosedBlocksEveryNextOneAtOnce() {
        val slow = StreamGate(longestWait = 5.seconds)
        val first = slow.ticket()
        slow.enter(first)
        slow.holdUnknown(first)
        assertTrue(slow.hasUnknown)
        val next = slow.ticket()
        val begun = System.nanoTime()
        assertThrows(StreamGate.StillOpenForGoodException::class.java) { slow.enter(next) }
        assertThrows(StreamGate.StillOpenForGoodException::class.java) { slow.awaitClosed() }
        assertTrue("at once, not after the wait", System.nanoTime() - begun < 1_000_000_000L)
        assertTrue("it is a still-open failure to those who know of one", StreamGate.StillOpenForGoodException() is StreamGate.StillOpenException)
    }

    @Test
    fun aStreamHeldAsUnknownIsFreeWhenItIsToldClosedAfterAll() {
        val first = gate.ticket()
        gate.enter(first)
        gate.holdUnknown(first)
        gate.leave(first)
        assertFalse(gate.hasUnknown)
        val next = gate.ticket()
        gate.enter(next)
        gate.leave(next)
    }

    @Test
    fun aPlayAlreadyWaitingIsToldAtOnceThatTheStreamBeforeIsNotKnownToBeClosed() {
        val slow = StreamGate(longestWait = 10.seconds)
        val first = slow.ticket()
        slow.enter(first)
        val next = slow.ticket()
        var failure: Throwable? = null
        val begun = System.nanoTime()
        val waiting = Thread { failure = runCatching { slow.enter(next) }.exceptionOrNull() }
        waiting.start()
        Thread.sleep(200)
        slow.holdUnknown(first)
        waiting.join(3_000)
        assertFalse("it was not told", waiting.isAlive)
        assertTrue("$failure", failure is StreamGate.StillOpenForGoodException)
        assertTrue("well before its wait", System.nanoTime() - begun < 5_000_000_000L)
        waiting.interrupt()
    }

    @Test
    fun theEnginesLeftStuckAreCountedForTheWholeProcess() {
        assertEquals(0, gate.stuckEngines)
        gate.noteStuckEngine()
        gate.noteStuckEngine()
        assertEquals(2, gate.stuckEngines)
    }
}
