package io.github.zimbrel.qorvel.ui.live

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.zimbrel.qorvel.core.epg.receivedNames
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.EffectiveChannel
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.channel_qualities
import io.github.zimbrel.qorvel.resources.live_qualities
import io.github.zimbrel.qorvel.resources.live_quality_line
import io.github.zimbrel.qorvel.resources.live_quality_unmarked
import io.github.zimbrel.qorvel.resources.remote_do_qualities
import io.github.zimbrel.qorvel.tv.live.LivePlayback
import io.github.zimbrel.qorvel.tv.live.OfferedQualities
import io.github.zimbrel.qorvel.tv.live.offeredFor
import io.github.zimbrel.qorvel.tv.live.qualityNames
import io.github.zimbrel.qorvel.tv.organize.OrganizeGesture
import io.github.zimbrel.qorvel.tv.ui.theme.CadranColors
import io.github.zimbrel.qorvel.ui.AppData
import io.github.zimbrel.qorvel.ui.LiveChannel
import io.github.zimbrel.qorvel.ui.LiveGroup
import io.github.zimbrel.qorvel.ui.LocalUiAppColors
import org.jetbrains.compose.resources.stringResource

/** One of what can play for a line: what it is called beside the others, and the source it is of where there are several. */
data class LiveQuality<C : Any>(val channel: C, val name: String, val source: String? = null)

/** What can play for the line of [channel] in [groups], by the names a TV gives them: its own qualities, then those of the same channel of other [sources]. */
@Composable
fun liveQualities(data: AppData, groups: List<LiveGroup>, channel: Channel, sources: Map<String, String>): List<LiveQuality<Channel>> {
    val line = remember(groups, channel) { groups.firstNotNullOfOrNull { group -> group.channels.firstOrNull { it.has(channel) } }?.channel ?: channel }
    val standIns by remember(data, line) { data.followStandInsOf(line) }.collectAsState(null)
    val offered = remember(groups, line, standIns, sources) { groups.offered(line, standIns.orEmpty(), sources) }
    val names = qualityNames(offered.qualities, stringResource(Res.string.live_quality_unmarked))
    return offered.qualities.mapIndexed { index, quality -> LiveQuality(quality.channel, names[index], offered.sourceOf(quality)) }
}

/** What can play for [line], with the lines [standIns] of other sources, as far as these groups show them. */
internal fun List<LiveGroup>.offered(line: Channel, standIns: List<Channel>, sources: Map<String, String>): OfferedQualities {
    val asked = standIns.toSet() + line
    val lines = flatMap { group -> group.channels.filter { it.channel in asked } }.mapNotNull { its -> its.line?.let { its.channel to it } }.toMap()
    return offeredFor(line, standIns, lines, sources)
}

/** Whether there is anything to choose, the one [playing], and [ask], which has the viewer asked which one is wanted. */
internal class QualitiesMenu(val isOffered: Boolean, val playing: LiveQuality<*>?, val ask: () -> Unit)

/** The name of the quality that plays, which a touch changes; its source is said with it. */
@Composable
internal fun QualitiesControl(menu: QualitiesMenu) {
    val playing = menu.playing?.takeIf { menu.isOffered } ?: return
    val label = stringResource(Res.string.remote_do_qualities)
    val said = stringResource(Res.string.live_quality_line, playing.source?.let { "${playing.name} ($it)" } ?: playing.name)
    Box(
        Modifier.heightIn(min = 48.dp).widthIn(min = 48.dp).clickable(role = Role.Button, onClick = menu.ask).semantics { contentDescription = label; stateDescription = said },
        contentAlignment = Alignment.Center,
    ) {
        BasicText(
            playing.name,
            Modifier.widthIn(max = qualityWidth()).border(1.5.dp, CadranColors.Text, RoundedCornerShape(5.dp)).padding(horizontal = 6.dp, vertical = 2.dp).clearAndSetSemantics {},
            style = text(13, CadranColors.Text, FontWeight.Bold), maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
    }
}

/** What the name of a quality takes at most beside the other controls. */
@Composable
internal fun qualityWidth(): Dp = 20.dp + 64.dp * LocalDensity.current.fontScale

/** That the line stands for several qualities, with the mark of the one it plays first where it has one; nothing for one alone. */
@Composable
internal fun SeveralQualities(line: EffectiveChannel?, modifier: Modifier = Modifier) {
    val several = line?.variants?.size?.takeIf { it > 1 } ?: return
    val said = stringResource(Res.string.channel_qualities, several.toString())
    Row(modifier.clearAndSetSemantics { contentDescription = said }, Arrangement.spacedBy(3.dp), Alignment.CenterVertically) {
        val shape = RoundedCornerShape(3.dp)
        (line.quality ?: line.mark)?.let { BasicText(it, Modifier.background(LocalUiAppColors.current.accent, shape).padding(horizontal = 4.dp), style = text(11, CadranColors.OnAccent, FontWeight.ExtraBold), maxLines = 1) }
        BasicText(MORE, Modifier.border(1.dp, CadranColors.TagBorder, shape).padding(horizontal = 4.dp), style = text(11, CadranColors.TagText, FontWeight.Bold), maxLines = 1)
    }
}

/** Beyond the quality named: a sign rather than a word, in every language. */
private const val MORE = "+"

/**
 * The menu of the [qualities] of the line that [session] plays: none for one alone, for a replay, which is the line's, nor for what is locked. The question is over the
 * window, and outlives the controls it was asked from; it goes away with the line, with what there is to choose, and where the window is not [isReachable] by a finger.
 */
@Composable
internal fun <C : Any> rememberQualitiesMenu(session: LiveSession<C>, qualities: List<LiveQuality<C>>, name: (C) -> String, isReachable: Boolean): QualitiesMenu {
    val state by session.state.collectAsState()
    val playback by session.playback.collectAsState()
    var isAsked by remember(session) { mutableStateOf(false) }
    val isOffered = qualities.size > 1 && state.replay == null && playback !is LivePlayback.Blocked
    LaunchedEffect(state.channel, isOffered, isReachable) { isAsked = false }
    if (isAsked && isOffered && isReachable) MenuSheet({ isAsked = false }) { modifier ->
        QualitiesPanel(qualities, state.played, modifier) { quality ->
            isAsked = false
            session.choose(quality)
        }
    }
    // Put apart while it plays, or hidden, it is none of them: it is told by its own name.
    return QualitiesMenu(isOffered, qualities.firstOrNull { it.channel == state.played } ?: LiveQuality(state.played, name(state.played))) { isAsked = true }
}

/** The [qualities], the one [playing] marked. */
@Composable
internal fun <C : Any> QualitiesPanel(qualities: List<LiveQuality<C>>, playing: C, modifier: Modifier = Modifier, onChoose: (C) -> Unit) {
    val aimed = remember { FocusRequester() }
    val first = qualities.indexOfFirst { it.channel == playing }.coerceAtLeast(0)
    Column(
        modifier.keysFrom(aimed.takeIf { qualities.isNotEmpty() }).widthIn(max = 480.dp).fillMaxWidth().background(CadranColors.Surface, RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp))
            .verticalScroll(rememberScrollState()).padding(vertical = 12.dp).selectableGroup(),
    ) {
        BasicText(stringResource(Res.string.live_qualities), Modifier.padding(horizontal = 20.dp, vertical = 8.dp).semantics { heading() }, style = text(17, CadranColors.Text, FontWeight.ExtraBold))
        qualities.forEachIndexed { index, quality -> ChoiceLine(quality.name, quality.channel == playing, quality.source, if (index == first) Modifier.focusRequester(aimed) else Modifier) { onChoose(quality.channel) } }
    }
}

/** Asks which quality of [row] gets a line of its own: carried out as a change of the list is, its PIN included. */
@Composable
internal fun SeparateAsked(row: LiveChannel, edits: ListEdits, onClose: () -> Unit) = MenuSheet(onClose) { modifier ->
    SeparatePanel(row, modifier) { quality ->
        onClose()
        edits.make(OrganizeGesture.SetAlone(quality, isAlone = true), Named(row.name))
    }
}

/** The qualities of [row] by their marks, with the name the provider gives each where the marks do not tell all. */
@Composable
internal fun SeparatePanel(row: LiveChannel, modifier: Modifier = Modifier, onChoose: (Channel) -> Unit) {
    val qualities = row.line?.variants.orEmpty()
    val names = qualityNames(qualities, stringResource(Res.string.live_quality_unmarked))
    val received = receivedNames(qualities)
    MenuPanel(row.name, qualities.mapIndexed { index, quality -> names[index] to { onChoose(quality.channel) } }, modifier, about = { received[it] })
}
