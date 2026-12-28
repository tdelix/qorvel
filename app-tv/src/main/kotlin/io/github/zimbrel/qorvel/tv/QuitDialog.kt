package io.github.zimbrel.qorvel.tv

import android.os.SystemClock
import android.view.KeyEvent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Button
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.ask_cancel
import io.github.zimbrel.qorvel.resources.quit_confirm
import io.github.zimbrel.qorvel.resources.quit_title
import io.github.zimbrel.qorvel.tv.remote.LocalLongBack
import io.github.zimbrel.qorvel.tv.ui.CadranDialog
import io.github.zimbrel.qorvel.tv.ui.theme.cadranButtonColors
import org.jetbrains.compose.resources.stringResource

/**
 * Whether to leave the app. Asked by Back, the remote starts on Cancel: it often comes here after several Backs in a row, one too many
 * must not close the app. Asked by a long Back ([isLong]), which nobody presses by chance, it starts on Quit. Left and Right alone move
 * between the answers, and Left past Cancel is Cancel.
 *
 * The Back held to ask it may still be down as it opens, and is let go here: that release is no answer.
 */
@Composable
internal fun QuitDialog(onQuit: () -> Unit, onCancel: () -> Unit, isLong: Boolean = false) {
    val openedAt = remember { SystemClock.uptimeMillis() }
    // Down since before the window opened, and not let go yet.
    var isHeld by remember { mutableStateOf(false) }
    val heldBefore = Modifier.onPreviewKeyEvent { key ->
        val event = key.nativeKeyEvent
        if (event.keyCode != KeyEvent.KEYCODE_BACK || event.downTime >= openedAt) return@onPreviewKeyEvent false
        isHeld = event.action == KeyEvent.ACTION_DOWN
        true
    }
    // Held on the question, Back only cancels it: a long one would ask it again.
    CompositionLocalProvider(LocalLongBack provides null) { QuitQuestion(onQuit, onCancel = { if (!isHeld) onCancel() }, isLong, heldBefore) }
}

@Composable
private fun QuitQuestion(onQuit: () -> Unit, onCancel: () -> Unit, isLong: Boolean, modifier: Modifier) = CadranDialog(
    onCancel,
    modifier.testTag(QUIT_DIALOG_TAG),
) {
    val cancel = remember { FocusRequester() }
    val quit = remember { FocusRequester() }
    Text(stringResource(Res.string.quit_title), Modifier.semantics { liveRegion = LiveRegionMode.Polite }, style = MaterialTheme.typography.titleLarge)
    Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        // Nothing is above or under them: measured from a button, the screen under the window would be.
        val within = Modifier.focusProperties {
            up = FocusRequester.Cancel
            down = FocusRequester.Cancel
        }
        Button(onCancel, within.focusRequester(cancel), colors = cadranButtonColors()) { Text(stringResource(Res.string.ask_cancel)) }
        Button(onQuit, within.focusRequester(quit), colors = cadranButtonColors()) { Text(stringResource(Res.string.quit_confirm)) }
    }
    LaunchedEffect(Unit) { (if (isLong) quit else cancel).requestFocus() }
}

internal const val QUIT_DIALOG_TAG = "quit"
