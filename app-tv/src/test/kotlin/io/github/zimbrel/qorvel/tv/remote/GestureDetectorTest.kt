package io.github.zimbrel.qorvel.tv.remote

import android.os.SystemClock
import android.view.KeyEvent
import io.github.zimbrel.qorvel.core.remote.Gesture
import io.github.zimbrel.qorvel.core.remote.KeyBinding
import io.github.zimbrel.qorvel.core.remote.KeyPress
import io.github.zimbrel.qorvel.core.remote.RemoteAction
import io.github.zimbrel.qorvel.core.remote.RemoteAction.BACK_TO_LIVE
import io.github.zimbrel.qorvel.core.remote.RemoteAction.GO_BACK
import io.github.zimbrel.qorvel.core.remote.RemoteAction.EXIT
import io.github.zimbrel.qorvel.core.remote.RemoteAction.FAVORITES
import io.github.zimbrel.qorvel.core.remote.RemoteAction.HIDE_OVERLAY_OR_CHANNEL_LIST
import io.github.zimbrel.qorvel.core.remote.RemoteAction.INFO_BANNER
import io.github.zimbrel.qorvel.core.remote.RemoteAction.MENU
import io.github.zimbrel.qorvel.core.remote.RemoteAction.NEXT_CHANNEL
import io.github.zimbrel.qorvel.core.remote.RemoteAction.NONE
import io.github.zimbrel.qorvel.core.remote.RemoteAction.NUMBER_ENTRY
import io.github.zimbrel.qorvel.core.remote.RemoteAction.QUALITIES
import io.github.zimbrel.qorvel.core.remote.RemoteAction.QUIT
import io.github.zimbrel.qorvel.core.remote.RemoteAction.SEEK_FORWARD
import io.github.zimbrel.qorvel.core.remote.RemoteContext
import io.github.zimbrel.qorvel.core.remote.RemoteContext.BROWSE
import io.github.zimbrel.qorvel.core.remote.RemoteContext.LIVE
import io.github.zimbrel.qorvel.core.remote.RemoteContext.LIVE_CHANNELS
import io.github.zimbrel.qorvel.core.remote.RemoteContext.VOD_PLAYER
import io.github.zimbrel.qorvel.core.remote.RemoteKeys
import io.github.zimbrel.qorvel.core.remote.RemoteMapping
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowSystemClock
import java.time.Duration

/**
 * Gesture detection on simulated KeyEvent sequences. Press durations come from the
 * events' own times; the double-press delay runs on the test's virtual time.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class GestureDetectorTest {

    private val received = mutableListOf<Pair<RemoteAction, Int>>()
    private val actions get() = received.map { it.first }

    private fun TestScope.detector(
        mapping: RemoteMapping = RemoteMapping(),
        timing: GestureTiming = GestureTiming(),
    ) = GestureDetector(mapping, timing, backgroundScope) { action, keyCode -> received += action to keyCode }

    private fun down(code: Int, downTime: Long, eventTime: Long = downTime, repeat: Int = 0) =
        KeyEvent(downTime, eventTime, KeyEvent.ACTION_DOWN, code, repeat)

    private fun up(code: Int, downTime: Long, eventTime: Long) = KeyEvent(downTime, eventTime, KeyEvent.ACTION_UP, code, 0)

    /** A full press: down at [at], up [held] ms later; returns whether each event was consumed. */
    private fun GestureDetector.press(context: RemoteContext, code: Int, at: Long = 0, held: Long = 100): List<Boolean> =
        listOf(onKeyEvent(context, down(code, at)), onKeyEvent(context, up(code, at, at + held)))

    @Test
    fun aShortPressIsEmittedOnRelease() = runTest {
        val detector = detector()
        assertTrue(detector.onKeyEvent(LIVE, down(RemoteKeys.DPAD_CENTER, 0)))
        assertEquals(emptyList<RemoteAction>(), actions)
        assertTrue(detector.onKeyEvent(LIVE, up(RemoteKeys.DPAD_CENTER, 0, 100)))
        assertEquals(listOf(INFO_BANNER), actions)
    }

    /** Of the keys that fire on press alone: where a longer press means something else, holding is that. */
    @Test
    fun aKeyFiredOnPressIsToldToBeHeldAtEachRepeat() = runTest {
        val held = mutableListOf<Pair<RemoteAction, Int>>()
        val detector = GestureDetector(RemoteMapping(), GestureTiming(), backgroundScope, onHeld = { action, keyCode -> held += action to keyCode }) { action, keyCode -> received += action to keyCode }
        for (code in listOf(RemoteKeys.MEDIA_FAST_FORWARD, RemoteKeys.DPAD_CENTER)) {
            assertTrue(detector.onKeyEvent(VOD_PLAYER, down(code, 0)))
            for (repeat in 1..3) assertTrue(detector.onKeyEvent(VOD_PLAYER, down(code, 0, 400L + 50 * repeat, repeat)))
            assertTrue(detector.onKeyEvent(VOD_PLAYER, up(code, 0, 600)))
        }
        assertEquals(List(3) { SEEK_FORWARD to RemoteKeys.MEDIA_FAST_FORWARD }, held)
        assertEquals(listOf(SEEK_FORWARD, MENU), actions)
    }

    @Test
    fun aLongPressIsEmittedOnceAtTheFirstRepeatPastTheThreshold() = runTest {
        val detector = detector()
        val code = RemoteKeys.DPAD_CENTER
        assertTrue(detector.onKeyEvent(LIVE, down(code, 0)))
        assertTrue(detector.onKeyEvent(LIVE, down(code, 0, 400, repeat = 1)))
        assertTrue(detector.onKeyEvent(LIVE, down(code, 0, 450, repeat = 2)))
        assertEquals(emptyList<RemoteAction>(), actions)
        assertTrue(detector.onKeyEvent(LIVE, down(code, 0, 500, repeat = 3)))
        assertEquals(listOf(QUALITIES), actions)
        assertTrue(detector.onKeyEvent(LIVE, down(code, 0, 550, repeat = 4)))
        assertTrue(detector.onKeyEvent(LIVE, up(code, 0, 600)))
        assertEquals(listOf(QUALITIES), actions)
    }

    @Test
    fun aLongPressWithoutRepeatIsEmittedOnRelease() = runTest {
        detector().press(LIVE, RemoteKeys.DPAD_CENTER, held = 600)
        assertEquals(listOf(QUALITIES), actions)
    }

    @Test
    fun aDoublePressEmitsTheDoubleActionOnly() = runTest {
        val detector = detector()
        assertEquals(listOf(true, true), detector.press(LIVE, RemoteKeys.BACK, at = 0, held = 50))
        advanceTimeBy(100)
        assertEquals(listOf(true, true), detector.press(LIVE, RemoteKeys.BACK, at = 150, held = 50))
        advanceTimeBy(1_000)
        assertEquals(listOf(EXIT), actions)
    }

    @Test
    fun anUnansweredFirstPressFallsBackToShortAfterTheDelay() = runTest {
        val detector = detector()
        detector.press(LIVE, RemoteKeys.BACK)
        advanceTimeBy(299)
        assertEquals(emptyList<RemoteAction>(), actions)
        advanceTimeBy(2)
        assertEquals(listOf(HIDE_OVERLAY_OR_CHANNEL_LIST), actions)
    }

    @Test
    fun twoPressesFurtherApartThanTheDelayAreTwoShortPresses() = runTest {
        val detector = detector()
        detector.press(LIVE, RemoteKeys.BACK)
        advanceTimeBy(400)
        detector.press(LIVE, RemoteKeys.BACK, at = 500)
        advanceTimeBy(1_000)
        assertEquals(listOf(HIDE_OVERLAY_OR_CHANNEL_LIST, HIDE_OVERLAY_OR_CHANNEL_LIST), actions)
    }

    @Test
    fun theDoublePressDelayIsAdjustable() = runTest {
        val detector = detector(timing = GestureTiming(doubleTapMillis = 500))
        detector.press(LIVE, RemoteKeys.BACK)
        advanceTimeBy(400)
        detector.press(LIVE, RemoteKeys.BACK, at = 500)
        advanceTimeBy(1_000)
        assertEquals(listOf(EXIT), actions)
    }

    /** A digit, say, is then typed in a field. */
    @Test
    fun aKeySetForEveryScreenGoesToTheScreensThatDoNothingOfIt() = runTest {
        val digit = RemoteKeys.DIGITS.first()
        val detector = detector(RemoteMapping(global = mapOf(KeyPress(digit, Gesture.SHORT) to RemoteAction.GUIDE)))
        assertEquals(listOf(false, false), detector.press(BROWSE, digit))
        val red = RemoteKeys.COLOURS.first()
        assertEquals(listOf(true, true), detector(RemoteMapping(global = mapOf(KeyPress(red, Gesture.SHORT) to RemoteAction.GUIDE))).press(LIVE, red))
        assertEquals(listOf(RemoteAction.GUIDE), actions)
    }

    /** Back as Android 16 gives it, by a callback. */
    @Test
    fun aTapWithoutKeyEventsIsAPressAndTwoAreADoubleOne() = runTest {
        val detector = detector()
        detector.tap(LIVE, RemoteKeys.BACK)
        assertEquals(emptyList<RemoteAction>(), actions)
        advanceTimeBy(400)
        assertEquals(listOf(HIDE_OVERLAY_OR_CHANNEL_LIST), actions)
        detector.tap(LIVE, RemoteKeys.BACK)
        detector.tap(LIVE, RemoteKeys.BACK)
        advanceTimeBy(400)
        assertEquals(listOf(HIDE_OVERLAY_OR_CHANNEL_LIST, EXIT), actions)
    }

    /** Held long enough, Back goes back to live from any other screen and asks to leave from live, as the threshold passes; its release does nothing more. */
    @Test
    fun aLongBackGoesToLiveOrAsksToLeaveAtTheThresholdOnEveryScreen() = runTest {
        for (context in listOf(LIVE, RemoteContext.LIVE_OVERLAY, LIVE_CHANNELS, RemoteContext.GUIDE, BROWSE, RemoteContext.SETTINGS)) {
            received.clear()
            val does = if (context == LIVE || context == RemoteContext.LIVE_OVERLAY) QUIT else BACK_TO_LIVE
            val detector = detector()
            val code = RemoteKeys.BACK
            assertTrue(context.id, detector.onKeyEvent(context, down(code, 0)))
            assertTrue(context.id, detector.onKeyEvent(context, down(code, 0, 450, repeat = 1)))
            assertEquals(context.id, emptyList<RemoteAction>(), actions)
            assertTrue(context.id, detector.onKeyEvent(context, down(code, 0, 500, repeat = 2)))
            assertEquals(context.id, listOf(does), actions)
            assertTrue(context.id, detector.onKeyEvent(context, down(code, 0, 550, repeat = 3)))
            assertTrue(context.id, detector.onKeyEvent(context, up(code, 0, 900)))
            advanceTimeBy(1_000)
            assertEquals(context.id, listOf(does), actions)
        }
    }

    /** The list closed as Back went down; whether the press is a long one is only known as it ends. */
    @Test
    fun aShortBackOnTheListGoesOnRelease() = runTest {
        val detector = detector()
        assertTrue(detector.onKeyEvent(LIVE_CHANNELS, down(RemoteKeys.BACK, 0)))
        assertEquals(emptyList<RemoteAction>(), actions)
        assertTrue(detector.onKeyEvent(LIVE_CHANNELS, up(RemoteKeys.BACK, 0, 100)))
        assertEquals(listOf(GO_BACK), actions)
    }

    /**
     * From Android 16 the key goes down to the screen, then the system calls back as it is let go, before a cancelled release: the
     * callback ends the press that went down, and its length is that press's.
     */
    @Test
    fun theCallbackOfTheSystemEndsThePressThatWentDown() = runTest {
        val detector = detector()
        val start = SystemClock.uptimeMillis()
        assertTrue(detector.onKeyEvent(LIVE_CHANNELS, down(RemoteKeys.BACK, start)))
        ShadowSystemClock.advanceBy(Duration.ofMillis(100))
        detector.tap(LIVE_CHANNELS, RemoteKeys.BACK)
        detector.onKeyEvent(LIVE_CHANNELS, cancelled(up(RemoteKeys.BACK, start, start + 100)))
        assertEquals(listOf(GO_BACK), actions)

        received.clear()
        val held = SystemClock.uptimeMillis()
        assertTrue(detector.onKeyEvent(LIVE_CHANNELS, down(RemoteKeys.BACK, held)))
        ShadowSystemClock.advanceBy(Duration.ofMillis(600))
        detector.tap(LIVE_CHANNELS, RemoteKeys.BACK)
        detector.onKeyEvent(LIVE_CHANNELS, cancelled(up(RemoteKeys.BACK, held, held + 600)))
        advanceTimeBy(1_000)
        assertEquals("held, never a short press as well", listOf(BACK_TO_LIVE), actions)
    }

    private fun cancelled(event: KeyEvent) = KeyEvent.changeFlags(event, event.flags or KeyEvent.FLAG_CANCELED)

    @Test
    fun anotherKeyFlushesThePendingShortPressFirst() = runTest {
        val detector = detector()
        detector.press(LIVE, RemoteKeys.BACK)
        advanceTimeBy(100)
        detector.press(LIVE, RemoteKeys.CHANNEL_UP, at = 200)
        assertEquals(listOf(HIDE_OVERLAY_OR_CHANNEL_LIST, NEXT_CHANNEL), actions)
        advanceTimeBy(1_000)
        assertEquals(listOf(HIDE_OVERLAY_OR_CHANNEL_LIST, NEXT_CHANNEL), actions)
    }

    @Test
    fun aKeyWithoutDoublePressFiresOnPressWithoutWaiting() = runTest {
        val detector = detector()
        assertTrue(detector.onKeyEvent(LIVE, down(RemoteKeys.CHANNEL_UP, 0)))
        assertEquals(listOf(NEXT_CHANNEL), actions)
        assertTrue(detector.onKeyEvent(LIVE, down(RemoteKeys.CHANNEL_UP, 0, 450, repeat = 1)))
        assertTrue(detector.onKeyEvent(LIVE, up(RemoteKeys.CHANNEL_UP, 0, 500)))
        assertEquals(listOf(NEXT_CHANNEL), actions)
    }

    @Test
    fun aConfiguredDoublePressMakesTheShortPressWait() = runTest {
        val mapping = RemoteMapping(overrides = mapOf(KeyBinding(LIVE, RemoteKeys.CHANNEL_UP, Gesture.DOUBLE) to FAVORITES))
        val detector = detector(mapping)
        detector.press(LIVE, RemoteKeys.CHANNEL_UP)
        runCurrent()
        assertEquals(emptyList<RemoteAction>(), actions)
        advanceTimeBy(299)
        assertEquals(emptyList<RemoteAction>(), actions)
        advanceTimeBy(2)
        assertEquals(listOf(NEXT_CHANNEL), actions)
    }

    @Test
    fun navigationKeysAreLeftToTheScreen() = runTest {
        val detector = detector()
        val code = RemoteKeys.DPAD_UP
        assertFalse(detector.onKeyEvent(BROWSE, down(code, 0)))
        assertFalse(detector.onKeyEvent(BROWSE, down(code, 0, 600, repeat = 1)))
        assertFalse(detector.onKeyEvent(BROWSE, up(code, 0, 700)))
        assertEquals(listOf(false, false), detector.press(BROWSE, RemoteKeys.DPAD_CENTER, at = 1_000))
        advanceTimeBy(1_000)
        assertEquals(emptyList<RemoteAction>(), actions)
    }

    @Test
    fun aLongOkInBrowseIsCapturedAtTheThreshold() = runTest {
        val detector = detector()
        val code = RemoteKeys.DPAD_CENTER
        assertFalse(detector.onKeyEvent(BROWSE, down(code, 0)))
        assertFalse(detector.onKeyEvent(BROWSE, down(code, 0, 400, repeat = 1)))
        assertTrue(detector.onKeyEvent(BROWSE, down(code, 0, 500, repeat = 2)))
        assertTrue(detector.onKeyEvent(BROWSE, down(code, 0, 550, repeat = 3)))
        assertTrue(detector.onKeyEvent(BROWSE, up(code, 0, 600)))
        assertEquals(listOf(MENU), actions)
    }

    @Test
    fun anUnboundKeyIsNotCaptured() = runTest {
        val red = RemoteKeys.COLOURS.first()
        assertEquals(listOf(false, false), detector().press(LIVE, red))
        advanceTimeBy(1_000)
        assertEquals(emptyList<RemoteAction>(), actions)
    }

    @Test
    fun aGlobalSettingBindsAFreeKey() = runTest {
        val red = RemoteKeys.COLOURS.first()
        val detector = detector(RemoteMapping(global = mapOf(KeyPress(red, Gesture.SHORT) to RemoteAction.GUIDE)))
        assertEquals(listOf(true, true), detector.press(LIVE, red))
        assertEquals(listOf(RemoteAction.GUIDE), actions)
    }

    @Test
    fun aSilencedKeyIsConsumedWithoutAction() = runTest {
        val detector = detector(RemoteMapping(overrides = mapOf(KeyBinding(LIVE, RemoteKeys.CHANNEL_UP, Gesture.SHORT) to NONE)))
        assertEquals(listOf(true, true), detector.press(LIVE, RemoteKeys.CHANNEL_UP))
        advanceTimeBy(1_000)
        assertEquals(emptyList<RemoteAction>(), actions)
    }

    @Test
    fun systemKeysAreNeverCaptured() = runTest {
        val systemKeys = listOf(
            KeyEvent.KEYCODE_HOME, KeyEvent.KEYCODE_POWER, KeyEvent.KEYCODE_VOLUME_UP,
            KeyEvent.KEYCODE_VOLUME_DOWN, KeyEvent.KEYCODE_VOLUME_MUTE,
        )
        val mapping = RemoteMapping(
            overrides = systemKeys.associate { KeyBinding(LIVE, it, Gesture.SHORT) to FAVORITES },
            global = systemKeys.associate { KeyPress(it, Gesture.SHORT) to FAVORITES },
        )
        val detector = detector(mapping)
        systemKeys.forEach { assertEquals("key $it", listOf(false, false), detector.press(LIVE, it)) }
        advanceTimeBy(1_000)
        assertEquals(emptyList<RemoteAction>(), actions)
    }

    @Test
    fun enterKeysCountAsOk() = runTest {
        val detector = detector()
        listOf(KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER, KeyEvent.KEYCODE_BUTTON_A).forEachIndexed { i, code ->
            detector.press(LIVE, code, at = i * 1_000L)
        }
        assertEquals(List(3) { INFO_BANNER to RemoteKeys.DPAD_CENTER }, received)
    }

    @Test
    fun theKeyCodeTravelsWithTheAction() = runTest {
        detector().press(LIVE, KeyEvent.KEYCODE_5)
        assertEquals(listOf(NUMBER_ENTRY to KeyEvent.KEYCODE_5), received)
    }

    @Test
    fun aCanceledReleaseEmitsNothing() = runTest {
        val detector = detector()
        assertTrue(detector.onKeyEvent(LIVE, down(RemoteKeys.DPAD_CENTER, 0)))
        assertTrue(detector.onKeyEvent(LIVE, canceledUp(RemoteKeys.DPAD_CENTER, 0, 600)))
        advanceTimeBy(1_000)
        assertEquals(emptyList<RemoteAction>(), actions)
    }

    @Test
    fun aCanceledReleaseOfAScreenPressReachesTheScreen() = runTest {
        val detector = detector()
        assertFalse(detector.onKeyEvent(BROWSE, down(RemoteKeys.DPAD_CENTER, 0)))
        assertFalse(detector.onKeyEvent(BROWSE, canceledUp(RemoteKeys.DPAD_CENTER, 0, 100)))
        assertEquals(emptyList<RemoteAction>(), actions)
    }

    @Test
    fun cancelPendingDropsTheAwaitedShortPress() = runTest {
        val detector = detector()
        detector.press(LIVE, RemoteKeys.BACK)
        detector.cancelPending()
        advanceTimeBy(1_000)
        assertEquals(emptyList<RemoteAction>(), actions)
    }

    private fun canceledUp(code: Int, downTime: Long, eventTime: Long) =
        KeyEvent(downTime, eventTime, KeyEvent.ACTION_UP, code, 0, 0, 0, 0, KeyEvent.FLAG_CANCELED)
}
