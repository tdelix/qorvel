package io.github.zimbrel.qorvel.tv.startup

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import io.github.zimbrel.qorvel.core.device.RenderLevel
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner

/** The dial over the screens while the app opens: how many ticks it shows, read as its progress. */
@RunWith(RobolectricTestRunner::class)
class StartupCoverTest {

    @get:Rule
    val compose = createEmptyComposeRule()

    private var level by mutableStateOf<RenderLevel?>(RenderLevel.STANDARD)
    private var startsReported = 0
    private val cover = StartupCoverState { startsReported++ }

    private fun show() {
        compose.mainClock.autoAdvance = false
        Robolectric.buildActivity(ComponentActivity::class.java).setup().get().setContent { StartupCover(cover, level) }
        compose.mainClock.advanceTimeByFrame()
    }

    /**
     * Frames until the first tick shows: the loop of the dial starts a frame or two after it is composed. Less than a tick
     * passes meanwhile.
     */
    private fun untilTheFirstTick() {
        repeat(FRAMES_TO_START) { if (lit() == 0) compose.mainClock.advanceTimeByFrame() }
    }

    private fun lit(): Int =
        compose.onNodeWithTag(STARTUP_COVER_TAG).fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo].current.toInt()

    @Test
    fun theTicksLightOneByOneWhileItLasts() {
        show()
        untilTheFirstTick()
        assertEquals(1, lit())

        // Two frames over five ticks: the tick read at a frame shows at the next.
        compose.mainClock.advanceTimeBy(5 * 45L + 32)
        assertEquals(6, lit())

        compose.mainClock.advanceTimeBy(2_000)
        assertEquals(24, lit())
    }

    @Test
    fun theLightRenderShowsTheWholeDialAtOnce() {
        level = RenderLevel.LIGHT
        show()
        untilTheFirstTick()

        assertEquals(24, lit())
    }

    @Test
    fun beforeTheLevelIsKnownOnlyTheSignShows() {
        level = null
        show()
        compose.mainClock.advanceTimeBy(500)
        assertEquals(0, lit())

        // The count starts with the level, not with the first frame.
        level = RenderLevel.STANDARD
        untilTheFirstTick()
        assertEquals(1, lit())
    }

    @Test
    fun theFirstScreenTakesItsPlaceAtOnce() {
        show()
        untilTheFirstTick()
        compose.mainClock.advanceTimeBy(2 * 45L + 32)
        assertEquals(3, lit())
        // The system is told the start is over with the first screen, not while the dial shows.
        assertEquals(0, startsReported)

        cover.firstScreenShown()
        assertEquals(1, startsReported)
        compose.mainClock.advanceTimeByFrame()

        compose.onNodeWithTag(STARTUP_COVER_TAG).assertDoesNotExist()
    }

    private companion object {
        const val FRAMES_TO_START = 4
    }
}
