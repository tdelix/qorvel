package io.github.zimbrel.qorvel.ui.live

import io.github.zimbrel.qorvel.tv.live.LivePlayback
import io.github.zimbrel.qorvel.tv.player.FakePlaybackEngine
import io.github.zimbrel.qorvel.tv.player.PlaybackItem
import io.github.zimbrel.qorvel.tv.player.PlaybackState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/**
 * The live screen's session over a simulated engine: never two streams at once, the last zap alone plays, nothing runs once the window
 * is closed. Fictive addresses only.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class LiveSessionTest {
    private val engine = FakePlaybackEngine<Any>()
    private val channels = MutableStateFlow(listOf("un", "deux", "trois", "quatre"))

    /** The addresses asked for, and what the engine did as each was: a stream open then is a second one beside the next. */
    private val asked = mutableListOf<String>()
    private val engineWhenAsked = mutableListOf<PlaybackState>()
    private var addressTakes = 0.milliseconds
    private var opened = 0

    private fun TestScope.session(first: String = "un") = LiveSession(backgroundScope, engine, channels, first) { channel ->
        asked += channel
        engineWhenAsked += engine.state.value
        delay(addressTakes)
        opened++
        PlaybackItem("http://stream.invalid/$channel/$opened")
    }

    @Test
    fun theChannelAskedForPlaysAfterOneRequest() = runTest {
        val session = session()
        session.start()
        runCurrent()
        assertEquals(listOf("un"), asked)
        assertEquals(PlaybackState.Playing, engine.state.value)
        assertEquals(LivePlayback.Playing, session.playback.value)
    }

    @Test
    fun theStreamIsClosedBeforeTheAddressOfTheNextIsAsked() = runTest {
        val session = session()
        session.start()
        runCurrent()
        session.zap(forward = true)
        runCurrent()
        session.zap(forward = false)
        runCurrent()
        assertEquals(listOf("un", "deux", "un"), asked)
        assertTrue(engineWhenAsked.drop(1).all { it == PlaybackState.Idle }, "no stream open as the next is asked: $engineWhenAsked")
    }

    @Test
    fun tenFastSwipesPlayTheLastChannelAloneAndAbandonTheOthers() = runTest {
        addressTakes = 500.milliseconds
        val session = session()
        session.start()
        runCurrent()
        repeat(10) {
            session.touched(Touch.SWIPE_NEXT)
            advanceTimeBy(50.milliseconds)
        }
        advanceTimeBy(2.seconds)
        runCurrent()
        // Ten steps round four channels from the first one: the third.
        assertEquals("trois", session.state.value.channel)
        assertEquals(PlaybackState.Playing, engine.state.value)
        assertEquals("http://stream.invalid/trois/${opened}", engine.item?.url)
        // What was abandoned never reached the engine, and none was open beside another.
        assertEquals(1, engine.preparations, "only the last channel reached the engine: the first was still waiting for its address")
        assertTrue(engineWhenAsked.drop(1).all { it == PlaybackState.Idle }, "no stream open as another is asked: $engineWhenAsked")
    }

    @Test
    fun aGroupOfOneDoesNotZap() = runTest {
        channels.value = listOf("un")
        val session = session()
        session.start()
        runCurrent()
        session.zap(forward = true)
        runCurrent()
        assertEquals(listOf("un"), asked)
        assertEquals(1, engine.preparations)
    }

    @Test
    fun closingStopsTheStreamAndAsksNothingMore() = runTest {
        val session = session()
        session.start()
        runCurrent()
        session.close()
        assertEquals(PlaybackState.Idle, engine.state.value)
        session.zap(forward = true)
        session.tune("trois")
        session.retry()
        advanceTimeBy(60.seconds)
        runCurrent()
        assertEquals(listOf("un"), asked, "no request once the window is closed")
        assertEquals(1, engine.preparations)
    }

    @Test
    fun nothingRunsBeforeTheStart() = runTest {
        val session = session()
        advanceTimeBy(10.seconds)
        runCurrent()
        assertTrue(asked.isEmpty())
        assertEquals(PlaybackState.Idle, engine.state.value)
        session.close()
        session.start()
        runCurrent()
        assertTrue(asked.isEmpty(), "a closed session does not start")
    }

    @Test
    fun theEngineIsTheSameWhateverTheControlsDo() = runTest {
        val session = session()
        session.start()
        runCurrent()
        session.touched(Touch.ENTER_FULLSCREEN)
        session.touched(Touch.TAP)
        session.touched(Touch.LEAVE_FULLSCREEN)
        runCurrent()
        assertEquals(1, engine.preparations, "the touches on the controls do not reopen the stream")
        assertFalse(session.touch.value.fullscreen)
    }

    @Test
    fun aFailingChannelOffersToTryAgainAndToGoOn() = runTest {
        val session = session()
        session.start()
        runCurrent()
        engine.refusal = io.github.zimbrel.qorvel.tv.player.PlaybackError.FORMAT
        session.zap(forward = true)
        runCurrent()
        val failed = session.playback.value
        assertTrue(failed is LivePlayback.Failed, "$failed")
        engine.refusal = null
        session.zap(forward = true)
        runCurrent()
        assertEquals("trois", session.state.value.channel)
        assertEquals(LivePlayback.Playing, session.playback.value)
    }

    @Test
    fun aProgrammeSeenAgainStartsFromItsBeginningAndTheLiveComesAfterIt() = runTest {
        val slots = mutableListOf<Pair<String, kotlin.time.Duration>>()
        val session = LiveSession(
            backgroundScope, engine, channels, "un",
            itemOf = { PlaybackItem("http://stream.invalid/live/$it") },
            replayOf = { channel, slot, seen ->
                slots += channel to seen
                io.github.zimbrel.qorvel.tv.live.ReplayItem(PlaybackItem("http://stream.invalid/replay/$channel", isRecording = true), seen)
            },
        )
        session.start()
        runCurrent()
        val slot = io.github.zimbrel.qorvel.core.catchup.ReplaySlot(kotlin.time.Instant.fromEpochMilliseconds(0), kotlin.time.Instant.fromEpochMilliseconds(3_600_000))
        session.tuneReplay("deux", io.github.zimbrel.qorvel.tv.live.LiveReplay(slot, "Film"))
        runCurrent()
        assertEquals(listOf("deux" to kotlin.time.Duration.ZERO), slots, "from the beginning, asked once")
        assertEquals("http://stream.invalid/replay/deux", engine.item?.url)
        assertEquals(1, engine.preparations - 1, "one stream opened for it, the live closed before")
    }
}
