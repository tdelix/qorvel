package io.github.zimbrel.qorvel.ui.guide

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import io.github.zimbrel.qorvel.core.db.ListedProgramme
import io.github.zimbrel.qorvel.core.model.ListGrouping
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.Country
import io.github.zimbrel.qorvel.ui.OnMainThread
import io.github.zimbrel.qorvel.ui.SceneLoop
import io.github.zimbrel.qorvel.ui.UiAppTheme
import io.github.zimbrel.qorvel.ui.keys.KeyAim
import io.github.zimbrel.qorvel.ui.keys.LocalKeyAim
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import org.junit.Rule
import org.junit.rules.TestRule

/** The arrows in the grid of the guide. Fictive values only. */
@OptIn(ExperimentalComposeUiApi::class, InternalComposeUiApi::class)
class GuideKeysTest {
    @get:Rule
    val main: TestRule = OnMainThread()

    private val sample = SampleGuide(channelsInFirstGroup = 40)
    private val held = HeldGuide().also { it.show(Country("FR").encode()) }

    @Test
    fun theArrowsFollowTheReadingOrder() {
        val (left, right) = FocusDirection.Left to FocusDirection.Right
        assertEquals(listOf(GridStep.EARLIER, GridStep.LATER), listOf(left, right).map { stepOf(it, isMirrored = false) })
        assertEquals(listOf(GridStep.LATER, GridStep.EARLIER), listOf(left, right).map { stepOf(it, isMirrored = true) })
        assertNull(stepOf(FocusDirection.Next, isMirrored = false))
    }

    @Test
    fun aStepIsAProgrammeOrAChannelAway() {
        val from = sample.now
        val channels = listOf(Channel("s", "a"), Channel("s", "b"))
        val own = listOf(ListedProgramme(from - 1.hours, from + 10.minutes, "A"), ListedProgramme(from + 10.minutes, from + 1.hours, "B"))
        fun GridAim.to(step: GridStep) = after(step, channels, { if (it == channels[0]) own else null }, from, 3.hours)
        val first = GridAim(channels[0], from)
        assertEquals(GridAim(channels[0], from + 10.minutes), first.to(GridStep.LATER))
        assertEquals(GridAim(channels[0], null), first.to(GridStep.EARLIER), "the name of the channel, before its first programme")
        assertEquals(first, GridAim(channels[0], null).to(GridStep.LATER), "what is on, as far as it shows")
        assertEquals(GridAim(channels[1], from), GridAim(channels[0], from - 1.hours).to(GridStep.BELOW), "what is on at the same time")
        assertNull(first.to(GridStep.ABOVE))
        assertEquals(Duration.ZERO, toShow(from + 1.hours, from, 3.hours))
        assertTrue(toShow(from + 3.hours, from, 3.hours).isPositive())
        assertEquals(-(1.hours), toShow(from - 1.hours, from, 3.hours))
    }

    private fun walk(direction: LayoutDirection, block: (press: (Key, Int) -> Unit) -> Unit) {
        val loop = SceneLoop()
        val scene = ImageComposeScene(1280, 800, density = Density(1f), coroutineContext = loop) {
            CompositionLocalProvider(LocalLayoutDirection provides direction, LocalKeyAim provides KeyAim().also { it.isOn = true }) {
                UiAppTheme { GuideScreen(sample.source(), held, ListGrouping.COUNTRY, null, { _, _ -> }, { _, _, _ -> }, gaps = {}) }
            }
        }
        var nanos = 0L
        fun frames(count: Int) = repeat(count) { Thread.sleep(10); loop.run(); nanos += 16_000_000; scene.render(nanos).close(); loop.run() }
        try {
            frames(60)
            held.aimAtPlaying()
            frames(20)
            block { key, times ->
                repeat(times) { scene.sendKeyEvent(KeyEvent(key, KeyEventType.KeyDown)); frames(12); scene.sendKeyEvent(KeyEvent(key, KeyEventType.KeyUp)) }
            }
        } finally {
            scene.close()
        }
    }

    private fun goesAlong(direction: LayoutDirection, later: Key, earlier: Key) = walk(direction) { press ->
        val start = assertNotNull(held.aimed?.time, "the keys come on what is on")
        press(later, 8)
        val there = assertNotNull(held.aimed?.time)
        assertTrue(there > start + 4.hours, "past what the window showed: $there")
        press(Key.DirectionDown, 15)
        assertEquals(sample.channel(15), held.aimed?.channel, "lines come in")
        press(Key.DirectionUp, 15)
        assertEquals(sample.channel(0), held.aimed?.channel)
        press(earlier, 3)
        assertTrue(assertNotNull(held.aimed?.time) < there)
    }

    @Test
    fun theyGoAlongTheHoursAndTheChannels() = goesAlong(LayoutDirection.Ltr, Key.DirectionRight, Key.DirectionLeft)

    @Test
    fun theyDoSoFromRightToLeft() = goesAlong(LayoutDirection.Rtl, Key.DirectionLeft, Key.DirectionRight)

    @Test
    fun aSheetHasTheKeysAndGivesThemBackToItsProgramme() = walk(LayoutDirection.Ltr) { press ->
        press(Key.DirectionDown, 1)
        val at = assertNotNull(held.aimed)
        held.touched(Airing(at.channel, ListedProgramme(at.time!!, at.time!! + 1.hours, "A")), isDescribedBeside = false)
        press(Key.DirectionDown, 1)
        assertNull(held.aimed)
        held.back()
        // Closed on the screen before the next key.
        press(Key.ShiftLeft, 2)
        press(Key.DirectionDown, 1)
        assertEquals(at.channel.key.toInt() + 1, assertNotNull(held.aimed).channel.key.toInt())
    }
}
