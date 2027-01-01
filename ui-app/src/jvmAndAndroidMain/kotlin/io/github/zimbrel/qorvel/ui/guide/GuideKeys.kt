package io.github.zimbrel.qorvel.ui.guide

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import io.github.zimbrel.qorvel.core.db.ListedProgramme
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.ui.keys.LocalKeyAim
import io.github.zimbrel.qorvel.ui.keys.arrow
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

/** Where the keys are in the grid: on the name of [channel], or on what it shows at [time]. */
internal data class GridAim(val channel: Channel, val time: Instant?) {
    fun isIn(programme: ListedProgramme): Boolean = time != null && time >= programme.start && time < programme.stop
}

/** What an arrow asks of the grid, once the side the line is read from is known. */
internal enum class GridStep { EARLIER, LATER, ABOVE, BELOW }

internal fun stepOf(arrow: FocusDirection, isMirrored: Boolean): GridStep? = when (arrow) {
    FocusDirection.Up -> GridStep.ABOVE
    FocusDirection.Down -> GridStep.BELOW
    FocusDirection.Left -> if (isMirrored) GridStep.LATER else GridStep.EARLIER
    FocusDirection.Right -> if (isMirrored) GridStep.EARLIER else GridStep.LATER
    else -> null
}

/**
 * Where [step] leads from this place, a programme or a channel away, in a grid of [channels] that shows [visible] from [from] on;
 * [programmes] are those read of a channel, null as long as they are not. Null where there is nothing that way.
 */
internal fun GridAim.after(step: GridStep, channels: List<Channel>, programmes: (Channel) -> List<ListedProgramme>?, from: Instant, visible: Duration): GridAim? {
    if (step == GridStep.ABOVE || step == GridStep.BELOW) {
        val next = channels.getOrNull(channels.indexOf(channel) + if (step == GridStep.BELOW) 1 else -1) ?: return null
        // What is seen of the programme, and not its beginning hours before: the next line shows what is on at the same time.
        return GridAim(next, time?.coerceIn(from, from + visible - SEEN))
    }
    val own = programmes(channel).orEmpty()
    if (time == null) return if (step == GridStep.LATER) GridAim(channel, own.firstOrNull { it.stop > from }?.let { maxOf(it.start, from) } ?: from) else null
    val at = own.indexOfFirst { isIn(it) }
    val next = if (at < 0) null else own.getOrNull(if (step == GridStep.LATER) at + 1 else at - 1)
    return if (next != null) GridAim(channel, next.start) else GridAim(channel, null).takeIf { step == GridStep.EARLIER }
}

/** How far the grid is to go for the programme that starts at [start] to be read, when it shows [visible] from [from] on. */
internal fun toShow(start: Instant, from: Instant, visible: Duration): Duration = when {
    start < from -> start - from
    start > from + visible - READABLE -> start - from - visible + READABLE
    else -> Duration.ZERO
}

/** The arrows go by programme and by channel; the grid follows them along the hours. At its top they are left to what is above it. */
internal fun Modifier.gridKeys(held: HeldGuide, channels: List<Channel>, lines: GuideLines, time: () -> GuideTime, isMirrored: Boolean): Modifier = onKeyEvent { event ->
    val step = event.arrow?.let { stepOf(it, isMirrored) } ?: return@onKeyEvent false
    // Not yet where the last one leads: the next one goes on from there.
    val aimed = held.aim ?: held.aimed ?: return@onKeyEvent false
    if (event.type != KeyEventType.KeyDown) return@onKeyEvent true
    val now = time()
    val to = aimed.after(step, channels, lines::of, now.from, now.visible) ?: return@onKeyEvent step != GridStep.ABOVE
    if (to.time != null && to.channel == aimed.channel) now.moveBy(now.px(toShow(to.time, now.from, now.visible)))
    held.aim = to
    true
}

/** Brings the line the keys are to go to in sight. On the channel that plays, or the first one, when they come to the grid. */
@Composable
internal fun GridAims(held: HeldGuide, channels: List<Channel>, current: Channel?, now: () -> Instant) {
    LaunchedEffect(held.aim, held.isAsked, channels) {
        if (held.isAsked && channels.isNotEmpty()) {
            held.isAsked = false
            held.aim = GridAim(current?.takeIf { it in channels } ?: channels.first(), now())
        }
        val index = channels.indexOf((held.aim ?: return@LaunchedEffect).channel)
        if (index < 0) held.aim = null
        else held.lines.layoutInfo.let { shown ->
            val line = shown.visibleItemsInfo.firstOrNull { it.index == index }
            // Whole, or the line of the keys would be cut.
            if (line == null || line.offset < shown.viewportStartOffset || line.offset + line.size > shown.viewportEndOffset) held.lines.scrollToItem((index - 1).coerceAtLeast(0))
        }
    }
    // What was over the grid is closed: the keys are on the programme it was about again.
    val aims = LocalKeyAim.current
    LaunchedEffect(held.panel) { if (held.panel == GuidePanel.NONE && aims.isOn && held.aimed == null) held.chosen?.let { held.aim = GridAim(it.channel, it.programme.start) } }
}

/** A cell the keys may be on: [place], or be sent to when it [isAimed]. */
@Composable
internal fun Modifier.aimedCell(held: HeldGuide, place: GridAim, isAimed: (GridAim) -> Boolean): Modifier {
    val cell = remember { FocusRequester() }
    val isAsked = held.aim?.let { it.channel == place.channel && isAimed(it) } == true
    LaunchedEffect(isAsked) {
        if (!isAsked) return@LaunchedEffect
        cell.requestFocus()
        held.aim = null
    }
    return focusRequester(cell).onFocusChanged { if (it.isFocused) held.aimed = place else if (held.aimed == place) held.aimed = null }
}

/** What is left of a line at the edge of the grid, for the keys to be on something that shows. */
private val SEEN = 5.minutes

/** What shows of a programme the keys go to. */
private val READABLE = 45.minutes
