package io.github.zimbrel.qorvel.mobile

import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.performClick
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The short banner of a low phone, from one screen of the app to another. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37], qualifiers = "en-rGB-w360dp-h560dp-port", application = OpenedAppTest.LocalApplication::class, shadows = [OpenedAppTest.SystemOfTheActivity::class])
class ShortBannerTogetherTest : OpenedAppTest() {
    private fun press(button: String) {
        waitFor(button) { button in words() }
        compose.onNode(hasContentDescription(button) and hasClickAction()).performClick()
        compose.waitForIdle()
    }

    /** The viewer alone folds it: another screen does not, and the stream goes on all along. */
    @Test
    fun theBannerLeftOpenIsFoundOpen() {
        watch()
        press("Show everything")
        assertTrue("${words()}", "Reduce the banner" in words())
        openGuide()
        goTo("TV")
        waitFor("as it was left") { "Reduce the banner" in words() }
        press("Reduce the banner")
        openGuide()
        goTo("TV")
        waitFor("short again") { "Show everything" in words() }
        assertFalse("Reduce the banner" in words())
        assertEquals("one stream", 1, engine.preparations)
    }
}
