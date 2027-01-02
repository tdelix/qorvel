package io.github.zimbrel.qorvel.tv.live

import io.github.zimbrel.qorvel.core.catchup.ReplaySlot
import io.github.zimbrel.qorvel.tv.player.PlaybackError
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.testTimeSource
import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/** What counts as watched, in virtual time. */
@OptIn(ExperimentalCoroutinesApi::class)
class WatchRecorderTest {

    private val wanted = MutableStateFlow(openLive("a"))
    private val playback = MutableStateFlow<LivePlayback>(LivePlayback.Playing)
    private val told = mutableListOf<Pair<String, Duration>>()
    private val begun = mutableListOf<String>()
    private lateinit var job: Job

    private fun test(body: suspend TestScope.() -> Unit) = runTest {
        job = backgroundScope.launch { WatchRecorder(wanted, playback, testTimeSource, begin = { begun += it }) { channel, time -> told += channel to time }.run() }
        runCurrent()
        body()
    }

    private fun TestScope.pass(time: Duration) {
        advanceTimeBy(time)
        runCurrent()
    }

    private fun total(channel: String) = told.filter { it.first == channel }.fold(Duration.ZERO) { sum, (_, time) -> sum + time }

    @Test
    fun aChannelCountsOnceItPlayedForAWhileThenFromItsStart() = test {
        pass(4.seconds)
        assertEquals(emptyList<Any>(), told)
        pass(1.seconds)
        assertEquals(listOf("a" to 5.seconds), told)
        pass(2.hours)
        job.cancel()
        runCurrent()
        assertEquals(2.hours + 5.seconds, total("a"))
    }

    @Test
    fun whatIsToldMeanwhileLosesAMinuteAtMost() = test {
        pass(1.hours)
        assertEquals(59.minutes + 5.seconds, total("a"))
    }

    /** Not each time some of it is told, nor after a reconnection: once each time it is watched. */
    @Test
    fun aChannelStartsToCountOnce() = test {
        pass(4.seconds)
        assertEquals(emptyList<String>(), begun)
        pass(1.hours)
        playback.value = LivePlayback.Reconnecting
        pass(3.seconds)
        playback.value = LivePlayback.Playing
        pass(1.hours)
        assertEquals(listOf("a"), begun)
        wanted.value = openLive("b")
        pass(4.seconds)
        wanted.value = openLive("a")
        pass(6.seconds)
        assertEquals("watched again", listOf("a", "a"), begun)
    }

    @Test
    fun aChannelOnlyPassedByIsNotWatched() = test {
        pass(10.seconds)
        wanted.value = openLive("b")
        pass(4.seconds)
        wanted.value = openLive("c")
        pass(20.seconds)
        job.cancel()
        runCurrent()
        assertEquals(listOf("a", "c"), told.map { it.first }.distinct())
        assertEquals(listOf(10.seconds, 20.seconds), listOf(total("a"), total("c")))
    }

    @Test
    fun neitherAPauseNorAFailureNorAWaitCounts() = test {
        pass(10.seconds)
        wanted.update { it.copy(paused = true) }
        pass(1.hours)
        wanted.update { it.copy(paused = false) }
        pass(20.seconds)
        playback.value = LivePlayback.Failed(LiveFailure.Stream(PlaybackError.NETWORK), retrying = true)
        pass(1.hours)
        for (wait in listOf(LivePlayback.Loading, LivePlayback.Held)) {
            playback.value = wait
            pass(1.hours)
        }
        assertEquals(30.seconds, total("a"))
    }

    @Test
    fun aReplayIsTimeOfItsChannel() = test {
        pass(10.seconds)
        wanted.update { it.copy(replay = LiveReplay(ReplaySlot(Instant.fromEpochSeconds(0), Instant.fromEpochSeconds(3600)), "The news")) }
        pass(20.seconds)
        job.cancel()
        runCurrent()
        assertEquals(30.seconds, total("a"))
    }

    @Test
    fun theBannerDoesNotStartTheTimeAgain() = test {
        pass(3.seconds)
        wanted.update { it.copy(bannerVisible = false) }
        pass(2.seconds)
        assertEquals(listOf("a" to 5.seconds), told)
    }

    /** The same channel, watched on: its time goes on at once, the reconnection left out. */
    @Test
    fun aReconnectionIsNoNewViewing() = test {
        pass(1.minutes)
        playback.value = LivePlayback.Reconnecting
        pass(10.seconds)
        playback.value = LivePlayback.Playing
        pass(2.seconds)
        job.cancel()
        runCurrent()
        assertEquals(1.minutes + 2.seconds, total("a"))
        assertEquals(setOf("a"), told.map { it.first }.toSet())
    }

    /** The channel loads again once its source is refreshed: taken out of those watched last, it is not to be put back among them. */
    @Test
    fun aRefreshIsNoNewViewing() = test {
        pass(1.minutes)
        playback.value = LivePlayback.Refreshing
        pass(10.seconds)
        playback.value = LivePlayback.Loading
        pass(3.seconds)
        playback.value = LivePlayback.Playing
        pass(2.seconds)
        assertEquals(listOf("a"), begun)
        playback.value = LivePlayback.Loading
        pass(3.seconds)
        assertEquals(1.minutes + 2.seconds, total("a"))
        playback.value = LivePlayback.Playing
        pass(6.seconds)
        assertEquals("loaded anew for another reason", listOf("a", "a"), begun)
    }

    /** By itself or chosen, whether it is told before or after what played stops: taken out of those watched last, the channel is not to be put back among them. */
    @Test
    fun anotherQualityIsNoNewViewing() = test {
        pass(1.minutes)
        // By itself, under the last picture.
        wanted.update { it.copy(variant = "a hd", switch = LiveSwitch(null, "a hd")) }
        playback.value = LivePlayback.Reconnecting
        pass(3.seconds)
        playback.value = LivePlayback.Playing
        pass(10.seconds)
        // It may play no more: the line is given back.
        wanted.update { it.withoutVariant() }
        playback.value = LivePlayback.Loading
        pass(3.seconds)
        playback.value = LivePlayback.Playing
        pass(10.seconds)
        // Chosen, the one before being still said to play.
        wanted.update { it.withQuality("a sd") }
        runCurrent()
        playback.value = LivePlayback.Loading
        pass(3.seconds)
        playback.value = LivePlayback.Playing
        pass(10.seconds)
        assertEquals(listOf("a"), begun)
        playback.value = LivePlayback.Loading
        pass(3.seconds)
        assertEquals("what loads is left out", 1.minutes + 30.seconds, total("a"))
        playback.value = LivePlayback.Playing
        pass(6.seconds)
        assertEquals("loaded anew for another reason", listOf("a", "a"), begun)
    }

    /** A programme seen again is asked for, whatever quality played before it, and so is another channel. */
    @Test
    fun aReplayOrAnotherChannelAfterAQualityIsANewViewing() = test {
        wanted.update { it.withQuality("a sd") }
        pass(10.seconds)
        wanted.value = openReplay("a", LiveReplay(ReplaySlot(Instant.fromEpochSeconds(0), Instant.fromEpochSeconds(3600)), "The news"))
        playback.value = LivePlayback.Loading
        pass(3.seconds)
        playback.value = LivePlayback.Playing
        pass(10.seconds)
        assertEquals(listOf("a", "a"), begun)
        wanted.value = openLive("b")
        playback.value = LivePlayback.Loading
        pass(3.seconds)
        playback.value = LivePlayback.Playing
        pass(10.seconds)
        assertEquals(listOf("a", "a", "b"), begun)
    }

    /** Past a reconnection into a failure, or to another channel, the next play is a new one. */
    @Test
    fun aReconnectionThatFailsEndsTheViewing() = test {
        pass(1.minutes)
        playback.value = LivePlayback.Reconnecting
        pass(10.seconds)
        playback.value = LivePlayback.Failed(LiveFailure.Stalled, retrying = true)
        pass(30.seconds)
        playback.value = LivePlayback.Playing
        pass(2.seconds)
        assertEquals(1.minutes, total("a"))
    }
}
