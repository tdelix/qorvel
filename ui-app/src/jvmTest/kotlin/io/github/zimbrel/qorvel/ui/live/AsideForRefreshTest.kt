package io.github.zimbrel.qorvel.ui.live

import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.tv.live.StreamServer
import io.github.zimbrel.qorvel.tv.player.FakePlaybackEngine
import io.github.zimbrel.qorvel.tv.player.PlaybackError
import io.github.zimbrel.qorvel.tv.player.PlaybackItem
import io.github.zimbrel.qorvel.tv.player.PlaybackState
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** A refresh the viewer asks for while a channel plays, over a simulated engine. Fictive values only. */
@OptIn(ExperimentalCoroutinesApi::class)
class AsideForRefreshTest {
    private val one = Channel("s", "1")
    private val two = Channel("s", "2")
    private val other = Channel("t", "9")
    private val engine = FakePlaybackEngine<Any>()
    private val asked = mutableListOf<Channel>()

    /** What the engine did as the download began, and its end. */
    private val duringDownload = mutableListOf<PlaybackState>()
    private var ended = 0
    private var waitedClosed = 0

    /** The last stream asked for, and up to which one each wait was. */
    private var streams = 0L
    private val awaited = mutableListOf<Long>()

    private lateinit var live: LiveHolder<Any>
    private lateinit var aside: AsideForRefresh

    /** What takes the place of [one] when it fails. */
    private val standIns = LiveStandIns<Channel>({ if (it == one) listOf(other) else emptyList() }, { it.sourceId }, { StreamServer(it.sourceId, isResting = aside.isRefreshing(it.sourceId)) })

    private fun TestScope.play(channel: Channel) {
        aside = AsideForRefresh(backgroundScope, { live.session }, { streams }, { waitedClosed++; awaited += it })
        live = LiveHolder<Any>(
            backgroundScope,
            engineFactory = { engine },
            itemOf = { aside.before(it); asked += it; streams++; PlaybackItem("http://stream.invalid/${it.key}") },
            whilePlaying = { awaitCancellation() },
            standIns = standIns,
        )
        live.open(channel, listOf(one, two, other))
        runCurrent()
        assertEquals(PlaybackState.Playing, engine.state.value)
    }

    private fun TestScope.refresh(vararg sources: String, fails: Boolean = false) = backgroundScope.launch {
        runCatching {
            aside.during(sources.toSet()) {
                duringDownload += engine.state.value
                delay(5.seconds)
                ended++
                if (fails) error("fictive")
            }
        }
    }.also { runCurrent() }

    @Test
    fun theChannelStopsForTheRefreshOfItsSourceThenPlaysAgain() = runTest {
        play(one)

        refresh("s")
        assertEquals("closed before the download", listOf<PlaybackState>(PlaybackState.Idle), duringDownload)
        assertEquals(1, waitedClosed)
        advanceTimeBy(4.seconds)
        assertEquals("nothing is asked for meanwhile", listOf(one), asked)

        advanceTimeBy(1.seconds)
        runCurrent()
        assertEquals(1, ended)
        assertEquals(listOf(one, one), asked)
        assertEquals(PlaybackState.Playing, engine.state.value)
        assertEquals("opened once more, not twice", 2, engine.preparations)
    }

    @Test
    fun theChannelPlaysAgainWhenTheRefreshFails() = runTest {
        play(one)

        refresh("s", fails = true)
        advanceTimeBy(5.seconds)
        runCurrent()

        assertEquals(PlaybackState.Playing, engine.state.value)
    }

    @Test
    fun aChannelOfAnotherSourcePlaysOn() = runTest {
        play(other)

        refresh("s")
        advanceTimeBy(6.seconds)
        runCurrent()

        assertEquals(1, ended)
        assertEquals(listOf<PlaybackState>(PlaybackState.Playing), duringDownload)
        assertEquals("never opened again", 1, engine.preparations)
    }

    /** The viewer zapped just before: its stream closes while that of another source opens. */
    @Test
    fun theLastStreamOfTheSourceIsAwaitedWhileAnotherSourcePlays() = runTest {
        play(one)
        live.session!!.tune(other)
        runCurrent()
        refresh("s")
        assertEquals("not the one that plays", listOf(1L), awaited)
        assertEquals(listOf<PlaybackState>(PlaybackState.Playing), duringDownload)
        assertEquals("never opened again", 2, engine.preparations)
    }

    @Test
    fun theLastStreamIsAwaitedOnceTheScreenIsLeft() = runTest {
        play(one)
        live.release()
        refresh("s")
        assertEquals(listOf(1L), awaited)
        assertEquals(1, duringDownload.size)
    }

    @Test
    fun aChannelAskedForMeanwhileWaitsOnlyForItsOwnSource() = runTest {
        play(one)
        refresh("s")

        live.session!!.tune(two)
        advanceTimeBy(1.seconds)
        assertEquals("of the source being refreshed", listOf(one), asked)

        live.session!!.tune(other)
        runCurrent()
        assertEquals(listOf(one, other), asked)
        assertEquals(PlaybackState.Playing, engine.state.value)
        advanceTimeBy(10.seconds)
        runCurrent()
        assertEquals("it plays on once the refresh is over", listOf(one, other), asked)
    }

    @Test
    fun aPausedChannelStaysPaused() = runTest {
        play(one)
        live.session!!.togglePause()
        runCurrent()

        refresh("s")
        advanceTimeBy(6.seconds)
        runCurrent()
        assertEquals("nothing is opened for a paused channel", listOf(one), asked)

        live.session!!.togglePause()
        runCurrent()
        assertEquals(PlaybackState.Playing, engine.state.value)
    }

    /** Its list, then its guide: the channel waits for both. */
    @Test
    fun twoRefreshesOfTheSameSource() = runTest {
        play(one)
        refresh("s")
        advanceTimeBy(3.seconds)
        refresh("s", "guide")
        advanceTimeBy(3.seconds)
        assertEquals(1, ended)
        assertEquals(listOf(one), asked)

        advanceTimeBy(3.seconds)
        runCurrent()
        assertEquals(listOf(one, one), asked)
    }

    @Test
    fun theAppGoesBehindMeanwhile() = runTest {
        play(one)
        refresh("s")

        live.release()
        advanceTimeBy(10.seconds)
        runCurrent()

        assertEquals("nothing plays behind", listOf(one), asked)
        assertTrue(live.session == null)
    }

    /** The source that counts is the one of the stream, not that of the line it plays for. */
    @Test
    fun theOneInItsPlacePlaysOnForTheRefreshOfTheLineAndStopsForItsOwn() = runTest {
        play(one)
        engine.fail(PlaybackError.NETWORK)
        runCurrent()
        assertEquals(listOf(one, other), asked)

        refresh("s")
        assertEquals(listOf<PlaybackState>(PlaybackState.Playing), duringDownload)
        advanceTimeBy(6.seconds)
        runCurrent()
        assertEquals(listOf(one, other), asked)

        refresh("t")
        assertEquals(PlaybackState.Idle, duringDownload.last())
        advanceTimeBy(6.seconds)
        runCurrent()
        assertEquals(other, asked.last())
        assertEquals(PlaybackState.Playing, engine.state.value)
    }

    @Test
    fun oneOfASourceBeingRefreshedDoesNotTakeOver() = runTest {
        play(one)
        refresh("t")
        engine.fail(PlaybackError.NETWORK)
        runCurrent()
        assertEquals(listOf(one, one), asked)
    }

    @Test
    fun theOneInItsPlaceLeavesItOnceItsSourceIsGone() = runTest {
        play(one)
        engine.fail(PlaybackError.NETWORK)
        runCurrent()
        val session = live.session
        live.forget("t")
        runCurrent()
        assertEquals("the line is still the one watched", session, live.session)
        assertEquals(one, live.last)
    }

    /** Its line stays: only the refresh stops it, which has it ask for nothing before its end. */
    @Test
    fun theOneInItsPlaceAsksForNothingBeforeItsSourceIsMerged() = runTest {
        play(one)
        engine.fail(PlaybackError.NETWORK)
        runCurrent()
        live.leave("t")
        live.leave("u")
        runCurrent()
        assertEquals(listOf(one, other), asked)
        assertEquals(PlaybackState.Playing, engine.state.value)
        refresh("t", "u")
        assertEquals(PlaybackState.Idle, duringDownload.last())
        advanceTimeBy(4.seconds)
        assertEquals(listOf(one, other), asked)
        advanceTimeBy(1.seconds)
        runCurrent()
        assertEquals(listOf(one, other, other), asked)
        assertEquals(one to other, live.session!!.state.value.let { it.channel to it.played })
    }

    /** Which of the two opens is about to change: it is not taken up again by itself. */
    @Test
    fun aChannelOfASourceThatIsMergedStopsForGood() = runTest {
        play(one)
        live.leave("s")
        refresh("s", "t")
        advanceTimeBy(6.seconds)
        runCurrent()
        assertEquals(listOf(one), asked)
        assertEquals(PlaybackState.Idle, engine.state.value)
        assertEquals(null, live.last)
    }
}
