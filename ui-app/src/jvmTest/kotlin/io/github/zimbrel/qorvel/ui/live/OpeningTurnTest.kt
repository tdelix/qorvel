package io.github.zimbrel.qorvel.ui.live

import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.tv.player.FakePlaybackEngine
import io.github.zimbrel.qorvel.tv.player.PlaybackItem
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The first channel of an opening and what is late, over a simulated engine. Fictive values only. */
@OptIn(ExperimentalCoroutinesApi::class)
class OpeningTurnTest {
    private val one = Channel("s", "1")
    private val two = Channel("s", "2")
    private var late = emptySet<String>()
    private var takes = Duration.ZERO

    /** When each address was asked for, in milliseconds. */
    private val asked = mutableListOf<Pair<Channel, Long>>()
    private var isPlaying = false
    private var began = 0
    private val givenBack = mutableListOf<Set<String>>()

    private lateinit var turn: OpeningTurn

    private fun TestScope.open(): LiveHolder<Any> {
        turn = OpeningTurn(backgroundScope, { began++; late }, { delay(takes) }, { delay(1.seconds); givenBack += it })
        val live = LiveHolder<Any>(
            backgroundScope,
            engineFactory = { FakePlaybackEngine<Any>() },
            itemOf = { channel -> turn.before(channel); asked += channel to currentTime; PlaybackItem("http://stream.invalid/${channel.key}") },
            whilePlaying = { turn.over(); isPlaying = true; try { awaitCancellation() } finally { isPlaying = false } },
        )
        turn.opened()
        live.open(one, listOf(one, two))
        runCurrent()
        return live
    }

    @Test
    fun theChannelPlaysAtOnceWhenNothingIsLate() = runTest {
        open()

        assertEquals(listOf(one to 0L), asked)
        assertTrue(isPlaying && turn.mayUpdate.value)
    }

    @Test
    fun theChannelWaitsForWhatIsLateWithoutHoldingItsConnections() = runTest {
        late = setOf("s")
        takes = 3.seconds
        open()

        assertTrue("the refreshes may run", turn.mayUpdate.value)
        advanceTimeBy(2.seconds)
        assertFalse("they would give way", isPlaying)
        assertEquals(emptyList<Any>(), asked)

        advanceTimeBy(1.seconds)
        runCurrent()
        assertEquals(listOf(one to 3_000L), asked)
        assertTrue(isPlaying)
    }

    @Test
    fun theChannelDoesNotWaitForWhatTakesLong() = runTest {
        late = setOf("s")
        takes = 60.seconds
        open()

        advanceTimeBy(9.seconds)

        assertEquals(listOf(one to 8_000L), asked)
        assertTrue("the refreshes give way from then on", isPlaying)
    }

    @Test
    fun anotherChannelTouchedPlaysAtOnce() = runTest {
        late = setOf("s")
        takes = 60.seconds
        val live = open()
        advanceTimeBy(1.seconds)

        live.session!!.tune(two)
        runCurrent()

        assertEquals(listOf(two to 1_000L), asked)
        assertTrue(isPlaying)
    }

    @Test
    fun theSameChannelTouchedPlaysAtOnce() = runTest {
        late = setOf("s")
        takes = 60.seconds
        val live = open()
        advanceTimeBy(1.seconds)

        turn.skip()
        live.session!!.tune(one)
        runCurrent()

        assertEquals(listOf(one to 1_000L), asked)
        assertTrue(isPlaying)
    }

    @Test
    fun nothingIsRefreshedNorPlayedBehindAnotherApp() = runTest {
        late = setOf("s")
        takes = 3.seconds
        val live = open()
        advanceTimeBy(1.seconds)

        turn.left()
        live.release()
        advanceTimeBy(60.seconds)
        runCurrent()

        assertFalse(turn.mayUpdate.value)
        assertEquals(emptyList<Any>(), asked)
        assertFalse(isPlaying)
    }

    /** The next opening has its own turn, whatever became of the one before. */
    @Test
    fun theAppIsBack() = runTest {
        val live = open()
        turn.left()
        live.release()
        late = setOf("s")
        takes = 2.seconds
        turn.opened()
        // Said twice by the system: one opening.
        turn.opened()
        live.open(two, listOf(two))
        runCurrent()
        assertEquals(2, began)
        assertEquals("not yet", 1, asked.size)

        advanceTimeBy(2.seconds)
        runCurrent()

        assertEquals("the channel last watched", one to 2_000L, asked.last())
    }

    /** The screen went dark over the small window, then came back: its picture waits for nothing, and nothing is refreshed beside it. */
    @Test
    fun theSmallWindowFoundAgainSpendsNoTurnNorDoTheScreensBesideWhatPlays() = runTest {
        late = setOf("s")
        takes = 3.seconds
        turn = OpeningTurn(backgroundScope, { began++; late }, { delay(takes) }, {})
        turn.alone(true)
        turn.opened()
        turn.before(one)
        assertEquals("the channel does not wait", 0L, currentTime)
        runCurrent()
        assertEquals(0, began)
        assertFalse(turn.mayUpdate.value)

        turn.alone(false)
        runCurrent()
        assertEquals("what is late would give way to what plays, its turn spent", 0, began)
        assertTrue("the refreshes come as beside any channel", turn.mayUpdate.value)
        turn.before(one)
        assertEquals("the channel that plays is not held back", 0L, currentTime)

        // Small and back again: the same opening.
        turn.alone(true)
        turn.alone(false)
        runCurrent()
        assertEquals(0, began)
        turn.left()
        turn.alone(false)
        runCurrent()
        assertFalse("nothing behind another app", turn.mayUpdate.value)
        turn.opened()
        runCurrent()
        assertEquals("the next opening has it", 1, began)
    }

    @Test
    fun whatIsCutAsTheAppIsLeftIsGivenBackBeforeTheNextOpening() = runTest {
        late = setOf("s")
        takes = 3.seconds
        val live = open()
        advanceTimeBy(1.seconds)

        turn.left()
        live.release()
        turn.opened()
        runCurrent()
        assertEquals("not before it was given back", 1, began)
        advanceTimeBy(1.seconds)
        runCurrent()

        assertEquals(listOf(setOf("s")), givenBack)
        assertEquals(2, began)
        assertTrue(turn.mayUpdate.value)
    }

    /** Its turn went to the channel, or to its end: it had it. */
    @Test
    fun whatTheChannelCutOrWhatIsOverIsNotGivenBack() = runTest {
        late = setOf("s")
        takes = 60.seconds
        val live = open()
        turn.skip()
        runCurrent()
        turn.left()
        live.release()
        runCurrent()

        turn.opened()
        runCurrent()
        advanceTimeBy(9.seconds)
        turn.left()
        runCurrent()

        takes = 1.seconds
        turn.opened()
        runCurrent()
        advanceTimeBy(2.seconds)
        turn.left()
        advanceTimeBy(2.seconds)
        assertEquals(emptyList<Any>(), givenBack)
    }

    /** The screen switched on over the small window, where nothing is refreshed. */
    @Test
    fun openedInTheSmallWindowNothingIsWaitedForAndTheTurnIsKept() = runTest {
        val live = open()
        turn.left()
        live.release()
        runCurrent()
        late = setOf("s")
        takes = 60.seconds

        turn.alone(true)
        turn.opened()
        live.open(one, listOf(one))
        runCurrent()
        assertEquals("at once", 2, asked.size)
        assertEquals("the turn is not taken", 1, began)
        assertFalse(turn.mayUpdate.value)

        turn.left()
        live.release()
        turn.alone(false)
        turn.opened()
        runCurrent()
        assertEquals(2, began)
    }

    /** Reading what is late is part of the wait. */
    @Test
    fun whatTakesLongToBeKnownHoldsNoChannelBackLonger() = runTest {
        var reading = 30.seconds
        val waited = mutableListOf<Set<String>>()
        turn = OpeningTurn(backgroundScope, { delay(reading); setOf("s") }, { waited += it; awaitCancellation() }, { givenBack += it })
        turn.opened()
        turn.before(one)
        assertEquals(8_000L, currentTime)
        assertFalse("not before it is known what they are", turn.mayUpdate.value)
        advanceTimeBy(23.seconds)
        assertTrue(turn.mayUpdate.value)
        assertEquals("nothing waits any more", emptyList<Any>(), waited)
        assertEquals("a turn without any wait is none", listOf(setOf("s")), givenBack)

        turn.left()
        reading = 6.seconds
        turn.opened()
        val from = currentTime
        turn.before(one)
        assertEquals("both together", 8_000L, currentTime - from)
        assertEquals(1, waited.size)

        turn.left()
        turn.opened()
        runCurrent()
        turn.skip()
        val again = currentTime
        turn.before(one)
        assertEquals("the viewer does not wait", again, currentTime)
        assertEquals("the second had its wait", 1, givenBack.size)
        turn.left()
        advanceTimeBy(7.seconds)
        assertEquals("left before any of it could come", 2, givenBack.size)
    }

    @Test
    fun aWaitThatFailsHoldsNoChannelBack() = runTest {
        turn = OpeningTurn(backgroundScope, { setOf("s") }, { error("fictive") }, { error("fictive") })
        turn.opened()
        turn.before(one)
        turn.left()
        runCurrent()
        turn.opened()
        turn.before(one)
        assertTrue(turn.mayUpdate.value)
    }

    @Test
    fun whatCannotBeReadHoldsNoChannelBack() = runTest {
        turn = OpeningTurn(backgroundScope, { error("fictive") }, { awaitCancellation() }, {})
        turn.opened()

        turn.before(one)

        assertTrue(turn.mayUpdate.value)
    }
}
