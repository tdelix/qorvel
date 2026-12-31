package io.github.zimbrel.qorvel.ui.live

import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.tv.live.LivePlayback
import io.github.zimbrel.qorvel.tv.player.FakePlaybackEngine
import io.github.zimbrel.qorvel.tv.player.PlaybackError
import io.github.zimbrel.qorvel.tv.player.PlaybackItem
import kotlin.test.Test
import kotlin.test.assertEquals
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
        backgroundScope.launch { recordWatched(profile, flowOf(session), ordinary, begin = { _, channel -> begun += channel }, add = { _, _, time -> times += time }) }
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
        assertEquals(listOf(5.seconds), times)
        advanceTimeBy(1.minutes)
        assertEquals(listOf(5.seconds, 1.minutes), times)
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
