package io.github.zimbrel.qorvel.core.epg

import io.github.zimbrel.qorvel.core.db.ListedProgramme
import io.github.zimbrel.qorvel.core.db.OnAir
import io.github.zimbrel.qorvel.core.db.ShownProgramme
import io.github.zimbrel.qorvel.core.net.NetException
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.sources.ShortProgramme
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/** What a provider says is on, for the channels no guide covers. Fictive values only. */
@OptIn(ExperimentalCoroutinesApi::class)
class ShortGuidesTest {
    private val testScope = TestScope()

    private val clock = object : Clock {
        var jump = Duration.ZERO
        override fun now(): Instant = NOW + testScope.testScheduler.currentTime.milliseconds + jump
    }

    /** The channels asked for, in order, and what each is answered. */
    private val asked = mutableListOf<String>()
    private var answer: suspend (channel: Channel) -> List<ShortProgramme>? = { evening() }
    private val short = ShortGuides(testScope.backgroundScope, clock) { channel -> asked += channel.key; answer(channel) }

    private val one = Channel("source", "one")

    private fun programme(title: String, from: Duration, to: Duration) = ShortProgramme(NOW + from, NOW + to, title, "About $title")

    private fun evening() = listOf(
        programme("News", (-10).minutes, 10.minutes), programme("Film", 10.minutes, 2.hours),
        programme("Show", 2.hours, 3.hours), programme("Night", 3.hours, 4.hours),
    )

    private fun shown(title: String, from: Duration, to: Duration) = ShownProgramme(NOW + from, NOW + to, title, null, emptyList())

    private fun <T> TestScope.read(flow: Flow<T>): MutableList<T> = mutableListOf<T>().also { seen -> backgroundScope.launch { flow.collect { seen += it } } }

    private fun TestScope.show(): Job = backgroundScope.launch { short.whileShown() }

    private fun TestScope.pass(time: Duration) {
        advanceTimeBy(time)
        runCurrent()
    }

    private fun onAir(channel: Channel = one, guide: OnAir = OnAir.NOTHING) = short.onAir(channel, MutableStateFlow(guide))

    private fun OnAir.titles() = listOf(current?.title) + next.map { it.title }

    private fun test(body: suspend TestScope.() -> Unit) = testScope.runTest(testBody = body)

    @Test
    fun aChannelWithoutAProgrammeShowsThatOfTheProviderAsTimeGoesBy() = test {
        show()
        val seen = read(onAir())
        runCurrent()
        assertEquals(listOf(OnAir.NOTHING), seen)

        pass(1.seconds)
        assertEquals(listOf("News", "Film", "Show"), seen.last().titles())
        assertEquals(ShownProgramme(NOW - 10.minutes, NOW + 10.minutes, "News", "About News", emptyList()), seen.last().current)
        assertNull(seen.last().guideChannel)

        pass(10.minutes)
        assertEquals(listOf("Film", "Show", "Night"), seen.last().titles())
        assertEquals(3, seen.size, "each is told once")
        assertEquals(listOf("one"), asked)
    }

    /** As in a guide, the first one is kept: two that start together would stand for one and the same in a list. */
    @Test
    fun aProgrammeGivenTwiceIsShownOnce() = test {
        show()
        answer = { evening().flatMap { listOf(it, it.copy(title = "${it.title} again")) } }
        val seen = read(onAir())
        val listed = read(short.around(one, MutableStateFlow(OnAir.NOTHING), MutableStateFlow(emptyList())))

        pass(1.seconds)

        assertEquals(listOf("News", "Film", "Show"), seen.last().titles())
        assertEquals(listOf("News", "Film", "Show", "Night"), listed.last().map { it.title })
    }

    /** A hole in a guide is what the guide says. */
    @Test
    fun aChannelTheGuideCoversIsNeverAskedFor() = test {
        show()
        val now = read(onAir(guide = OnAir("one.fr", shown("Guide", (-1).hours, 1.hours), emptyList())))
        val later = read(onAir(guide = OnAir("one.fr", null, listOf(shown("Later", 1.hours, 2.hours)))))

        pass(2.hours)

        assertEquals(emptyList(), asked)
        assertEquals(listOf("Guide"), now.single().titles())
        assertEquals(listOf(null, "Later"), later.single().titles())
    }

    @Test
    fun theGuideThatArrivesTakesOver() = test {
        show()
        val guide = MutableStateFlow(OnAir.NOTHING)
        val seen = read(short.onAir(one, guide))
        pass(1.seconds)
        assertEquals("News", seen.last().current?.title)

        guide.value = OnAir("one.fr", shown("Guide", (-1).hours, 5.hours), emptyList())
        pass(5.hours)

        assertEquals(listOf("Guide"), seen.last().titles())
        assertEquals(listOf("one"), asked)
    }

    @Test
    fun aChannelReadTwiceAtOnceIsAskedForOnce() = test {
        show()
        answer = { delay(2.seconds); evening() }
        val seen = List(2) { read(onAir()) }

        pass(5.seconds)

        assertEquals(listOf("one"), asked)
        seen.forEach { assertEquals("News", it.last().current?.title) }
        assertEquals("News", read(onAir()).also { runCurrent() }.first().current?.title, "known at once from then on")
    }

    @Test
    fun noMoreThanTwoAreAskedForAtATime() = test {
        show()
        var running = 0
        var most = 0
        answer = { running++; most = maxOf(most, running); delay(1.seconds); running--; emptyList() }
        repeat(7) { read(onAir(Channel("source", "$it"))) }

        pass(10.seconds)

        assertEquals(7, asked.size)
        assertEquals(2, most)
    }

    /**
     * A provider that refuses one request is not asked anything for a while, whatever the channel: a burst of requests it refuses
     * may have the account barred. What is on screen is asked again after the rest.
     */
    @Test
    fun aProviderThatFailsIsLeftAloneForAWhile() = test {
        show()
        answer = { throw IOException("fictive") }
        val seen = List(6) { read(onAir(Channel("source", "$it"))) }

        pass(5.seconds)
        val refused = asked.size
        assertTrue(refused in 1..2, "asked $refused times")

        answer = { evening() }
        pass(4.minutes)
        assertEquals(refused, asked.size, "asked during the rest")

        pass(2.minutes)
        assertEquals(6, asked.size)
        assertEquals("News", seen.last().last().current?.title)
    }

    /** A request stopped because the app went behind another is no failure of the provider: back in front, it is asked again soon. */
    @Test
    fun aRequestStoppedBehindAnotherAppIsNoFailure() = test {
        show()
        var stopped = false
        answer = { if (stopped) evening() else throw NetException.Behind().also { stopped = true } }
        val seen = read(onAir())

        pass(10.seconds)
        assertEquals(listOf("one", "one"), asked)
        assertEquals("News", seen.last().current?.title)
    }

    /** A request that was not sent is no answer: the programme comes as soon as the server may be asked, not a rest or half an hour later. */
    @Test
    fun aServerLeftAloneIsAskedForItsProgrammesOnceItHasRested() = test {
        show()
        pass(4.minutes)
        answer = { if (testScheduler.currentTime < 5.minutes.inWholeMilliseconds) throw NetException.Resting() else evening() }
        val seen = List(2) { read(onAir(Channel("source", "$it"))) }

        pass(1.minutes - 1.seconds)
        seen.forEach { assertEquals(OnAir.NOTHING, it.single()) }

        pass(5.seconds)
        seen.forEach { assertEquals("News", it.last().current?.title) }
    }

    /** The rest is that of the provider which failed: the other sources go on being asked. */
    @Test
    fun anotherSourceIsAskedDuringTheRestOfAProviderThatFailed() = test {
        show()
        answer = { channel -> if (channel.sourceId == "failing") throw IOException("fictive") else evening() }
        read(onAir(Channel("failing", "1")))
        pass(5.seconds)
        read(onAir(Channel("failing", "2")))
        val other = read(onAir(Channel("other", "3")))
        pass(5.seconds)

        assertEquals(listOf("1", "3"), asked)
        assertEquals("News", other.last().current?.title)
    }

    /** Through channels that go by, none is asked for; what was asked of the provider is not asked again. */
    @Test
    fun aChannelLeftAtOnceIsNotAskedForAndARequestGoesToItsEnd() = test {
        show()
        answer = { delay(2.seconds); evening() }
        backgroundScope.launch { onAir().collect {} }.also { pass(200.milliseconds) }.cancel()
        pass(5.seconds)
        assertEquals(emptyList(), asked)

        backgroundScope.launch { onAir().collect {} }.also { pass(1.seconds) }.cancel()
        assertEquals(listOf("one"), asked)
        val seen = read(onAir())
        pass(5.seconds)
        assertEquals("News", seen.last().current?.title)
        assertEquals(listOf("one"), asked)
    }

    @Test
    fun nothingIsAskedForBehindAnotherApp() = test {
        val seen = read(onAir())
        pass(5.minutes)
        assertEquals(emptyList(), asked)

        val screen = show()
        pass(1.seconds)
        assertEquals("News", seen.last().current?.title)

        screen.cancel()
        pass(10.hours)
        assertEquals(listOf("one"), asked)
    }

    @Test
    fun aChannelThatGotNothingIsAskedForAgainMuchLaterOnly() = test {
        show()
        val answers = listOf<suspend (Channel) -> List<ShortProgramme>?>(
            { emptyList() }, { throw IOException("fictive") }, { delay(5.minutes); evening() }, { evening() },
        )
        answer = { answers[asked.size - 1](it) }
        val seen = read(onAir())

        for (times in 1..3) {
            pass(29.minutes)
            assertEquals(times, asked.size)
            assertEquals(OnAir.NOTHING, seen.single())
            pass(90.seconds)
        }
        assertEquals(4, asked.size)
        assertEquals("Film", seen.last().current?.title)
    }

    /** Nothing new is no reason to forget what is still true. */
    @Test
    fun aProgrammeStaysOnWhenItsProviderNoLongerAnswers() = test {
        show()
        answer = { if (asked.size == 1) listOf(programme("Film", (-5).minutes, 2.hours)) else emptyList() }
        val seen = read(onAir())

        pass(40.minutes)

        assertEquals(2, asked.size)
        assertEquals("Film", seen.last().current?.title)
        pass(20.minutes - 5.seconds)
        assertEquals(2, asked.size, "it waits all the same")
        pass(1.hours + 1.minutes)
        assertEquals(OnAir.NOTHING, seen.last())
    }

    @Test
    fun aProgrammeThatIsOverGoesBeforeTheNextAnswer() = test {
        show()
        // Over the very moment its channel is asked for again.
        answer = { if (asked.size == 1) listOf(programme("Film", (-5).minutes, 30.minutes + 400.milliseconds)) else { delay(9.seconds); emptyList() } }
        val seen = read(onAir())
        pass(30.minutes)
        assertEquals("Film", seen.last().current?.title)

        pass(1.seconds)

        assertEquals(2, asked.size)
        assertNull(seen.last().current)
    }

    /** Those that waited for their turn do not go through once the app is behind. */
    @Test
    fun whatWaitsForItsTurnIsNotAskedForBehindAnotherApp() = test {
        val screen = show()
        answer = { delay(5.seconds); emptyList() }
        repeat(6) { read(onAir(Channel("source", "$it"))) }
        pass(1.seconds)
        assertEquals(2, asked.size)

        screen.cancel()
        pass(10.minutes)

        assertEquals(2, asked.size)
        show()
        pass(20.seconds)
        assertEquals(6, asked.size)
    }

    /** A provider that ignores how many are asked for. */
    @Test
    fun aFewProgrammesOfAnAnswerAreKept() = test {
        show()
        answer = { List(1_000) { programme("$it", (it - 100).minutes, (it - 99).minutes) } }
        val seen = read(short.around(one, MutableStateFlow(OnAir.NOTHING), MutableStateFlow(emptyList())))

        pass(1.seconds)

        assertEquals((100..107).map { "$it" }, seen.last().map { it.title })
    }

    /** A request that hangs holds no other back for long. */
    @Test
    fun aRequestWithoutAnAnswerIsGivenUp() = test {
        show()
        answer = { if (it.key.startsWith("slow")) delay(10.minutes); evening() }
        repeat(2) { read(onAir(Channel("source", "slow$it"))) }
        val seen = read(onAir())

        pass(15.seconds)

        assertEquals("News", seen.last().current?.title)
    }

    @Test
    fun anAnswerIsKeptAsLongAsItTellsWhatIsNext() = test {
        show()
        val seen = read(onAir())

        pass(3.hours - 1.minutes)
        assertEquals(1, asked.size)

        pass(2.minutes)
        assertEquals(2, asked.size, "the last one is on air")
        assertEquals("Night", seen.last().current?.title)
    }

    /** A portal has no session until a channel plays. */
    @Test
    fun aChannelThatCannotBeAskedForYetIsTriedAgainSoon() = test {
        show()
        answer = { if (asked.size < 3) null else evening() }
        val seen = read(onAir())

        pass(10.seconds)

        assertEquals("News", seen.last().current?.title)
        assertEquals(3, asked.size)
    }

    /** A portal nothing plays from, for hours: the line is told once, and the tries stop with the screen. */
    @Test
    fun aChannelThatCannotBeAskedForChangesNothingOnScreen() = test {
        val screen = show()
        answer = { null }
        val line = read(onAir())
        val column = read(short.around(one, MutableStateFlow(OnAir.NOTHING), MutableStateFlow(emptyList())))

        pass(10.minutes)

        assertEquals(listOf(OnAir.NOTHING), line)
        assertEquals(listOf(emptyList()), column)
        screen.cancel()
        pass(5.seconds)
        val tries = asked.size
        pass(10.hours)
        assertEquals(tries, asked.size, "behind another app")
    }

    @Test
    fun aClockSetBackHasItAskedForAgain() = test {
        show()
        read(onAir())
        pass(1.minutes)
        clock.jump = (-1).hours

        pass(1.minutes)

        assertEquals(2, asked.size)
    }

    /** Their column never says other than the line beside it. */
    @Test
    fun theProgrammesOfAChannelFollowWhatItsLineShows() = test {
        show()
        val past = listOf(ListedProgramme(NOW - 3.hours, NOW - 2.hours, "Past"))
        fun around(guide: OnAir, programmes: List<ListedProgramme>) = read(short.around(one, MutableStateFlow(guide), MutableStateFlow(programmes)))
        val without = around(OnAir.NOTHING, past)
        val covered = around(OnAir("one.fr", null, listOf(shown("Tomorrow", 10.hours, 11.hours))), emptyList())
        runCurrent()
        assertEquals(listOf(past), without)

        pass(1.seconds)

        assertEquals(listOf("News", "Film", "Show", "Night"), without.last().map { it.title })
        assertEquals(ListedProgramme(NOW - 10.minutes, NOW + 10.minutes, "News"), without.last().first())
        assertEquals(listOf(emptyList()), covered)
        assertEquals(listOf("one"), asked)
    }

    private companion object {
        val NOW = Instant.fromEpochSeconds(1_797_249_600)
    }
}
