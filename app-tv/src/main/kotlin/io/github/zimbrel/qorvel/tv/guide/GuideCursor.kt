package io.github.zimbrel.qorvel.tv.guide

import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import io.github.zimbrel.qorvel.core.db.GuideRows
import io.github.zimbrel.qorvel.core.db.GuideWindow
import io.github.zimbrel.qorvel.core.db.ListedProgramme
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.EffectiveChannel
import io.github.zimbrel.qorvel.core.overlay.OrderContainer
import io.github.zimbrel.qorvel.core.overlay.PlaylistChannel
import io.github.zimbrel.qorvel.tv.channels.ProgrammeKind
import io.github.zimbrel.qorvel.tv.channels.windowOf
import kotlin.time.Duration.Companion.hours
import kotlin.time.Instant

/** A stretch of time, its end excluded. */
internal data class TimeWindow(val from: Instant, val until: Instant)

/**
 * Where the remote is in the grid of a group, for the screen to read: each property changes only when what it says does, so that a key
 * composes again nothing but what it changes.
 *
 * @param current the lines on the screen, which may be replaced at any time: the cursor stays on its channel, or near its place, as long as
 * they are of the same group; in another group, it is on its channel if that group has it, else on its first line, at the time it is.
 * @param now the time; a key is given its own, which is exact.
 */
@Stable
internal class GuideCursor(private val current: State<GuideLines>, private val now: State<Instant>, openOn: Channel?) {
    /** A [state], with the lines it was made for: its place alone would not find it in other [lines]. */
    private class Place(val state: GuideState, val lines: GuideLines) {
        val channel = state.row.takeIf { it < lines.size }?.let(lines::channel)

        fun stateIn(other: GuideLines, now: () -> Long): GuideState {
            if (other === lines) return state
            if (other.groupKey != lines.groupKey) return openGuide(now(), row = channel?.let(other::lineOf) ?: 0)
            val line = channel?.let(other::lineOf)
            return if (line != null) state.copy(row = line)
            else state.copy(row = state.row.coerceIn(0, (other.size - 1).coerceAtLeast(0)), programmeStart = null, sheetOpen = false)
        }
    }

    // Unobserved: what makes the cursor would otherwise be composed again when the time passes.
    private var place by mutableStateOf(
        Snapshot.withoutReadObservation {
            current.value.let { Place(openGuide(now.value.toEpochMilliseconds(), row = openOn?.let(it::lineOf) ?: 0), it) }
        },
    )
    private var read by mutableStateOf(emptyMap<Channel, ReadLine>())

    /** Where the remote was when it left the grid for the column of the groups: going back into that group leads there again. */
    private var left: Place? = null

    /** What [read] was read for. */
    private var readWindow: GuideWindow? = null

    val lines: GuideLines by derivedStateOf { current.value }

    private val state by derivedStateOf { place.stateIn(lines) { Snapshot.withoutReadObservation { now.value.toEpochMilliseconds() } } }

    /** The line the remote is on; there is none in an empty list. */
    val line: Int by derivedStateOf { state.row }

    val channel: Channel? by derivedStateOf { if (line < lines.size) lines.channel(line) else null }

    /** What the channel the remote is on says of itself; null on none, and on one that is gone from its provider. */
    val details: EffectiveChannel? by derivedStateOf { lines.details(line) }

    /** The line of a playlist the remote is on whose channel is gone: there is nothing to read of it, nor to play. */
    val missing: PlaylistChannel? by derivedStateOf { lines.inPlaylist(line)?.takeIf { it.isMissing } }

    /** The key of the group shown. */
    val group: String? get() = lines.groupKey

    val window: TimeWindow by derivedStateOf {
        val shown = state.windowIn(rows(now.value), now.value.toEpochMilliseconds())
        TimeWindow(Instant.fromEpochMilliseconds(shown.first), Instant.fromEpochMilliseconds(shown.last + 1))
    }

    /** The programme the remote is on, null on a channel of which none is known. */
    val selected: ListedProgramme? by derivedStateOf {
        state.selectedIn(rows(now.value), now.value.toEpochMilliseconds())?.let { time -> channel?.let { read[it] }?.of(time) }
    }

    /** What [selected] is now. */
    val selectedKind: ProgrammeKind? by derivedStateOf { selected?.let { kindOf(it, details, now.value) } }

    /** Whether the sheet of [selected] is open: it has the keys. */
    val isSheetOpen: Boolean by derivedStateOf { state.sheetOpen && selected != null }

    /** Which of the buttons of the sheet has the remote, from 0. */
    val sheetButton: Int by derivedStateOf { state.sheetButton }

    /** Whether [selected] was still to come when its sheet was opened. */
    val wasToCome: Boolean by derivedStateOf { state.wasToCome }

    /** Whether the guide of [channel] was read: it has none, if [selected] is null then. */
    val isRead: Boolean by derivedStateOf { isKnown && !state.isAwaited }

    /** The first line shown among [count]. */
    fun firstLine(count: Int): Int = windowOf(lines.size, line, count).first

    /** What is to be read for [count] lines to be shown, and a little more around them for the next keys to find it. */
    fun wanted(count: Int): GuideWindow {
        val first = firstLine(count)
        val around = (first - LINES_AHEAD).coerceAtLeast(0) until (first + count + LINES_AHEAD).coerceAtMost(lines.size)
        return GuideWindow(around.filterNot(lines::isMissing).map(lines::channel), window.from - TIME_AHEAD, window.until + TIME_AHEAD)
    }

    fun onRead(rows: GuideRows) {
        // What did not change stays the same object: its line has nothing to compute again.
        read = rows.window.channels.zip(rows.rows).associate { (channel, programmes) ->
            channel to (read[channel]?.takeIf { it.programmes == programmes } ?: ReadLine(programmes))
        }
        readWindow = rows.window
        settle()
    }

    /** The programmes of [channel] in the [window]. */
    fun shownOn(channel: Channel): List<ListedProgramme> = window.let { read[channel]?.between(it.from, it.until) }.orEmpty()

    /** Takes a key as [stepGroupGrid] does. */
    fun press(key: GuideKey, at: Instant, sheetButtons: Int = 1) {
        // A sheet whose programme is gone is no more there to take it.
        val from = if (state.sheetOpen && !isSheetOpen) state.copy(sheetOpen = false) else state
        place = Place(stepGroupGrid(rows(at), from, key, at.toEpochMilliseconds(), sheetButtons), lines)
        settle()
    }

    /** Whether the remote is in the group of the channels watched last. */
    val isInRecent: Boolean get() = group == OrderContainer.Recent.encode()

    /** The sheet of [channel] in the group with the key [group] is closed, there and where the remote left the grid, even if the list lost it since. */
    fun closeSheetOf(channel: Channel, group: String) {
        fun Place.closed() = if (this.channel == channel && lines.groupKey == group) Place(state.copy(sheetOpen = false), lines) else this
        place = place.closed()
        left = left?.closed()
    }

    /** The remote leaves the grid for the column of the groups. */
    fun toColumn() {
        left = Place(state, lines)
    }

    /** The remote is back in the grid from the column: where it left it in the same group, else on its first line, on what is on now. */
    fun fromColumn(at: Instant) {
        val back = left?.takeIf { it.lines.groupKey == lines.groupKey }
        place = Place(back?.stateIn(lines) { at.toEpochMilliseconds() } ?: openGuide(at.toEpochMilliseconds()), lines)
        settle()
    }

    /** The grid shows another group than it did when it was [before]: the remote is on its first line, at the same time. */
    fun inAnotherGroup(before: GuideState, at: Instant) {
        val moved = before.inAnotherGroup()
        place = Place(moved.copy(windowStart = moved.windowIn(rows(at), at.toEpochMilliseconds()).first), lines)
        settle()
    }

    /** A number typed leads to [channel]: the remote is on its line, at the time it was at [before], in the grid shown now. */
    fun toChannel(channel: Channel, before: GuideState, at: Instant) {
        val line = lines.lineOf(channel) ?: return
        val moved = before.copy(row = line, programmeStart = null, sheetOpen = false)
        place = Place(moved.copy(windowStart = moved.windowIn(rows(at), at.toEpochMilliseconds()).first), lines)
        settle()
    }

    /** Where it stands, for [inAnotherGroup] once the group changed. */
    val where: GuideState get() = state

    /** Where [key] leads out of the grid, as [exitOf] says. */
    fun exitOf(key: GuideKey, at: Instant): GuideExit? = exitOf(rows(at), state, key, at.toEpochMilliseconds())

    /** Goes to the same time a day later, or earlier, as [jumpDay] does. */
    fun jump(forward: Boolean, at: Instant) {
        place = Place(jumpDay(rows(at), state, forward, at.toEpochMilliseconds(), ::daysFrom), lines)
        settle()
    }

    /** On a programme of the day it jumped to, if that day is read: what was read for the former one says nothing of it. */
    private fun settle() {
        val waiting = state
        val window = readWindow ?: return
        if (!waiting.isAwaited || !isKnown) return
        // Where the window is: a channel that cannot go back that far is read for now.
        val time = Instant.fromEpochMilliseconds(waiting.cursorTimeIn(rows(now.value), now.value.toEpochMilliseconds()))
        if (time < window.from || time >= window.until) return
        place = Place(settleGuide(rows(now.value), waiting, now.value.toEpochMilliseconds()), lines)
    }

    /** Whether nothing is left to be read of the line the remote is on: a channel that is gone has nothing to read. */
    private val isKnown get() = channel in read || missing != null

    private fun rows(at: Instant) = lines.rows(read, at)

    private companion object {
        /** A key held down goes on while what it reaches is read. */
        const val LINES_AHEAD = 3
        val TIME_AHEAD = 1.hours
    }
}
