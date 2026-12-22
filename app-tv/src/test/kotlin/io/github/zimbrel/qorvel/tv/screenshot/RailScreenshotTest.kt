package io.github.zimbrel.qorvel.tv.screenshot

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.unit.LayoutDirection
import io.github.zimbrel.qorvel.core.device.RenderLevel
import io.github.zimbrel.qorvel.tv.rail.MainRail
import io.github.zimbrel.qorvel.tv.rail.RailEntry
import io.github.zimbrel.qorvel.tv.rail.SoonScreen
import io.github.zimbrel.qorvel.tv.ui.language.InterfaceLanguage
import io.github.zimbrel.qorvel.tv.ui.language.TRANSLATED_LANGUAGES
import org.junit.Test
import org.robolectric.RuntimeEnvironment

/** The rail on each of its entries, and the pages of what the app does not have yet. The rail over each screen is with that screen. */
@OptIn(ExperimentalTestApi::class)
class RailScreenshotTest : ScreenshotTest() {

    @Composable
    private fun Rail(
        on: RailEntry, level: RenderLevel = RenderLevel.STANDARD, language: String = "fr", direction: LayoutDirection = LayoutDirection.Ltr, profile: String = "Léa",
        entries: List<RailEntry> = RailEntry.entries,
    ) =
        InterfaceLanguage(language) {
            CompositionLocalProvider(LocalLayoutDirection provides direction) {
                AppScreen {
                    SoonScreen(onTop = {}, hasRemote = false)
                    MainRail(on, profile, level, onOpen = {}, onScreen = {}, onQuit = {}, entries = entries)
                }
            }
        }

    @Test
    fun onEachEntry() = RailEntry.entries.forEach { entry -> screenshot("rail-${entry.name.lowercase()}") { Rail(entry) } }

    /** The screen under it keeps its mark once the remote is on another entry. */
    @Test
    fun awayFromTheEntryOfTheScreenUnderIt() = screenshot("rail-marked", then = { compose.onNode(isFocused()).performKeyInput { pressKey(Key.DirectionDown) } }) { Rail(RailEntry.SERIES) }

    /** That of a child's profile. */
    @Test
    fun withoutTheFilms() = screenshot("rail-without-movies") { Rail(RailEntry.TV, entries = RailEntry.entries - RailEntry.MOVIES) }

    @Test
    fun atEachLevel() = screenshots("rail") { level -> Rail(RailEntry.SETTINGS, level) }

    @Test
    fun inEachLanguage() = TRANSLATED_LANGUAGES.forEach { language ->
        screenshot("rail-$language") { Rail(RailEntry.PROFILE, language = language, profile = "Les petits-enfants du dimanche") }
    }

    @Test
    fun rightToLeft() = screenshot("rail-rtl") { Rail(RailEntry.TV, direction = LayoutDirection.Rtl) }

    @Test
    fun inLargeTexts() {
        RuntimeEnvironment.setFontScale(2f)
        screenshot("rail-large") { Rail(RailEntry.PROFILE, language = "de", profile = "Les petits-enfants du dimanche") }
    }

    @Test
    fun thePageOfTheSeriesInEachLanguage() = TRANSLATED_LANGUAGES.forEach { language ->
        screenshot("soon-series-$language") { InterfaceLanguage(language) { AppScreen { SoonScreen(onTop = {}) } } }
    }

    @Test
    fun thePageOfTheSeriesRightToLeft() = screenshot("soon-rtl") {
        InterfaceLanguage("fr") { CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) { AppScreen { SoonScreen(onTop = {}) } } }
    }

    @Test
    fun thePageOfTheSeriesInLargeTexts() {
        RuntimeEnvironment.setFontScale(2f)
        screenshot("soon-large") { InterfaceLanguage("de") { AppScreen { SoonScreen(onTop = {}) } } }
    }
}
