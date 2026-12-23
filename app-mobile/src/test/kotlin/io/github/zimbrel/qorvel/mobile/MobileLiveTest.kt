package io.github.zimbrel.qorvel.mobile

import android.view.Surface
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.tv.player.FakePlaybackEngine
import io.github.zimbrel.qorvel.tv.player.PlaybackItem
import io.github.zimbrel.qorvel.tv.player.PlaybackState
import io.github.zimbrel.qorvel.ui.live.Touch
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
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
class MobileLiveTest {
    private val one = Channel("s", "1")
    private val two = Channel("s", "2")
    private val three = Channel("s", "3")
    private val group = listOf(one, two, three)

    private val engines = mutableListOf<FakePlaybackEngine<Surface>>()
    private val asked = mutableListOf<Channel>()
    private val holders = mutableListOf<Int>()
    private var holding = 0
    private var addressTakes = 0.milliseconds

    /** The engines alive at once, as the host made and released them. */
    private var alive = 0
    private var mostAlive = 0

    private fun kotlinx.coroutines.test.TestScope.live() = MobileLive(
        backgroundScope,
        engineFactory = { FakePlaybackEngine<Surface>().also { engines += it; alive++; mostAlive = maxOf(mostAlive, alive) } },
        itemOf = { channel ->
            asked += channel
            delay(addressTakes)
            PlaybackItem("http://stream.invalid/${channel.key}")
        },
        whilePlaying = { holding++; try { awaitCancellation() } finally { holding-- } },
    )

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
    fun tenFastSwipesPlayTheLastChannelAloneOnTheOneEngine() = runTest {
        addressTakes = 500.milliseconds
        val live = live()
        val session = live.open(one, group)
        runCurrent()
        repeat(10) {
            session.touched(Touch.SWIPE_NEXT)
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

    @Test
    fun theSurfaceGoesToTheEngineWhateverComesFirst() = runTest {
        val live = live()
        live.open(one, group)
        runCurrent()
        // No Surface can be made here: null is what a destroyed one gives.
        live.bind(null)
        assertFalse(engines.single().surface != null)
    }
}
