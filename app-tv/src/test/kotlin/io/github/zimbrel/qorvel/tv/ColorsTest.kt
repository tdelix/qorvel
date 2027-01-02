package io.github.zimbrel.qorvel.tv

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onFirst
import io.github.zimbrel.qorvel.core.overlay.OverlayValue
import io.github.zimbrel.qorvel.core.profile.Pin
import io.github.zimbrel.qorvel.core.profile.PinAttempt
import io.github.zimbrel.qorvel.core.secret.AesGcmCipher
import io.github.zimbrel.qorvel.tv.channels.BRAND_TAG
import io.github.zimbrel.qorvel.tv.settings.COLORS_TAG
import io.github.zimbrel.qorvel.tv.settings.SettingEnd
import io.github.zimbrel.qorvel.tv.settings.VEIL
import io.github.zimbrel.qorvel.tv.sources.SourceTestApp.Companion.TIMEOUT_MS
import io.github.zimbrel.qorvel.tv.ui.theme.ACCENTS
import io.github.zimbrel.qorvel.tv.ui.theme.CadranBackground
import io.github.zimbrel.qorvel.tv.ui.theme.CadranColors
import io.github.zimbrel.qorvel.tv.ui.theme.ChosenColors
import io.github.zimbrel.qorvel.tv.ui.theme.freeAccent
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.annotation.GraphicsMode

/** The colours a viewer chooses, over the whole app and as they are drawn. */
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ColorsTest : ProfilesAppTest() {

    private val green = ChosenColors(ACCENTS[8], CadranBackground.INK)

    private fun openColors() {
        openSettings("Apparence")
        press(Remote.RIGHT)
        awaitFocus("Couleurs")
        press(Remote.OK)
        compose.waitUntil(TIMEOUT_MS) { compose.onAllNodes(hasTestTag(COLORS_TAG) and isFocused()).fetchSemanticsNodes().isNotEmpty() }
    }

    private fun awaitColors(colors: ChosenColors) {
        compose.waitUntil(TIMEOUT_MS) { graph.colors.value == colors }
        compose.waitForIdle()
    }

    /** How much of the screen each colour has, the app's sign and name aside: their brass is the original accent's, whatever is chosen. */
    private fun drawn(): Map<Color, Int> {
        val pixels = compose.onAllNodes(isRoot()).onFirst().captureToImage().toPixelMap()
        val brand = compose.onAllNodesWithTag(BRAND_TAG).fetchSemanticsNodes().map { it.boundsInRoot }
        val counts = HashMap<Color, Int>()
        for (y in 0 until pixels.height) for (x in 0 until pixels.width) {
            if (brand.none { it.contains(Offset(x + 0.5f, y + 0.5f)) }) counts.merge(pixels[x, y], 1, Int::plus)
        }
        return counts
    }

    /** @param isUnderVeil the settings are over it. */
    private fun assertDrawnIn(colors: ChosenColors, where: String, isUnderVeil: Boolean = false) = drawn().let { drawn ->
        assertTrue("$where: the accent", (drawn[colors.drawnAccent] ?: 0) > 0)
        val most = drawn.maxBy { it.value }.key
        if (isUnderVeil) {
            val veiled = VEIL.compositeOver(colors.background.color)
            // What is drawn over something else may be rounded the other way.
            listOf(veiled.red - most.red, veiled.green - most.green, veiled.blue - most.blue).forEach { assertEquals("$where: $most is not $veiled", 0f, it, 1.5f / 255) }
        } else {
            assertEquals("$where: the background is that of most of it", colors.background.color, most)
        }
        ChosenColors().takeIf { it != colors }?.let { assertEquals("$where: nothing in the original accent", 0, drawn[CadranColors.DefaultAccent] ?: 0) }
    }

    @Test
    fun theColoursChangeEveryScreenAtOnceAndAreKept() {
        val key = AesGcmCipher.sessionKey()
        graph = app.start(key)
        showPortal()
        assertDrawnIn(ChosenColors(), "the list at first")
        openColors()
        repeat(8) { press(Remote.RIGHT) }
        assertEquals("nothing is chosen yet", ChosenColors(), graph.colors.value)
        press(Remote.OK, Remote.DOWN, Remote.DOWN, Remote.RIGHT, Remote.RIGHT, Remote.RIGHT, Remote.OK)
        awaitColors(green)
        back()
        awaitFocus("Couleurs")
        compose.onNode(isFocused() and hasText("Encre")).assertExists()
        assertDrawnIn(green, "the settings", isUnderVeil = true)
        leaveSettings("Apparence")
        assertDrawnIn(green, "the list")

        close()
        graph = app.start(key)
        show()
        awaitCursor("Delta")
        assertEquals(green, graph.colors.value)
        assertDrawnIn(green, "the list, once the app was started again")

        openColors()
        press(Remote.DOWN, Remote.DOWN, Remote.DOWN, Remote.OK)
        awaitColors(ChosenColors())
    }

    /** The last hue the remote reached is the one that stays. */
    @Test
    fun aFreeHueAppliesAsTheRemoteGoesThroughThem() {
        graph = app.start()
        showPortal()
        openColors()
        press(Remote.DOWN)
        repeat(6) { press(Remote.RIGHT) }
        awaitColors(ChosenColors(freeAccent(130)))
        press(Remote.DOWN)
        back()
        awaitFocus("Couleurs")
    }

    /** They are its own: a child chooses its own without the PIN. */
    @Test
    fun eachProfileHasItsColours() {
        graph = app.start()
        showPortal()
        val adult = inUse()
        val child = child()
        runBlocking { assertTrue(graph.useProfile(child).await()) }
        awaitCursor("Delta")
        assertEquals(ChosenColors(), graph.colors.value)
        openColors()
        press(Remote.RIGHT, Remote.OK)
        awaitColors(ChosenColors(ACCENTS[1]))
        awaitNoDialog()

        val pass = runBlocking { (graph.pin(child).attempt(Pin.of(CODE)!!) as PinAttempt.Right).pass }
        runBlocking { assertTrue(graph.useProfile(adult, pass).await()) }
        assertEquals(ChosenColors(), graph.colors.value)
        runBlocking { assertTrue(graph.useProfile(child).await()) }
        assertEquals(ChosenColors(ACCENTS[1]), graph.colors.value)
    }

    /** Both are stored at each choice: the one that the remote did not touch is the one in use, not that of the opening. */
    @Test
    fun aColourFromAnotherDeviceStaysWhenTheOtherOneIsChosen() {
        graph = app.start()
        showPortal()
        val profile = inUse()
        openColors()
        receive("own/profile/$profile/accent" to OverlayValue.Text(ChosenColors(ACCENTS[5]).accentCode!!))
        awaitColors(ChosenColors(ACCENTS[5]))
        press(Remote.DOWN, Remote.DOWN, Remote.RIGHT, Remote.RIGHT, Remote.RIGHT, Remote.OK)
        awaitColors(ChosenColors(ACCENTS[5], CadranBackground.INK))

        receive("own/profile/$profile/background" to OverlayValue.Text(CadranBackground.BLACK.code))
        awaitColors(ChosenColors(ACCENTS[5], CadranBackground.BLACK))
        press(Remote.UP, Remote.UP, Remote.RIGHT, Remote.OK)
        awaitColors(ChosenColors(ACCENTS[6], CadranBackground.BLACK))
    }

    /** Asked for one after the other, they are stored in that order. */
    @Test
    fun theLastColoursAskedForWin() {
        graph = app.start()
        runBlocking { graph.database.await() }
        val hues = (0 until 360 step 15).map { ChosenColors(freeAccent(it)) }
        runBlocking { hues.map(graph::chooseColors).forEach { assertEquals(SettingEnd.DONE, it.await()) } }
        assertEquals(hues.last(), graph.colors.value)
    }

    /** Whichever profile is in use by the time they are stored. */
    @Test
    fun theColoursGoToTheProfileThatAsked() {
        graph = app.start()
        showPortal()
        val adult = inUse()
        val child = child()
        runBlocking {
            val stored = (1..5).map { graph.chooseColors(ChosenColors(ACCENTS[it])) }
            assertTrue(graph.useProfile(child).await())
            stored.forEach { assertEquals(SettingEnd.DONE, it.await()) }
            assertEquals(ChosenColors(), graph.colors.value)
            val pass = (graph.pin(child).attempt(Pin.of(CODE)!!) as PinAttempt.Right).pass
            assertTrue(graph.useProfile(adult, pass).await())
            assertEquals(ChosenColors(ACCENTS[5]), graph.colors.value)
        }
    }
}
