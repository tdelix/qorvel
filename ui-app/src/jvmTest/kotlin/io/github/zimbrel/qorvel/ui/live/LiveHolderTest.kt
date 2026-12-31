package io.github.zimbrel.qorvel.ui.live

import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.catchup.ReplaySlot
import io.github.zimbrel.qorvel.tv.live.LiveReplay
import io.github.zimbrel.qorvel.tv.live.ReplayItem
import io.github.zimbrel.qorvel.tv.player.FakePlaybackEngine
import io.github.zimbrel.qorvel.tv.player.PlaybackItem
import io.github.zimbrel.qorvel.tv.player.PlaybackState
import io.github.zimbrel.qorvel.tv.player.PlaybackTrack
import io.github.zimbrel.qorvel.tv.player.TrackKind
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The live screen's engine and session over a simulated engine: one stream at a time, nothing once the app is behind another. Fictive values only. */
@OptIn(ExperimentalCoroutinesApi::class)
class LiveHolderTest {
    private val one = Channel("s", "1")
    private val two = Channel("s", "2")
    private val three = Channel("s", "3")
    private val group = listOf(one, two, three)

    private val engines = mutableListOf<FakePlaybackEngine<Any>>()
    private val asked = mutableListOf<Channel>()
    private val holders = mutableListOf<Int>()
    private var holding = 0
    private var addressTakes = 0.milliseconds

    /** The engines alive at once, as the host made and released them. */
    private var alive = 0
    private var mostAlive = 0

    private fun kotlinx.coroutines.test.TestScope.live() = LiveHolder<Any>(
        backgroundScope,
        engineFactory = { FakePlaybackEngine<Any>().also { engines += it; alive++; mostAlive = maxOf(mostAlive, alive) } },
        itemOf = { channel ->
            asked += channel
            delay(addressTakes)
            PlaybackItem("http://stream.invalid/${channel.key}")
        },
        whilePlaying = { holding++; try { awaitCancellation() } finally { holding-- } },
        replayOf = { channel, slot, seen -> seenAsAsked += seen; ReplayItem(PlaybackItem("http://stream.invalid/${channel.key}/${slot.start.epochSeconds}", isRecording = true), seen) },
    )

    /** What was seen of the replay, each time its address was asked for. */
    private val seenAsAsked = mutableListOf<Duration>()
    private val film = LiveReplay(ReplaySlot(Instant.fromEpochSeconds(0), Instant.fromEpochSeconds(3_600)), "Fictive")

    /** No sound comes by itself where the viewer had stopped it, and nothing is asked of the provider for it. */
    @Test
    fun aPausedChannelComesBackPaused() = runTest {
        val live = live()
        live.open(one, group).togglePause()
        runCurrent()
        live.release()
        val asks = asked.size
        val back = live.open(one, group)
        runCurrent()
        assertTrue(back.state.value.paused)
        assertEquals(asks, asked.size)
        assertEquals(PlaybackState.Idle, engines.last().state.value)
        back.togglePause()
        runCurrent()
        assertEquals(PlaybackState.Playing, engines.last().state.value)
        assertEquals(asks + 1, asked.size)

        back.togglePause()
        live.release()
        live.open(one, group).tune(one)
        runCurrent()
        assertEquals("asked for anew, it plays", PlaybackState.Playing, engines.last().state.value)
    }

    private val french = PlaybackTrack("audio:1", TrackKind.AUDIO, "fr", null)
    private val english = PlaybackTrack("audio:2", TrackKind.AUDIO, "en", null)
    private val dutch = PlaybackTrack("subtitle:3", TrackKind.SUBTITLE, "nl", null)
    private val offered = listOf(french, english, dutch)

    /** What plays once the stream of the channel that comes back tells its tracks, to a viewer who reads Dutch. */
    private fun kotlinx.coroutines.test.TestScope.heard(): Map<TrackKind, PlaybackTrack> {
        runCurrent()
        engines.last().setPreferredLanguages(listOf("fr"), listOf("nl"))
        engines.last().offerTracks(offered)
        runCurrent()
        return engines.last().playing.value
    }

    /** Another app was in front for a while: the tracks chosen are still those of the channel, on the engine made for it since. */
    @Test
    fun theTracksChosenAreThoseOfTheChannelUntilAnotherOne() = runTest {
        val live = live()
        live.open(one, group)
        assertEquals(mapOf(TrackKind.AUDIO to french, TrackKind.SUBTITLE to dutch), heard())
        live.session!!.tracks.run { choose(english); turnSubtitlesOff() }
        assertEquals("its stream goes on", 1 to mapOf(TrackKind.AUDIO to english), engines.single().run { preparations to playing.value })
        repeat(2) {
            live.release()
            live.open(one, group)
            assertEquals("$it", mapOf(TrackKind.AUDIO to english), heard())
        }
        live.session!!.zap(forward = true)
        assertEquals("another channel", mapOf(TrackKind.AUDIO to french, TrackKind.SUBTITLE to dutch), heard())
        live.session!!.zap(forward = false)
        assertEquals("nor are they kept for later", mapOf(TrackKind.AUDIO to french, TrackKind.SUBTITLE to dutch), heard())
    }

    /** Whoever watches next has its own. */
    @Test
    fun theTracksChosenAreNotForAnotherViewer() = runTest {
        val live = live()
        live.open(one, group)
        heard()
        live.session!!.tracks.choose(english)
        live.forgetAll()
        live.open(one, group)
        assertEquals(french, heard()[TrackKind.AUDIO])
    }

    @Test
    fun aReplayGoesOnFromWhereItWasLeft() = runTest {
        val live = live()
        live.open(one, group).tuneReplay(two, film)
        runCurrent()
        advanceTimeBy(90.seconds)
        runCurrent()
        // Twice: what was seen before adds up.
        repeat(2) {
            live.release()
            runCurrent()
            val back = live.open(one, group)
            runCurrent()
            assertEquals(two to film.slot, back.state.value.let { it.channel to it.replay?.slot })
            advanceTimeBy(30.seconds)
            runCurrent()
        }
        assertEquals(listOf(0.seconds, 90.seconds, 120.seconds), seenAsAsked)
        assertEquals("never the live beside it", emptyList<Channel>(), asked)
        assertEquals("one stream", 1, engines.count { it.state.value == PlaybackState.Playing })
    }

    /** Whatever makes the channel one not to come back to takes how it was left with it. */
    @Test
    fun howAChannelWasLeftGoesWithIt() = runTest {
        val ends = listOf<LiveHolder<Any>.() -> Unit>({ lock() }, { forgetAll() }, { forget("s") }, { release(); lock() }, { release(); forgetAll() }, { release(); forget("s") })
        ends.forEachIndexed { at, end ->
            val live = live()
            live.open(two, group).apply { tuneReplay(two, film); togglePause() }
            runCurrent()
            live.end()
            val back = live.open(two, group)
            assertEquals("$at", false to null, back.state.value.let { it.paused to it.replay })
            live.release()
        }
    }

    /** The adult channels showed beside it: it is found again as it was, once their list no longer does, and only if the PIN did not open it. */
    @Test
    fun anOrdinaryChannelIsFoundAsItWasLeftOnceTheAdultOnesAreHidden() = runTest {
        fun back(ordinary: Channel?, shown: List<Channel>): Pair<Channel, Boolean> {
            val live = live()
            live.open(two, group).apply { tuneReplay(two, film); togglePause() }
            runCurrent()
            live.lock(ordinary)
            // Told again as the viewer changes.
            live.lock()
            assertEquals(null, live.last)
            live.names = shown.associateWith { it.key }
            return live.open(one, group).state.value.let { it.channel to (it.paused && it.replay != null) }.also { live.release() }
        }
        assertEquals("as it was", two to true, back(two, group))
        assertEquals("the PIN opened its programme", two to false, back(null, group))
        assertEquals("it is an adult one", one to false, back(two, listOf(one, three)))
    }

    @Test
    fun whatOpensOnceTheViewerIsGoneWaitsForHim() = runTest {
        val live = live()
        live.open(two, group)
        live.lock(staysPaused = true)
        live.names = mapOf(one to "1")
        val next = live.open(one, group)
        runCurrent()
        assertEquals(one to true, next.state.value.let { it.channel to it.paused })
        assertEquals(PlaybackState.Idle, engines.last().state.value)
        live.release()
        assertFalse("asked for, it plays", live.open(one, group).also { it.tune(one) }.state.value.paused)
    }

    @Test
    fun theChannelPlaysOnOneEngineAndHoldsTheProvidersConnections() = runTest {
        val live = live()
        live.open(one, group)
        runCurrent()
        assertEquals(1, engines.size)
        assertEquals(listOf(one), asked)
        assertEquals(PlaybackState.Playing, engines.single().state.value)
        assertEquals(1, holding)
    }

    @Test
    fun theChannelThatPlaysKeepsItsNameOnceHidden() = runTest {
        val live = live()
        live.open(one, group)
        runCurrent()
        live.names = mapOf(one to "One", two to "Two")
        live.names = mapOf(two to "Two")
        live.names = emptyMap()
        assertEquals("One", live.nameOf(one))
        assertEquals("", live.nameOf(two))
    }

    @Test
    fun lockedTheChannelIsNeitherNamedNorPlayedAgainUnlessTheListStillHasIt() = runTest {
        val live = live()
        live.names = mapOf(one to "One", two to "Two")
        live.open(two, group)
        runCurrent()
        // Twice, as when the app is left and whoever follows the profile hears of it after.
        repeat(2) { live.lock() }
        runCurrent()
        assertEquals(PlaybackState.Idle, engines.single().state.value)
        assertEquals(null, live.last)
        assertEquals("", live.nameOf(two))
        live.names = mapOf(one to "One")
        assertEquals(null, live.last)
        assertEquals("", live.nameOf(two))

        live.open(one, listOf(one))
        runCurrent()
        assertEquals(one, asked.last())
        live.lock()
        live.names = mapOf(one to "One")
        assertEquals("one the viewer still sees comes back", one, live.last)
    }

    @Test
    fun anotherProfileComesBackToNothingOfTheOneBefore() = runTest {
        val live = live()
        live.names = mapOf(two to "Two")
        live.open(two, group)
        runCurrent()
        live.forgetAll()
        live.names = mapOf(one to "One", two to "Two")
        assertEquals(null, live.last)
        live.open(one, group)
        runCurrent()
        assertEquals(one, asked.last())
    }

    @Test
    fun openingAgainWhileOpenMakesNeitherAnotherEngineNorAnotherStream() = runTest {
        val live = live()
        val first = live.open(one, group)
        runCurrent()
        val again = live.open(two, group)
        runCurrent()
        assertTrue(first === again)
        assertEquals(1, engines.size)
        assertEquals(listOf(one), asked)
    }

    @Test
    fun goingBehindAnotherAppStopsEverythingAndTheReturnResumesOnTheLastChannel() = runTest {
        val live = live()
        val session = live.open(one, group)
        runCurrent()
        session.zap(forward = true)
        runCurrent()
        assertEquals(two, live.last)
        live.release()
        runCurrent()
        assertEquals("the connections are given back", 0, holding)
        assertEquals(PlaybackState.Idle, engines.single().state.value)
        // Nothing runs while it is behind, whatever time passes.
        advanceTimeBy(60.seconds)
        runCurrent()
        assertEquals(listOf(one, two), asked)

        live.open(one, group)
        runCurrent()
        assertEquals("the channel last watched, on a new engine", two, asked.last())
        assertEquals(2, engines.size)
        assertTrue("the engine of before was released", runCatching { engines[0].stop() }.isFailure)
    }

    @Test
    fun theFullscreenComesBackWithTheAppAndNotOnceItWasLeft() = runTest {
        val live = live()
        live.open(one, group).touched(Touch.ENTER_FULLSCREEN)
        runCurrent()
        // The screen goes dark, or another app comes in front, then this one is back.
        live.release()
        val back = live.open(one, group)
        assertTrue(back.touch.value.fullscreen)
        assertFalse("the picture alone, as it was left", back.touch.value.controls)

        back.touched(Touch.LEAVE_FULLSCREEN)
        live.release()
        assertFalse(live.open(one, group).touch.value.fullscreen)
    }

    @Test
    fun anActivityMadeAnewNeverHoldsTwoEnginesOrTwoStreams() = runTest {
        val live = live()
        live.open(one, group)
        runCurrent()
        // What the system does to an activity it recreates: stopped, then started.
        repeat(3) {
            live.release()
            alive--
            runCurrent()
            live.open(one, group)
            runCurrent()
        }
        assertEquals("never two engines at once", 1, mostAlive)
        assertEquals(1, holding)
        assertEquals(PlaybackState.Playing, engines.last().state.value)
        assertTrue(engines.dropLast(1).all { it.state.value == PlaybackState.Idle })
    }

    @Test
    fun tenFastZapsPlayTheLastChannelAloneOnTheOneEngine() = runTest {
        addressTakes = 500.milliseconds
        val live = live()
        val session = live.open(one, group)
        runCurrent()
        repeat(10) {
            session.zap(forward = true)
            advanceTimeBy(50.milliseconds)
        }
        advanceTimeBy(2.seconds)
        runCurrent()
        assertEquals(1, engines.size)
        assertEquals(PlaybackState.Playing, engines.single().state.value)
        assertEquals("http://stream.invalid/${live.last!!.key}", engines.single().item?.url)
        assertEquals("only the last reached the engine", 1, engines.single().preparations)
    }

    @Test
    fun aDeletedSourceStopsWhatPlaysOfItAndIsNotTakenUpAgain() = runTest {
        val live = live()
        live.open(one, group)
        runCurrent()
        live.forget("another")
        runCurrent()
        assertEquals("another source changes nothing", PlaybackState.Playing, engines.single().state.value)

        live.forget("s")
        runCurrent()
        assertEquals(PlaybackState.Idle, engines.single().state.value)
        assertEquals("the connections are given back", 0, holding)

        val left = Channel("t", "9")
        live.open(left, listOf(left))
        runCurrent()
        assertEquals("the first channel left, not the one that is gone", left, asked.last())
    }
}
