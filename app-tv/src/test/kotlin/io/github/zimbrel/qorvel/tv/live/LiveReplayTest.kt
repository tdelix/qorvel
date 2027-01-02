package io.github.zimbrel.qorvel.tv.live

import io.github.zimbrel.qorvel.core.catchup.ReplaySlot
import io.github.zimbrel.qorvel.core.catchup.ReplayStarts
import io.github.zimbrel.qorvel.core.net.NetException
import io.github.zimbrel.qorvel.core.remote.RemoteAction
import io.github.zimbrel.qorvel.tv.channels.ChannelGroup
import io.github.zimbrel.qorvel.tv.player.FakePlaybackEngine
import io.github.zimbrel.qorvel.tv.player.PlaybackError
import io.github.zimbrel.qorvel.tv.player.PlaybackItem
import io.github.zimbrel.qorvel.tv.player.PlaybackState
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/** A programme of the past takes the place of the live, then gives it back: its keys, and its playback over a fake engine in virtual time. */
@OptIn(ExperimentalCoroutinesApi::class)
class LiveReplayTest {

    private val groups = listOf(ChannelGroup("g", listOf("a", "b")))
    private val film = LiveReplay(ReplaySlot(SAMPLE_TIME - 90.minutes, SAMPLE_TIME - 45.minutes), "Film")

    private val engine = FakePlaybackEngine<Any>()
    private val wanted = MutableStateFlow(openLive("a", "g"))

    /** What was asked for, with the state of the engine then. */
    private val asked = mutableListOf<Pair<String, PlaybackState>>()
    private val seen = mutableListOf<Duration>()

    /** Where the provider can start within a programme. */
    private var starts = ReplayStarts.ANYWHERE
    private var archived = true
    private var addressFails: Exception? = null

    private val player = LivePlayer(
        engine, wanted,
        replayOf = { channel, slot, from ->
            asked += "replay $channel" to engine.state.value
            assertEquals(film.slot, slot)
            seen += from
            addressFails?.let { throw it }
            val given = when (starts) {
                ReplayStarts.ANYWHERE -> from
                ReplayStarts.ON_THE_MINUTE -> from.inWholeMinutes.minutes
                ReplayStarts.AT_THE_BEGINNING -> Duration.ZERO
            }
            if (archived) ReplayItem(PlaybackItem("http://stream.invalid/$channel/${seen.size}"), given, starts) else null
        },
        itemOf = { channel ->
            asked += channel to engine.state.value
            PlaybackItem("http://stream.invalid/$channel")
        },
    )

    private fun test(body: suspend TestScope.() -> Unit) = runTest {
        backgroundScope.launch { player.run() }
        runCurrent()
        body()
    }

    /** Past the silent wait before the first try again. */
    private fun TestScope.afterTheFirstWait() {
        advanceTimeBy(LivePlayer.RETRY_DELAYS.first())
        runCurrent()
    }

    private fun TestScope.replay() {
        wanted.value = openReplay("a", film, "g")
        runCurrent()
    }

    private fun after(vararg actions: RemoteAction): LiveState<String> = actions.fold(openReplay("a", film, "g")) { state, action -> stepLive(groups, state, action).state }

    // --- the keys

    @Test
    fun theBannerAndThePauseKeepTheReplay() {
        for (action in listOf(RemoteAction.INFO_BANNER, RemoteAction.HIDE_OVERLAY_OR_CHANNEL_LIST, RemoteAction.PAUSE_LIVE, RemoteAction.CHANNEL_LIST)) {
            assertEquals("$action", film, after(action).replay)
        }
        assertTrue(after(RemoteAction.PAUSE_LIVE).paused)
    }

    @Test
    fun aZapEndsItOnTheNextChannelLive() {
        assertEquals(openLive("b", "g"), after(RemoteAction.NEXT_CHANNEL))
        assertEquals(openLive("b", "g"), after(RemoteAction.PREVIOUS_CHANNEL))
    }

    // --- its playback

    /** The provider may allow one connection: the one of the live is given back first. */
    @Test
    fun theLiveIsStoppedBeforeTheReplayIsAskedFor() = test {
        assertEquals(PlaybackState.Playing, engine.state.value)
        replay()
        assertEquals("replay a" to PlaybackState.Idle, asked.last())
        assertEquals(listOf(Duration.ZERO), seen)
        assertEquals("http://stream.invalid/a/1", engine.item?.url)
        assertEquals(LivePlayback.Playing, player.playback.value)
        assertTrue(engine.playsWhenReady)
    }

    /** Whoever leaves before it plays loses nothing of it. */
    @Test
    fun aReplayOpenedPastItsStartIsAtThatPositionBeforeAnythingPlays() {
        val opened = MutableStateFlow(openReplay("a", LiveReplay(film.slot, "Film", 20.minutes), "g"))
        assertEquals(20.minutes, LivePlayer(engine, opened) { PlaybackItem("http://stream.invalid/$it") }.played.value)
    }

    /** Where the viewer was in a programme is asked of the provider, and is the position it counts from. */
    @Test
    fun aReplayOpenedPastItsStartAsksForThatPositionAndCountsFromIt() = test {
        wanted.value = openReplay("a", LiveReplay(film.slot, "Film", 20.minutes), "g")
        runCurrent()
        assertEquals(listOf(20.minutes), seen)
        assertEquals(20.minutes, player.played.value)
    }

    @Test
    fun aProviderThatCannotStartWithinAProgrammeStartsItFromItsBeginning() = test {
        starts = ReplayStarts.AT_THE_BEGINNING
        wanted.value = openReplay("a", LiveReplay(film.slot, "Film", 20.minutes), "g")
        runCurrent()
        assertEquals(Duration.ZERO, player.played.value)
    }

    @Test
    fun aReplayStartsFromAPausedChannelToo() = test {
        wanted.value = wanted.value.copy(paused = true)
        runCurrent()
        replay()
        assertEquals("replay a" to PlaybackState.Idle, asked.last())
        assertTrue(engine.playsWhenReady)
    }

    @Test
    fun aZapStopsTheReplayBeforeTheNextChannelIsAskedFor() = test {
        replay()
        wanted.value = openLive("b", "g")
        runCurrent()
        assertEquals("b" to PlaybackState.Idle, asked.last())
        assertEquals("http://stream.invalid/b", engine.item?.url)
    }

    @Test
    fun itsEndGivesTheLiveBackUnderItsBanner() = test {
        replay()
        wanted.value = wanted.value.copy(bannerVisible = false)
        advanceTimeBy(45.minutes)
        engine.end()
        runCurrent()
        assertEquals(openLive("a", "g"), wanted.value)
        assertEquals("a", asked.last().first)
        assertEquals(LivePlayback.Playing, player.playback.value)
    }

    @Test
    fun aReplayTheProviderNoLongerHasIsSaidSoAndNotTriedByItself() = test {
        archived = false
        replay()
        assertEquals(LivePlayback.Failed(LiveFailure.NoReplay, retrying = false), player.playback.value)
        advanceTimeBy(10.minutes)
        assertEquals(1, seen.size)
        assertEquals("it stays what was asked for", film, wanted.value.replay)

        archived = true
        player.retry()
        runCurrent()
        assertEquals(LivePlayback.Playing, player.playback.value)
    }

    /** Some providers answer an empty stream: the live in its place would pass for the programme. */
    @Test
    fun aReplayThatEndsBeforeItPlaysIsNone() = test {
        engine.loading = true
        replay()
        engine.end()
        runCurrent()
        assertEquals(LivePlayback.Failed(LiveFailure.NoReplay, retrying = false), player.playback.value)
        assertEquals(film, wanted.value.replay)
    }

    @Test
    fun aReplayThatBreaksOffGoesOnFromThereUnderANewAddress() = test {
        replay()
        advanceTimeBy(10.minutes)
        engine.fail(PlaybackError.NETWORK)
        afterTheFirstWait()
        assertEquals(10.minutes, seen.last())
        assertEquals("http://stream.invalid/a/2", engine.item?.url)

        advanceTimeBy(5.minutes)
        engine.fail(PlaybackError.NETWORK)
        afterTheFirstWait()
        assertEquals(15.minutes, seen.last())
    }

    /** Its provider is asked for nothing of what was seen, however the address fails meanwhile. */
    @Test
    fun anAddressThatFailsIsAskedAgainAtTheSamePlace() = test {
        replay()
        advanceTimeBy(10.minutes)
        addressFails = NetException.ConnectTimeout()
        engine.fail(PlaybackError.NETWORK)
        advanceTimeBy(3.seconds)
        assertEquals(LivePlayback.Reconnecting, player.playback.value)
        addressFails = null
        advanceTimeBy(LivePlayer.RETRY_DELAYS[1])
        assertEquals(LivePlayback.Playing, player.playback.value)
        assertEquals(10.minutes, seen.last())
    }

    @Test
    fun thePausedTimeIsNotSeenTime() = test {
        replay()
        advanceTimeBy(2.minutes)
        wanted.value = wanted.value.copy(paused = true)
        advanceTimeBy(30.minutes)
        assertEquals(2.minutes, player.played.value)
        assertFalse(engine.playsWhenReady)
        wanted.value = wanted.value.copy(paused = false)
        advanceTimeBy(1.minutes)
        runCurrent()
        assertEquals(3.minutes, player.played.value)
        assertEquals("on the same address", 1, seen.size)
    }

    /** Behind another app, the stream is given back. */
    @Test
    fun backInFrontItGoesOnWhereItWas() = runTest {
        wanted.value = openReplay("a", film, "g")
        val shown = backgroundScope.launch { player.run() }
        advanceTimeBy(10.minutes)
        runCurrent()
        shown.cancelAndJoin()
        engine.stop()
        advanceTimeBy(60.minutes)
        backgroundScope.launch { player.run() }
        runCurrent()
        assertEquals(10.minutes, seen.last())
    }

    @Test
    fun theSameProgrammeChosenLaterStartsFromItsBeginning() = test {
        replay()
        advanceTimeBy(10.minutes)
        wanted.value = openLive("a", "g")
        runCurrent()
        assertNull(wanted.value.replay)
        replay()
        assertEquals(Duration.ZERO, seen.last())
        assertEquals(Duration.ZERO, player.played.value)
    }

    /** A recording may be longer than its programme: cut past its end, there is nothing left to ask for. */
    @Test
    fun aReplayCutPastItsEndGivesTheLiveBack() = test {
        replay()
        advanceTimeBy(46.minutes)
        engine.fail(PlaybackError.NETWORK)
        runCurrent()
        assertEquals(openLive("a", "g"), wanted.value)
        assertEquals(1, seen.size)
    }

    /** A server may close the connection before it sent everything, as if it had. */
    @Test
    fun aReplayClosedLongBeforeItsEndGoesOnFromThere() = test {
        replay()
        advanceTimeBy(10.minutes)
        engine.end()
        afterTheFirstWait()
        assertEquals(listOf(Duration.ZERO, 10.minutes), seen)
        assertEquals(film, wanted.value.replay)
        assertEquals(LivePlayback.Playing, player.playback.value)

        advanceTimeBy(34.minutes)
        engine.end()
        runCurrent()
        assertEquals("the recording was a little shorter", openLive("a", "g"), wanted.value)
    }

    @Test
    fun whereOnlyWholeProgrammesPlayItStartsAgain() = test {
        starts = ReplayStarts.AT_THE_BEGINNING
        replay()
        advanceTimeBy(30.minutes)
        engine.fail(PlaybackError.NETWORK)
        afterTheFirstWait()
        assertEquals(Duration.ZERO, player.played.value)
        advanceTimeBy(20.minutes)
        engine.fail(PlaybackError.NETWORK)
        afterTheFirstWait()
        assertEquals("the live came in the middle", film, wanted.value.replay)
        assertEquals(20.minutes, seen.last())
    }

    /** The recording is shorter than the guide says: the whole of it again would never end. */
    @Test
    fun whereOnlyWholeProgrammesPlayAnEndIsTheEnd() = test {
        starts = ReplayStarts.AT_THE_BEGINNING
        replay()
        advanceTimeBy(40.minutes)
        engine.end()
        runCurrent()
        assertEquals(openLive("a", "g"), wanted.value)
        assertEquals(1, seen.size)
    }

    /** What is counted is what plays: the address has no seconds. */
    @Test
    fun aReplayThatGoesOnFromTheMinuteCountsFromIt() = test {
        starts = ReplayStarts.ON_THE_MINUTE
        replay()
        advanceTimeBy(10.minutes + 40.seconds)
        runCurrent()
        engine.fail(PlaybackError.NETWORK)
        afterTheFirstWait()
        assertEquals(10.minutes + 40.seconds, seen.last())
        assertEquals(10.minutes, player.played.value)
        advanceTimeBy(5.seconds)
        runCurrent()
        assertEquals(10.minutes + 5.seconds, player.played.value)
    }

    /** Each try that gives nothing would otherwise go back a little more. */
    @Test
    fun aTryThatGivesNothingLosesNothingOfThePlace() = test {
        starts = ReplayStarts.ON_THE_MINUTE
        replay()
        advanceTimeBy(10.minutes + 40.seconds)
        runCurrent()
        engine.refusal = PlaybackError.NETWORK
        engine.fail(PlaybackError.NETWORK)
        advanceTimeBy(2.minutes)
        assertEquals(List(seen.size - 1) { 10.minutes + 40.seconds }, seen.drop(1))
        assertTrue("$seen", seen.size in 4..6)
        assertEquals(10.minutes + 40.seconds, player.played.value)
    }

    /** The recording is shorter than the guide says: its last minute again and again would never end. */
    @Test
    fun aReplayThatEndsAgainAtTheSamePlaceGivesTheLiveBack() = test {
        starts = ReplayStarts.ON_THE_MINUTE
        replay()
        advanceTimeBy(30.minutes + 40.seconds)
        runCurrent()
        engine.end()
        afterTheFirstWait()
        assertEquals(film, wanted.value.replay)
        advanceTimeBy(40.seconds)
        runCurrent()
        engine.end()
        runCurrent()
        assertEquals(openLive("a", "g"), wanted.value)
        assertEquals(2, seen.size)
    }

    /** It stopped for another reason than its end: the rest is still there. */
    @Test
    fun aReplayThatEndsAgainLongBeforeThatPlaceGoesOn() = test {
        starts = ReplayStarts.ON_THE_MINUTE
        replay()
        advanceTimeBy(30.minutes + 40.seconds)
        runCurrent()
        engine.end()
        afterTheFirstWait()
        advanceTimeBy(20.seconds)
        runCurrent()
        assertEquals(30.minutes + 20.seconds, player.played.value)
        engine.end()
        runCurrent()
        assertEquals("the live came in the middle", film, wanted.value.replay)
        advanceTimeBy(LivePlayer.RETRY_DELAYS[1])
        runCurrent()
        assertEquals(30.minutes + 20.seconds, seen.last())
        assertEquals(3, seen.size)
    }

    /** A network that breaks at the same place again is asked less and less often, though what comes before it plays each time. */
    @Test
    fun aReplayThatBreaksOffAtTheSamePlaceWaitsLongerEachTime() = test {
        starts = ReplayStarts.ON_THE_MINUTE
        replay()
        advanceTimeBy(30.minutes + 40.seconds)
        runCurrent()
        engine.fail(PlaybackError.NETWORK)
        afterTheFirstWait()
        assertEquals(2, seen.size)
        advanceTimeBy(40.seconds)
        runCurrent()
        engine.fail(PlaybackError.NETWORK)
        afterTheFirstWait()
        assertEquals("the first wait is over, not the second", 2, seen.size)
        advanceTimeBy(LivePlayer.RETRY_DELAYS[1])
        runCurrent()
        assertEquals(3, seen.size)

        // Past the place, it has recovered: the next failure is a first one.
        advanceTimeBy(2.minutes)
        runCurrent()
        engine.fail(PlaybackError.NETWORK)
        afterTheFirstWait()
        assertEquals(4, seen.size)
    }

    /** A provider may refuse so short a rest: it is the live that follows, not a message. */
    @Test
    fun aReplayCutJustBeforeItsEndGivesTheLiveBack() = test {
        replay()
        advanceTimeBy(44.minutes)
        engine.fail(PlaybackError.NETWORK)
        runCurrent()
        assertEquals(openLive("a", "g"), wanted.value)
        assertEquals(1, seen.size)
    }

    @Test
    fun theProgrammeThatPlaysAskedForAgainStartsFromItsBeginning() = test {
        replay()
        advanceTimeBy(10.minutes)
        wanted.value = openReplay("a", LiveReplay(film.slot, film.title), "g")
        runCurrent()
        assertEquals(listOf(Duration.ZERO, Duration.ZERO), seen)
        assertEquals(Duration.ZERO, player.played.value)
    }
}
