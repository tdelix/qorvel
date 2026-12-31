package io.github.zimbrel.qorvel.ui.live

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.zimbrel.qorvel.core.device.EngineChoice
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.tv.organize.OrganizeGesture
import io.github.zimbrel.qorvel.tv.ui.theme.CadranColors
import io.github.zimbrel.qorvel.ui.ChannelEngines
import io.github.zimbrel.qorvel.ui.LiveChannel
import io.github.zimbrel.qorvel.ui.LocalUiAppColors
import kotlinx.coroutines.flow.Flow

/**
 * Asks which engine is to read [row], [engineOf] telling the one it has; the choice is carried out as a change of the list is, its
 * PIN included. A proxy may have come since the menu was opened: the list is emptied then, and nothing is kept that would have no effect.
 */
@Composable
internal fun EngineAsked(row: LiveChannel, engineOf: (Channel) -> Flow<EngineChoice>, edits: ListEdits, onClose: () -> Unit) {
    val chosen by produceState<EngineChoice?>(null, row.channel) { engineOf(row.channel).collect { value = it } }
    var isOffered by remember { mutableStateOf(ChannelEngines.isOffered()) }
    MenuSheet(onClose) { modifier ->
        EnginePanel(row.name, chosen, modifier, if (isOffered) EngineChoice.entries else emptyList()) { engine ->
            isOffered = ChannelEngines.isOffered()
            if (!isOffered) return@EnginePanel
            onClose()
            // The same again would close what plays for nothing, or ask a child for its PIN.
            if (engine != chosen) edits.make(OrganizeGesture.ChooseEngine(listOf(row.channel), engine), Named(row.name))
        }
    }
}

/** The [engines] there are for the channel [title], the one it has marked; none is until it is known. */
@Composable
internal fun EnginePanel(title: String, chosen: EngineChoice?, modifier: Modifier = Modifier, engines: List<EngineChoice> = EngineChoice.entries, onChoose: (EngineChoice) -> Unit) {
    val aimed = remember { FocusRequester() }
    Column(
        modifier.keysFrom(aimed.takeIf { engines.isNotEmpty() }).widthIn(max = 480.dp).fillMaxWidth().background(CadranColors.Surface, RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp))
            .verticalScroll(rememberScrollState()).padding(vertical = 12.dp).selectableGroup(),
    ) {
        BasicText(
            title, style = text(17, CadranColors.Text, FontWeight.ExtraBold), maxLines = 2, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp).semantics { heading() },
        )
        engines.forEach { engine ->
            val isChosen = engine == chosen
            ChoiceLine(engineName(engine), isChosen, modifier = if (engine == (chosen?.takeIf { it in engines } ?: engines.first())) Modifier.focusRequester(aimed) else Modifier) { onChoose(engine) }
        }
    }
}

/** One of the choices of a sheet, with what more there is to say of it. */
@Composable
internal fun ChoiceLine(name: String, isChosen: Boolean, about: String? = null, modifier: Modifier = Modifier, onChoose: () -> Unit) = Row(
    modifier.fillMaxWidth().heightIn(min = 52.dp).selectable(isChosen, role = Role.RadioButton, onClick = onChoose).padding(horizontal = 20.dp, vertical = 8.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    Dot(isChosen)
    Column(Modifier.padding(start = 14.dp)) {
        BasicText(name, style = text(16, CadranColors.Text, if (isChosen) FontWeight.Bold else FontWeight.Normal))
        about?.let { BasicText(it, style = text(13, CadranColors.TextSecondary)) }
    }
}

/** A round button, full when [isOn]: said to the screen reader by what holds it. */
@Composable
private fun Dot(isOn: Boolean) {
    val color = if (isOn) LocalUiAppColors.current.accent else CadranColors.TextSecondary
    Box(Modifier.size(20.dp).border(2.dp, color, CircleShape), contentAlignment = Alignment.Center) {
        if (isOn) Box(Modifier.size(10.dp).background(color, CircleShape))
    }
}
