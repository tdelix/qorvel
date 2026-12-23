package io.github.zimbrel.qorvel.core.net

import io.ktor.http.Url
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.testTimeSource
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/** What a refusal holds back, and who goes first, in virtual time. Fictive values only. */
@OptIn(ExperimentalCoroutinesApi::class)
class HostPacerTest {
    private val panel = Url("http://panel.invalid/")

    /** The kind of each request that reached the panel, and when, in milliseconds. */
    private val arrivals = mutableListOf<Pair<RequestKind, Long>>()
    private var refused = emptySet<RequestKind>()
    private var status = 403
    private var running = 0
    private var most = 0

    private fun TestScope.pacer() = HostPacer(HostPacer.AT_ONCE, HostPacer.SPACING, HostPacer.REST, testTimeSource)

    /** One request, answered in [takes]; false when the server refused it or was left alone. */
    private suspend fun TestScope.ask(pacer: HostPacer, kind: RequestKind, takes: Long = 100): Boolean = try {
        pacer.turn(panel, kind) {
            arrivals += kind to currentTime
            most = maxOf(most, ++running)
            try {
                delay(takes)
            } finally {
                running--
            }
            if (kind in refused) {
                pacer.failed(panel, status, kind)
                throw NetException.HttpStatus(status)
            }
        }
        true
    } catch (_: NetException) {
        false
    }

    private fun askedOf(kind: RequestKind) = arrivals.count { it.first == kind }

    @Test
    fun aRefusedPictureHoldsBackThePicturesAlone() = runTest {
        for (code in listOf(403, 410, 500, 503)) {
            val pacer = pacer()
            arrivals.clear()
            status = code
            refused = setOf(RequestKind.PICTURE)
            assertFalse(ask(pacer, RequestKind.PICTURE))

            assertFalse(ask(pacer, RequestKind.PICTURE))
            assertTrue(ask(pacer, RequestKind.OPTIONAL), "$code")
            assertTrue(ask(pacer, RequestKind.NEEDED))
            assertEquals(1, askedOf(RequestKind.PICTURE), "$code")

            refused = emptySet()
            delay(HostPacer.REST)
            assertTrue(ask(pacer, RequestKind.PICTURE), "$code, after the rest")
        }
    }

    @Test
    fun aServerAskedTooMuchForPicturesIsLeftAloneByAllThatCanWait() = runTest {
        val pacer = pacer()
        status = 429
        refused = setOf(RequestKind.PICTURE)
        assertFalse(ask(pacer, RequestKind.PICTURE))

        delay(HostPacer.REST - 1.seconds)
        RequestKind.entries.forEach { assertEquals(it == RequestKind.NEEDED, ask(pacer, it), "$it") }
        assertEquals(1, askedOf(RequestKind.PICTURE))
        assertEquals(0, askedOf(RequestKind.OPTIONAL))

        delay(1.seconds)
        assertTrue(ask(pacer, RequestKind.OPTIONAL))
    }

    @Test
    fun anyOtherRefusalHoldsBackAllThatCanWait() = runTest {
        for (kind in listOf(RequestKind.NEEDED, RequestKind.OPTIONAL)) {
            val pacer = pacer()
            arrivals.clear()
            refused = setOf(kind)
            assertFalse(ask(pacer, kind))
            refused = emptySet()

            assertFalse(ask(pacer, RequestKind.OPTIONAL))
            assertFalse(ask(pacer, RequestKind.PICTURE))
            assertTrue(ask(pacer, RequestKind.NEEDED))
            assertEquals(0, askedOf(RequestKind.PICTURE))
        }
        val stream = pacer()
        stream.failed(panel.host, panel.port, 403)
        assertFalse(ask(stream, RequestKind.PICTURE))
        assertFalse(ask(stream, RequestKind.OPTIONAL))
    }

    @Test
    fun aMissingFileOrATokenToRenewHoldsNothingBack() = runTest {
        for (code in listOf(401, 404)) for (kind in RequestKind.entries) {
            val pacer = pacer()
            pacer.failed(panel, code, kind)
            RequestKind.entries.forEach { assertTrue(ask(pacer, it), "$code to $kind, then $it") }
        }
    }

    /** The pictures are refused with the whole account: what comes next must not add to it. */
    @Test
    fun afterARefusedPictureOneRequestAloneTriesAServerThatRefusesAll() = runTest {
        val pacer = pacer()
        refused = RequestKind.entries.toSet() - RequestKind.NEEDED
        // Those that waited when the picture was refused, as those that came later.
        repeat(5) { backgroundScope.launch { ask(pacer, RequestKind.PICTURE) } }
        runCurrent()
        repeat(5) { backgroundScope.launch { ask(pacer, RequestKind.OPTIONAL, takes = 2_000) } }
        advanceTimeBy(150)
        repeat(5) { backgroundScope.launch { ask(pacer, RequestKind.OPTIONAL, takes = 2_000) } }
        advanceTimeBy(1.minutes)

        assertEquals(listOf(RequestKind.PICTURE, RequestKind.OPTIONAL), arrivals.map { it.first })
    }

    @Test
    fun aServerThatRefusesAllIsAskedNoMoreThanTwiceARest() = runTest {
        val pacer = pacer()
        refused = RequestKind.entries.toSet() - RequestKind.NEEDED
        repeat(20) { n -> backgroundScope.launch { while (true) { ask(pacer, if (n % 2 == 0) RequestKind.PICTURE else RequestKind.OPTIONAL); delay(1.seconds) } } }
        advanceTimeBy(1.minutes * 60)

        val times = arrivals.map { it.second }
        val window = HostPacer.REST.inWholeMilliseconds
        val worst = times.maxOf { from -> times.count { it >= from && it < from + window } }
        assertTrue(worst <= 2, "$worst within a rest")
    }

    @Test
    fun oneAnswerEndsTheDoubt() = runTest {
        val pacer = pacer()
        refused = setOf(RequestKind.PICTURE)
        ask(pacer, RequestKind.PICTURE)
        repeat(4) { backgroundScope.launch { ask(pacer, RequestKind.OPTIONAL, takes = 1_000) } }
        advanceTimeBy(1_100)
        assertEquals(1, askedOf(RequestKind.OPTIONAL))
        assertTrue(ask(pacer, RequestKind.OPTIONAL))
        most = 0
        repeat(2) { backgroundScope.launch { ask(pacer, RequestKind.OPTIONAL, takes = 1_000) } }
        advanceTimeBy(10.seconds)
        assertEquals(2, most)
    }

    @Test
    fun slowPicturesLeaveAPlaceToTheRest() = runTest {
        val pacer = pacer()
        repeat(10) { backgroundScope.launch { ask(pacer, RequestKind.PICTURE, takes = 15_000) } }
        advanceTimeBy(1.seconds)

        val from = currentTime
        assertTrue(ask(pacer, RequestKind.NEEDED, takes = 0))
        assertTrue(currentTime - from <= 300, "${currentTime - from} ms")
        assertEquals(1, askedOf(RequestKind.PICTURE))
    }

    @Test
    fun aStreamGoesBeforeThePicturesThatWait() = runTest {
        val pacer = pacer()
        repeat(40) { n -> backgroundScope.launch { ask(pacer, if (n % 2 == 0) RequestKind.PICTURE else RequestKind.OPTIONAL, takes = 10) } }
        advanceTimeBy(1_010)
        val streams = List(3) {
            val from = currentTime
            pacer.spaced(panel.host, panel.port)
            (currentTime to currentTime - from).also { delay(130) }
        }

        streams.forEach { (_, waited) -> assertTrue(waited <= HostPacer.SPACING.inWholeMilliseconds, "a stream waited $waited ms") }
        advanceTimeBy(1.minutes)
        assertEquals(40, arrivals.size, "one stayed behind")
        val starts = (arrivals.map { it.second } + streams.map { it.first }).sorted()
        starts.zipWithNext { one, next -> assertTrue((next - one).milliseconds >= HostPacer.SPACING, "$one then $next") }
        assertTrue(most <= HostPacer.AT_ONCE)
    }

    @Test
    fun aStreamGivenUpLetsTheRequestsGo() = runTest {
        val pacer = pacer()
        ask(pacer, RequestKind.PICTURE, takes = 0)
        val stream = launch { pacer.spaced(panel.host, panel.port) }
        runCurrent()
        stream.cancel()
        assertTrue(ask(pacer, RequestKind.PICTURE))
    }

    @Test
    fun anotherServerIsNotHeldBack() = runTest {
        val pacer = pacer()
        pacer.failed(panel, 403, RequestKind.PICTURE)
        pacer.turn(Url("http://logos.invalid/"), RequestKind.PICTURE) { }
        assertFailsWith<NetException.Resting> { pacer.turn(panel, RequestKind.PICTURE) { } }
    }
}
