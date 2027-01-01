package io.github.zimbrel.qorvel.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.data_error_other
import io.github.zimbrel.qorvel.resources.data_error_title
import io.github.zimbrel.qorvel.resources.quit_confirm
import io.github.zimbrel.qorvel.tv.ui.theme.CadranColors
import io.github.zimbrel.qorvel.ui.LocalUiAppColors
import io.github.zimbrel.qorvel.ui.LocalUiAppFont
import io.github.zimbrel.qorvel.ui.UiAppTheme
import java.awt.EventQueue
import java.awt.Frame
import org.jetbrains.compose.resources.stringResource

/**
 * [window] in front of the others, even from the task bar, or false once it is closed. Called from any thread but that of the windows, and
 * waits for it. The system has the last word on which window has the keyboard.
 */
internal fun bringToFront(window: Frame): Boolean {
    var isShown = false
    EventQueue.invokeAndWait {
        if (!window.isDisplayable) return@invokeAndWait
        window.extendedState = window.extendedState and Frame.ICONIFIED.inv()
        window.toFront()
        // Several desktops leave where it is a window that asks for the front by itself, but not one that goes above all others.
        if (window.isAlwaysOnTopSupported && !window.isAlwaysOnTop) {
            window.isAlwaysOnTop = true
            window.isAlwaysOnTop = false
        }
        window.requestFocus()
        isShown = true
    }
    return isShown
}

/** All a launch shows that may not open the data, and could not have the window of the one that has them shown. */
internal fun sayItDoesNotOpen() = application {
    Window(
        onCloseRequest = ::exitApplication,
        state = rememberWindowState(size = DpSize(480.dp, 320.dp), position = WindowPosition(Alignment.Center)),
        title = "QorveL",
    ) {
        UiAppTheme { DoesNotOpen(onQuit = ::exitApplication) }
    }
}

@Composable
private fun DoesNotOpen(onQuit: () -> Unit) {
    val font = LocalUiAppFont.current
    Column(
        Modifier.fillMaxSize().background(CadranColors.Night).padding(horizontal = 32.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        BasicText(
            stringResource(Res.string.data_error_title),
            Modifier.semantics { heading() },
            TextStyle(color = CadranColors.Text, fontSize = 22.sp, fontWeight = FontWeight.ExtraBold, fontFamily = font, textAlign = TextAlign.Center),
        )
        BasicText(
            stringResource(Res.string.data_error_other),
            style = TextStyle(color = CadranColors.TextSecondary, fontSize = 15.sp, fontFamily = font, textAlign = TextAlign.Center),
        )
        Box(
            Modifier.heightIn(min = 48.dp).background(LocalUiAppColors.current.accent, RoundedCornerShape(12.dp))
                .clickable(role = Role.Button, onClick = onQuit).padding(horizontal = 24.dp),
            contentAlignment = Alignment.Center,
        ) {
            BasicText(stringResource(Res.string.quit_confirm), style = TextStyle(color = CadranColors.OnAccent, fontSize = 15.sp, fontWeight = FontWeight.Bold, fontFamily = font))
        }
    }
}
