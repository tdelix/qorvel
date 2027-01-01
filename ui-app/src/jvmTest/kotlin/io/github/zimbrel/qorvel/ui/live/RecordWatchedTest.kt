package io.github.zimbrel.qorvel.ui.live

import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.tv.live.LivePlayback
import io.github.zimbrel.qorvel.tv.player.FakePlaybackEngine
import io.github.zimbrel.qorvel.tv.player.PlaybackError
import io.github.zimbrel.qorvel.tv.player.PlaybackItem
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.testTimeSource

/** When a channel starts to count as watched, and when it only goes on. */
@OptIn(ExperimentalCoroutinesApi::class)
class RecordWatchedTest {
    private val one = Channel("s", "1")
    private val two = Channel("s", "2")
    private val engine = FakePlaybackEngine<Any>()
    private val begun = mutableListOf<Channel>()
    private val times = mutableListOf<Duration>()
    private val ordinary = MutableStateFlow<Channel?>(one)
    private val profile = MutableStateFlow<String?>("p")
    private var addressTakes = Duration.ZERO

    private fun TestScope.watching(): LiveSession<Channel> {
        val session = LiveSession(backgroundScope, engine, MutableStateFlow(listOf(one, two)), one) { delay(addressTakes); PlaybackItem("http://stream.invalid/${it.key}") }
        session.start()
        backgroundScope.launch { recordWatched(profile, flowOf(session), ordinary, begin = { _, channel -> begun += channel }, add = { _, _, time -> times += time }, testTimeSource) }
        advanceTimeBy(6.seconds)
        assertEquals(listOf(one), begun)
        return session
    }

    /** Taken out of those watched last meanwhile, it is not to be put back among them. */
    @Test
    fun aReconnectionIsNoNewStart() = runTest {
        val session = watching()
        addressTakes = 3.seconds
        engine.fail(PlaybackError.NETWORK)
        runCurrent()
        assertEquals(LivePlayback.Reconnecting, session.playback.value)
        advanceTimeBy(30.seconds)
        assertEquals(LivePlayback.Playing, session.playback.value)
        assertEquals(listOf(one), begun)
        assertEquals(6.seconds, times.fold(Duration.ZERO, Duration::plus), "what is not told yet aside")
        advanceTimeBy(1.minutes)
        assertEquals(66.seconds, times.fold(Duration.ZERO, Duration::plus))
    }

    /** The minute that began is not lost as it stops: a pause, another channel, another profile, the live screen left. */
    @Test
    fun theTimeOfAMinuteThatBeganCounts() = runTest {
        val session = watching()
        advanceTimeBy(24.seconds)
        session.togglePause()
        runCurrent()
        assertEquals(30.seconds, times.fold(Duration.ZERO, Duration::plus))
        session.togglePause()
        advanceTimeBy(20.seconds)
        profile.value = null
        runCurrent()
        assertEquals(50.seconds, times.fold(Duration.ZERO, Duration::plus))
    }

    /** Its source is refreshed: it gives it its connection, and loads again after. */
    @Test
    fun aRefreshOfItsSourceIsNoNewStart() = runTest {
        val session = watching()
        addressTakes = 3.seconds
        session.restart()
        advanceTimeBy(1.seconds)
        assertEquals(LivePlayback.Loading, session.playback.value)
        advanceTimeBy(30.seconds)
        assertEquals(LivePlayback.Playing, session.playback.value)
        assertEquals(listOf(one), begun)
        advanceTimeBy(1.minutes)
        assertTrue(times.fold(Duration.ZERO, Duration::plus) >= 66.seconds, "it counts on")
        session.tune(two)
        ordinary.value = two
        advanceTimeBy(10.seconds)
        session.tune(one)
        ordinary.value = one
        advanceTimeBy(10.seconds)
        assertEquals(listOf(one, two, one), begun)
    }

    @Test
    fun aQualityThatIsChosenIsNoNewStart() = runTest {
        val session = watching()
        addressTakes = 3.seconds
        session.choose(two)
        advanceTimeBy(1.seconds)
        assertEquals(LivePlayback.Loading, session.playback.value)
        advanceTimeBy(30.seconds)
        assertEquals(LivePlayback.Playing, session.playback.value)
        assertEquals("http://stream.invalid/2", engine.item?.url)
        session.choose(one)
        advanceTimeBy(30.seconds)
        assertEquals("http://stream.invalid/1", engine.item?.url)
        assertEquals(listOf(one), begun)
    }

    /** Another quality or source in its place: whether it is an ordinary one is read again. */
    @Test
    fun whatIsReadAgainOfItIsNoNewStartEither() = runTest {
        watching()
        ordinary.value = null
        advanceTimeBy(1.seconds)
        ordinary.value = one
        advanceTimeBy(10.seconds)
        assertEquals(listOf(one), begun)
    }

    @Test
    fun aPauseAnotherChannelAndAnotherProfileAre() = runTest {
        val session = watching()
        session.togglePause()
        advanceTimeBy(1.seconds)
        session.togglePause()
        advanceTimeBy(6.seconds)
        assertEquals(listOf(one, one), begun)
        profile.value = "q"
        advanceTimeBy(6.seconds)
        assertEquals(listOf(one, one, one), begun)
        session.tune(two)
        ordinary.value = two
        advanceTimeBy(6.seconds)
        assertEquals(listOf(one, one, one, two), begun)
    }
}
