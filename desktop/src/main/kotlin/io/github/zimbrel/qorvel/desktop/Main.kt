package io.github.zimbrel.qorvel.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.desktop_key_warning
import io.github.zimbrel.qorvel.tv.ui.theme.CadranColors
import io.github.zimbrel.qorvel.ui.AppRoot
import io.github.zimbrel.qorvel.ui.LocalUiAppFont
import io.github.zimbrel.qorvel.ui.OverItsData
import io.github.zimbrel.qorvel.ui.UiAppTheme
import java.awt.Dimension
import org.jetbrains.compose.resources.stringResource

/** What tells the user where the key is: shown for as long as the key is in a file. */
@androidx.compose.runtime.Composable
private fun KeyWarning() {
    BasicText(
        stringResource(Res.string.desktop_key_warning),
        style = TextStyle(color = CadranColors.TextSecondary, fontSize = 12.sp, fontFamily = LocalUiAppFont.current),
        modifier = Modifier.fillMaxWidth().background(CadranColors.Surface).padding(horizontal = 16.dp, vertical = 6.dp),
    )
}

fun main() {
    val session = DesktopSession(DataFolder.current(), BuildDate.read(), warn = { System.err.println("qorvel: $it") })
    application {
        val size = remember { session.windowMemory.load() }
        val state = rememberWindowState(size = DpSize(size.width.dp, size.height.dp))
        Window(
            onCloseRequest = {
                // Closing the window ends everything: the refreshes, the requests, the threads.
                session.windowMemory.save(WindowSize(state.size.width.value.toInt(), state.size.height.value.toInt()))
                session.close()
                exitApplication()
            },
            state = state,
            title = "QorveL",
        ) {
            window.minimumSize = Dimension(WindowMemory.MIN_WIDTH, WindowMemory.MIN_HEIGHT)
            LaunchedEffect(Unit) { session.data.open() }
            LaunchedEffect(state.isMinimized) { session.inFront.value = !state.isMinimized }
            UiAppTheme {
                Column {
                    KeyWarning()
                    OverItsData(session.data) { AppRoot(session.data) }
                }
            }
        }
    }
}
