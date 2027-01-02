package io.github.zimbrel.qorvel.ui.guide

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.zimbrel.qorvel.core.db.ListedProgramme
import io.github.zimbrel.qorvel.core.overlay.Channel
import kotlin.time.Duration
import kotlin.time.Instant

/** A programme and the channel that shows it. */
internal data class Airing(val channel: Channel, val programme: ListedProgramme)

/** What is over the grid. */
internal enum class GuidePanel { NONE, GROUPS, DAYS, PROGRAMME, GAPS }

/**
 * Where the viewer is in the guide: the group, the time the grid starts at, the programme chosen and what is over the grid. Held by the
 * screen around it: another entry of the menu, a turn or another size of the window gives it back as it was.
 */
@Stable
class HeldGuide {
    /** The key of the group shown, null for that of the channel that plays. */
    internal var group by mutableStateOf<String?>(null)
        private set

    /** What the grid starts at, null for what is on: the guide then opens again on what is on by that time. */
    internal var from by mutableStateOf<Instant?>(null)
        private set

    internal var chosen by mutableStateOf<Airing?>(null)
        private set

    internal var panel by mutableStateOf(GuidePanel.NONE)

    /** The channels whose line the guide opens on while nothing plays, the first that is there. */
    internal var opensOn by mutableStateOf<List<Channel>>(emptyList())
        private set

    /** As it first opens, what is on now, on the line of the first of [channels] that it has. */
    internal fun openOn(channels: List<Channel>) {
        opensOn = channels
        group = null
        from = null
        chosen = null
        panel = GuidePanel.NONE
        isPlaced = false
        placedOn = null
    }

    /** How many times the viewer asked for what is on: the grid is put there again. */
    internal var nowAsked by mutableIntStateOf(0)
        private set

    internal val lines = LazyListState()

    /** Where the keys are to go in the grid, null once they are there. */
    internal var aim by mutableStateOf<GridAim?>(null)

    /** Where the keys are, null when they are not on the grid. */
    internal var aimed: GridAim? = null

    /** Whether the keys come to the grid, wherever it is. */
    internal var isAsked by mutableStateOf(false)

    /** The keys go to what the channel that plays shows now, as soon as the grid has it. */
    fun aimAtPlaying() {
        isAsked = true
    }

    /** The channel the keys are on, null when they are not on the grid. */
    val channelAimed: Channel? get() = aimed?.channel

    /** The key of the group shown, null before the first one. */
    val groupShown: String? get() = group

    /** The keys go to [channel], of [group], at the time they were on; [now] where they were on none. */
    fun aimAt(channel: Channel, group: String, now: Instant) {
        val time = aimed?.time ?: from ?: now
        if (group != this.group) show(group)
        panel = GuidePanel.NONE
        // This line is the one to bring in, not that of the channel that plays.
        isPlaced = true
        aim = GridAim(channel, time)
    }

    /** Shows what is on now. */
    fun goToNow() = goTo(null)

    /** Whether the line of the channel that plays, [placedOn], was brought in for this group. */
    internal var isPlaced = false
    internal var placedOn: Channel? = null

    /** Moves the grid by [time], [shown] being what it starts at and [visible] how long it shows, within [span]; tells how far it went. */
    internal fun move(time: Duration, shown: Instant, visible: Duration, span: ClosedRange<Instant>): Duration {
        val to = (shown + time).within(span, visible)
        if (to != shown) from = to
        return to - shown
    }

    /** Shows the grid from [time] on, null for what is on now. */
    internal fun goTo(time: Instant?) {
        from = time
        if (time == null) nowAsked++
        panel = GuidePanel.NONE
    }

    /** The guide goes back to the start of [span] only: a day that is no more in it is not shown, nor said to be. */
    internal fun keepIn(span: ClosedRange<Instant>) {
        if (from?.let { it < span.start } == true) from = span.start
    }

    /** The group shown first stays: a channel watched from it may be in another one before it. */
    internal fun settle(group: String) {
        if (this.group == null) this.group = group
    }

    internal fun show(group: String) {
        this.group = group
        isPlaced = false
        chosen = null
        panel = GuidePanel.NONE
    }

    /** A touch on a programme opens its sheet; beside a wide grid it is described first, and opened by a second touch. */
    internal fun touched(airing: Airing, isDescribedBeside: Boolean) {
        val isSecond = chosen?.channel == airing.channel && chosen?.programme?.start == airing.programme.start
        panel = if (isDescribedBeside && !isSecond) GuidePanel.NONE else GuidePanel.PROGRAMME
        chosen = airing
    }

    /** The channel of the programme chosen leaves the group: its sheet goes with it. */
    internal fun putAwayChosen() {
        chosen = null
        panel = GuidePanel.NONE
    }

    /** The system's Back: what is over the grid goes first, then the guide is left, which true says. */
    fun back(): Boolean {
        if (panel == GuidePanel.NONE) return true
        panel = GuidePanel.NONE
        return false
    }
}

/** This time, or the nearest one from which [visible] is all in [span]. */
internal fun Instant.within(span: ClosedRange<Instant>, visible: Duration): Instant = coerceIn(span.start, maxOf(span.start, span.endInclusive - visible))
