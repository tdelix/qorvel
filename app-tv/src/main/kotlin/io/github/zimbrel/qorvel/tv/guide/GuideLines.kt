package io.github.zimbrel.qorvel.tv.guide

import androidx.compose.runtime.Immutable
import io.github.zimbrel.qorvel.core.catchup.canReplay
import io.github.zimbrel.qorvel.core.catchup.replayFrom
import io.github.zimbrel.qorvel.core.db.ListedProgramme
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.EffectiveChannel
import io.github.zimbrel.qorvel.core.overlay.EffectivePlaylist
import io.github.zimbrel.qorvel.core.overlay.PlaylistChannel
import io.github.zimbrel.qorvel.tv.channels.ProgrammeKind
import io.github.zimbrel.qorvel.tv.channels.RankedList
import io.github.zimbrel.qorvel.tv.channels.lineAt
import io.github.zimbrel.qorvel.tv.channels.numberedAs
import kotlin.time.Instant

/**
 * The lines of the grid: the channels of the group at [group] of [ranked], in their order; none without such a group. The other
 * groups are reached through the column of the groups.
 *
 * @property playlist that group where it is a playlist: its channels have the numbers they have there, and one that is gone keeps its line.
 */
@Immutable
internal class GuideLines(val ranked: RankedList, val group: Int?, private val channels: Map<Channel, EffectiveChannel>, val playlist: EffectivePlaylist? = null) {
    private val rows = group?.let { ranked.groups.getOrNull(it) }?.channels.orEmpty()

    val size: Int get() = rows.size

    /** Whether they would be the same ones, made again from these. */
    fun isOf(ranked: RankedList, group: Int?, channels: Map<Channel, EffectiveChannel>): Boolean = this.ranked === ranked && this.group == group && this.channels === channels

    /** The key of the group, null without one. */
    val groupKey: String? = group?.let { ranked.groups.getOrNull(it) }?.key

    fun channel(line: Int): Channel = rows[line]

    /** What the playlist has at [line], null in another group. */
    fun inPlaylist(line: Int): PlaylistChannel? = rows.getOrNull(line)?.let { playlist?.lineAt(line, it) }

    fun isMissing(line: Int): Boolean = inPlaylist(line)?.isMissing == true

    /** What the channel at [line] says of itself, with its number in this group; null for one that is gone. */
    fun details(line: Int): EffectiveChannel? = rows.getOrNull(line)?.let(channels::get)?.numberedAs(inPlaylist(line))

    /** The line of [channel], null where the group does not have it. */
    fun lineOf(channel: Channel): Int? = rows.indexOf(channel).takeIf { it >= 0 }

    /** The lines as the reducer takes them at [now], with what was [read] of their guide. Each is made when it is asked for. */
    fun rows(read: Map<Channel, ReadLine>, now: Instant): List<GuideRow> = Rows(read, now)

    private inner class Rows(private val read: Map<Channel, ReadLine>, private val now: Instant) : AbstractList<GuideRow>() {
        override val size: Int get() = rows.size

        override fun get(index: Int): GuideRow {
            val channel = channel(index)
            val from = channels[channel]?.let { replayFrom(it.hasReplay, it.replayDays, now) }
            val line = read[channel]
            return GuideRow(groupKey, line?.times.orEmpty(), from?.toEpochMilliseconds(), isRead = line != null || isMissing(index))
        }
    }
}

/** What the guide has for a channel around what the grid shows, by time. */
@Immutable
internal class ReadLine(val programmes: List<ListedProgramme>) {
    /**
     * [programmes], each up to the next one where they overlap: one alone is on at a time. Made once: the same objects from a window to the
     * next are not composed again.
     */
    private val apart = programmes.mapIndexed { index, programme ->
        val next = programmes.getOrNull(index + 1)?.start
        if (next != null && next < programme.stop) programme.copy(stop = next) else programme
    }

    val times: List<GuideProgramme> = apart.map { GuideProgramme(it.start.toEpochMilliseconds(), it.stop.toEpochMilliseconds()) }

    fun of(time: GuideProgramme): ListedProgramme? = apart.firstOrNull { it.start.toEpochMilliseconds() == time.start }

    /** Those on between [from] and [until]. */
    fun between(from: Instant, until: Instant): List<ListedProgramme> = apart.filter { it.start < until && it.stop > from }
}

/** What [programme] is at [now], on a channel of which [details] are known. */
internal fun kindOf(programme: ListedProgramme, details: EffectiveChannel?, now: Instant): ProgrammeKind = when {
    programme.start > now -> ProgrammeKind.TO_COME
    programme.stop > now -> ProgrammeKind.ON_AIR
    details != null && canReplay(programme.start, programme.stop, replayFrom(details.hasReplay, details.replayDays, now), now) -> ProgrammeKind.REPLAYABLE
    else -> ProgrammeKind.OVER
}
