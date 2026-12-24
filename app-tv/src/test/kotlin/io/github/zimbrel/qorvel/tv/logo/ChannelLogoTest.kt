package io.github.zimbrel.qorvel.tv.logo

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import io.github.zimbrel.qorvel.tv.ui.WithinScreenMargin
import io.github.zimbrel.qorvel.tv.ui.theme.QorvelTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ChannelLogoTest {

    @get:Rule
    val compose = createEmptyComposeRule()

    private var address by mutableStateOf<String?>(ONE)
    private var name by mutableStateOf("Canal Sport")
    private var number: Int? = 12

    private fun show(loader: LogoLoader?) = Robolectric.buildActivity(ComponentActivity::class.java).setup().get().setContent {
        QorvelTheme { ChannelLogo(address, name, number, loader, size = 22.dp) }
    }

    private fun assertPicture(shown: Boolean) =
        compose.onAllNodesWithTag(LOGO_PICTURE_TAG, useUnmergedTree = true).assertCountEquals(if (shown) 1 else 0)

    private fun assertFallback(text: String) {
        compose.waitForIdle()
        assertPicture(false)
        compose.onNodeWithText(text, useUnmergedTree = true).assertIsDisplayed()
    }

    @Test
    fun aChannelWithoutLogoShowsItsInitials() {
        address = null
        show(FakeLogoLoader())
        assertFallback("CS")
    }

    @Test
    fun theInitialsKeepASquareTileInAWiderRoom() {
        Robolectric.buildActivity(ComponentActivity::class.java).setup().get().setContent {
            QorvelTheme { ChannelLogo(null, name, number, FakeLogoLoader(), DpSize(48.dp, 40.dp), readSize = 60.dp, Modifier.testTag("room")) }
        }
        assertFallback("CS")
        val room = compose.onNodeWithTag("room", useUnmergedTree = true).fetchSemanticsNode()
        assertEquals(48 to 40, room.size.width to room.size.height)
    }

    @Test
    fun aNameWithoutInitialsGivesWayToTheNumber() {
        address = null
        name = "***"
        show(FakeLogoLoader())
        assertFallback("12")
    }

    @Test
    fun aNameWithoutInitialsLeavesTheTileEmptyWhereNoNumberIsShown() {
        address = null
        name = "***"
        number = null
        show(FakeLogoLoader())
        compose.waitForIdle()
        assertPicture(false)
        compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Text), useUnmergedTree = true).assertCountEquals(0)
    }

    /** Each margin that is tried would otherwise ask for all of them again. */
    @Test
    fun aMarginDrawsTheSameLogoSmaller() {
        val asked = mutableSetOf<Int>()
        val loader = object : LogoLoader {
            override fun cached(logo: Logo, px: Int): ImageBitmap? = ImageBitmap(4, 4).also { asked += px }
            override suspend fun load(logo: Logo, px: Int, beforeAsking: suspend () -> Unit): ImageBitmap? = error("in memory")
        }
        var margin by mutableStateOf(0)
        Robolectric.buildActivity(ComponentActivity::class.java).setup().get().setContent {
            QorvelTheme { WithinScreenMargin(margin) { Box { ChannelLogo(address, name, number, loader, size = 22.dp) } } }
        }
        val widths = (0..5).map {
            margin = it
            compose.waitForIdle()
            compose.onNodeWithTag(LOGO_PICTURE_TAG, useUnmergedTree = true).fetchSemanticsNode().size.width
        }
        assertEquals(setOf(22), asked)
        assertEquals(22 to 20, widths.first() to widths.last())
    }

    @Test
    fun theInitialsShowUntilTheLogoIsThere() {
        val loader = FakeLogoLoader()
        show(loader)
        assertFallback("CS")

        loader.answer(logo(ONE)).complete(ImageBitmap(4, 4))
        compose.waitForIdle()

        assertPicture(true)
        compose.onNodeWithText("CS", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    fun aLogoThatCannotBeLoadedLeavesTheInitials() {
        val loader = FakeLogoLoader()
        show(loader)
        loader.answer(logo(ONE)).complete(null)
        assertFallback("CS")
    }

    /** The level of the device, hence the loader, is read in the background. */
    @Test
    fun theInitialsShowWhileThereIsNoLoader() {
        show(null)
        assertFallback("CS")
    }

    @Test
    fun aLogoInMemoryIsThereFromTheFirstFrame() {
        compose.mainClock.autoAdvance = false
        show(FakeLogoLoader(inMemory = mapOf(logo(ONE) to ImageBitmap(4, 4))))
        compose.onNodeWithTag(LOGO_PICTURE_TAG, useUnmergedTree = true).assertExists()
    }

    @Test
    fun anotherChannelInTheSamePlaceNeverShowsTheLastLogo() {
        val loader = FakeLogoLoader()
        show(loader)
        loader.answer(logo(ONE)).complete(ImageBitmap(4, 4))
        compose.waitForIdle()
        assertPicture(true)

        address = TWO
        name = "France 24"

        assertFallback("F24")
    }

    private fun logo(address: String) = checkNotNull(Logo.of(address))

    private companion object {
        const val ONE = "http://logos.invalid/one.png"
        const val TWO = "http://logos.invalid/two.png"
    }
}
