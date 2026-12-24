package io.github.zimbrel.qorvel.tv.organize

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Button
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.ask_cancel
import io.github.zimbrel.qorvel.resources.playlist_delete
import io.github.zimbrel.qorvel.resources.playlist_delete_ask
import io.github.zimbrel.qorvel.resources.playlist_delete_what
import io.github.zimbrel.qorvel.tv.ui.CadranDialog
import io.github.zimbrel.qorvel.tv.ui.theme.cadranButtonColors
import org.jetbrains.compose.resources.stringResource

/** Whether to delete the playlist called [name]. The remote starts on keeping it, as Back does: one OK too many must not lose it. */
@Composable
internal fun DeletePlaylistDialog(name: String, onDelete: () -> Unit, onCancel: () -> Unit) = CadranDialog(onCancel) {
    val keep = remember { FocusRequester() }
    Text(
        stringResource(Res.string.playlist_delete_ask, name), Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        style = MaterialTheme.typography.titleLarge, maxLines = 2, overflow = TextOverflow.Ellipsis,
    )
    Text(stringResource(Res.string.playlist_delete_what), style = MaterialTheme.typography.bodyLarge)
    Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        val within = Modifier.focusProperties {
            up = FocusRequester.Cancel
            down = FocusRequester.Cancel
        }
        Button(onDelete, within, colors = cadranButtonColors()) { Text(stringResource(Res.string.playlist_delete)) }
        Button(onCancel, within.focusRequester(keep), colors = cadranButtonColors()) { Text(stringResource(Res.string.ask_cancel)) }
    }
    LaunchedEffect(Unit) { keep.requestFocus() }
}
