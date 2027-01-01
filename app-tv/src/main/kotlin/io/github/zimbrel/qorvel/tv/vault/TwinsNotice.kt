package io.github.zimbrel.qorvel.tv.vault

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Button
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.twins_notice
import io.github.zimbrel.qorvel.resources.twins_notice_see
import io.github.zimbrel.qorvel.resources.twins_title
import io.github.zimbrel.qorvel.resources.update_later
import io.github.zimbrel.qorvel.tv.ui.CadranDialog
import io.github.zimbrel.qorvel.tv.ui.asking
import io.github.zimbrel.qorvel.tv.ui.theme.cadranButtonColors
import org.jetbrains.compose.resources.stringResource

/** Tells that the household has something twice: OK leads there, Back or the other answer leaves it for later. Nothing is decided here. */
@Composable
internal fun TwinsNotice(onSee: () -> Unit, onClose: () -> Unit) =
    CadranDialog(onClose, Modifier.testTag(TWINS_NOTICE_TAG).asking(stringResource(Res.string.twins_title), stringResource(Res.string.twins_notice))) {
        Text(stringResource(Res.string.twins_title), style = MaterialTheme.typography.titleLarge)
        Text(stringResource(Res.string.twins_notice), style = MaterialTheme.typography.bodyLarge)
        val later = remember { FocusRequester() }
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            // Nothing is above or under them: measured from a button, the screen under the window would be.
            val within = Modifier.focusProperties {
                up = FocusRequester.Cancel
                down = FocusRequester.Cancel
            }
            // A press meant for the screen under does not leave it.
            Button(onClose, within.focusRequester(later), colors = cadranButtonColors()) { Text(stringResource(Res.string.update_later)) }
            Button(onSee, within, colors = cadranButtonColors()) { Text(stringResource(Res.string.twins_notice_see)) }
        }
        LaunchedEffect(Unit) { later.requestFocus() }
    }

internal const val TWINS_NOTICE_TAG = "twins-notice"
