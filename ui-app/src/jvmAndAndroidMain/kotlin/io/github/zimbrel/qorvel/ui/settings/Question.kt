package io.github.zimbrel.qorvel.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.ask_cancel
import io.github.zimbrel.qorvel.tv.ui.theme.CadranColors
import io.github.zimbrel.qorvel.ui.guide.GuideButton
import io.github.zimbrel.qorvel.ui.live.Sheet
import io.github.zimbrel.qorvel.ui.live.SheetPanel
import io.github.zimbrel.qorvel.ui.live.text
import org.jetbrains.compose.resources.stringResource

/** Asks before what cannot be taken back: [message] says what is lost, where the [title] does not, and [cancel] what goes on as it was. */
@Composable
internal fun Question(title: String, message: String?, confirm: String, cancel: String = stringResource(Res.string.ask_cancel), onCancel: () -> Unit, onConfirm: () -> Unit) = Sheet(onCancel) { m ->
    SheetPanel(title, m) {
        if (message != null) BasicText(message, style = text(15, CadranColors.TextSecondary))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            GuideButton(confirm, isMain = true, onConfirm)
            GuideButton(cancel, isMain = false, onCancel)
        }
    }
}
