package io.github.zimbrel.qorvel.tv.screenshot

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import io.github.zimbrel.qorvel.core.device.RenderLevel
import io.github.zimbrel.qorvel.tv.menu.ShortMenuEntry
import io.github.zimbrel.qorvel.tv.menu.ShortMenuScreen
import io.github.zimbrel.qorvel.tv.ui.language.InterfaceLanguage
import io.github.zimbrel.qorvel.tv.ui.language.TRANSLATED_LANGUAGES
import org.junit.Test
import org.robolectric.RuntimeEnvironment

/** The short menu, which nothing opens yet. */
class ShortMenuScreenshotTest : ScreenshotTest() {

    @Test
    fun atEachLevel() = screenshots("short-menu") { level -> AppScreen { ShortMenuScreen(ShortMenuEntry.WATCH, level, onOpen = {}, onClose = {}) } }

    @Test
    fun inEachLanguage() = TRANSLATED_LANGUAGES.forEach { language ->
        screenshot("short-menu-$language") {
            InterfaceLanguage(language) { AppScreen { ShortMenuScreen(ShortMenuEntry.PROFILES, RenderLevel.STANDARD, onOpen = {}, onClose = {}) } }
        }
    }

    @Test
    fun fromRightToLeft() = screenshot("short-menu-rtl") {
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
            AppScreen { ShortMenuScreen(ShortMenuEntry.WATCH, RenderLevel.STANDARD, onOpen = {}, onClose = {}) }
        }
    }

    @Test
    fun inLargeTexts() {
        RuntimeEnvironment.setFontScale(2f)
        screenshot("short-menu-large") { AppScreen { ShortMenuScreen(ShortMenuEntry.GUIDE, RenderLevel.STANDARD, onOpen = {}, onClose = {}) } }
    }
}
