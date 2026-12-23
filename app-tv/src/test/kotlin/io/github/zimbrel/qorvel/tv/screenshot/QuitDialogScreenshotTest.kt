package io.github.zimbrel.qorvel.tv.screenshot

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import io.github.zimbrel.qorvel.tv.QuitDialog
import io.github.zimbrel.qorvel.tv.ui.language.InterfaceLanguage
import org.junit.Test

/** The question asked before the app is left, the remote on Cancel, or on Quit after a long Back. */
class QuitDialogScreenshotTest : ScreenshotTest() {

    @Test
    fun theQuestion() = screenshots("quit") {
        AppScreen { QuitDialog(onQuit = {}, onCancel = {}) }
    }

    /** Asked by a long Back: the remote on Quit. */
    @Test
    fun theQuestionOfALongBack() = screenshots("quit-long") {
        AppScreen { QuitDialog(onQuit = {}, onCancel = {}, isLong = true) }
    }

    /** Laid out from right to left, as Arabic and Hebrew will be; the longest texts, the German ones, stand for theirs. */
    @Test
    fun theQuestionFromRightToLeft() = screenshot("quit-rtl") {
        InterfaceLanguage("de") {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                AppScreen { QuitDialog(onQuit = {}, onCancel = {}) }
            }
        }
    }
}
