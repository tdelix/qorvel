package io.github.zimbrel.qorvel.ui.live

import io.github.zimbrel.qorvel.core.catchup.ReplaySlot
import io.github.zimbrel.qorvel.core.device.EngineChoice
import io.github.zimbrel.qorvel.tv.live.LivePlayback
import io.github.zimbrel.qorvel.tv.live.LiveReplay
import io.github.zimbrel.qorvel.tv.live.ReplayItem
import io.github.zimbrel.qorvel.tv.live.StreamServer
import io.github.zimbrel.qorvel.tv.player.FakePlaybackEngine
import io.github.zimbrel.qorvel.tv.player.PlaybackError
import io.github.zimbrel.qorvel.tv.player.PlaybackItem
import io.github.zimbrel.qorvel.tv.player.PlaybackState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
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

    private fun TestScope.session(first: String = "un", engines: LiveEngines<String>? = null) = LiveSession(backgroundScope, engine, channels, first, engines = engines) { channel ->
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
    fun tenFastZapsPlayTheLastChannelAloneAndAbandonTheOthers() = runTest {
        addressTakes = 500.milliseconds
        val session = session()
        session.start()
        runCurrent()
        repeat(10) {
            session.zap(forward = true)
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
    fun aFailingChannelIsSaidAndTheNextOnePlays() = runTest {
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

    // A finger has no keys: the line of the phone, the tablet and the desktop app names a place.
    @Test
    fun theViewerGoesElsewhereInAReplayAndNotOnceTheWindowIsClosed() = runTest {
        val places = mutableListOf<Duration>()
        val session = LiveSession(
            backgroundScope, engine, channels, "un",
            itemOf = { PlaybackItem("http://stream.invalid/live/$it") },
            replayOf = { channel, _, seen ->
                places += seen
                engineWhenAsked += engine.state.value
                ReplayItem(PlaybackItem("http://stream.invalid/replay/$channel", isRecording = true), seen)
            },
        )
        session.start()
        runCurrent()
        assertNull(session.moves.current, "a live has no place")
        session.tuneReplay("un", LiveReplay(ReplaySlot(Instant.fromEpochMilliseconds(0), Instant.fromEpochMilliseconds(3_600_000)), "Film"))
        runCurrent()

        session.moves.moveTo(20.minutes)
        advanceTimeBy(1.seconds)
        runCurrent()
        assertEquals(listOf(Duration.ZERO, 20.minutes), places)
        assertTrue(engineWhenAsked.all { it == PlaybackState.Idle }, "no stream open as the next is asked: $engineWhenAsked")
        assertEquals(20.minutes, session.left.replay?.startAt)

        session.moves.moveTo(40.minutes)
        session.close()
        advanceTimeBy(60.seconds)
        runCurrent()
        assertEquals(2, places.size)
    }

    /** What was chosen for each channel, and those libVLC was accepted for. */
    private val choices = MutableStateFlow(emptyMap<String, EngineChoice>())
    private val accepted = mutableListOf<String>()
    private val two = LiveEngines<String>({ channel -> choices.map { it[channel] ?: EngineChoice.AUTOMATIC } }) { accepted += it; choices.value += it to EngineChoice.LIBVLC }

    @Test
    fun anotherEngineOpensOnceTheFirstIsClosedAndForItsChannelAlone() = runTest {
        val session = session(engines = two)
        session.start()
        runCurrent()
        choices.value = mapOf("un" to EngineChoice.LIBVLC)
        runCurrent()
        assertEquals(EngineChoice.LIBVLC, engine.item?.engine)
        assertEquals(listOf("un", "un"), asked)
        assertEquals(PlaybackState.Idle, engineWhenAsked.last(), "closed before the address is asked again")
        choices.value += "trois" to EngineChoice.MEDIA3
        runCurrent()
        assertEquals(2, engine.preparations, "the choice of another channel changes nothing")
        session.zap(forward = true)
        runCurrent()
        assertEquals("deux" to EngineChoice.AUTOMATIC, asked.last() to engine.item?.engine)
    }

    @Test
    fun libVlcIsForAFormatThatCannotBeReadAndOnceAccepted() = runTest {
        val session = session(engines = two)
        session.start()
        runCurrent()
        session.playWithLibVlc()
        assertEquals(emptyList(), accepted, "nothing is proposed while it plays")
        engine.fail(PlaybackError.FORMAT)
        runCurrent()
        assertEquals(true, (session.playback.value as LivePlayback.Failed).offersLibVlc)
        advanceTimeBy(600.seconds)
        assertEquals(1, engine.preparations, "never by itself")
        session.playWithLibVlc()
        runCurrent()
        assertEquals(listOf("un"), accepted)
        assertEquals(EngineChoice.LIBVLC to PlaybackState.Playing, engine.item?.engine to engine.state.value)
        assertEquals(2, engine.preparations)
    }

    @Test
    fun withOneEngineNothingIsProposed() = runTest {
        val session = session()
        session.start()
        runCurrent()
        engine.fail(PlaybackError.FORMAT)
        runCurrent()
        assertEquals(false, (session.playback.value as LivePlayback.Failed).offersLibVlc)
    }

    private var reserves = listOf("autre")
    private val another = LiveStandIns<String>({ if (it == "un") reserves else emptyList() }, { if (it == "autre") "b" else "a" }, { StreamServer(if (it == "autre") "b.invalid" else "a.invalid") })

    private fun TestScope.standingIn() = LiveSession(backgroundScope, engine, channels, "un", standIns = another) { channel ->
        asked += channel
        PlaybackItem("http://stream.invalid/$channel")
    }.also { it.start(); runCurrent() }

    @Test
    fun anotherSourceTakesOverUnderTheSameLineAndIsToldForAWhile() = runTest {
        val session = standingIn()
        assertNull(session.switched.value)
        engine.fail(PlaybackError.NETWORK)
        runCurrent()
        assertEquals(listOf("un", "autre"), asked)
        assertEquals("un" to "autre", session.state.value.let { it.channel to it.played })
        assertEquals("autre", session.switched.value)
        advanceTimeBy(6.seconds)
        runCurrent()
        assertNull(session.switched.value)
        assertEquals("autre", session.state.value.played, "it goes on")
        session.zap(forward = true)
        runCurrent()
        assertEquals("deux" to "deux", session.state.value.let { it.channel to it.played }, "the zap goes round the lines")
    }

    @Test
    fun oneNoLongerSaidToBeTheSameGivesThePlaceBack() = runTest {
        val session = standingIn()
        engine.fail(PlaybackError.NETWORK)
        runCurrent()
        reserves = emptyList()
        session.restart()
        runCurrent()
        assertEquals("un", session.state.value.played)
        assertEquals("un", asked.last())
    }

    /** The channels of other sources someone says are "un". */
    private val same = MutableStateFlow<List<String>?>(listOf("autre"))

    private fun TestScope.withQualities(ofUn: Flow<List<String>?>) = LiveSession(
        backgroundScope, engine, channels, "un", standIns = LiveStandIns(another.of, another.sourceOf, another.serverOf, { if (it == "un") ofUn else flowOf(emptyList()) }) { if (it == "un") same else flowOf(emptyList()) },
    ) { channel ->
        asked += channel
        PlaybackItem("http://stream.invalid/$channel")
    }.also { it.start(); runCurrent() }

    /** The connection of an account may be the only one: each is closed before the next is asked for. */
    @Test
    fun theOtherQualitiesOfTheLineTakeOverBeforeAnotherSource() = runTest {
        val session = withQualities(flowOf(listOf("un", "un-sd")))
        engine.fail(PlaybackError.NETWORK)
        runCurrent()
        assertEquals(listOf("un", "un-sd"), asked)
        assertEquals("un" to "un-sd", session.state.value.let { it.channel to it.played })
        assertEquals("un-sd", session.switched.value)
        engine.fail(PlaybackError.NETWORK)
        runCurrent()
        assertEquals(listOf("un", "un-sd", "autre"), asked)
        assertEquals(asked.size, engine.preparations)
        session.zap(forward = true)
        runCurrent()
        assertEquals("deux" to "deux", session.state.value.let { it.channel to it.played })
    }

    /** It is the answer of the account, which another quality would only ask again. */
    @Test
    fun noOtherQualityIsAskedForAfterARefusal() = runTest {
        withQualities(flowOf(listOf("un", "un-sd")))
        engine.fail(PlaybackError.NETWORK, httpStatus = 403)
        runCurrent()
        assertEquals(listOf("un", "autre"), asked)
    }

    /** One of them may have been hidden, or put apart, since the channel was opened. */
    @Test
    fun theQualitiesAreThoseOfTheLineAsItIsNow() = runTest {
        val line = MutableStateFlow(listOf("un", "un-sd"))
        reserves = emptyList()
        withQualities(line)
        line.value = emptyList()
        runCurrent()
        engine.fail(PlaybackError.NETWORK)
        runCurrent()
        assertEquals(listOf("un", "un"), asked)
    }

    /** Put apart while it plays, a quality is no longer what a touch on its line plays; as long as it is one, nothing is closed. */
    @Test
    fun aLineAskedForAgainKeepsAQualityThatIsStillItsOwn() = runTest {
        val line = MutableStateFlow(listOf("un", "un-sd"))
        val session = withQualities(line)
        session.choose("un-sd")
        runCurrent()
        session.tune("un")
        runCurrent()
        assertEquals(listOf("un", "un-sd"), asked)
        line.value = emptyList()
        runCurrent()
        assertEquals(listOf("un", "un-sd"), asked, "what plays goes on until it is asked for")
        session.tune("un")
        runCurrent()
        assertEquals(listOf("un", "un-sd", "un"), asked)
        assertEquals("un", session.state.value.played)

        session.choose("autre")
        runCurrent()
        session.tune("un")
        runCurrent()
        assertEquals(listOf("un", "un-sd", "un", "autre"), asked, "it is said to be the same channel")
        same.value = emptyList()
        runCurrent()
        session.tune("un")
        runCurrent()
        assertEquals("un", session.state.value.played)
        assertEquals(asked.size, engine.preparations)
    }

    /** As the app comes back, the line is asked for before anything is read of it: what plays is not taken for a quality put apart. */
    @Test
    fun aLineNotReadYetKeepsWhatPlays() = runTest {
        val line = MutableStateFlow<List<String>?>(null)
        same.value = null
        val session = withQualities(line)
        for (quality in listOf("un-sd", "autre")) {
            session.choose(quality)
            runCurrent()
            session.tune("un")
            runCurrent()
            assertEquals(quality, session.state.value.played)
        }
        line.value = emptyList()
        session.tune("un")
        runCurrent()
        assertEquals("autre", session.state.value.played, "it may still be said to be the same channel")
        same.value = emptyList()
        runCurrent()
        session.tune("un")
        runCurrent()
        assertEquals("un", session.state.value.played)
        assertEquals(listOf("un", "un-sd", "autre", "un"), asked)
    }

    /** A provider may take long to give its first picture. */
    @Test
    fun theOtherSourceIsToldOnceItPlaysHoweverLongItTakes() = runTest {
        val session = standingIn()
        engine.loading = true
        engine.fail(PlaybackError.NETWORK)
        runCurrent()
        assertEquals(listOf("un", "autre"), asked)
        advanceTimeBy(7.seconds)
        runCurrent()
        assertEquals(2, engine.preparations, "it is still the first try")
        engine.loading = false
        engine.play()
        runCurrent()
        assertEquals(LivePlayback.Playing, session.playback.value)
        assertEquals("autre", session.switched.value)
        advanceTimeBy(4.seconds)
        runCurrent()
        assertEquals("autre", session.switched.value)
        advanceTimeBy(2.seconds)
        runCurrent()
        assertNull(session.switched.value)
    }

    /** One stream at a time, as for a zap; and nothing is told, the viewer having asked for it. */
    @Test
    fun theQualityChosenPlaysOnceTheOtherIsClosed() = runTest {
        val opened = mutableListOf<PlaybackState>()
        val session = LiveSession(backgroundScope, engine, channels, "un") { channel ->
            asked += channel
            opened += engine.state.value
            PlaybackItem("http://stream.invalid/$channel")
        }.also { it.start(); runCurrent() }
        session.choose("un-sd")
        runCurrent()
        assertEquals(listOf("un", "un-sd"), asked)
        assertEquals(PlaybackState.Idle, opened.last())
        assertEquals("un" to "un-sd", session.state.value.let { it.channel to it.played })
        assertNull(session.switched.value)
        session.choose("un-sd")
        session.tune("un")
        runCurrent()
        assertEquals(listOf("un", "un-sd"), asked, "the one that plays is not asked for again")
        session.choose("un")
        runCurrent()
        assertEquals(listOf("un", "un-sd", "un"), asked)
        assertNull(session.state.value.variant, "that of the line itself")
        session.choose("un-sd")
        session.zap(forward = true)
        runCurrent()
        assertEquals("deux" to "deux", session.state.value.let { it.channel to it.played })
        session.close()
        session.choose("deux-sd")
        assertEquals("deux", session.state.value.played)
    }
}
