package io.github.zimbrel.qorvel.ui.live

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.text.BasicText
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import io.github.zimbrel.qorvel.tv.ui.theme.CadranColors

/** [panel] over the whole window, at its top: the keyboard is at the bottom. A touch beside it closes it, as Back does, unless [onBeside] says otherwise. No picture is taken of one that [isSecret]. */
@Composable
internal fun Sheet(onClose: () -> Unit, isSecret: Boolean = false, onBeside: () -> Unit = onClose, panel: @Composable (Modifier) -> Unit) {
    Dialog(onClose, sheetWindow(isSecret)) {
        val still = remember { MutableInteractionSource() }
        Box(Modifier.fillMaxSize().clickable(still, indication = null, onClick = onBeside).statusBarsPadding().imePadding(), Alignment.TopCenter) {
            // A touch between two buttons is not one beside the panel.
            panel(Modifier.clickable(still, indication = null) {})
        }
    }
}

@Composable
internal fun SheetPanel(title: String, modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) = Column(
    modifier.padding(12.dp).widthIn(max = 480.dp).fillMaxWidth().background(CadranColors.Surface, RoundedCornerShape(16.dp)).verticalScroll(rememberScrollState()).padding(20.dp),
    Arrangement.spacedBy(10.dp),
) {
    BasicText(title, style = text(19, CadranColors.Text, FontWeight.ExtraBold), modifier = Modifier.semantics { heading() })
    content()
}
