package io.github.zimbrel.qorvel.tv.live

import io.github.zimbrel.qorvel.core.catchup.ReplaySlot
import io.github.zimbrel.qorvel.tv.player.FakePlaybackEngine
import io.github.zimbrel.qorvel.tv.player.PlaybackEngine
import io.github.zimbrel.qorvel.tv.player.PlaybackError
import io.github.zimbrel.qorvel.tv.player.PlaybackItem
import io.github.zimbrel.qorvel.tv.player.PlaybackState
import io.github.zimbrel.qorvel.tv.player.StreamInfo
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/**
 * A stream that stays open but gives nothing, as a provider's server may: it is seen, closed, then opened again, never closer than the
 * waits a provider can bear. Over a fake engine in virtual time; the engine gives what each test says, nothing by itself.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class LiveStallTest {

    private val engine = FakePlaybackEngine<Any>().apply { flowing = false }
    private val wanted = MutableStateFlow(openLive("a"))

    /** An address asked for: of which channel, at what virtual time, what the engine did and what the screen said then. */
    private data class Asked(val channel: String, val at: Long, val engine: PlaybackState, val said: LivePlayback)

    private val asked = mutableListOf<Asked>()
    private val seen = mutableListOf<Duration>()
    private lateinit var scope: TestScope

    /** Runs as the player looks at what [engine] gave. */
    private var onLook: () -> Unit = {}
    private val looked = object : PlaybackEngine<Any> by engine {
        override fun delivered() = engine.delivered().also { onLook() }
    }

    /** What a parental lock says of the channel: null lets it play. */
    private val blocked = MutableStateFlow<LivePlayback.Blocked?>(null)

    private val player: LivePlayer<String> = LivePlayer(
        looked, wanted,
        blockedBy = { _, _ -> blocked },
        replayOf = { channel, _, from ->
            seen += from
            asked += Asked("replay $channel", scope.testScheduler.currentTime, engine.state.value, player.playback.value)
            ReplayItem(PlaybackItem("http://stream.invalid/replay/$channel/${asked.size}"), from, fromAnyTime = true)
        },
    ) { channel ->
        asked += Asked(channel, scope.testScheduler.currentTime, engine.state.value, player.playback.value)
        PlaybackItem("http://stream.invalid/$channel/${asked.size}")
    }
    private lateinit var running: Job

    private fun test(body: suspend TestScope.() -> Unit) = runTest {
        scope = this
        running = backgroundScope.launch { player.run() }
        runCurrent()
        body()
    }

    private fun TestScope.pass(time: Duration) {
        advanceTimeBy(time)
        runCurrent()
    }

    /** What a picture stream gives in [time], a picture and 32 KB a second. */
    private fun TestScope.plays(time: Duration) = repeat(time.inWholeSeconds.toInt()) {
        engine.deliver(bytes = 32 * 1024, frames = 25)
        pass(1.seconds)
    }

    private fun pictured() = engine.describe(StreamInfo(hasPicture = true, audioChannels = 2))

    private fun times() = asked.map { it.at / 1_000 }

    @Test
    fun aPictureThatNoLongerComesIsAStallAfterEightSeconds() = test {
        pictured()
        plays(20.seconds)
        assertEquals(1, asked.size)
        pass(LivePlayer.STALLED_AFTER - 1.seconds)
        assertEquals("not yet", 1, asked.size)
        assertEquals(LivePlayback.Playing, player.playback.value)
        pass(1.seconds)
        assertEquals("opened again at once", 2, asked.size)
        assertEquals("closed before its address was asked again", PlaybackState.Idle, asked.last().engine)
        assertEquals(LivePlayback.Reconnecting, asked.last().said)
        assertEquals("http://stream.invalid/a/2", engine.item?.url)
    }

    /** As the server of a provider was seen doing: about 125 kbit/s of a stream whose picture froze. */
    @Test
    fun aTrickleOfBytesDoesNotHideAFrozenPicture() = test {
        pictured()
        plays(10.seconds)
        repeat(9) {
            engine.deliver(bytes = 16 * 1024)
            pass(1.seconds)
        }
        assertEquals(2, asked.size)
    }

    @Test
    fun aChannelWithoutAPictureLivesOnItsBytes() = test {
        engine.describe(StreamInfo(hasPicture = false, audioChannels = 2))
        // A radio at 64 kbit/s.
        repeat(60) {
            engine.deliver(bytes = 8 * 1024)
            pass(1.seconds)
        }
        assertEquals("a radio plays on", 1, asked.size)
        repeat(9) {
            engine.deliver(bytes = 2 * 1024)
            pass(1.seconds)
        }
        assertEquals("fewer than 32 KB in 8 seconds", 2, asked.size)
    }

    /** Until its tracks are known, the stream is judged on its bytes: a slow start is no stall. */
    @Test
    fun aStreamWhoseTracksAreNotKnownYetLivesOnItsBytes() = test {
        engine.buffer()
        repeat(30) {
            engine.deliver(bytes = 8 * 1024)
            pass(1.seconds)
        }
        assertEquals(1, asked.size)
    }

    @Test
    fun aStreamThatGivesNothingFromItsOpeningStallsEightSecondsLater() = test {
        engine.buffer()
        pass(LivePlayer.STALLED_AFTER - 1.seconds)
        assertEquals(1, asked.size)
        pass(1.seconds)
        assertEquals(listOf(0L, 8L), times())
    }

    /** What the viewer, or the system, holds back gives no picture, and is no stall. */
    @Test
    fun aPauseOrAWaitForTheSoundIsNoStall() = test {
        pictured()
        wanted.value = wanted.value.copy(paused = true)
        pass(10.minutes)
        wanted.value = wanted.value.copy(paused = false)
        plays(2.seconds)
        engine.hold()
        pass(10.minutes)
        assertEquals(1, asked.size)
        engine.regain()
        pass(LivePlayer.STALLED_AFTER + 1.seconds)
        assertEquals("the time starts again once it plays", 2, asked.size)
    }

    /** The system paused for good: nothing is to play until a press resumes. */
    @Test
    fun anInterruptionIsNoStall() = test {
        pictured()
        plays(2.seconds)
        engine.interrupt()
        pass(10.minutes)
        assertEquals(1, asked.size)
        assertTrue("paused for the screen", wanted.value.paused)
    }

    /** Between the stall and what follows it: the provider would count the connection for as long as the pause lasts. */
    @Test
    fun aPauseAtTheInstantOfAStallLeavesNoStreamOpen() = test {
        pictured()
        // The look that tells the stall: whether it is paused was asked just before.
        onLook = { if (scope.testScheduler.currentTime >= LivePlayer.STALLED_AFTER.inWholeMilliseconds) wanted.value = wanted.value.pause() }
        pass(LivePlayer.STALLED_AFTER)
        assertTrue(wanted.value.paused)
        assertEquals("not opened again", 1, asked.size)
        assertEquals(PlaybackState.Idle, engine.state.value)
        pass(1.minutes)
        assertEquals("nothing is asked meanwhile", 1, asked.size)

        onLook = {}
        wanted.value = wanted.value.copy(paused = false)
        runCurrent()
        assertEquals(2, asked.size)
        assertEquals("closed before its address was asked", PlaybackState.Idle, asked.last().engine)
    }

    /** A programme the lock bars has no stream to watch. */
    @Test
    fun aBlockedProgrammeIsNoStall() = test {
        pictured()
        plays(2.seconds)
        blocked.value = LivePlayback.Blocked(age = 16)
        pass(10.minutes)
        assertEquals(1, asked.size)
        assertEquals(PlaybackState.Idle, engine.state.value)
        blocked.value = null
        pass(1.seconds)
        assertEquals("asked again once it may play", 2, asked.size)
    }

    /** Never closer: a provider sees a burst of an account's tries, and may bar it. */
    @Test
    fun aStreamThatKeepsStallingIsOpenedAgainAtOnceThenEverFurtherApart() = test {
        pictured()
        pass(10.minutes)
        // At its opening, then once at once, then 8, 30 and 60 seconds later, and every 60 seconds after that: each try stalls 8 seconds on.
        assertEquals(listOf(0L, 8L, 24L, 62L, 130L, 198L, 266L, 334L, 402L, 470L, 538L), times())
        assertTrue("each closed before its address was asked", asked.all { it.engine == PlaybackState.Idle })
        // No zap: the last channel, which the next start opens, is still this one.
        assertEquals(setOf("a"), asked.map { it.channel }.toSet())
        assertEquals("a", wanted.value.channel)
    }

    @Test
    fun theFirstFailuresSayAReconnectionAndTheThirdThatTheChannelDoesNotAnswer() = test {
        pictured()
        pass(LivePlayer.STALLED_AFTER)
        assertEquals(LivePlayback.Reconnecting, asked.last().said)
        pass(LivePlayer.STALLED_AFTER)
        assertEquals("while it waits", LivePlayback.Reconnecting, player.playback.value)
        pass(LivePlayer.RETRY_DELAYS[1] + LivePlayer.STALLED_AFTER)
        assertEquals(LivePlayback.Failed(LiveFailure.Stalled, retrying = true), player.playback.value)
        assertEquals(PlaybackState.Idle, engine.state.value)

        // The viewer does not wait: at once, and with all the waits before it again.
        player.retry()
        runCurrent()
        assertEquals(4, asked.size)
        pass(LivePlayer.STALLED_AFTER)
        assertEquals(5, asked.size)
        assertEquals(LivePlayback.Reconnecting, asked.last().said)
    }

    @Test
    fun aRetryPressedAgainAndAgainOpensOneStreamAtATime() = test {
        pictured()
        pass(LivePlayer.STALLED_AFTER * 3 + LivePlayer.RETRY_DELAYS[1])
        assertTrue(player.playback.value is LivePlayback.Failed)
        repeat(5) { player.retry() }
        runCurrent()
        assertEquals(4, asked.size)
        pass(1.seconds)
        assertEquals(4, asked.size)
    }

    @Test
    fun aChannelThatPlayedForTenSecondsHasItsWaitsBack() = test {
        pictured()
        pass(LivePlayer.STALLED_AFTER * 2 + LivePlayer.RETRY_DELAYS[1])
        assertEquals(3, asked.size)
        plays(LivePlayer.STEADY + 1.seconds)
        pass(LivePlayer.STALLED_AFTER)
        assertEquals("again at once", 4, asked.size)
        assertEquals(LivePlayback.Reconnecting, asked.last().said)
    }

    /** No stream is asked for a channel left, nor once the screen stops: the app may be behind another, which may play the same account. */
    @Test
    fun aZapOrTheScreenStoppedEndsTheTries() = test {
        pictured()
        pass(LivePlayer.STALLED_AFTER * 2)
        assertEquals(LivePlayback.Reconnecting, player.playback.value)
        wanted.value = openLive("b")
        runCurrent()
        pass(10.minutes)
        assertEquals("b", asked.last().channel)
        assertEquals("the channel left is not asked again", 2, asked.count { it.channel == "a" })

        // The screen gone behind another app, then back in front.
        val before = asked.size
        running.cancel()
        engine.stop()
        pass(10.minutes)
        assertEquals(before, asked.size)
        running = backgroundScope.launch { player.run() }
        runCurrent()
        assertEquals("opened again once", before + 1, asked.size)
        pass(LivePlayer.STALLED_AFTER)
        assertEquals("with all its waits", before + 2, asked.size)
    }

    /** A status is the provider's answer, and the limit of its connections too: asked again by itself, it would see a burst. */
    @Test
    fun aStatusIsNeverAskedAgainByItself() = test {
        for ((error, status) in listOf(PlaybackError.NETWORK to 503, PlaybackError.LIMIT_REACHED to 509)) {
            val before = asked.size
            engine.fail(error, status)
            pass(10.minutes)
            assertEquals(LivePlayback.Failed(LiveFailure.Stream(error, status), retrying = false), player.playback.value)
            assertEquals(before, asked.size)
            player.retry()
            runCurrent()
            engine.deliver(frames = 1)
        }
    }

    /** The same programme, from where it was: its address asked again past what was seen. */
    @Test
    fun aReplayThatStallsGoesOnFromWhereItWas() = test {
        wanted.value = openReplay("a", LiveReplay(ReplaySlot(SAMPLE_TIME - 90.minutes, SAMPLE_TIME - 30.minutes), "Film"))
        runCurrent()
        pictured()
        plays(5.minutes)
        pass(LivePlayer.STALLED_AFTER + 1.seconds)
        assertEquals(2, seen.size)
        assertEquals(Duration.ZERO, seen.first())
        assertTrue("from ${seen.last()}", seen.last() in 5.minutes..5.minutes + LivePlayer.STALLED_AFTER + 1.seconds)
    }
}
