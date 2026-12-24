package io.github.zimbrel.qorvel.core.net

import io.ktor.http.Url
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancelAndJoin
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
    fun theServersOfAStreamAreKnownFromBeforeItStarts() = runTest {
        val pacer = pacer()
        assertFalse(pacer.isStreaming("panel.invalid"))
        assertTrue(ask(pacer, RequestKind.NEEDED, takes = 0))
        assertFalse(pacer.isStreaming("panel.invalid"), "a request is no stream")

        val stream = launch { pacer.spaced("Panel.invalid", 80) }
        runCurrent()
        assertTrue(stream.isActive, "it waits for its start")
        assertTrue(pacer.isStreaming("panel.invalid"))
        stream.join()
        assertTrue(pacer.isStreaming("panel.invalid"))

        pacer.spaced("[::1]", 80)
        assertTrue(pacer.isStreaming("::1"))
        assertTrue(pacer.isStreaming("panel.invalid"), "a list on one, its segments on the other")
    }

    @Test
    fun theServerAStreamIsSentOnToIsForgottenWithTheOthers() = runTest {
        val pacer = pacer()
        pacer.spaced("panel.invalid", 80)
        assertTrue(pacer.alsoStreamsFrom("Edge.invalid"))
        assertFalse(pacer.alsoStreamsFrom("edge.invalid"), "known already")
        assertFalse(pacer.alsoStreamsFrom("panel.invalid"), "the panel itself")
        assertTrue(pacer.isStreaming("edge.invalid"))
        assertTrue(pacer.isStreaming("panel.invalid"))

        pacer.startsAnotherPlay()
        pacer.spaced("other.invalid", 80)
        assertFalse(pacer.isStreaming("edge.invalid"))
    }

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

    /** A panel may fail for one movie: neither its guides, nor its catalogue, nor its pictures pay for it. */
    @Test
    fun refusedDetailsHoldBackTheDetailsAlone() = runTest {
        for (code in listOf(403, 410, 500, 503)) {
            val pacer = pacer()
            arrivals.clear()
            status = code
            refused = setOf(RequestKind.DETAILS)
            assertFalse(ask(pacer, RequestKind.DETAILS))

            delay(HostPacer.REST - 1.seconds)
            assertFalse(ask(pacer, RequestKind.DETAILS))
            assertEquals(1, askedOf(RequestKind.DETAILS), "$code")
            listOf(RequestKind.PICTURE, RequestKind.OPTIONAL, RequestKind.NEEDED).forEach { assertTrue(ask(pacer, it), "$code, then $it") }

            refused = emptySet()
            delay(1.seconds)
            assertTrue(ask(pacer, RequestKind.DETAILS), "$code, after the rest")
        }
    }

    /** Refused as the remote goes by, it is not asked again for that, and the sheets open as before. */
    @Test
    fun aRefusalWhileBrowsingHoldsBackNoSheet() = runTest {
        val pacer = pacer()
        refused = setOf(RequestKind.BROWSED)
        assertFalse(ask(pacer, RequestKind.BROWSED))
        assertFalse(ask(pacer, RequestKind.BROWSED))
        assertEquals(1, askedOf(RequestKind.BROWSED))
        listOf(RequestKind.DETAILS, RequestKind.PICTURE, RequestKind.OPTIONAL, RequestKind.NEEDED).forEach { assertTrue(ask(pacer, it), "$it") }
        delay(HostPacer.REST)
        refused = emptySet()
        assertTrue(ask(pacer, RequestKind.BROWSED))
    }

    /** It is the same request: refused for both, it says nothing of the guides nor of the catalogues. */
    @Test
    fun aSheetRefusedAfterThatHoldsBackTheSheetsAlone() = runTest {
        val pacer = pacer()
        refused = setOf(RequestKind.BROWSED, RequestKind.DETAILS)
        assertFalse(ask(pacer, RequestKind.BROWSED))
        assertFalse(ask(pacer, RequestKind.DETAILS))
        assertTrue(ask(pacer, RequestKind.OPTIONAL))
        assertTrue(ask(pacer, RequestKind.PICTURE))
    }

    @Test
    fun aRefusedSheetHoldsBackTheBrowsing() = runTest {
        val pacer = pacer()
        refused = setOf(RequestKind.DETAILS)
        assertFalse(ask(pacer, RequestKind.DETAILS))
        assertFalse(ask(pacer, RequestKind.BROWSED))
        assertEquals(0, askedOf(RequestKind.BROWSED))
    }

    @Test
    fun aServerAskedTooMuchIsLeftAloneByAllThatCanWait() = runTest {
        for (kind in listOf(RequestKind.PICTURE, RequestKind.DETAILS, RequestKind.BROWSED)) {
            val pacer = pacer()
            arrivals.clear()
            status = 429
            refused = setOf(kind)
            assertFalse(ask(pacer, kind))

            delay(HostPacer.REST - 1.seconds)
            RequestKind.entries.forEach { assertEquals(it == RequestKind.NEEDED, ask(pacer, it), "$kind, then $it") }
            assertEquals(listOf(kind, RequestKind.NEEDED), arrivals.map { it.first })

            delay(1.seconds)
            assertTrue(ask(pacer, RequestKind.OPTIONAL))
        }
    }

    /** Two kinds refused, and nothing answered in between: the third is not tried. */
    @Test
    fun aSecondKindRefusedHoldsBackAllThatCanWait() = runTest {
        for ((first, second) in listOf(RequestKind.PICTURE to RequestKind.DETAILS, RequestKind.DETAILS to RequestKind.PICTURE)) {
            val pacer = pacer()
            arrivals.clear()
            refused = setOf(first, second)
            assertFalse(ask(pacer, first))
            assertFalse(ask(pacer, second))
            assertFalse(ask(pacer, RequestKind.OPTIONAL))
            assertEquals(listOf(first, second), arrivals.map { it.first })
        }
    }

    /** What the live needs, its stream and the address it is asked for, goes on whatever was refused beside it. */
    @Test
    fun noRefusalHoldsBackWhatPlays() = runTest {
        val others = RequestKind.entries - RequestKind.NEEDED
        for (code in listOf(403, 429, 503)) for (first in others) for (second in others - first) {
            val pacer = pacer()
            status = code
            refused = setOf(first, second)
            ask(pacer, first)
            ask(pacer, second)
            // For the browsing and for the sheets, it is one request: refused twice, it says nothing of the others.
            val isOne = setOf(first, second) == setOf(RequestKind.DETAILS, RequestKind.BROWSED) && code != 429
            assertEquals(!isOne, pacer.resting("panel.invalid", 80), "$first then $second: $code")

            delay(HostPacer.SPACING)
            val start = currentTime
            pacer.spaced("panel.invalid", 80)
            assertEquals(start, currentTime, "the stream waited after $first then $second: $code")
            assertTrue(ask(pacer, RequestKind.NEEDED), "$first then $second: $code")
            assertTrue(currentTime - start <= HostPacer.SPACING.inWholeMilliseconds + 100)
        }
    }

    @Test
    fun twoKindsRefusedOnAServerThatAnswersHoldBackThemselvesAlone() = runTest {
        val pacer = pacer()
        refused = setOf(RequestKind.PICTURE, RequestKind.DETAILS)
        assertFalse(ask(pacer, RequestKind.PICTURE))
        assertTrue(ask(pacer, RequestKind.OPTIONAL))
        assertFalse(ask(pacer, RequestKind.DETAILS))
        assertTrue(ask(pacer, RequestKind.OPTIONAL))
        assertFalse(ask(pacer, RequestKind.PICTURE))
        assertFalse(ask(pacer, RequestKind.DETAILS))
        assertEquals(2, arrivals.size - askedOf(RequestKind.OPTIONAL))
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
    fun afterRefusedDetailsOneRequestAloneTriesAServerThatRefusesAll() = runTest {
        for (next in listOf(RequestKind.OPTIONAL, RequestKind.PICTURE)) {
            val pacer = pacer()
            arrivals.clear()
            refused = RequestKind.entries.toSet() - RequestKind.NEEDED
            repeat(5) { backgroundScope.launch { ask(pacer, RequestKind.DETAILS) } }
            advanceTimeBy(150)
            repeat(5) { backgroundScope.launch { ask(pacer, next, takes = 2_000) } }
            runCurrent()
            repeat(5) { n -> backgroundScope.launch { ask(pacer, if (n % 2 == 0) RequestKind.OPTIONAL else RequestKind.PICTURE, takes = 2_000) } }
            advanceTimeBy(1.minutes)
            assertEquals(listOf(RequestKind.DETAILS, next), arrivals.map { it.first })
        }
    }

    @Test
    fun aServerThatRefusesAllIsAskedNoMoreThanTwiceARest() = runTest {
        assertTrue(mostWithinARest(listOf(RequestKind.PICTURE, RequestKind.OPTIONAL), takes = 100) <= 2)
    }

    /** Whoever asks first, and however slow the refusals are: those under way when the first one comes cannot be taken back. */
    @Test
    fun theDetailsAddNoRequestToAServerThatRefusesAll() = runTest {
        for (takes in listOf(100L, 400L, 1_000L, 5_000L)) {
            val without = mostWithinARest(listOf(RequestKind.PICTURE, RequestKind.OPTIONAL), takes)
            val kinds = listOf(RequestKind.PICTURE, RequestKind.DETAILS, RequestKind.OPTIONAL)
            val orders = kinds.flatMap { one -> (kinds - one).flatMap { two -> listOf(listOf(one, two) + (kinds - one - two)) } } + listOf(kinds.take(2))
            orders.forEach { order -> assertTrue(mostWithinARest(order, takes) <= without, "$order, refused in $takes ms: more than $without") }
        }
    }

    /** The most requests a server that refuses them all sees within a rest, over four of them, asked every second for each of [kinds] in turn by twenty. */
    private suspend fun TestScope.mostWithinARest(kinds: List<RequestKind>, takes: Long): Int {
        val pacer = pacer()
        arrivals.clear()
        refused = kinds.toSet()
        val asking = List(20) { n -> backgroundScope.launch { while (true) { ask(pacer, kinds[n % kinds.size], takes); delay(1.seconds) } } }
        delay(20.minutes)
        asking.forEach { it.cancelAndJoin() }
        val times = arrivals.map { it.second }
        val window = HostPacer.REST.inWholeMilliseconds
        return times.maxOf { from -> times.count { it >= from && it < from + window } }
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
    fun aRequestThatFollowsStartsAtOnceAndTheNextIsSpacedFromIt() = runTest {
        val pacer = pacer()
        pacer.spaced(panel.host, panel.port)
        delay(100)
        pacer.spaced(panel.host, panel.port, follows = HostPacer.Opening())
        assertEquals(100, currentTime)
        pacer.spaced(panel.host, panel.port)
        assertEquals(350, currentTime)
    }

    /** However long a server takes to answer, and with other requests waiting all along. */
    @Test
    fun noSecondHoldsMoreThanSixRequestsHoweverTheOpeningsCome() {
        for (answer in listOf(0L, 40L, 240L, 700L, 1_490L, 1_600L)) for (watched in listOf(0L, 130L, 1_000L, 1_500L, 1_760L)) runTest {
            val pacer = pacer()
            repeat(200) { backgroundScope.launch { ask(pacer, RequestKind.NEEDED, takes = 10) } }
            val starts = mutableListOf<Long>()
            repeat(20) {
                val opening = HostPacer.Opening()
                for (follows in listOf(null, opening, opening)) {
                    pacer.spaced(panel.host, panel.port, follows)
                    starts += currentTime
                    delay(answer)
                }
                delay(watched)
            }
            val all = (starts + arrivals.map { it.second }).sorted()
            arrivals.clear()
            assertTrue(starts.zipWithNext().any { (one, next) -> next - one < 250 } || answer >= 250, "none followed")
            val most = all.maxOf { from -> all.count { it in from until from + 1_000 } }
            assertTrue(most <= 6, "$most with $answer ms to answer and $watched ms watched")
        }
    }

    @Test
    fun theOpeningsThatComeFastAreSpacedAsBefore() = runTest {
        val pacer = pacer()
        suspend fun open(): Long {
            val from = currentTime
            val opening = HostPacer.Opening()
            for (follows in listOf(null, opening, opening)) pacer.spaced(panel.host, panel.port, follows)
            return currentTime - from
        }
        assertEquals(0, open())
        delay(1_000)
        assertEquals(500, open(), "too soon")
        assertEquals(1_500, currentTime)
        assertEquals(250, open(), "its first alone waits, for the one before")
    }

    @Test
    fun anOpeningIsToldBeforehandWhetherItsRequestsFollow() = runTest {
        val pacer = pacer()
        val (first, second) = List(2) { HostPacer.Opening() }
        assertTrue(pacer.letsFollow(panel.host, panel.port, first))
        for (follows in listOf(null, first)) pacer.spaced(panel.host, panel.port, follows)
        assertTrue(pacer.letsFollow(panel.host, panel.port, first), "its third too")
        delay(HostPacer.BETWEEN_OPENINGS.inWholeMilliseconds - 1)
        assertFalse(pacer.letsFollow(panel.host, panel.port, second), "too soon")
        delay(1)
        assertTrue(pacer.letsFollow(panel.host, panel.port, second))
        pacer.failed(panel.host, panel.port, 503)
        assertFalse(pacer.letsFollow(panel.host, panel.port, second), "it refused")
    }

    @Test
    fun nothingFollowsAtOnceOnAServerThatRefused() = runTest {
        val pacer = pacer()
        pacer.spaced(panel.host, panel.port)
        pacer.failed(panel.host, panel.port, 503)
        pacer.spaced(panel.host, panel.port, follows = HostPacer.Opening())
        assertEquals(250, currentTime)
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
