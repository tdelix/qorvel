package io.github.zimbrel.qorvel.ui.update

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.brand_sign
import io.github.zimbrel.qorvel.tv.ui.theme.CadranColors
import io.github.zimbrel.qorvel.ui.SeenUnderTheKeys
import io.github.zimbrel.qorvel.ui.guide.GuideButton
import io.github.zimbrel.qorvel.ui.live.text
import org.jetbrains.compose.resources.painterResource

/** One step of the update over the screens of the phone and the tablet. A touch beside it closes nothing: it would stop a download. */
@Composable
fun UpdateSheet(said: UpdateMessage) = Dialog(said.onBack, DialogProperties(dismissOnClickOutside = false, usePlatformDefaultWidth = false)) { UpdatePanel(said) }

@Composable
internal fun UpdatePanel(said: UpdateMessage) = Box(Modifier.fillMaxSize().safeDrawingPadding(), Alignment.Center) {
    val first = remember { FocusRequester() }
    Column(
        Modifier.padding(12.dp).widthIn(max = 480.dp).fillMaxWidth().background(CadranColors.Surface, RoundedCornerShape(16.dp)).semantics { paneTitle = "${said.title} ${said.message}" }
            .verticalScroll(rememberScrollState()).padding(20.dp),
        Arrangement.spacedBy(14.dp),
    ) {
        // The sign of the app tells this message from one of the system.
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Image(painterResource(Res.drawable.brand_sign), contentDescription = null, modifier = Modifier.size(24.dp))
            BasicText(said.title, style = text(19, CadranColors.Text, FontWeight.ExtraBold), modifier = Modifier.semantics { heading() })
        }
        BasicText(said.message, style = text(15, CadranColors.Text))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            // Alone, it gives up or closes: nothing to point at.
            said.actions.forEachIndexed { index, action ->
                key(action.label) { SeenUnderTheKeys(if (index == 0) Modifier.focusRequester(first) else Modifier) { GuideButton(action.label, isMain = index == 0 && said.actions.size > 1, action.onClick) } }
            }
        }
    }
    // Taken by the keys alone, of a keyboard or of a remote.
    LaunchedEffect(said.actions.first().label) { first.requestFocus() }
}
