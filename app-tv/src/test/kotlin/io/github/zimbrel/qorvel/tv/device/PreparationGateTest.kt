package io.github.zimbrel.qorvel.tv.device

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.isFocusable
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.tv.material3.Text
import io.github.zimbrel.qorvel.tv.channels.BRAND_SIGN_TAG
import io.github.zimbrel.qorvel.tv.ui.theme.QorvelTheme
import kotlinx.coroutines.awaitCancellation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.time.Duration

/** The app behind its preparation screen: blocked during the bench, never longer than the limits. */
@Config(qualifiers = "fr")
@RunWith(RobolectricTestRunner::class)
class PreparationGateTest {

    @get:Rule
    val compose = createEmptyComposeRule()

    private val recorded = mutableListOf<Double?>()
    private val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup()

    private fun show(preparation: Preparation, measure: (suspend (LazyListState) -> Double?)? = null) {
        compose.mainClock.autoAdvance = false
        activity.get().setContent {
            QorvelTheme {
                if (measure == null) PreparationGate(preparation) { Text(APP) }
                else PreparationGate(preparation, measure) { Text(APP) }
            }
        }
        advance(FRAME_MS * 3)
    }

    private fun due() = Preparation({ true }, recorded::add)

    private fun advance(duration: Duration) = advance(duration.inWholeMilliseconds)

    private fun advance(ms: Long) = compose.mainClock.advanceTimeBy(ms)

    private fun assertBlocked() {
        compose.onNodeWithText(TITLE).assertIsDisplayed()
        compose.onNodeWithText(APP).assertDoesNotExist()
    }

    private fun assertOpen() {
        advance(FRAME_MS * 2)
        compose.onNodeWithText(APP).assertIsDisplayed()
        compose.onNodeWithText(TITLE).assertDoesNotExist()
        compose.onNodeWithTag(BENCH_TAG).assertDoesNotExist()
    }

    @Test
    fun theScreenCoversTheAppUntilTheBenchEnds() {
        show(due())
        assertBlocked()
        assertEquals("the witness list fills the screen", compose.onRoot().getBoundsInRoot(), compose.onNodeWithTag(BENCH_TAG).getBoundsInRoot())
        compose.onAllNodes(isFocusable()).assertCountEquals(0)

        advance(BENCH_DURATION / 2)
        assertBlocked()
        advance(BENCH_DURATION)

        assertOpen()
        assertEquals(1, recorded.size)
        assertTrue("share ${recorded.single()}", recorded.single()!! in 0.0..1.0)
    }

    /** The sign of the app over the title, as decoration: still, so that the frames measured are those of the list alone. */
    @Test
    fun theSignStandsStillOverTheTitle() {
        show(due())
        val sign = compose.onNodeWithTag(BRAND_SIGN_TAG, useUnmergedTree = true)
        val node = sign.fetchSemanticsNode()
        assertEquals("never read aloud", null, node.config.getOrNull(SemanticsProperties.ContentDescription))
        val title = compose.onNodeWithText(TITLE).fetchSemanticsNode().boundsInRoot
        assertTrue("${node.boundsInRoot} over $title", node.boundsInRoot.bottom <= title.top)
        assertEquals("centred over it", title.center.x, node.boundsInRoot.center.x, 1f)
        advance(BENCH_DURATION / 2)
        assertEquals(node.boundsInRoot, sign.fetchSemanticsNode().boundsInRoot)
    }

    @Test
    fun theAppOpensAtOnceWhenNoBenchIsDue() {
        show(Preparation({ false }, recorded::add))
        assertOpen()
        assertEquals(emptyList<Double?>(), recorded)
    }

    @Test
    fun aBenchThatNeverEndsOpensTheAppAtTheLimitAndIsNotRunAgain() {
        show(due()) { awaitCancellation() }
        advance(BENCH_LIMIT - BENCH_DURATION / 2)
        assertBlocked()
        advance(BENCH_DURATION)
        assertOpen()
        assertEquals(listOf<Double?>(null), recorded)
    }

    @Test
    fun aBenchThatFailsOpensTheAppAtOnce() {
        show(due()) { error("no frame") }
        assertOpen()
        assertEquals(listOf<Double?>(null), recorded)
    }

    @Test
    fun aCheckThatNeverAnswersOpensTheAppAndLeavesTheBenchForTheNextLaunch() {
        show(Preparation({ awaitCancellation() }, recorded::add))
        compose.onNodeWithText(APP).assertDoesNotExist()
        advance(CHECK_LIMIT)
        assertOpen()
        assertEquals(emptyList<Double?>(), recorded)
    }

    @Test
    fun homeCutsTheBenchWhichStartsOverAndStaysBounded() {
        show(due())
        activity.pause().stop()
        advance(BENCH_LIMIT * 2)
        assertEquals("nothing is decided in the background", emptyList<Double?>(), recorded)

        activity.start().resume()
        advance(BENCH_DURATION / 2)
        assertBlocked()
        advance(BENCH_DURATION)
        assertOpen()
        assertEquals(1, recorded.size)
    }

    @Test
    fun backLeavesTheAppDuringThePreparation() {
        show(due())
        activity.get().onBackPressedDispatcher.onBackPressed()
        assertTrue(activity.get().isFinishing)
        assertEquals(emptyList<Double?>(), recorded)
    }

    private companion object {
        const val APP = "app"
        const val TITLE = "Préparation de QorveL"
        const val FRAME_MS = 16L
    }
}
