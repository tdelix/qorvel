package io.github.zimbrel.qorvel.ui.live

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.zimbrel.qorvel.core.db.ListedProgramme
import io.github.zimbrel.qorvel.core.db.OnAir
import io.github.zimbrel.qorvel.core.db.ShownProgramme
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.list_no_title
import io.github.zimbrel.qorvel.resources.live_details_line
import io.github.zimbrel.qorvel.resources.live_remaining
import io.github.zimbrel.qorvel.resources.live_replay_aired
import io.github.zimbrel.qorvel.resources.live_since
import io.github.zimbrel.qorvel.tv.live.LivePlayback
import io.github.zimbrel.qorvel.tv.live.LiveReplay
import io.github.zimbrel.qorvel.tv.live.lets
import io.github.zimbrel.qorvel.tv.ui.text.countryName
import io.github.zimbrel.qorvel.tv.ui.text.themeName
import io.github.zimbrel.qorvel.tv.ui.theme.CadranColors
import io.github.zimbrel.qorvel.ui.AppData
import io.github.zimbrel.qorvel.ui.LOGO_SIZE
import io.github.zimbrel.qorvel.ui.LiveChannel
import io.github.zimbrel.qorvel.ui.LiveGroup
import io.github.zimbrel.qorvel.ui.LocalUiAppColors
import io.github.zimbrel.qorvel.ui.LocalUiFormats
import io.github.zimbrel.qorvel.ui.LocalViewerLocale
import io.github.zimbrel.qorvel.ui.Sign
import io.github.zimbrel.qorvel.ui.SignImage
import io.github.zimbrel.qorvel.ui.guide.Airing
import io.github.zimbrel.qorvel.ui.guide.ProgrammePanel
import io.github.zimbrel.qorvel.ui.guide.under
import io.github.zimbrel.qorvel.ui.numbered
import io.github.zimbrel.qorvel.ui.providerName
import io.github.zimbrel.qorvel.ui.reminders.ReminderSource
import io.github.zimbrel.qorvel.ui.reminders.rememberProgrammeReminders
import kotlin.time.Clock
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlinx.coroutines.delay
import org.jetbrains.compose.resources.stringResource

/** What the banner says of what plays, beside the name of its channel; what is not known is null. */
data class LiveAbout(
    val title: String? = null,
    /** The hours of the programme and the time it has left, then the theme and the country of the channel. */
    val line: String? = null,
    val summary: String? = null,
    /** What follows, each with its hour. */
    val next: List<NextUp> = emptyList(),
    /** How far the programme is, from 0 to 1. */
    val progress: Float? = null,
    /** The number of the channel, where the profile wants the numbers. */
    val number: Int? = null,
    /** Opens the sheet of the programme, which says all of it. */
    val onDetails: (() -> Unit)? = null,
    /** What the stream carries, and its replay. */
    val stream: StreamFacts = StreamFacts(),
)

data class NextUp(val hour: String, val title: String)

/** The sheet of the programme that plays, over the live screen as long as it is open. */
@Stable
class HeldProgramme {
    internal var opened by mutableStateOf<Airing?>(null)

    /** Back closes it first: whether it was there. */
    fun putAway(): Boolean = (opened != null).also { opened = null }
}

/** The live screen, [content], told what plays in [session], and the sheet of its programme over it, where the window is [isReachable] by a finger. */
@Composable
fun LiveWithProgramme(data: AppData, groups: List<LiveGroup>, session: LiveSession<Channel>, held: HeldProgramme, isReachable: Boolean = true, content: @Composable (LiveAbout) -> Unit) {
    val state by session.state.collectAsState()
    val language = LocalViewerLocale.current.language
    val row = remember(groups, state.channel) { groups.firstNotNullOfOrNull { group -> group.channels.firstOrNull { it.has(state.channel) } } }
    val replay = state.replay
    LaunchedEffect(state.channel, replay, isReachable) { held.opened = null }
    val now = timeBy(data.clock)
    val onAir by produceState(OnAir.NOTHING, state.channel, language) {
        value = OnAir.NOTHING
        data.onAir(state.channel, language).collect { value = it }
    }
    // What is locked, or not known not to be, says no more of itself.
    val lookedAt = session.lookedAt?.collectAsState()?.value
    val isLocked = session.playback.collectAsState().value is LivePlayback.Blocked || lookedAt?.lets(state.channel, onAir) == false
    val stream = streamFacts(session.streamInfo.collectAsState().value, session.videoSize.collectAsState().value, row)
    val about = (if (replay != null) replayed(replay, row) else aired(onAir, row, now, onDetails = { programme: ListedProgramme -> held.opened = Airing(state.channel, programme) }.takeUnless { isLocked }))
        .copy(stream = stream)
    Box(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize().under(held.opened != null)) { content(about) }
        held.opened?.takeIf { isReachable }?.let { airing ->
            val reminders = rememberProgrammeReminders(remember(data, language) { ReminderSource(data, language) })
            ProgrammePanel(
                airing, row?.line, { channel, start -> data.programme(channel, start, language) }, reminders, now,
                onWatch = { held.putAway(); session.tune(it) }, onReplay = { channel, again -> held.putAway(); session.tuneReplay(channel, again) }, onClose = { held.putAway() },
                stream = stream,
            )
        }
    }
}

@Composable
private fun aired(onAir: OnAir, row: LiveChannel?, now: Instant, onDetails: ((ListedProgramme) -> Unit)?): LiveAbout {
    val formats = LocalUiFormats.current
    val programme = onAir.current
    val stop = programme?.stop
    return LiveAbout(
        title = programme?.let { it.title ?: stringResource(Res.string.list_no_title) },
        line = listOfNotNull(programme?.let { hours(it) }, stop?.let { left(it, now) }, themeName(row?.place?.theme), countryName(row?.place?.country)).joinToString(SEPARATOR).ifEmpty { null },
        summary = programme?.summary?.takeIf { onDetails != null },
        next = onAir.next.map { NextUp(formats.time(it.start), it.title.orEmpty()) }.filter { it.title.isNotEmpty() },
        progress = stop?.let { progressAt(programme.start, it, now) },
        number = row?.shownNumber(),
        onDetails = if (stop == null || onDetails == null) null else { { onDetails(ListedProgramme(programme.start, stop, programme.title)) } },
    )
}

/** A programme seen again: when it was on, for what is on now is not what plays. */
@Composable
private fun replayed(replay: LiveReplay, row: LiveChannel?): LiveAbout {
    val formats = LocalUiFormats.current
    val (start, end) = replay.slot
    val aired = stringResource(Res.string.live_replay_aired, formats.time(start), formats.time(end), (end - start).inWholeMinutes.toInt().coerceAtLeast(1))
    return LiveAbout(replay.title, listOfNotNull(aired, countryName(row?.place?.country)).joinToString(SEPARATOR), number = row?.shownNumber())
}

private fun LiveChannel.shownNumber(): Int? = number.takeIf { showsNumber && it > 0 }

@Composable
private fun hours(programme: ShownProgramme): String {
    val formats = LocalUiFormats.current
    val start = formats.time(programme.start)
    return programme.stop?.let { "$start – ${formats.time(it)}" } ?: stringResource(Res.string.live_since, start)
}

/** The last minute too is one. */
@Composable
private fun left(stop: Instant, now: Instant): String = stringResource(Res.string.live_remaining, (stop - now).inWholeMinutes.toInt().coerceAtLeast(1))

/** The time by [clock], as it goes. */
@Composable
internal fun timeBy(clock: Clock): Instant = produceState(clock.now(), clock) {
    while (true) {
        value = clock.now()
        delay(30.seconds)
    }
}.value

/** How far a programme from [start] to [stop] is at [now], from 0 to 1; null for one that never ends or never was. */
internal fun progressAt(start: Instant, stop: Instant, now: Instant): Float? =
    if (stop <= start) null else ((now - start) / (stop - start)).toFloat().coerceIn(0f, 1f)

/**
 * The channel [title] and what [about] says of its programme, one line each; a touch opens its sheet. The [logo] stands for the name: a channel
 * shows both only when it has no logo to show. What the stream carries is beside it, as far as there is room. [hasMore] is whether there is room for what comes under the title.
 */
@Composable
internal fun WhatPlays(title: String, logo: (@Composable () -> Boolean)?, about: LiveAbout, size: Int, modifier: Modifier, hasMore: Boolean = true, hasSummary: Boolean = false) {
    val details = stringResource(Res.string.live_details_line)
    Column(modifier.then(about.onDetails?.let { Modifier.clickable(onClickLabel = details, role = Role.Button, onClick = it) } ?: Modifier)) {
        val named = @Composable { BasicText(title.numbered(about.number ?: 0, isShown = true), style = text(size, CadranColors.Text, FontWeight.Bold), maxLines = 1, overflow = TextOverflow.Ellipsis) }
        // As high with one as with the other: nothing moves when the logo comes.
        NameAndSigns(about.stream) { if (logo == null) named() else Box(Modifier.heightIn(min = LOGO_SIZE), contentAlignment = Alignment.CenterStart) { if (!logo()) named() } }
        about.title?.let {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                BasicText(providerName(it), Modifier.weight(1f, fill = false), style = text(size - 2, CadranColors.Text, FontWeight.SemiBold), maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (about.onDetails != null) SignImage(Sign.NEXT, LocalUiAppColors.current.accent, 15.sp)
            }
        }
        if (hasMore) about.line?.let { Secondary(it) }
        if (hasMore && hasSummary) about.summary?.let { Secondary(providerName(it)) }
    }
}

@Composable
private fun Secondary(line: String) = BasicText(line, style = text(13, CadranColors.TextSecondary), maxLines = 1, overflow = TextOverflow.Ellipsis)

/** The programmes that follow, [lines] of them at most, each after its hour. */
@Composable
internal fun WhatFollows(about: LiveAbout, lines: Int, modifier: Modifier = Modifier) {
    if (about.next.isEmpty()) return
    Column(modifier) {
        about.next.take(lines).forEach { next ->
            Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                BasicText(next.hour, style = text(13, LocalUiAppColors.current.accent, FontWeight.Bold), maxLines = 1)
                BasicText(providerName(next.title), style = text(13, CadranColors.Text), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

/** How far what plays is; nothing where it is not known. */
@Composable
internal fun ProgressBar(progress: Float?) {
    if (progress == null) return
    val shape = RoundedCornerShape(2.dp)
    Box(Modifier.fillMaxWidth().height(3.dp).background(Color.White.copy(alpha = 0.25f), shape)) {
        Box(Modifier.fillMaxWidth(progress).fillMaxHeight().background(LocalUiAppColors.current.accent, shape))
    }
}

private const val SEPARATOR = " · "
