package io.github.zimbrel.qorvel.tv.screenshot

import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.text.TextLayoutResult
import io.github.zimbrel.qorvel.core.device.AppInterface
import io.github.zimbrel.qorvel.tv.entry.FingerOffer
import io.github.zimbrel.qorvel.tv.entry.FirstInterfaceScreen
import io.github.zimbrel.qorvel.tv.entry.KeepInterfaceDialog
import io.github.zimbrel.qorvel.tv.ui.language.InterfaceLanguage
import io.github.zimbrel.qorvel.ui.InterfaceQuestion
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.MainScope
import org.junit.Assert.assertEquals
import org.junit.Test
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** What is asked of the interface of the device. */
class InterfaceScreenshotTest : ScreenshotTest() {
    private fun question() = InterfaceQuestion(AppInterface.TOUCH, { 0.seconds }, MainScope()) {}

    @Test
    fun whetherToKeepIt() = screenshot("interface-keep") { AppScreen { KeepInterfaceDialog(remember { question() }) } }

    @Test
    fun whetherToKeepItInTextsTwiceAsLarge() {
        RuntimeEnvironment.setFontScale(2f)
        screenshot("interface-keep-text200") { AppScreen { KeepInterfaceDialog(remember { question() }) } }
    }

    private fun wayBack(tag: String) = screenshot("interface-finger-$tag") { InterfaceLanguage(tag) { AppScreen { FingerOffer(hasFailed = false, {}, {}) } } }

    /** A finger on the TV interface of a tablet. */
    @Test fun theWayBackForAFinger() = wayBack("fr")
    @Test fun theWayBackInEnglish() = wayBack("en")
    @Test fun theWayBackInGerman() = wayBack("de")
    @Test fun theWayBackInSpanish() = wayBack("es")
    @Test fun theWayBackInDutch() = wayBack("nl")

    @Test
    fun theWayBackForAFingerInTextsTwiceAsLarge() {
        RuntimeEnvironment.setFontScale(2f)
        screenshot("interface-finger-text200") { AppScreen { FingerOffer(hasFailed = true, {}, {}) } }
    }

    /** The first launch, on a device that nothing tells a TV from a tablet. */
    @Test
    fun whichOneAtFirst() = screenshot("interface-first") { AppScreen { FirstInterfaceScreen {} } }

    @Test
    fun whichOneAtFirstInTextsTwiceAsLarge() {
        RuntimeEnvironment.setFontScale(2f)
        screenshot("interface-first-text200") { AppScreen { FirstInterfaceScreen {} } }
    }

    @Test
    @Config(qualifiers = "fr-w360dp-h640dp-port-notnight-xhdpi")
    fun whichOneAtFirstOnASmallScreen() = screenshot("interface-first-360") { AppScreen { FirstInterfaceScreen {} } }

    @Test
    @Config(qualifiers = "fr-w360dp-h640dp-port-notnight-xhdpi")
    fun whichOneAtFirstOnASmallScreenInTextsTwiceAsLarge() {
        RuntimeEnvironment.setFontScale(2f)
        screenshot("interface-first-360-text200") { AppScreen { FirstInterfaceScreen {} } }
    }

    /** The remote is on the first one: both are as high all the same, as far from what is around, each text of the usual size on its line. */
    @Test
    fun theTwoToChooseFromAreAlike() {
        var tag by mutableStateOf("fr")
        show { key(tag) { InterfaceLanguage(tag) { AppScreen { FirstInterfaceScreen {} } } } }
        listOf("fr", "en", "de", "es", "nl").forEach {
            tag = it
            compose.waitForIdle()
            val cards = compose.onAllNodes(hasClickAction())
            val (tv, touch) = cards.fetchSemanticsNodes().map { card -> card.boundsInRoot }.sortedBy { card -> card.left }
            assertEquals("$it: as high", tv.height, touch.height, 0.5f)
            assertEquals("$it: as wide", tv.width, touch.width, 0.5f)
            assertEquals("$it: side by side", tv.top, touch.top, 0.5f)
            val around = compose.onAllNodes(hasText("", substring = true) and !hasClickAction()).fetchSemanticsNodes().map { text -> text.boundsInRoot }.sortedBy { text -> text.top }
            assertEquals("$it: as far from the title as from the note", tv.top - around.first().bottom, around.last().top - tv.bottom, 0.5f)
            assertEquals("$it: and from each other", tv.top - around.first().bottom, touch.left - tv.right, 0.5f)
            val lines = compose.onAllNodes(hasText("", substring = true) and hasAnyAncestor(hasClickAction()), useUnmergedTree = true).fetchSemanticsNodes().map { text ->
                mutableListOf<TextLayoutResult>().also { read -> text.config[SemanticsActions.GetTextLayoutResult].action?.invoke(read) }.single().lineCount
            }
            assertEquals("$it: on one line", listOf(1, 1, 1, 1), lines)
        }
    }
}
