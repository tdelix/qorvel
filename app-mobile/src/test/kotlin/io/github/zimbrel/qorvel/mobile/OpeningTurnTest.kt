package io.github.zimbrel.qorvel.mobile

import android.view.Surface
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

    private lateinit var turn: OpeningTurn

    private fun TestScope.open(): MobileLive {
        turn = OpeningTurn(backgroundScope, { began++; late }, { delay(takes) })
        val live = MobileLive(
            backgroundScope,
            engineFactory = { FakePlaybackEngine<Surface>() },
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

    @Test
    fun whatCannotBeReadHoldsNoChannelBack() = runTest {
        turn = OpeningTurn(backgroundScope, { error("fictive") }, { awaitCancellation() })
        turn.opened()

        turn.before(one)

        assertTrue(turn.mayUpdate.value)
    }
}
