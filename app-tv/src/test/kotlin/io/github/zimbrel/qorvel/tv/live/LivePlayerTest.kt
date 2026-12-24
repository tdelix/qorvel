package io.github.zimbrel.qorvel.tv.live

import io.github.zimbrel.qorvel.core.net.NetException
import io.github.zimbrel.qorvel.core.remote.RemoteAction
import io.github.zimbrel.qorvel.tv.channels.ChannelGroup
import io.github.zimbrel.qorvel.tv.player.FakePlaybackEngine
import io.github.zimbrel.qorvel.tv.player.PlaybackError
import io.github.zimbrel.qorvel.tv.player.PlaybackItem
import io.github.zimbrel.qorvel.tv.player.PlaybackState
import io.github.zimbrel.qorvel.tv.player.StreamGate
import io.github.zimbrel.qorvel.tv.sources.ChannelUnavailable
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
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
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/** A channel is played, paused, tried again and said to fail, over a fake engine and in virtual time. */
@OptIn(ExperimentalCoroutinesApi::class)
class LivePlayerTest {

    private val engine = FakePlaybackEngine<Any>()
    private val wanted = MutableStateFlow(openLive("a"))

    /** The channels whose address was asked for, in order. */
    private val asked = mutableListOf<String>()

    /** What the engine was doing as each address was asked for. */
    private val engineAtAddress = mutableListOf<PlaybackState>()
    private var addressTakes = Duration.ZERO
    private var addressFails: Exception? = null

    private var opensFaster = true

    private val player = LivePlayer(engine, wanted, opensFaster = { opensFaster }) { key ->
        asked += key
        engineAtAddress += engine.state.value
        delay(addressTakes)
        addressFails?.let { throw it }
        PlaybackItem("http://stream.invalid/$key/${asked.size}")
    }

    private fun test(body: suspend TestScope.() -> Unit) = runTest {
        backgroundScope.launch { player.run() }
        body()
    }

    private fun pause(paused: Boolean = true) {
        wanted.value = wanted.value.copy(paused = paused)
    }

    private fun zap(to: String) {
        wanted.value = openLive(to)
    }

    private fun failed(cause: LiveFailure, retrying: Boolean) = LivePlayback.Failed(cause, retrying)

    /** Ends the stream as soon as it plays, [times] times, and gives the time each try came at. */
    private fun TestScope.failAtOnce(times: Int, failure: FakePlaybackEngine<Any>.() -> Unit): List<Long> = List(times) {
        runCurrent()
        val giveUp = testScheduler.currentTime + 10.minutes.inWholeMilliseconds
        while (engine.preparations <= it) {
            check(testScheduler.currentTime < giveUp) { "no try ${it + 1}" }
            advanceTimeBy(100.milliseconds)
            runCurrent()
        }
        testScheduler.currentTime.also { engine.failure(); runCurrent() }
    }

    @Test
    fun aChannelIsLoadedThenPlayed() = test {
        addressTakes = 1.seconds
        runCurrent()
        assertEquals(LivePlayback.Loading, player.playback.value)
        advanceTimeBy(1.seconds)
        runCurrent()
        assertEquals("http://stream.invalid/a/1", engine.item?.url)
        assertEquals(PlaybackState.Playing, engine.state.value)
        assertEquals(LivePlayback.Playing, player.playback.value)

        engine.buffer()
        runCurrent()
        assertEquals(LivePlayback.Loading, player.playback.value)
    }

    /** Whatever makes it try again: a burst at each try is what a panel watches for. */
    @Test
    fun onlyTheFirstTryOfWhatTheViewerAskedForIsAnOpening() = test {
        val openings = mutableListOf<Boolean?>()
        failAtOnce(4) { openings += item?.isOpening; fail(PlaybackError.NETWORK) }
        assertEquals(listOf<Boolean?>(true, false, false, false), openings)
        player.retry()
        advanceTimeBy(1.seconds)
        runCurrent()
        assertEquals(false, engine.item?.isOpening)

        zap("b")
        runCurrent()
        assertEquals(true, engine.item?.isOpening)
    }

    @Test
    fun openingFasterCountsFromTheNextChannelOnAndLeavesTheOneThatPlays() = test {
        opensFaster = false
        zap("b")
        runCurrent()
        assertEquals(false, engine.item?.isOpening)

        opensFaster = true
        advanceTimeBy(1.seconds)
        runCurrent()
        assertEquals(1, engine.preparations)
        zap("a")
        runCurrent()
        assertEquals(true, engine.item?.isOpening)

        opensFaster = false
        advanceTimeBy(1.seconds)
        runCurrent()
        assertEquals(2, engine.preparations)
        zap("b")
        runCurrent()
        assertEquals(false, engine.item?.isOpening)
    }

    @Test
    fun thePauseAppliesWhileLoadingAndWhilePlaying() = test {
        addressTakes = 1.seconds
        runCurrent()
        pause()
        advanceTimeBy(2.seconds)
        assertEquals(PlaybackState.Paused, engine.state.value)
        assertFalse(engine.playsWhenReady)

        pause(false)
        runCurrent()
        assertTrue(engine.playsWhenReady)
        pause()
        runCurrent()
        assertFalse(engine.playsWhenReady)
        assertEquals("paused and resumed on one address", listOf("a"), asked)
    }

    @Test
    fun aPausedChannelAsksForNothingUntilItResumes() = runTest {
        // As when the app comes back to the front on a paused channel.
        pause()
        backgroundScope.launch { player.run() }
        advanceTimeBy(1.minutes)
        assertEquals(emptyList<String>(), asked)

        pause(false)
        runCurrent()
        assertEquals(PlaybackState.Playing, engine.state.value)
    }

    @Test
    fun aChannelThatEndsOrFailsWhilePausedIsPreparedAgainOnlyWhenItResumes() = test {
        runCurrent()
        for ((index, stopped) in listOf<() -> Unit>({ engine.end() }, { engine.fail(PlaybackError.NETWORK) }).withIndex()) {
            pause()
            runCurrent()
            stopped()
            advanceTimeBy(1.minutes)
            assertEquals(1 + index, engine.preparations)
            assertFalse("a failure said under a pause", player.playback.value is LivePlayback.Failed)

            pause(false)
            runCurrent()
            assertEquals(2 + index, engine.preparations)
            assertEquals(PlaybackState.Playing, engine.state.value)
        }
        assertEquals("http://stream.invalid/a/3", engine.item?.url)
    }

    /** Never closer: the provider would see a burst of the account's tries. */
    @Test
    fun aStreamThatAlwaysEndsIsTriedAgainAtOnceThenFurtherApartForAsLongAsItIsAskedFor() = test {
        val tries = failAtOnce(times = 6) { end() }

        assertEquals(listOf(0L, 8_000L, 30_000L, 60_000L, 60_000L), tries.zipWithNext { a, b -> b - a })
        assertEquals(failed(LiveFailure.Ended, retrying = true), player.playback.value)
    }

    @Test
    fun aNetworkFailureIsAReconnectionThenFromTheThirdTheChannelDoesNotAnswerUntilItPlays() = test {
        runCurrent()
        engine.refusal = PlaybackError.NETWORK
        engine.fail(PlaybackError.NETWORK)
        runCurrent()
        assertEquals("tried again at once", 2, engine.preparations)
        assertEquals(LivePlayback.Reconnecting, player.playback.value)

        advanceTimeBy(LivePlayer.RETRY_DELAYS[1])
        runCurrent()
        assertEquals(3, engine.preparations)
        assertEquals(failed(LiveFailure.Stream(PlaybackError.NETWORK), retrying = true), player.playback.value)

        engine.refusal = null
        advanceTimeBy(LivePlayer.RETRY_DELAYS[2])
        runCurrent()
        assertEquals(LivePlayback.Playing, player.playback.value)
    }

    /** Asked again, a provider that refused or failed would see a burst of the account's requests. */
    @Test
    fun aStreamTheProviderAnsweredWithAStatusIsNotTriedAgainUntilTheViewerAsks() = test {
        runCurrent()
        for (status in listOf(404, 503)) {
            val before = engine.preparations
            engine.fail(PlaybackError.NETWORK, httpStatus = status)
            advanceTimeBy(10.minutes)
            assertEquals(failed(LiveFailure.Stream(PlaybackError.NETWORK, status), retrying = false), player.playback.value)
            assertEquals(before, engine.preparations)

            player.retry()
            runCurrent()
            assertEquals(before + 1, engine.preparations)
            assertEquals(LivePlayback.Playing, player.playback.value)
        }
    }

    @Test
    fun aChannelThatPlayedForAWhileHasAllItsTriesBack() = test {
        runCurrent()
        repeat(20) {
            advanceTimeBy(LivePlayer.STEADY + 1.seconds)
            engine.end()
            advanceTimeBy(LivePlayer.RETRY_DELAYS.first())
            runCurrent()
            assertEquals("after $it ends", PlaybackState.Playing, engine.state.value)
        }
    }

    @Test
    fun whatAnotherTryCannotChangeIsSaidAtOnceUntilTheViewerAsks() = test {
        runCurrent()
        for (error in listOf(PlaybackError.FORMAT, PlaybackError.DECODER, PlaybackError.LIMIT_REACHED)) {
            val before = engine.preparations
            engine.fail(error)
            advanceTimeBy(10.minutes)
            assertEquals(failed(LiveFailure.Stream(error), retrying = false), player.playback.value)
            assertEquals(before, engine.preparations)

            player.retry()
            runCurrent()
            assertEquals(before + 1, engine.preparations)
            assertEquals(LivePlayback.Playing, player.playback.value)
        }
    }

    @Test
    fun theViewerDoesNotWaitForTheNextTry() = test {
        failAtOnce(times = 3) { end() }
        assertEquals(failed(LiveFailure.Ended, retrying = true), player.playback.value)

        player.retry()
        runCurrent()
        assertEquals(4, engine.preparations)
        assertEquals(PlaybackState.Playing, engine.state.value)

        // What the viewer asks for counts as a first try: it has all the others after it.
        engine.end()
        advanceTimeBy(2.seconds)
        runCurrent()
        assertEquals(5, engine.preparations)
        assertEquals(PlaybackState.Playing, engine.state.value)
    }

    @Test
    fun aChannelResumedAfterItBrokeOffHasAllItsTriesBack() = test {
        failAtOnce(times = 3) { end() }
        while (engine.preparations < 4) advanceTimeBy(1.seconds)
        runCurrent()
        pause()
        runCurrent()
        engine.end()
        runCurrent()
        pause(false)
        runCurrent()
        assertEquals(5, engine.preparations)

        engine.end()
        runCurrent()
        assertEquals("tried again at once", 6, engine.preparations)
    }

    /** Its picture is hidden then, and its connection may be the only one the provider allows. */
    @Test
    fun theLastChannelIsStoppedOnceTheNextOneHasNoAddress() = test {
        runCurrent()
        addressFails = ChannelUnavailable()
        zap("b")
        runCurrent()
        assertTrue(player.playback.value is LivePlayback.Failed)
        assertEquals(PlaybackState.Idle, engine.state.value)
    }

    @Test
    fun anAddressNotComposedIsTriedAgainForTheNetworkOnly() = test {
        addressFails = NetException.ConnectTimeout()
        advanceTimeBy(5.minutes)
        assertEquals("at once, then 8, 30 and every 60 seconds", listOf(0, 0, 8, 38, 98, 158, 218, 278).size, asked.size)

        asked.clear()
        val gone = ChannelUnavailable()
        addressFails = gone
        zap("b")
        advanceTimeBy(5.minutes)
        assertEquals(listOf("b"), asked)
        assertEquals(failed(LiveFailure.Address(gone), retrying = false), player.playback.value)

        addressFails = null
        player.retry()
        runCurrent()
        assertEquals(PlaybackState.Playing, engine.state.value)
    }

    /** A provider may count a portal's session, or the request of an address, as a connection beside the stream still open. */
    @Test
    fun theLastChannelIsClosedBeforeTheAddressOfTheNextIsAsked() = test {
        runCurrent()
        zap("b")
        runCurrent()
        zap("c")
        runCurrent()
        assertEquals(listOf(PlaybackState.Idle, PlaybackState.Idle, PlaybackState.Idle), engineAtAddress)
        assertEquals(PlaybackState.Playing, engine.state.value)
    }

    @Test
    fun aZapSilencesTheLastChannelAndForgetsItsAddress() = test {
        addressTakes = 1.seconds
        advanceTimeBy(2.seconds)
        zap("b")
        runCurrent()
        assertEquals("the last channel is still heard", PlaybackState.Idle, engine.state.value)
        assertEquals(LivePlayback.Loading, player.playback.value)

        zap("c")
        advanceTimeBy(2.seconds)
        assertEquals(listOf("a", "b", "c"), asked)
        assertEquals("http://stream.invalid/c/3", engine.item?.url)
        assertEquals(2, engine.preparations)
        assertTrue(engine.playsWhenReady)
    }

    @Test
    fun aZapFromAPausedChannelDoesNotLetItBeHeard() = test {
        runCurrent()
        pause()
        runCurrent()
        addressTakes = 1.seconds
        zap("b")
        runCurrent()
        assertFalse(engine.playsWhenReady)
        advanceTimeBy(2.seconds)
        assertTrue(engine.playsWhenReady)
    }

    @Test
    fun whatTheSystemPausesIsPausedForTheViewerWhoResumesInOnePress() = test {
        runCurrent()
        wanted.value = wanted.value.copy(bannerVisible = false)
        engine.interrupt()
        runCurrent()
        assertEquals(openLive("a").copy(paused = true), wanted.value)
        assertEquals(PlaybackState.Paused, engine.state.value)
        advanceTimeBy(10.minutes)
        assertFalse("it went on by itself", engine.playsWhenReady)

        wanted.value = stepLive(listOf(ChannelGroup("g", listOf("a"))), wanted.value, RemoteAction.PAUSE_LIVE).state
        runCurrent()
        assertEquals(PlaybackState.Playing, engine.state.value)
        assertEquals("on the same address", listOf("a"), asked)
    }

    /** The failure said until then would hide the pause, and Play/Pause would ask for a try instead of resuming. */
    @Test
    fun aTryTheSystemPausesIsNoLongerAFailure() = test {
        runCurrent()
        engine.refusal = PlaybackError.NETWORK
        engine.fail(PlaybackError.NETWORK)
        advanceTimeBy(LivePlayer.RETRY_DELAYS[1])
        runCurrent()
        engine.refusal = null
        engine.loading = true
        advanceTimeBy(LivePlayer.RETRY_DELAYS[2])
        runCurrent()
        assertEquals(failed(LiveFailure.Stream(PlaybackError.NETWORK), retrying = true), player.playback.value)

        engine.interrupt()
        runCurrent()
        assertTrue(wanted.value.paused)
        assertEquals(PlaybackState.Preparing, engine.state.value)
        assertEquals(LivePlayback.Loading, player.playback.value)

        engine.loading = false
        pause(false)
        runCurrent()
        assertEquals(LivePlayback.Playing, player.playback.value)
        assertEquals(4, engine.preparations)
    }

    @Test
    fun anInterruptionOfAChannelJustLeftDoesNotPauseTheNextOne() = test {
        runCurrent()
        engine.interrupt()
        zap("b")
        runCurrent()
        assertEquals(openLive("b"), wanted.value)
        assertEquals(PlaybackState.Playing, engine.state.value)
    }

    @Test
    fun aSoundBorrowedIsNoPauseAndTheChannelGoesOn() = test {
        runCurrent()
        engine.hold()
        advanceTimeBy(1.minutes)
        assertEquals(LivePlayback.Held, player.playback.value)
        assertEquals(openLive("a"), wanted.value)

        engine.regain()
        runCurrent()
        assertEquals(LivePlayback.Playing, player.playback.value)
        assertEquals(listOf("a"), asked)

        engine.hold()
        runCurrent()
        engine.buffer()
        runCurrent()
        assertEquals(LivePlayback.Loading, player.playback.value)
    }

    /** Trying again would take the sound from the other app. */
    @Test
    fun aChannelThatFailsWhileTheSoundIsBorrowedIsPaused() = test {
        runCurrent()
        for ((index, stopped) in listOf<() -> Unit>({ engine.fail(PlaybackError.NETWORK) }, { engine.end() }).withIndex()) {
            engine.hold()
            runCurrent()
            stopped()
            advanceTimeBy(10.minutes)
            assertEquals(openLive("a").copy(paused = true), wanted.value)
            assertEquals(1 + index, engine.preparations)

            pause(false)
            runCurrent()
            assertEquals(2 + index, engine.preparations)
            assertEquals(PlaybackState.Playing, engine.state.value)
        }
    }

    @Test
    fun aRetryAskedDuringATryIsNotKeptForALaterFailure() = test {
        failAtOnce(times = 2) { end() }
        addressTakes = 1.seconds
        advanceTimeBy(LivePlayer.RETRY_DELAYS[1] + 500.milliseconds)
        player.retry()
        advanceTimeBy(1.seconds)
        runCurrent()
        assertEquals(LivePlayback.Playing, player.playback.value)

        engine.fail(PlaybackError.FORMAT)
        advanceTimeBy(5.minutes)
        assertEquals(failed(LiveFailure.Stream(PlaybackError.FORMAT), retrying = false), player.playback.value)
        assertEquals(3, engine.preparations)
    }

    @Test
    fun aRetryAskedOfAChannelSinceLeftIsNotTheNextOnes() = test {
        runCurrent()
        player.retry()
        zap("b")
        runCurrent()
        engine.fail(PlaybackError.FORMAT)
        runCurrent()
        assertEquals(failed(LiveFailure.Stream(PlaybackError.FORMAT), retrying = false), player.playback.value)
    }

    /** Nothing opens beside it: the channel is asked for again, ever further apart, until it is closed. Another quality would wait for it as well. */
    @Test
    fun aStreamBeforeThatIsLongToCloseIsWaitedForAsACutOfTheNetwork() = runTest {
        val gate = StreamGate(longestWait = 1.milliseconds)
        val before = gate.ticket()
        gate.enter(before)
        val times = mutableListOf<Long>()
        val player = LivePlayer(engine, wanted, qualitiesOf = { listOf(it, "$it-hd") }) { key ->
            times += testScheduler.currentTime / 1_000
            gate.awaitClosed()
            PlaybackItem("http://stream.invalid/$key")
        }
        backgroundScope.launch { player.run() }
        runCurrent()
        assertEquals(LivePlayback.Reconnecting, player.playback.value)
        advanceTimeBy(100.seconds)
        assertEquals(listOf(0L, 0L, 8L, 38L, 98L), times)
        assertTrue((player.playback.value as LivePlayback.Failed).retrying)
        assertEquals("beside it", 0, engine.preparations)
        assertEquals(null, wanted.value.variant)

        gate.leave(before)
        advanceTimeBy(1.minutes)
        assertEquals(LivePlayback.Playing, player.playback.value)
        assertEquals(1, engine.preparations)
    }
}
