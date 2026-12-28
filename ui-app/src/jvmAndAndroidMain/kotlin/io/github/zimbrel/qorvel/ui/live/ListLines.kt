package io.github.zimbrel.qorvel.ui.live

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.ui.LiveChannel
import io.github.zimbrel.qorvel.ui.LiveGroup
import io.github.zimbrel.qorvel.ui.keys.LineAim
import io.github.zimbrel.qorvel.ui.keys.lineAfter
import io.github.zimbrel.qorvel.ui.lineKey

/** The key of the line [row] in [group], which the list and the keys know it by, whichever of its qualities leads it. */
internal fun lineOf(group: LiveGroup, row: LiveChannel): String = "${group.key}/${lineKey(row.channel, row.qualities)}"

internal fun allOf(group: LiveGroup): String = "${group.key}/all"

/** The lines of the list from the first to the last, as they are laid out: the groups, and what is in the one that is [open]. */
internal fun linesOf(groups: List<LiveGroup>, open: String?, isTicking: Boolean): List<String> = buildList {
    groups.forEach { group ->
        add(group.key)
        if (group.key != open) return@forEach
        if (isTicking) add(allOf(group))
        group.channels.forEach { add(lineOf(group, it)) }
    }
}

/** Brings the line the keys are to go to in sight, and gives them the one that takes the place of a line that left under them. */
@Composable
internal fun LineAims(held: HeldChannelList, lines: List<String>, groups: List<LiveGroup>, open: String?, current: Channel?) {
    var before by remember { mutableStateOf(lines) }
    // Before the lines are laid out, which takes away those that left.
    SideEffect { held.lines = lines }
    DisposableEffect(held) {
        held.hasLines = true
        onDispose { held.hasLines = false }
    }
    LaunchedEffect(lines) {
        held.line?.takeIf { it !in lines }?.let { gone ->
            held.line = null
            lineAfter(before, lines, gone)?.let { held.aim = LineAim.Line(it) }
        }
        before = lines
    }
    LaunchedEffect(held.aim, lines, open) {
        // Another group is about to be open, as that of the channel that plays when the list first shows.
        if (held.state.open != open) return@LaunchedEffect
        val to = when (val aim = held.aim ?: return@LaunchedEffect) {
            LineAim.First -> lines.firstOrNull()
            LineAim.Last -> lines.lastOrNull()
            LineAim.Playing -> groups.firstOrNull { it.key == open }?.let { group -> group.channels.firstOrNull { it.has(current) }?.let { lineOf(group, it) } } ?: lines.firstOrNull()
            is LineAim.Line -> aim.key.takeIf { it in lines }
        }?.let { lines[held.afterArrows(lines.indexOf(it), lines.size)] }
        if (to == null) {
            held.aim = null
            return@LaunchedEffect
        }
        val isInSight = held.scroll.layoutInfo.visibleItemsInfo.any { it.key == to }
        if (!isInSight) held.scroll.scrollToItem(lines.indexOf(to))
        held.aim = LineAim.Line(to)
    }
}

/** A line the keys may be on, or be sent to. Pressed before it had them, they do [onEnter] or [onMenu]. */
@Composable
internal fun Modifier.aimedLine(held: HeldChannelList, key: String, onMenu: (() -> Unit)?, onEnter: () -> Unit): Modifier {
    val line = remember { FocusRequester() }
    val isAimed = held.aim == LineAim.Line(key)
    LaunchedEffect(isAimed) {
        // An arrow may have sent them on since.
        if (held.aim != LineAim.Line(key)) return@LaunchedEffect
        val lines = held.lines
        val to = lines.getOrNull(held.afterArrows(lines.indexOf(key), lines.size)) ?: key
        if (to != key) {
            held.aim = LineAim.Line(to)
            return@LaunchedEffect
        }
        line.requestFocus()
        held.aim = null
        when (held.nextEarly()) {
            EarlyKey.ENTER -> onEnter()
            EarlyKey.MENU -> onMenu?.invoke()
            else -> Unit
        }
    }
    return focusRequester(line).onFocusChanged {
        // One that left the list under the keys keeps them, for the line that takes its place.
        if (it.hasFocus) held.line = key else if (held.line == key && key in held.lines) held.line = null
    }
}

internal fun Modifier.homeAndEnd(held: HeldChannelList): Modifier = onKeyEvent { event ->
    val to = when (event.key) {
        Key.MoveHome -> LineAim.First
        Key.MoveEnd -> LineAim.Last
        else -> return@onKeyEvent false
    }
    if (event.type == KeyEventType.KeyDown) held.aim = to
    true
}

/** Enter does [onEnter], where there is one, rather than what a touch does. */
internal fun Modifier.entered(onEnter: (() -> Unit)?): Modifier = if (onEnter == null) this else onPreviewKeyEvent { event ->
    val isEnter = event.key == Key.Enter || event.key == Key.NumPadEnter
    if (isEnter && event.type == KeyEventType.KeyDown) onEnter()
    isEnter
}
