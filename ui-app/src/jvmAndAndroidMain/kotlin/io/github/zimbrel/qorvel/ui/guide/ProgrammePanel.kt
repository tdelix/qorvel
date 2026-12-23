package io.github.zimbrel.qorvel.ui.guide

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.zimbrel.qorvel.core.catchup.ReplaySlot
import io.github.zimbrel.qorvel.core.db.ShownProgramme
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.EffectiveChannel
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.guide_close
import io.github.zimbrel.qorvel.resources.guide_minutes
import io.github.zimbrel.qorvel.resources.guide_watch
import io.github.zimbrel.qorvel.resources.list_no_replay
import io.github.zimbrel.qorvel.resources.list_no_title
import io.github.zimbrel.qorvel.resources.list_watch_again
import io.github.zimbrel.qorvel.tv.live.LiveReplay
import io.github.zimbrel.qorvel.tv.ui.theme.CadranColors
import io.github.zimbrel.qorvel.ui.LocalUiAppColors
import io.github.zimbrel.qorvel.ui.LocalUiFormats
import io.github.zimbrel.qorvel.ui.live.text
import io.github.zimbrel.qorvel.ui.providerName
import kotlin.time.Instant
import org.jetbrains.compose.resources.stringResource

/** What comes over the screen from its bottom, all behind it veiled: a touch beside it puts it away. [title] is what it is called. */
@Composable
internal fun Panel(title: String, onClose: () -> Unit, content: @Composable ColumnScope.() -> Unit) = BoxWithConstraints(
    Modifier.fillMaxSize().background(VEIL).pointerInput(onClose) { detectTapGestures { onClose() } },
    Alignment.BottomCenter,
) {
    Column(
        // Nothing behind it is touched through it.
        Modifier.widthIn(max = 560.dp).fillMaxWidth().heightIn(max = maxHeight * 0.85f).background(CadranColors.Banner, RoundedCornerShape(topStart = 14.dp, topEnd = 14.dp))
            .pointerInput(Unit) { detectTapGestures { } }.semantics { paneTitle = title }.padding(top = 18.dp, bottom = 10.dp),
    ) { content() }
}

/** All that is known of a programme over the screen, and what may be done with it. */
@Composable
internal fun ProgrammePanel(airing: Airing, details: EffectiveChannel?, source: ProgrammeSource, now: Instant, onWatch: (Channel) -> Unit, onReplay: (Channel, LiveReplay) -> Unit, onClose: () -> Unit) {
    val title = airing.programme.title ?: stringResource(Res.string.list_no_title)
    Panel(title, onClose) {
        // The text alone goes under the finger: what may be done stays in sight.
        Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(horizontal = 18.dp)) {
            ProgrammeText(airing, details, source, titleSize = 22)
        }
        FlowRow(Modifier.padding(start = 18.dp, end = 18.dp, top = 12.dp), Arrangement.spacedBy(10.dp), Arrangement.spacedBy(8.dp)) {
            ProgrammeActions(airing, details, now, onWatch, onReplay)
            GuideButton(stringResource(Res.string.guide_close), isMain = false, onClose)
        }
    }
}

/** What reads all that is known of a programme. */
internal typealias ProgrammeSource = suspend (channel: Channel, start: Instant) -> ShownProgramme?

/** The channel, the title, the hours and what the guide says of a programme; at most [summaryLines] of its summary. */
@Composable
internal fun ProgrammeText(airing: Airing, details: EffectiveChannel?, source: ProgrammeSource, titleSize: Int, summaryLines: Int = Int.MAX_VALUE) {
    val programme = airing.programme
    val formats = LocalUiFormats.current
    val about by produceState<ShownProgramme?>(null, airing.channel, programme.start) {
        value = null
        value = source(airing.channel, programme.start)
    }
    BasicText(providerName(details.title()), style = text(14, CadranColors.TextSecondary, FontWeight.Bold), maxLines = 2, overflow = TextOverflow.Ellipsis)
    BasicText(
        providerName(programme.title ?: stringResource(Res.string.list_no_title)),
        Modifier.padding(vertical = 4.dp).semantics { heading() },
        style = text(titleSize, CadranColors.Text, FontWeight.ExtraBold), maxLines = if (summaryLines == Int.MAX_VALUE) Int.MAX_VALUE else 2, overflow = TextOverflow.Ellipsis,
    )
    val length = stringResource(Res.string.guide_minutes, (programme.stop - programme.start).inWholeMinutes)
    BasicText(
        listOf(formats.shortDay(programme.start), "${formats.time(programme.start)} – ${formats.time(programme.stop)}", length).joinToString(" · "),
        style = text(14, LocalUiAppColors.current.accent),
    )
    about?.categories?.firstOrNull()?.let { BasicText(providerName(it), Modifier.padding(top = 2.dp), style = text(14, CadranColors.TextSecondary), maxLines = 2, overflow = TextOverflow.Ellipsis) }
    about?.summary?.let { BasicText(providerName(it), Modifier.padding(top = 8.dp), style = text(15, CadranColors.Text), maxLines = summaryLines, overflow = TextOverflow.Ellipsis) }
}

/** To watch what is on, from its beginning too where it is kept, or to see again what is over. What is to come offers nothing yet. */
@Composable
internal fun ProgrammeActions(airing: Airing, details: EffectiveChannel?, now: Instant, onWatch: (Channel) -> Unit, onReplay: (Channel, LiveReplay) -> Unit) {
    val programme = airing.programme
    val seeAgain = { onReplay(airing.channel, LiveReplay(ReplaySlot(programme.start, programme.stop), programme.title)) }
    when (kindOf(programme, details, now)) {
        ProgrammeKind.ON_AIR -> {
            GuideButton(stringResource(Res.string.guide_watch), isMain = true) { onWatch(airing.channel) }
            if (details?.hasReplay == true) GuideButton(stringResource(Res.string.list_watch_again), isMain = false, seeAgain)
        }
        ProgrammeKind.REPLAYABLE -> GuideButton(stringResource(Res.string.list_watch_again), isMain = true, seeAgain)
        ProgrammeKind.OVER -> Box(Modifier.heightIn(min = 48.dp), Alignment.CenterStart) { BasicText(stringResource(Res.string.list_no_replay), style = text(14, CadranColors.TextSecondary)) }
        ProgrammeKind.TO_COME -> Unit
    }
}

@Composable
internal fun GuideButton(label: String, isMain: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(10.dp)
    val face = if (isMain) Modifier.background(LocalUiAppColors.current.accent, shape) else Modifier.border(1.dp, CadranColors.HairlineStrong, shape)
    Box(Modifier.heightIn(min = 48.dp).then(face).clickable(role = Role.Button, onClick = onClick).padding(horizontal = 18.dp), Alignment.Center) {
        BasicText(label, style = text(15, if (isMain) CadranColors.OnAccent else CadranColors.Text, FontWeight.Bold))
    }
}

private val VEIL = Color(0xB8050A12)
