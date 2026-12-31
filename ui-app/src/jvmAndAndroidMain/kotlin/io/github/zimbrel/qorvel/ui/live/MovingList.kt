package io.github.zimbrel.qorvel.ui.live

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.ask_cancel
import io.github.zimbrel.qorvel.resources.move_confirm
import io.github.zimbrel.qorvel.tv.ui.theme.CadranColors
import io.github.zimbrel.qorvel.ui.ChannelLogo
import io.github.zimbrel.qorvel.ui.LiveChannel
import io.github.zimbrel.qorvel.ui.LiveGroup
import io.github.zimbrel.qorvel.ui.LocalUiAppColors
import io.github.zimbrel.qorvel.ui.Sign
import io.github.zimbrel.qorvel.ui.SignImage
import io.github.zimbrel.qorvel.ui.rememberLogoReads
import org.jetbrains.compose.resources.stringResource

/** Where the buttons take what is moved. */
internal enum class MoveStep(val sign: Sign) { FIRST(Sign.FIRST), UP(Sign.CLOSE), DOWN(Sign.OPEN), LAST(Sign.LAST) }

internal fun ListMove.after(step: MoveStep): ListMove = when (step) {
    MoveStep.FIRST -> first()
    MoveStep.UP -> up()
    MoveStep.DOWN -> down()
    MoveStep.LAST -> last()
}

/** Writes the order shown in one change, or says that it cannot be: a channel, or a group, is gone from [groups]. As it was, nothing is written. */
internal fun HeldChannelList.saveMove(groups: List<LiveGroup>, edits: ListEdits) {
    val move = move ?: return
    when {
        edits.isWriting.value -> Unit
        !move.hasChanged() -> this.move = null
        move.isWholeIn(groups) -> ask(edits, move.gesture(groups), Named())
        else -> edits.refuse(move.gesture(groups))
    }
}

/**
 * The group of [move] alone, or the groups that go together, in the order they would have: four buttons move the lines, for the screen reader and a keyboard too, and their
 * handle follows a finger. Nothing is written before the order is saved; [groups] is the list as it is now.
 */
@Composable
internal fun MovingList(held: HeldChannelList, move: ListMove, groups: List<LiveGroup>, edits: ListEdits, modifier: Modifier = Modifier) = Column(modifier.fillMaxSize()) {
    val scroll = rememberLazyListState(initialFirstVisibleItemIndex = (move.to - 1).coerceAtLeast(0))
    val drag = remember(scroll, held) { HandleDrag(scroll, held) }
    val isWriting by edits.isWriting.collectAsState()
    ArrangingHeader(stringResource(Res.string.ask_cancel), { held.move = null }, move.placeText()) {
        Save(isOffered = !isWriting) { held.saveMove(groups, edits) }
    }
    Rows(move, scroll, drag, Modifier.weight(1f))
    ActionBar(
        *MoveStep.entries.map { step ->
            val isOffered = !isWriting && if (step == MoveStep.FIRST || step == MoveStep.UP) !move.isFirst else !move.isLast
            BarAction(step.sign, label = null, step.text(), isOffered) { held.move?.let { scroll.keepsItsPlace(); held.move = it.after(step) } }
        }.toTypedArray(),
    )
    LaunchedEffect(move.to) { if (!drag.isHeld) scroll.show(move.to) }
    LaunchedEffect(drag.isHeld) { if (drag.isHeld) drag.scrollAtTheEdges() }
}

@Composable
private fun Save(isOffered: Boolean, onSave: () -> Unit) = Box(
    Modifier.heightIn(min = 48.dp).widthIn(max = 140.dp).background(if (isOffered) LocalUiAppColors.current.accent else CadranColors.SurfaceActive, RoundedCornerShape(10.dp))
        .clickable(role = Role.Button) { if (isOffered) onSave() }.semantics { if (!isOffered) disabled() }.padding(horizontal = 14.dp),
    Alignment.Center,
) {
    BasicText(
        stringResource(Res.string.move_confirm), style = text(15, if (isOffered) CadranColors.OnAccent else CadranColors.TextSecondary, FontWeight.Bold), maxLines = 1,
        autoSize = TextAutoSize.StepBased(minFontSize = 8.sp, maxFontSize = 15.sp, stepSize = 0.5.sp),
    )
}

@Composable
private fun Rows(move: ListMove, scroll: LazyListState, drag: HandleDrag, modifier: Modifier) {
    val logos = rememberLogoReads(scroll, move.group)
    val direction = LocalLayoutDirection.current
    val shown = move.shown
    LazyColumn(modifier.fillMaxWidth().pointerInput(drag, direction) { follow(drag, direction) }, scroll) {
        items(shown.size, key = { row -> shown[row].let { if (it is LiveChannel) "${it.channel.sourceId}/${it.channel.key}" else it.id } }) { row ->
            val line = shown[row]
            val isMoved = move.isMoved(row)
            Row(
                Modifier.fillMaxWidth().heightIn(min = 52.dp).background(if (isMoved) CadranColors.SurfaceActive else Color.Transparent).padding(start = 16.dp),
                Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
            ) {
                if (line is LiveChannel) logos?.let { ChannelLogo(line.channel, line.name, line.number, it) }
                BasicText(
                    line.title(), style = text(15, if (isMoved) LocalUiAppColors.current.accent else CadranColors.Text, FontWeight.Bold), maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f).padding(vertical = 6.dp),
                )
                Box(Modifier.width(HANDLE), Alignment.Center) { if (isMoved) SignImage(Sign.HANDLE, CadranColors.TextSecondary, 24.sp) }
            }
        }
    }
}

/** How wide the handle is at the end of a line. */
private val HANDLE = 56.dp

/** The rows stay where they are as the order changes, rather than follow the channel that was the first of them. */
private fun LazyListState.keepsItsPlace() = requestScrollToItem(firstVisibleItemIndex, firstVisibleItemScrollOffset)

/** Brings [row] into view, with the one before it, unless it is whole there. */
private suspend fun LazyListState.show(row: Int) {
    val info = layoutInfo
    val its = info.visibleItemsInfo.firstOrNull { it.index == row }
    if (its == null || its.offset < info.viewportStartOffset || its.offset + its.size > info.viewportEndOffset) scrollToItem((row - 1).coerceAtLeast(0))
}

/** A finger that goes down on a handle has the channels follow it, before the list hears of it; anywhere else, it scrolls the list. */
private suspend fun PointerInputScope.follow(drag: HandleDrag, direction: LayoutDirection) = awaitEachGesture {
    val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
    val fromTheEnd = if (direction == LayoutDirection.Ltr) size.width - down.position.x else down.position.x
    if (fromTheEnd > HANDLE.toPx() || !drag.start(down.position.y)) return@awaitEachGesture
    down.consume()
    try {
        while (true) {
            val change = awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull { it.id == down.id } ?: break
            change.consume()
            if (!change.pressed) break
            drag.goesTo(change.position.y)
        }
    } finally {
        drag.end()
    }
}

/** The finger on the handle of what [held] moves: the row under it is the one it holds. */
internal class HandleDrag(private val scroll: LazyListState, private val held: HeldChannelList) {
    private var finger by mutableStateOf<Float?>(null)

    /** Which of those moved it took. */
    private var rank = 0

    val isHeld: Boolean get() = finger != null

    fun start(at: Float): Boolean {
        val move = held.move ?: return false
        val row = rowAt(at)?.takeIf(move::isMoved) ?: return false
        rank = row - move.to
        finger = at
        return true
    }

    fun goesTo(at: Float) {
        finger = at
        follow()
    }

    fun end() {
        finger = null
    }

    private fun follow() {
        val move = held.move ?: return
        val row = rowAt(finger ?: return) ?: return
        val next = move.to(row - rank)
        if (next.to == move.to) return
        scroll.keepsItsPlace()
        held.move = next
    }

    /** The row at the height [at]; past an end of the list, the last one that shows there. */
    private fun rowAt(at: Float): Int? {
        val rows = scroll.layoutInfo.visibleItemsInfo
        return (rows.firstOrNull { at < it.offset + it.size } ?: rows.lastOrNull())?.index
    }

    /** Near an end of what shows, the list goes on under the finger, the faster the nearer, until it is lifted. */
    suspend fun scrollAtTheEdges() {
        while (true) {
            withFrameNanos {}
            val at = finger ?: return
            val height = scroll.layoutInfo.viewportSize.height
            val edge = height / 6f
            val beyond = if (at < edge) at - edge else (at - (height - edge)).coerceAtLeast(0f)
            if (beyond != 0f && scroll.scrollBy(beyond / 5) != 0f) follow()
        }
    }
}
