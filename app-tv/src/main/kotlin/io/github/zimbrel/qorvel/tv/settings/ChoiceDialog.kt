package io.github.zimbrel.qorvel.tv.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.unit.dp
import androidx.tv.material3.ListItem
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.profiles_current
import io.github.zimbrel.qorvel.tv.ui.CadranDialog
import io.github.zimbrel.qorvel.tv.ui.asking
import io.github.zimbrel.qorvel.tv.ui.theme.cadranListItemBorder
import io.github.zimbrel.qorvel.tv.ui.theme.cadranListItemColors
import org.jetbrains.compose.resources.stringResource

/** One of the values of a setting, as it is shown. */
internal class Choice<T>(val value: T, val title: String, val about: String? = null)

/**
 * The values of the setting [title], which [help] explains, one to choose with OK; the remote starts on [chosen], the one in use, or on the
 * first one where none is known to be.
 *
 * @param onReached shows on the screen under it, then in full light, what the value the remote is on makes of it.
 */
@Composable
internal fun <T> ChoiceDialog(
    title: String,
    choices: List<Choice<T>>,
    chosen: T?,
    onChoose: (T) -> Unit,
    onCancel: () -> Unit,
    help: String? = null,
    onReached: ((T) -> Unit)? = null,
) = CadranDialog(onCancel, Modifier.asking(title, help), isDimmed = onReached == null, closesOnLeft = false) {
    val focus = remember { FocusRequester() }
    val start = remember { choices.firstOrNull { it.value == chosen } ?: choices.first() }.value
    Text(title, style = MaterialTheme.typography.titleLarge)
    help?.let { Text(it) }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        choices.forEach { choice ->
            val isChosen = choice.value == chosen
            ListItem(
                selected = isChosen,
                onClick = { onChoose(choice.value) },
                headlineContent = { Text(choice.title) },
                supportingContent = choice.about?.let { { Text(it) } },
                trailingContent = if (isChosen) ({ Text(stringResource(Res.string.profiles_current), maxLines = 1) }) else null,
                modifier = Modifier
                    .then(if (choice.value == start) Modifier.focusRequester(focus) else Modifier)
                    .then(if (onReached == null) Modifier else Modifier.onFocusChanged { if (it.isFocused) onReached(choice.value) }),
                colors = cadranListItemColors(),
                border = cadranListItemBorder(),
            )
        }
    }
    LaunchedEffect(Unit) { focus.requestFocus() }
}
