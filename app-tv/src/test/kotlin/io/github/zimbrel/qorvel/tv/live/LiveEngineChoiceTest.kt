package io.github.zimbrel.qorvel.tv.live

import io.github.zimbrel.qorvel.core.catchup.ReplaySlot
import io.github.zimbrel.qorvel.core.device.EngineChoice
import io.github.zimbrel.qorvel.core.net.NetException
import io.github.zimbrel.qorvel.tv.player.FakePlaybackEngine
import io.github.zimbrel.qorvel.tv.player.PlaybackError
import io.github.zimbrel.qorvel.tv.player.PlaybackItem
import io.github.zimbrel.qorvel.tv.player.PlaybackState
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/**
 * Which engine reads a line, chosen by the viewer alone: a format Media3 cannot read has libVLC proposed, and nothing ever goes from one
 * engine to the other by itself. Over a fake engine in virtual time: `a` stands for `a`, `a-hd` and `a-sd`; `b` is alone.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class LiveEngineChoiceTest {
    private val engine = FakePlaybackEngine<Any>()
    private val wanted = MutableStateFlow(openLive("b"))
    private val choice = MutableStateFlow(EngineChoice.AUTOMATIC)
    private val asked = mutableListOf<String>()

    /** Whether [choice] was made on another device. */
    private var isFromElsewhere = false

    /** What the engine did as each address was asked. */
    private val states = mutableListOf<PlaybackState>()
    private val blocked = MutableStateFlow<LivePlayback.Blocked?>(null)
    private var addressFails: Exception? = null
    private lateinit var player: LivePlayer<String>

    private fun test(line: String = "b", body: suspend TestScope.() -> Unit) = runTest {
        wanted.value = openLive(line)
        player = LivePlayer(
            engine, wanted, blockedBy = { _, _ -> blocked },
            replayOf = { channel, _, from ->
                asked += "replay $channel"
                ReplayItem(PlaybackItem("http://stream.invalid/replay/$channel"), from, fromAnyTime = true)
            },
            qualitiesOf = { if (it == "a") listOf("a", "a-hd", "a-sd") else emptyList() },
            timeSource = testScheduler.timeSource,
            engineOf = { choice },
            waits = { isFromElsewhere },
        ) { quality ->
            asked += quality
            states += engine.state.value
            addressFails?.let { throw it }
            PlaybackItem("http://stream.invalid/$quality")
        }
        backgroundScope.launch { player.run() }
        runCurrent()
        body()
    }

    private fun TestScope.pass(time: Duration = Duration.ZERO) {
        advanceTimeBy(time)
        runCurrent()
    }

    private fun TestScope.fail(error: PlaybackError, status: Int? = null) {
        engine.fail(error, status)
        runCurrent()
    }

    private val offers get() = (player.playback.value as? LivePlayback.Failed)?.offersLibVlc == true

    @Test
    fun aFormatThatCannotBeReadHasLibVlcProposedAndNothingMore() = test {
        assertEquals(EngineChoice.AUTOMATIC, engine.item?.engine)
        fail(PlaybackError.FORMAT)
        assertEquals(LivePlayback.Failed(LiveFailure.Stream(PlaybackError.FORMAT), retrying = false, offersLibVlc = true), player.playback.value)
        pass(10.minutes)
        assertEquals("nothing by itself", listOf("b"), asked)
    }

    @Test
    fun acceptedItPlaysOnceWithLibVlcAndIsNeverProposedAgain() = test {
        fail(PlaybackError.FORMAT)
        choice.value = EngineChoice.LIBVLC
        // A second press before the screen changed.
        choice.value = EngineChoice.LIBVLC
        pass()
        assertEquals(listOf("b", "b"), asked)
        assertEquals(EngineChoice.LIBVLC, engine.item?.engine)
        assertEquals(LivePlayback.Playing, player.playback.value)

        fail(PlaybackError.FORMAT)
        assertFalse(offers)
        pass(10.minutes)
        assertEquals("no way back to the other by itself", listOf("b", "b"), asked)
        player.retry()
        pass()
        assertEquals("the same engine for who tries again", EngineChoice.LIBVLC, engine.item?.engine)
    }

    @Test
    fun theNetworkTheProviderAndTheDecoderChangeNothing() {
        for ((error, status) in listOf(PlaybackError.NETWORK to null, PlaybackError.NETWORK to 404, PlaybackError.LIMIT_REACHED to 403, PlaybackError.DECODER to null)) test {
            fail(error, status)
            assertFalse("$error $status", offers)
            pass(5.minutes)
            assertFalse("$error $status", offers)
            assertEquals(EngineChoice.AUTOMATIC, engine.item?.engine)
        }
        addressFails = NetException.HttpStatus(403)
        test { assertTrue(player.playback.value is LivePlayback.Failed); assertFalse(offers) }
    }

    @Test
    fun media3ChosenByTheViewerIsNotQuestioned() {
        choice.value = EngineChoice.MEDIA3
        test {
            fail(PlaybackError.FORMAT)
            assertFalse(offers)
        }
    }

    /** Its other qualities come first: one that plays is all that was wanted. */
    @Test
    fun aLineGoesThroughItsQualitiesThenGoesBackToTheOneAskedFor() = test("a") {
        fail(PlaybackError.FORMAT)
        assertEquals("a-hd", wanted.value.variant)
        assertFalse(offers)
        fail(PlaybackError.FORMAT)
        fail(PlaybackError.DECODER)
        assertTrue("two of them had a format it cannot read", offers)
        assertEquals(listOf("a", "a-hd", "a-sd"), asked)

        choice.value = EngineChoice.LIBVLC
        pass()
        assertEquals(listOf("a", "a-hd", "a-sd", "a"), asked)
        assertEquals(null, wanted.value.variant)
        assertEquals(EngineChoice.LIBVLC, engine.item?.engine)

        repeat(3) { fail(PlaybackError.FORMAT) }
        pass(10.minutes)
        assertEquals("each quality once, with an end", listOf("a", "a-hd", "a-sd", "a", "a-hd", "a-sd"), asked)
        assertFalse(offers)
    }

    /** From the menu, over the channel that plays on in the window. */
    @Test
    fun aChoiceMadeWhileItPlaysOpensItAgainOnceItIsClosed() = test {
        pass(20.seconds)
        choice.value = EngineChoice.LIBVLC
        pass()
        assertEquals(EngineChoice.LIBVLC, engine.item?.engine)
        assertEquals(listOf(PlaybackState.Idle, PlaybackState.Idle), states)
        choice.value = EngineChoice.AUTOMATIC
        pass()
        assertEquals(3, asked.size)
        pass(1.minutes)
        assertEquals(3, asked.size)
    }

    private fun TestScope.chosenElsewhere(engine: EngineChoice) {
        isFromElsewhere = true
        choice.value = engine
        pass()
    }

    @Test
    fun aChoiceMadeElsewhereLeavesWhatPlaysAsItIsAndHoldsFromTheNextOpening() = test {
        pass(20.seconds)
        chosenElsewhere(EngineChoice.LIBVLC)
        pass(10.minutes)
        assertEquals("neither closed nor opened again", listOf("b"), asked)
        assertEquals(EngineChoice.AUTOMATIC, engine.item?.engine)
        assertEquals(LivePlayback.Playing, player.playback.value)

        wanted.value = openLive("c")
        pass()
        wanted.value = openLive("b")
        pass()
        assertEquals(listOf("b", "c", "b"), asked)
        assertEquals(EngineChoice.LIBVLC, engine.item?.engine)
    }

    @Test
    fun aChoiceMadeElsewhereHoldsOnceTheStreamIsOpenedAgain() = test {
        pass(20.seconds)
        chosenElsewhere(EngineChoice.LIBVLC)
        fail(PlaybackError.NETWORK)
        pass(1.minutes)
        assertEquals("opened again once, as it would have been", listOf("b", "b"), asked)
        assertEquals(EngineChoice.LIBVLC, engine.item?.engine)
    }

    @Test
    fun aChoiceMadeHereAfterOneMadeElsewhereIsTakenAtOnce() = test {
        pass(20.seconds)
        chosenElsewhere(EngineChoice.MEDIA3)
        assertEquals(listOf("b"), asked)
        isFromElsewhere = false
        choice.value = EngineChoice.LIBVLC
        pass()
        assertEquals(listOf("b", "b"), asked)
        assertEquals(EngineChoice.LIBVLC, engine.item?.engine)
    }

    @Test
    fun aChoiceMadeDuringAReconnectionTakesItsPlace() = test {
        repeat(2) { fail(PlaybackError.NETWORK) }
        assertEquals(LivePlayback.Reconnecting, player.playback.value)
        val before = asked.size
        choice.value = EngineChoice.LIBVLC
        pass()
        assertEquals(before + 1, asked.size)
        pass(5.minutes)
        assertEquals("the try that waited is gone", before + 1, asked.size)
    }

    @Test
    fun nothingIsAskedUnderAPauseNorForWhatIsBlocked() = test {
        wanted.value = wanted.value.copy(paused = true)
        pass()
        choice.value = EngineChoice.LIBVLC
        pass(1.minutes)
        assertEquals(1, asked.size)
        wanted.value = wanted.value.copy(paused = false)
        pass()
        assertEquals(2, asked.size)

        blocked.value = LivePlayback.Blocked(16)
        pass()
        choice.value = EngineChoice.AUTOMATIC
        pass(1.minutes)
        assertEquals(2, asked.size)
        assertEquals(blocked.value, player.playback.value)
    }

    @Test
    fun aReplayIsReadAsItsChannelAndGoesOnFromWhereItWas() {
        choice.value = EngineChoice.MEDIA3
        test {
            wanted.value = openReplay("b", LiveReplay(ReplaySlot(SAMPLE_TIME - 60.minutes, SAMPLE_TIME), "Film"))
            pass(5.minutes)
            assertEquals(EngineChoice.MEDIA3, engine.item?.engine)
            val seen = player.played.value
            assertTrue("$seen", seen > 4.minutes)
            choice.value = EngineChoice.LIBVLC
            pass()
            assertEquals(EngineChoice.LIBVLC, engine.item?.engine)
            assertEquals(listOf("b", "replay b", "replay b"), asked)
            assertEquals(seen, player.played.value)
        }
    }

    @Test
    fun aReplayOfAFormatThatCannotBeReadHasItProposedToo() = test {
        wanted.value = openReplay("b", LiveReplay(ReplaySlot(SAMPLE_TIME - 60.minutes, SAMPLE_TIME), "Film"))
        pass(5.minutes)
        fail(PlaybackError.FORMAT)
        assertTrue(offers)
    }
}
