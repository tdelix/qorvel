package io.github.zimbrel.qorvel.tv.live

import io.github.zimbrel.qorvel.tv.player.PlaybackError
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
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

/** How long the banner stays, in virtual time. */
@OptIn(ExperimentalCoroutinesApi::class)
class BannerTimeoutTest {

    private val wanted = MutableStateFlow(openLive("a"))
    private val playback = MutableStateFlow<LivePlayback>(LivePlayback.Playing)

    private fun test(body: suspend TestScope.() -> Unit) = runTest {
        backgroundScope.launch { BannerTimeout(wanted, playback).run() }
        runCurrent()
        body()
    }

    private fun TestScope.pass(time: Duration) {
        advanceTimeBy(time)
        runCurrent()
    }

    /** The banner stays [SHOWN_FOR] from now, no less and no more. */
    private fun TestScope.assertGoesInTime() {
        runCurrent()
        assertTrue("not shown", wanted.value.bannerVisible)
        pass(SHOWN_FOR - 1.milliseconds)
        assertTrue("gone too early", wanted.value.bannerVisible)
        pass(1.milliseconds)
        assertFalse("still there", wanted.value.bannerVisible)
    }

    private fun TestScope.assertStays() {
        pass(10.minutes)
        assertTrue("gone", wanted.value.bannerVisible)
    }

    private fun failed(retrying: Boolean) = LivePlayback.Failed(LiveFailure.Stream(PlaybackError.NETWORK), retrying)

    @Test
    fun theBannerGoesByItself() = test {
        assertGoesInTime()
        assertEquals("only the banner", openLive("a").copy(bannerVisible = false), wanted.value)
    }

    @Test
    fun calledBackItStaysAsLongAgain() = test {
        pass(SHOWN_FOR)
        wanted.update { it.copy(bannerVisible = true) }
        assertGoesInTime()
    }

    @Test
    fun aNewChannelStartsTheTimeAgain() = test {
        pass(4.seconds)
        wanted.value = openLive("b")
        assertGoesInTime()
    }

    /** The key is handled after the time is up, and before the banner goes. */
    @Test
    fun aKeyPressedAsTheTimeIsUpHasTheLastWord() = test {
        advanceTimeBy(SHOWN_FOR)
        wanted.value = openLive("b")
        runCurrent()
        assertEquals(openLive("b"), wanted.value)
        assertGoesInTime()
    }

    @Test
    fun itStaysWhilePausedAndAsLongAgainOnceResumed() = test {
        pass(4.seconds)
        wanted.update { it.copy(paused = true) }
        assertStays()
        wanted.update { it.copy(paused = false) }
        assertGoesInTime()
    }

    @Test
    fun itStaysWhileTheChannelLoads() = test {
        playback.value = LivePlayback.Loading
        assertStays()
        playback.value = LivePlayback.Playing
        assertGoesInTime()
    }

    @Test
    fun itStaysWhileAnotherAppHasTheSound() = test {
        playback.value = LivePlayback.Held
        assertStays()
        playback.value = LivePlayback.Playing
        assertGoesInTime()
    }

    @Test
    fun aFailureShowsItUntilTheChannelPlays() = test {
        pass(SHOWN_FOR)
        playback.value = failed(retrying = true)
        assertStays()
        playback.value = LivePlayback.Playing
        assertGoesInTime()
    }

    @Test
    fun hiddenUnderAFailureItDoesNotComeBackForTheNextTries() = test {
        playback.value = failed(retrying = true)
        runCurrent()
        wanted.update { it.copy(bannerVisible = false) }
        runCurrent()
        playback.value = failed(retrying = false)
        runCurrent()
        assertFalse(wanted.value.bannerVisible)
    }

    /** Opened in full, the banner is not timed as the closed one: it folds first, and goes once folded. */
    @Test
    fun openedInFullItStaysThenGoesOnceFolded() = test {
        wanted.update { it.copy(bannerOpen = true) }
        assertStays()
        wanted.update { it.copy(bannerOpen = false) }
        assertGoesInTime()
    }

    /** A programme blocked says no more of itself than the closed banner does. */
    @Test
    fun aProgrammeBlockedFoldsTheOpenedBanner() = test {
        wanted.update { it.copy(bannerOpen = true) }
        playback.value = LivePlayback.Blocked(age = 16)
        runCurrent()
        assertTrue(wanted.value.bannerVisible)
        assertFalse(wanted.value.bannerOpen)
    }

    private companion object {
        /** What the user asked for. */
        val SHOWN_FOR = 5.seconds
    }
}

/** How long the banner opened in full stays, in virtual time. */
@OptIn(ExperimentalCoroutinesApi::class)
class OpenedBannerTimeoutTest {

    private val wanted = MutableStateFlow(openLive("a").copy(bannerOpen = true))
    private val timeout = OpenedBannerTimeout(wanted)

    private fun test(body: suspend TestScope.() -> Unit) = runTest {
        backgroundScope.launch { timeout.run() }
        runCurrent()
        body()
    }

    private fun TestScope.pass(time: Duration) {
        advanceTimeBy(time)
        runCurrent()
    }

    @Test
    fun itFoldsFifteenSecondsAfterItOpenedTheClosedBannerStaying() = test {
        pass(OPEN_FOR - 1.milliseconds)
        assertTrue("folded too early", wanted.value.bannerOpen)
        pass(1.milliseconds)
        assertFalse("still open", wanted.value.bannerOpen)
        assertTrue("the closed banner goes by itself", wanted.value.bannerVisible)
    }

    @Test
    fun eachKeyItTakesGivesItItsFifteenSecondsAgain() = test {
        pass(10.seconds)
        timeout.touch()
        pass(OPEN_FOR - 1.milliseconds)
        assertTrue(wanted.value.bannerOpen)
        pass(1.milliseconds)
        assertFalse(wanted.value.bannerOpen)
    }

    @Test
    fun underAPauseItFoldsAsWell() = test {
        wanted.update { it.pause() }
        pass(OPEN_FOR)
        assertFalse(wanted.value.bannerOpen)
        assertTrue("the pause keeps the closed banner", wanted.value.bannerVisible && wanted.value.paused)
    }

    @Test
    fun openedAgainItStaysAsLongAgain() = test {
        pass(OPEN_FOR)
        pass(1.minutes)
        wanted.update { it.copy(bannerOpen = true) }
        runCurrent()
        pass(OPEN_FOR - 1.milliseconds)
        assertTrue(wanted.value.bannerOpen)
        pass(1.milliseconds)
        assertFalse(wanted.value.bannerOpen)
    }

    private companion object {
        val OPEN_FOR = 15.seconds
    }
}

