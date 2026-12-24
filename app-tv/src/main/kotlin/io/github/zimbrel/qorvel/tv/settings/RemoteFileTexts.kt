package io.github.zimbrel.qorvel.tv.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.tv.material3.Button
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import io.github.zimbrel.qorvel.core.remote.KeyBinding
import io.github.zimbrel.qorvel.core.remote.MappingImport
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.remote_restore_dropped
import io.github.zimbrel.qorvel.resources.remote_restore_refused
import io.github.zimbrel.qorvel.resources.settings_remote_title
import io.github.zimbrel.qorvel.resources.update_close
import io.github.zimbrel.qorvel.tv.ui.CadranDialog
import io.github.zimbrel.qorvel.tv.ui.asking
import io.github.zimbrel.qorvel.tv.ui.theme.cadranButtonColors
import org.jetbrains.compose.resources.stringResource

/** Says that the buttons kept on this device could not all be taken back, until the viewer closes it. */
@Composable
internal fun RemoteTroubleDialog(trouble: MappingImport, onClose: () -> Unit) = MessageDialog(
    stringResource(Res.string.settings_remote_title),
    when (trouble) {
        is MappingImport.Refused -> stringResource(Res.string.remote_restore_refused)
        is MappingImport.Accepted -> {
            val named = trouble.dropped.take(MAX_NAMED).map { it.named() }.joinToString(", ")
            stringResource(Res.string.remote_restore_dropped, if (trouble.dropped.size > MAX_NAMED) "$named…" else named)
        }
    },
    onClose,
)

@Composable
internal fun MessageDialog(title: String, message: String, onClose: () -> Unit) = CadranDialog(onClose, Modifier.asking(title, message)) {
    val close = remember { FocusRequester() }
    Text(title, style = MaterialTheme.typography.titleLarge)
    Text(message, style = MaterialTheme.typography.bodyLarge)
    Button(onClose, Modifier.focusRequester(close), colors = cadranButtonColors()) { Text(stringResource(Res.string.update_close)) }
    LaunchedEffect(Unit) { close.requestFocus() }
}

@Composable
internal fun KeyBinding.named() = listOf(keyName(keyCode), stringResource(context.title), stringResource(gesture.title)).joinToString(" · ")

private const val MAX_NAMED = 5
