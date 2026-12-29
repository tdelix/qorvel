package io.github.zimbrel.qorvel.tv.guide

import io.github.zimbrel.qorvel.tv.channels.InsetShows
import io.github.zimbrel.qorvel.tv.channels.ProgrammeKind
import java.util.TimeZone

/** Keys the guide reacts to; the screen translates the resolved remote actions into them. */
enum class GuideKey { UP, DOWN, LEFT, RIGHT, NEXT_GROUP, PREVIOUS_GROUP, OK, BACK }

/** A programme of the grid, from [start] (its identity within a row) to [end], excluded. */
data class GuideProgramme(val start: Long, val end: Long)

/**
 * A channel of the grid. Times are UTC milliseconds with the guide and source offsets already
 * applied, so that they compare with the clock.
 */
data class GuideRow(
    /** Key of the row's block: Channel + / − jump from one run of equal keys to the next. */
    val section: String?,
    /**
     * Known programmes by ascending start: those of the window plus the nearest one on each side,
     * else Left and Right stop at the edge. Empty when there is no guide or it is not read yet.
     */
    val programmes: List<GuideProgramme>,
    /** Start of the oldest programme that can be replayed, null without catch-up. */
    val replayFrom: Long?,
    /** Whether its guide was read: empty [programmes] then mean that it has none. */
    val isRead: Boolean = true,
)

/** Where a key leads out of the grid of a group: to the column of the groups, or to the grid of the next or the previous group. */
enum class GuideExit { COLUMN, NEXT_GROUP, PREVIOUS_GROUP }

/**
 * Where the guide stands. It holds no programme index: rows are read window by window, and the row
 * a country jump lands on is often not read yet. Read it through [selectedIn] and [windowIn].
 */
data class GuideState(
    val row: Int,
    /** Window start as of the last key; [windowIn] also follows the clock. */
    val windowStart: Long,
    /** Time the cursor keeps while changing rows; null means now, whatever the clock says. */
    val time: Long? = null,
    /** Start of the programme chosen on this row; null selects the one at [time]. */
    val programmeStart: Long? = null,
    val sheetOpen: Boolean = false,
    /** Which of the buttons of the sheet has the remote, from 0. */
    val sheetButton: Int = 0,
    /** Whether the programme of the sheet was still to come when it was opened. */
    val wasToCome: Boolean = false,
    /** Whether the day it jumped to is still to be read. Nothing is selected until [settleGuide]. */
    val isAwaited: Boolean = false,
    /** Whether that day is an earlier one: where nothing is on then, the programme before is the one wanted. */
    val isBack: Boolean = false,
)

/** Width of the grid's window: five half hours, beside the band of the groups. */
const val GUIDE_WINDOW_MS = 150 * 60_000L

private const val SLOT_MS = 30 * 60_000L

/** On what is on now, on the row at [row]. */
fun openGuide(now: Long, row: Int = 0): GuideState = GuideState(row, windowStart = slotOf(now) - SLOT_MS)

/**
 * The guide's navigation. Left reaches the past that can be replayed, and the window follows the
 * cursor; Right on the last known programme changes nothing. An open sheet has the keys: they go through its [sheetButtons], and Left on
 * the first one closes it as Back does. Without a sheet, Back goes up out of the grid, which is the screen's to do.
 */
fun stepGuide(rows: List<GuideRow>, state: GuideState, key: GuideKey, now: Long, sheetButtons: Int = 1): GuideState {
    if (rows.isEmpty()) return state
    if (state.sheetOpen) return when (key) {
        GuideKey.OK, GuideKey.BACK -> state.copy(sheetOpen = false)
        // Where it shows: the last button may be gone.
        GuideKey.LEFT -> state.sheetButton.coerceAtMost(sheetButtons - 1).let { if (it <= 0) state.copy(sheetOpen = false) else state.copy(sheetButton = it - 1) }
        GuideKey.RIGHT -> state.copy(sheetButton = (state.sheetButton + 1).coerceAtMost(sheetButtons - 1))
        else -> state
    }
    val current = state.copy(row = state.row.coerceIn(rows.indices))
    val next = when (key) {
        GuideKey.UP -> current.toRow(current.row - 1, rows)
        GuideKey.DOWN -> current.toRow(current.row + 1, rows)
        GuideKey.NEXT_GROUP -> current.toRow(nextSection(rows, current.row), rows)
        GuideKey.PREVIOUS_GROUP -> current.toRow(previousSection(rows, current.row), rows)
        GuideKey.LEFT, GuideKey.RIGHT -> current.toNeighbour(rows[current.row], forward = key == GuideKey.RIGHT, now)
        // Pinned, so that the sheet keeps its programme when the clock moves on.
        GuideKey.OK -> current.selectedIn(rows, now)?.let { current.copy(programmeStart = it.start, sheetOpen = true, sheetButton = 0, wasToCome = it.start > now) } ?: current
        GuideKey.BACK -> current
    }
    return next.copy(windowStart = next.windowIn(rows, now).first)
}

/**
 * To the same time a day later, or earlier, on the same channel, as [daysFrom] counts them; not before what can be seen again, nor where
 * nothing more is known that way. That day is most often not read yet: the state is then given to [settleGuide] once it is.
 */
fun jumpDay(rows: List<GuideRow>, state: GuideState, forward: Boolean, now: Long, daysFrom: (time: Long, days: Int) -> Long): GuideState {
    if (rows.isEmpty() || state.sheetOpen) return state
    val current = state.copy(row = state.row.coerceIn(rows.indices))
    val on = rows[current.row]
    if (!current.isAwaited && current.neighbour(on, forward, now) == null) return state
    val from = current.cursorTime(on, now)
    val target = daysFrom(from, if (forward) 1 else -1).coerceAtLeast(on.replayFrom ?: now)
    // The window moves as much: the same hours stay in place.
    val next = current.copy(windowStart = slotOf(current.windowStart + target - from), time = target, programmeStart = null, isAwaited = true, isBack = !forward)
    return next.copy(windowStart = next.windowIn(rows, now).first)
}

/**
 * On the programme of the day [jumpDay] went to, now that [rows] holds it. The time asked for is kept for the next jump, but where no
 * programme is on then: past the last one, or in a hole.
 */
fun settleGuide(rows: List<GuideRow>, state: GuideState, now: Long): GuideState {
    if (!state.isAwaited) return state
    val on = state.rowIn(rows) ?: return state.copy(isAwaited = false)
    val at = state.cursorTime(on, now)
    // A row that cannot go back that far shows what is on, and keeps the day for the others.
    if (at == now && state.time != null && state.time < now) return state.copy(isAwaited = false, programmeStart = null)
    val settled = state.copy(isAwaited = false, time = state.time?.let { at })
    val allowed = on.programmes.filter { on.allows(it, now) }
    val earlier = if (state.isBack) allowed.lastOrNull { it.isOnAt(at) } ?: allowed.lastOrNull { it.start < at } else null
    val found = earlier ?: settled.selectedIn(rows, now) ?: return settled
    val time = when {
        found.isOnAt(now) -> null
        settled.time != null && found.isOnAt(settled.time) -> settled.time
        else -> found.start
    }
    val next = settled.copy(time = time, programmeStart = found.start)
    return next.copy(windowStart = next.windowIn(rows, now).first)
}

/** The programme under the cursor; null on a channel without a guide, or not read yet. */
fun GuideState.selectedIn(rows: List<GuideRow>, now: Long): GuideProgramme? =
    rowIn(rows)?.let { selectedOn(it, now) }

/**
 * The guide's navigation in the grid of one group: as [stepGuide], but Up on the first line leads to the last one and Down on the last to
 * the first, as in the column of the channels of the list, which shows one group too.
 */
fun stepGroupGrid(rows: List<GuideRow>, state: GuideState, key: GuideKey, now: Long, sheetButtons: Int = 1): GuideState {
    val around = when {
        state.sheetOpen || rows.size < 2 -> null
        key == GuideKey.UP && state.row <= 0 -> rows.lastIndex
        key == GuideKey.DOWN && state.row >= rows.lastIndex -> 0
        else -> null
    } ?: return stepGuide(rows, state, key, now, sheetButtons)
    val next = state.copy(row = around, programmeStart = null)
    return next.copy(windowStart = next.windowIn(rows, now).first)
}

/**
 * Where [key] leads out of the grid, null where it acts in it. Left leaves for the column of the groups only where nothing is left to
 * reach on the left of a line that was read, nor a day still to be read: Left is for the time before that. Channel + / − go to the
 * next or the previous group, at the same time. An open sheet keeps every key.
 */
fun exitOf(rows: List<GuideRow>, state: GuideState, key: GuideKey, now: Long): GuideExit? {
    if (state.sheetOpen) return null
    return when (key) {
        GuideKey.NEXT_GROUP -> GuideExit.NEXT_GROUP
        GuideKey.PREVIOUS_GROUP -> GuideExit.PREVIOUS_GROUP
        GuideKey.LEFT -> if (state.isAwaited) null else {
            val on = state.rowIn(rows)
            GuideExit.COLUMN.takeIf { on == null || (on.isRead && state.neighbour(on, forward = false, now) == null) }
        }
        else -> null
    }
}

/** In the grid of another group, on its first line, at the same time: what was chosen on the former line is left there. */
fun GuideState.inAnotherGroup(): GuideState = copy(row = 0, programmeStart = null, sheetOpen = false)

/** The grid's window, moved by half hours just enough to show the cursor's slot and the next one. */
fun GuideState.windowIn(rows: List<GuideRow>, now: Long): LongRange {
    val slot = slotOf(rowIn(rows)?.let { cursorTime(it, now) } ?: time ?: now)
    val start = windowStart.coerceIn(slot + 2 * SLOT_MS - GUIDE_WINDOW_MS, slot)
    return start until start + GUIDE_WINDOW_MS
}

/** The cursor's row, brought back to the last one when the list got shorter. */
private fun GuideState.rowIn(rows: List<GuideRow>): GuideRow? = rows.getOrNull(row.coerceAtMost(rows.lastIndex))

private fun GuideState.toRow(target: Int, rows: List<GuideRow>): GuideState =
    if (target !in rows.indices || target == row) this else copy(row = target, programmeStart = null)

private fun GuideState.toNeighbour(on: GuideRow, forward: Boolean, now: Long): GuideState {
    val target = neighbour(on, forward, now) ?: return this
    return copy(time = target.start.takeUnless { target.isOnAt(now) }, programmeStart = target.start)
}

private fun GuideState.neighbour(on: GuideRow, forward: Boolean, now: Long): GuideProgramme? {
    val selected = selectedOn(on, now) ?: return null
    return if (forward) {
        on.programmes.firstOrNull { it.start > selected.start && on.allows(it, now) }
    } else {
        on.programmes.lastOrNull { it.start < selected.start && on.allows(it, now) }
    }
}

private fun GuideState.selectedOn(on: GuideRow, now: Long): GuideProgramme? {
    if (isAwaited) return null
    val chosen = on.programmes.firstOrNull { it.start == programmeStart }
    // A live choice that has ended gives way to the programme on air, even where it can be replayed.
    if (chosen != null && (sheetOpen || chosen.end > now || (time != null && on.allows(chosen, now)))) return chosen
    val at = cursorTime(on, now)
    val allowed = on.programmes.filter { on.allows(it, now) }
    // The latest start wins where programmes overlap; a gap falls on the next programme.
    return allowed.lastOrNull { it.isOnAt(at) } ?: allowed.firstOrNull { it.start > at } ?: allowed.lastOrNull()
}

/** The time of the cursor on the row it is on, as [windowIn] shows it; now on a channel without a guide. */
internal fun GuideState.cursorTimeIn(rows: List<GuideRow>, now: Long): Long = rowIn(rows)?.let { cursorTime(it, now) } ?: time ?: now

/**
 * The kept time, or now where this row cannot go back that far. What can be seen again goes away as the time passes: a day still to
 * be read stays on the oldest of it.
 */
private fun GuideState.cursorTime(on: GuideRow, now: Long): Long {
    val kept = time ?: return now
    return when {
        kept >= now || (on.replayFrom != null && kept >= on.replayFrom) -> kept
        isAwaited && on.replayFrom != null && on.replayFrom < now -> on.replayFrom
        else -> now
    }
}

private fun GuideRow.allows(programme: GuideProgramme, now: Long): Boolean =
    programme.end > now || (replayFrom != null && programme.start >= replayFrom)

private fun GuideProgramme.isOnAt(time: Long): Boolean = time in start until end

/** First row of the next block, or [row] in the last one. */
private fun nextSection(rows: List<GuideRow>, row: Int): Int =
    (row + 1..rows.lastIndex).firstOrNull { rows[it].section != rows[row].section } ?: row

/** First row of the current block, or of the previous one when already there. */
private fun previousSection(rows: List<GuideRow>, row: Int): Int =
    sectionTop(rows, row).let { top -> if (row > top) top else sectionTop(rows, (top - 1).coerceAtLeast(0)) }

private fun sectionTop(rows: List<GuideRow>, row: Int): Int =
    (row downTo 1).firstOrNull { rows[it - 1].section != rows[row].section } ?: 0

/** The half hour under way at [time] on the clock of the device: some are a quarter of an hour away from the others. */
private fun slotOf(time: Long): Long = time - (time + TimeZone.getDefault().getOffset(time)).mod(SLOT_MS)

/** What OK does on a programme whose sheet is closed: it puts it in the window, or gives the window the whole screen. */
internal sealed interface GuideOk {
    /** Whether the window shows it already. */
    val fullScreen: Boolean

    /** The channel, live. */
    data class Live(override val fullScreen: Boolean) : GuideOk

    /** The programme, seen again from its beginning. */
    data class Again(override val fullScreen: Boolean) : GuideOk
}

/**
 * What OK does on [channel], the programme the remote is on being of [kind] and starting at [start]: what can be seen again is, anything
 * else leads to the live of the channel, as does a channel of which the guide was [read] and has nothing; null while it is read.
 */
internal fun <C : Any> guideOk(channel: C, kind: ProgrammeKind?, start: Long?, read: Boolean, shown: InsetShows<C>?): GuideOk? = when {
    kind == ProgrammeKind.REPLAYABLE && start != null -> GuideOk.Again(shown?.isReplayOf(channel, start) == true)
    kind != null || read -> GuideOk.Live(shown?.isLiveOf(channel) == true)
    else -> null
}
