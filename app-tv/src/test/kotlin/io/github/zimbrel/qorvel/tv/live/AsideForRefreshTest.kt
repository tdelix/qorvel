package io.github.zimbrel.qorvel.tv.live

import io.github.zimbrel.qorvel.core.catchup.ReplaySlot
import io.github.zimbrel.qorvel.core.net.NetException
import io.github.zimbrel.qorvel.tv.player.AsideForRefresh
import io.github.zimbrel.qorvel.tv.player.FakePlaybackEngine
import io.github.zimbrel.qorvel.tv.player.PlaybackItem
import io.github.zimbrel.qorvel.tv.player.PlaybackState
import io.github.zimbrel.qorvel.tv.player.StreamGate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/** A refresh the viewer asks for while something plays, over a fake engine and in virtual time. A channel is "source/key". Fictive values only. */
@OptIn(ExperimentalCoroutinesApi::class)
class AsideForRefreshTest {
    private val engine = FakePlaybackEngine<Any>()
    private val wanted = MutableStateFlow(openLive("s/1"))
    private val asked = mutableListOf<String>()
    private var addressTakes = Duration.ZERO

    /** What the engine did as each stream was waited for to close, and as each download began. */
    private val atClose = mutableListOf<PlaybackState>()
    private val atDownload = mutableListOf<PlaybackState>()
    private var ended = 0
    private var staysOpen = false

    /** The last stream asked for, and up to which one each wait was. */
    private var streams = 0L
    private val awaited = mutableListOf<Long>()

    private val aside = AsideForRefresh({ streams }) {
        awaited += it
        atClose += engine.state.value
        if (staysOpen) throw StreamGate.StillOpenException()
    }

    private val player = LivePlayer(
        engine, wanted,
        replayOf = { channel, slot, seen -> asked += "$channel from ${slot.start.epochSeconds + seen.inWholeSeconds}"; ReplayItem(PlaybackItem("http://stream.invalid/$channel"), seen) },
        whileFree = { channel, stop, play -> aside.whileFree(channel.substringBefore('/'), stop, play) },
    ) { channel ->
        asked += channel
        delay(addressTakes)
        streams++
        PlaybackItem("http://stream.invalid/$channel")
    }

    private fun TestScope.start(): Job = backgroundScope.launch { player.run() }.also { runCurrent() }

    private fun TestScope.refresh(vararg sources: String, takes: Duration = 5.seconds, ends: suspend () -> Unit = {}): Job = backgroundScope.launch {
        runCatching {
            aside.during(sources.toSet()) {
                atDownload += engine.state.value
                delay(takes)
                ended++
                ends()
            }
        }
    }.also { runCurrent() }

    /** How many refreshes are told as given up from now on. */
    private fun TestScope.countGivenUp(): () -> Int {
        var count = 0
        backgroundScope.launch { aside.givenUp.collect { count++ } }
        runCurrent()
        return { count }
    }

    private fun TestScope.pass(time: Duration) {
        advanceTimeBy(time)
        runCurrent()
    }

    @Test
    fun theChannelIsClosedBeforeTheDownloadAndPlaysAgainAfterIt() = runTest {
        start()
        assertEquals(PlaybackState.Playing, engine.state.value)

        refresh("s")
        assertEquals("its connection is waited for once it stopped", listOf<PlaybackState>(PlaybackState.Idle), atClose)
        assertEquals(listOf<PlaybackState>(PlaybackState.Idle), atDownload)
        assertEquals(LivePlayback.Refreshing, player.playback.value)
        pass(4.seconds)
        assertEquals("nothing is asked for meanwhile", listOf("s/1"), asked)

        pass(1.seconds)
        assertEquals(1, ended)
        assertEquals("asked for once more", listOf("s/1", "s/1"), asked)
        assertEquals(LivePlayback.Playing, player.playback.value)
    }

    @Test
    fun theChannelPlaysAgainWhateverBecameOfTheRefresh() = runTest {
        start()
        val givenUp = countGivenUp()
        val ends = listOf<suspend () -> Unit>({ error("fictive") }, { throw NetException.RequestTimeout() })
        for ((index, end) in ends.withIndex()) {
            refresh("s", ends = end)
            assertEquals(LivePlayback.Refreshing, player.playback.value)
            pass(5.seconds)
            assertEquals(LivePlayback.Playing, player.playback.value)
            assertEquals(2 + index, asked.size)
        }
        val stopped = refresh("s")
        stopped.cancel()
        runCurrent()
        assertEquals("cancelled", LivePlayback.Playing, player.playback.value)
        assertEquals(0, givenUp())
    }

    /** Rather than a download beside the stream. */
    @Test
    fun nothingIsDownloadedWhenTheStreamDoesNotClose() = runTest {
        start()
        staysOpen = true
        refresh("s")
        assertEquals(emptyList<PlaybackState>(), atDownload)
        assertEquals(LivePlayback.Playing, player.playback.value)
    }

    /** The provider has no part in it: the refresh is given up, as for a channel that waited too long. */
    @Test
    fun aStreamThatDoesNotCloseIsNoFailureOfTheRefresh() = runTest {
        start()
        staysOpen = true
        val givenUp = countGivenUp()
        val end = runCatching { aside.during(setOf("s")) { ended++ } }
        runCurrent()
        assertTrue("$end", end.exceptionOrNull() is CancellationException)
        assertEquals(0 to 1, ended to givenUp())
    }

    @Test
    fun anAddressOnItsWayIsGivenUpToo() = runTest {
        addressTakes = 1.minutes
        start()
        refresh("s")
        assertEquals(1, atDownload.size)
        pass(4.seconds)
        assertEquals(listOf("s/1"), asked)
        assertEquals(0, engine.preparations)
    }

    @Test
    fun aChannelOfAnotherSourcePlaysOn() = runTest {
        wanted.value = openLive("t/9")
        start()
        refresh("s")
        assertEquals(listOf<PlaybackState>(PlaybackState.Playing), atDownload)
        pass(6.seconds)
        assertEquals(1, ended)
        assertEquals("never closed nor waited for", 1 to 0, engine.preparations to atClose.size)
    }

    /** The viewer zapped just before: its stream closes while that of another source opens. */
    @Test
    fun theLastStreamOfTheSourceIsAwaitedWhileAnotherSourcePlays() = runTest {
        start()
        wanted.value = openLive("t/9")
        runCurrent()
        assertEquals(LivePlayback.Playing, player.playback.value)
        refresh("s")
        assertEquals("not the one that plays", listOf(1L), awaited)
        assertEquals(listOf<PlaybackState>(PlaybackState.Playing), atDownload)
        pass(6.seconds)

        staysOpen = true
        val givenUp = countGivenUp()
        refresh("s")
        assertEquals("nothing beside it", 1 to 1, atDownload.size to givenUp())
        assertEquals("never closed for it", listOf("s/1", "t/9"), asked)
    }

    @Test
    fun aChannelAskedForMeanwhileWaitsOnlyForItsOwnSource() = runTest {
        start()
        refresh("s")
        wanted.value = openLive("s/2")
        pass(1.seconds)
        assertEquals(LivePlayback.Refreshing, player.playback.value)
        assertEquals(listOf("s/1"), asked)

        wanted.value = openLive("t/9")
        runCurrent()
        assertEquals(LivePlayback.Playing, player.playback.value)
        pass(10.seconds)
        assertEquals("the one left does not come back", listOf("s/1", "t/9"), asked)
    }

    @Test
    fun theLastChannelAskedForPlaysAfterTheRefresh() = runTest {
        start()
        refresh("s")
        wanted.value = openLive("s/2")
        pass(1.seconds)
        wanted.value = openLive("s/3")
        pass(4.seconds)
        assertEquals(listOf("s/1", "s/3"), asked)
    }

    @Test
    fun aChannelChosenDuringASlowRefreshTakesItsPlaceAfterAWhile() = runTest {
        start()
        val slow = backgroundScope.launch {
            aside.during(setOf("s")) {
                try {
                    awaitCancellation()
                } finally {
                    withContext(NonCancellable) { delay(1.seconds) }
                    asked += "let go"
                }
            }
        }
        pass(30.seconds)
        wanted.value = openLive("s/2")
        runCurrent()
        assertEquals("said at once", LivePlayback.Refreshing, player.playback.value)
        pass(6.seconds)
        wanted.value = openLive("s/3")
        runCurrent()
        assertEquals(LivePlayback.Refreshing, player.playback.value)
        pass(3.seconds)
        assertTrue(slow.isActive)

        pass(1.seconds)
        assertEquals("its connection is not let go of yet", listOf("s/1"), asked)
        pass(1.seconds)
        assertEquals("from the first choice on", listOf("s/1", "let go", "s/3"), asked)
        assertEquals(LivePlayback.Playing, player.playback.value)
        assertTrue(slow.isCancelled)
    }

    @Test
    fun theChannelThatWasStoppedWaitsLongerThenPlaysAgain() = runTest {
        start()
        val givenUp = countGivenUp()
        refresh("s", takes = 10.minutes)
        pass(119.seconds)
        assertEquals(0, givenUp())
        assertEquals(LivePlayback.Refreshing, player.playback.value)
        pass(1.seconds)
        assertEquals(LivePlayback.Playing, player.playback.value)
        assertEquals(0 to 1, ended to givenUp())
    }

    /** The time given to what was stopped is over, or nearly: it is not that of a channel chosen since. */
    @Test
    fun aChannelChosenLateInALongRefreshWaitsAsAnyOther() = runTest {
        val givenUp = countGivenUp()
        for (late in listOf(115.seconds, 3.minutes)) {
            val before = givenUp()
            wanted.value = openLive("s/1")
            val screen = start()
            refresh("s", takes = 10.minutes)
            if (late > AsideForRefresh.STOPPED_WAITS) screen.cancel()
            pass(late)
            wanted.value = openLive("s/2")
            val next = if (screen.isActive) screen else start()
            runCurrent()
            pass(9.seconds)
            assertEquals("$late", LivePlayback.Refreshing, player.playback.value)
            assertEquals("$late", before, givenUp())
            pass(1.seconds)
            assertEquals("$late", LivePlayback.Playing, player.playback.value)
            assertEquals("$late", before + 1, givenUp())
            next.cancel()
            runCurrent()
        }
    }

    /** Left before the end of the wait, whatever was chosen: the refresh has the time it takes. */
    @Test
    fun aRefreshNothingWaitsForGoesToItsEnd() = runTest {
        refresh("s", takes = 5.minutes)
        val screen = start()
        assertEquals(LivePlayback.Refreshing, player.playback.value)
        pass(5.seconds)
        screen.cancel()
        pass(5.minutes)
        assertEquals(1, ended)
        assertEquals(emptyList<String>(), asked)
    }

    /** What failed before the refresh is no failure of what plays after it. */
    @Test
    fun theFailuresAreCountedFromNothingAfterARefresh() = runTest {
        start()
        repeat(2) {
            engine.end()
            runCurrent()
        }
        assertEquals(listOf("s/1", "s/1"), asked)
        refresh("s")
        pass(5.seconds)
        assertEquals(3, asked.size)
        engine.end()
        runCurrent()
        assertEquals("asked again at once, as after a first failure", 4, asked.size)
        assertEquals(LivePlayback.Playing, player.playback.value)
    }

    @Test
    fun aPausedChannelStaysPaused() = runTest {
        start()
        wanted.value = wanted.value.copy(paused = true)
        refresh("s")
        pass(6.seconds)
        assertEquals("nothing is opened for it", listOf("s/1"), asked)
        wanted.value = wanted.value.copy(paused = false)
        runCurrent()
        assertEquals(LivePlayback.Playing, player.playback.value)
    }

    @Test
    fun aReplayGoesOnFromWhereItWas() = runTest {
        val start = Instant.fromEpochSeconds(1_000)
        wanted.value = openReplay("s/1", LiveReplay(ReplaySlot(start, start + 60.minutes), "Fictive"))
        start()
        pass(90.seconds)
        refresh("s")
        pass(6.seconds)
        assertEquals(listOf("s/1 from 1000", "s/1 from 1090"), asked)
    }

    /** Its list, then a guide of it and of another source: the channel waits for both. */
    @Test
    fun theChannelWaitsForEveryRefreshOfItsSource() = runTest {
        start()
        refresh("s")
        pass(3.seconds)
        refresh("guide", "t", "s")
        pass(3.seconds)
        assertEquals(1, ended)
        assertEquals(LivePlayback.Refreshing, player.playback.value)
        pass(2.seconds)
        assertEquals(listOf("s/1", "s/1"), asked)
        assertEquals(LivePlayback.Playing, player.playback.value)
    }

    @Test
    fun nothingPlaysAgainOnceTheScreenIsLeft() = runTest {
        val screen = start()
        refresh("s")
        screen.cancel()
        pass(10.seconds)
        assertEquals(1, ended)
        assertEquals(listOf("s/1"), asked)

        refresh("s")
        assertEquals("nobody is waited for any more", 2, atDownload.size)
    }

    /** Behind and in front again while it still runs: it waits, then plays. */
    @Test
    fun theScreenThatComesBackDuringARefreshWaitsForIt() = runTest {
        val screen = start()
        refresh("s")
        screen.cancel()
        start()
        assertNotEquals(LivePlayback.Playing, player.playback.value)
        assertEquals(listOf("s/1"), asked)
        pass(5.seconds)
        assertEquals(LivePlayback.Playing, player.playback.value)
    }

    @Test
    fun withNothingPlayingTheRefreshRunsAtOnce() = runTest {
        refresh("s")
        assertEquals(1, atDownload.size)
        var runs = 0
        backgroundScope.launch { aside.whileFree("s", {}) { runs++; awaitCancellation() } }
        runCurrent()
        assertEquals(0, runs)
        pass(5.seconds)
        assertEquals(1, runs)
        assertTrue(ended == 1)
    }
}
