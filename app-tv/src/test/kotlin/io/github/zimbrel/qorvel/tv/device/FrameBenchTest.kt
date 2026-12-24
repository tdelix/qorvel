package io.github.zimbrel.qorvel.tv.device

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.Composable
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import io.github.zimbrel.qorvel.tv.ui.theme.QorvelTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import kotlin.time.Duration.Companion.seconds

/** Hosted by a ComponentActivity built by Robolectric: app-tv has no ui-test-manifest. */
@RunWith(RobolectricTestRunner::class)
class FrameBenchTest {

    @get:Rule
    val compose = createEmptyComposeRule()

    private fun show(content: @Composable () -> Unit) {
        Robolectric.buildActivity(ComponentActivity::class.java).setup().get().setContent { QorvelTheme(content = content) }
    }

    @Test
    fun theBenchIsShorterThanFiveSecondsAndGivesAShare() {
        assertTrue(BENCH_DURATION < 5.seconds)
        compose.mainClock.autoAdvance = false
        var share: Double? = -1.0
        var calls = 0
        show { FrameBench(onResult = { share = it; calls++ }) }

        compose.mainClock.advanceTimeBy(BENCH_DURATION.inWholeMilliseconds - FRAME_MS)
        assertEquals("no result before the end", 0, calls)
        compose.mainClock.advanceTimeBy(2 * FRAME_MS + FRAME_MS)
        compose.waitForIdle()

        assertEquals(1, calls)
        assertNotNull(share)
        assertTrue("share $share", share!! in 0.0..1.0)
    }

    @Test
    fun aBenchCutByTheBackgroundGivesNothingAndStartsOverInFront() {
        compose.mainClock.autoAdvance = false
        val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        var calls = 0
        activity.get().setContent { QorvelTheme { FrameBench(onResult = { calls++ }) } }
        compose.mainClock.advanceTimeBy(FRAME_MS * 5)

        activity.pause().stop()
        compose.mainClock.advanceTimeBy(BENCH_DURATION.inWholeMilliseconds * 2)
        assertEquals("a cut bench gives no result", 0, calls)

        activity.start().resume()
        compose.mainClock.advanceTimeBy(BENCH_DURATION.inWholeMilliseconds / 2)
        assertEquals("the bench starts over", 0, calls)
        compose.mainClock.advanceTimeBy(BENCH_DURATION.inWholeMilliseconds)
        compose.waitForIdle()
        assertEquals(1, calls)
    }

    private companion object {
        const val FRAME_MS = 16L
    }
}
