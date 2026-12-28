package io.github.zimbrel.qorvel.tv.channels

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import io.github.zimbrel.qorvel.core.db.ReminderState
import io.github.zimbrel.qorvel.core.overlay.EffectiveChannel
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.list_no_guide
import io.github.zimbrel.qorvel.resources.list_no_replay
import io.github.zimbrel.qorvel.resources.list_no_title
import io.github.zimbrel.qorvel.resources.list_not_replayable
import io.github.zimbrel.qorvel.resources.list_on_air
import io.github.zimbrel.qorvel.resources.list_replay_days
import io.github.zimbrel.qorvel.resources.list_watch_again
import io.github.zimbrel.qorvel.resources.live_replay
import io.github.zimbrel.qorvel.resources.reminder_gone
import io.github.zimbrel.qorvel.resources.reminder_moved
import io.github.zimbrel.qorvel.resources.reminder_replaced
import io.github.zimbrel.qorvel.resources.reminder_tag
import io.github.zimbrel.qorvel.tv.logo.ChannelLogo
import io.github.zimbrel.qorvel.tv.reminders.ScreenReminders
import io.github.zimbrel.qorvel.tv.ui.ReminderSign
import io.github.zimbrel.qorvel.tv.ui.ReplaySign
import io.github.zimbrel.qorvel.tv.ui.language.LocalFormats
import io.github.zimbrel.qorvel.tv.ui.theme.CadranColors
import io.github.zimbrel.qorvel.tv.ui.theme.cadranText
import io.github.zimbrel.qorvel.tv.ui.theme.cadranTitle
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

/** What the selected channel showed, shows and will show; [read] is null until its guide was read. */
@Composable
internal fun ProgrammesColumn(cursor: ChannelListCursor, read: State<ReadProgrammes?>, reminders: ScreenReminders, context: RowContext, modifier: Modifier = Modifier) = Column(modifier) {
    // Once for every channel the remote goes through.
    val timeWidth = rememberTimeWidth()
    val channel = cursor.channel ?: return@Column
    val line = cursor.inPlaylist
    if (line?.isMissing == true) {
        Message(missingText(line, hasMenu = cursor.isOnChannel), Modifier.padding(start = 8.dp, top = 6.dp))
        return@Column
    }
    val details = context.lists.channels[channel]?.numberedAs(line) ?: return@Column
    val logo by key(channel) { context.reads.logoUrl(channel, context.logos) }
    Row(
        Modifier.fillMaxWidth().heightIn(min = HEADER_HEIGHT * context.heightScale).padding(bottom = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ChannelLogo(logo, details.name, details.shownNumber(context.lists.showsNumbers), context.loader, 20.dp, Modifier.clearAndSetSemantics {}, beforeAsking = context.reads::awaitRest)
        Text(details.shownTitle(context.lists.showsNumbers, " · "), Modifier.weight(1f), color = CadranColors.Text, style = cadranTitle(13.sp), maxLines = NAME_LINES, overflow = TextOverflow.Ellipsis)
        Text(replayOf(details), color = CadranColors.TextSecondary, style = cadranText(9.5.sp), maxLines = 1)
    }
    val programmes = read.value?.takeIf { it.channel == channel } ?: return@Column
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val height = PROGRAMME_HEIGHT * context.heightScale
        val size = (maxHeight / (height + GAP)).toInt().coerceAtLeast(1)
        val shown by remember(programmes, size) { derivedStateOf { programmes.shown(cursor.state, context.now.value, size) } }
        if (shown.lines.isEmpty()) {
            Message(stringResource(Res.string.list_no_guide), Modifier.padding(start = 8.dp, top = 6.dp))
        } else {
            LinesAround(shown.lines.indexOfFirst { it.isSelected }.coerceAtLeast(0), GAP) {
                shown.lines.forEach { line ->
                    val mark = when {
                        !line.isSelected -> LineMark.NONE
                        cursor.focus == ChannelListFocus.PROGRAMMES -> LineMark.FOCUSED
                        else -> LineMark.SELECTED
                    }
                    key(line.programme.start) { ProgrammeLine(line, reminders.stateOf(channel, line.programme.start), mark, context, height, timeWidth) }
                }
            }
        }
    }
}

/** The room for a time: a clock of 12 hours says more than its digits, differently in each language. */
@Composable
private fun rememberTimeWidth(): Dp {
    val formats = LocalFormats.current
    val density = LocalDensity.current
    val measurer = rememberTextMeasurer()
    val style = timeStyle()
    return remember(formats, density, measurer, style) {
        with(density) { formats.longestTimes().maxOf { measurer.measure(it, style, maxLines = 1, softWrap = false).size.width }.toDp() }.coerceAtLeast(TIME_WIDTH)
    }
}

@Composable
private fun timeStyle() = cadranTitle(11.5.sp)

@Composable
private fun ProgrammeLine(line: ShownProgrammes.Line, reminder: ReminderState?, mark: LineMark, context: RowContext, height: Dp, timeWidth: Dp) {
    val programme = line.programme
    ListLine(mark, context.level, height, grows = mark != LineMark.NONE) {
        Text(
            LocalFormats.current.time(programme.start),
            Modifier.padding(start = 8.dp).width(timeWidth),
            color = CadranColors.TextSecondary,
            style = timeStyle(),
            maxLines = 1,
            softWrap = false,
        )
        Column(Modifier.weight(1f).padding(horizontal = 8.dp, vertical = 3.dp)) {
            Text(
                programme.title ?: stringResource(Res.string.list_no_title),
                color = if (line.kind == ProgrammeKind.OVER) CadranColors.Text.copy(alpha = OVER_OPACITY) else CadranColors.Text,
                style = cadranText(12.5.sp).copy(fontWeight = FontWeight.Bold),
                maxLines = if (mark == LineMark.NONE) 1 else TITLE_LINES,
                overflow = TextOverflow.Ellipsis,
            )
            if (line.kind == ProgrammeKind.ON_AIR) ProgressLine(programme.start, programme.stop, context.now, Modifier.padding(top = 1.dp))
        }
        ProgrammeTag(line.kind, reminder, Modifier.padding(end = 8.dp))
    }
}

/** What a programme is, a sign alone where it can be seen again, or what became of its [reminder] if it is still to come. */
@Composable
internal fun ProgrammeTag(kind: ProgrammeKind, reminder: ReminderState?, modifier: Modifier) {
    if (kind == ProgrammeKind.TO_COME && reminder != null) {
        ReminderTag(reminder, modifier)
        return
    }
    val text = kindName(kind) ?: return
    if (kind == ProgrammeKind.REPLAYABLE) {
        // Most of the programmes of the past have it: a sign says it without filling the column, its name is for what is read aloud.
        ReplaySign(MaterialTheme.colorScheme.primary, REPLAY_SIZE, modifier.semantics { contentDescription = text })
        return
    }
    val color = if (kind == ProgrammeKind.ON_AIR) CadranColors.OnAir else CadranColors.TextSecondary
    Text(text, modifier, color = color, style = cadranText(9.5.sp).copy(fontWeight = FontWeight.Bold), maxLines = 1, softWrap = false)
}

@Composable
private fun ReminderTag(reminder: ReminderState, modifier: Modifier) = Row(
    modifier.background(MaterialTheme.colorScheme.primary, RoundedCornerShape(3.dp)).padding(horizontal = 5.dp, vertical = 1.dp),
    horizontalArrangement = Arrangement.spacedBy(4.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    val color = MaterialTheme.colorScheme.onPrimary
    ReminderSign(color, size = 8.dp)
    Text(reminderName(reminder), color = color, style = cadranText(9.5.sp).copy(fontWeight = FontWeight.Bold), maxLines = 1, softWrap = false)
}

@Composable
private fun reminderName(reminder: ReminderState): String = stringResource(
    when (reminder) {
        ReminderState.KEPT -> Res.string.reminder_tag
        ReminderState.MOVED -> Res.string.reminder_moved
        ReminderState.REPLACED -> Res.string.reminder_replaced
        ReminderState.GONE -> Res.string.reminder_gone
    },
)

/** What is read aloud of it beside its title, null for nothing. The tag says only what changed of a reminder: here both are told. */
@Composable
internal fun spokenKind(kind: ProgrammeKind, reminder: ReminderState?): String? =
    if (kind != ProgrammeKind.TO_COME || reminder == null) kindName(kind)
    else listOfNotNull(stringResource(Res.string.reminder_tag), reminder.takeIf { it != ReminderState.KEPT }?.let { reminderName(it) }).joinToString(", ")

/** What is said of a programme beside its title, null for one to come. */
@Composable
internal fun kindName(kind: ProgrammeKind): String? = when (kind) {
    ProgrammeKind.REPLAYABLE -> stringResource(Res.string.list_watch_again)
    ProgrammeKind.OVER -> stringResource(Res.string.list_not_replayable)
    ProgrammeKind.ON_AIR -> stringResource(Res.string.list_on_air)
    ProgrammeKind.TO_COME -> null
}

@Composable
private fun replayOf(channel: EffectiveChannel): String {
    val days = channel.replayDays?.takeIf { it > 0 }
    return when {
        !channel.hasReplay -> stringResource(Res.string.list_no_replay)
        days == null -> stringResource(Res.string.live_replay)
        else -> pluralStringResource(Res.plurals.list_replay_days, days, days)
    }
}

private val HEADER_HEIGHT = 30.dp

/** The line of the channel may cut its name: this is where it is read. */
private const val NAME_LINES = 4

/** Enough for the longest titles, on the selected line. */
private const val TITLE_LINES = 4
private val PROGRAMME_HEIGHT = 30.dp
private val REPLAY_SIZE = 11.dp
private val GAP = 2.dp

/** The least of it. */
private val TIME_WIDTH = 42.dp

/** That of the title alone, which stays readable and says that nothing is to be done with it: the rest of the line is small and grey already. */
private const val OVER_OPACITY = 0.6f
