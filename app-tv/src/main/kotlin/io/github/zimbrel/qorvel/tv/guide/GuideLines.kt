package io.github.zimbrel.qorvel.tv.guide

import androidx.compose.runtime.Immutable
import io.github.zimbrel.qorvel.core.catchup.canReplay
import io.github.zimbrel.qorvel.core.catchup.replayFrom
import io.github.zimbrel.qorvel.core.db.ListedProgramme
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.EffectiveChannel
import io.github.zimbrel.qorvel.tv.channels.ProgrammeKind
import io.github.zimbrel.qorvel.tv.channels.RankedList
import kotlin.time.Instant

/**
 * The lines of the grid: the channels of the group at [group] of [ranked], in their order; none without such a group. The other
 * groups are reached through the column of the groups.
 */
@Immutable
internal class GuideLines(val ranked: RankedList, val group: Int?, val channels: Map<Channel, EffectiveChannel>) {
    private val rows = group?.let { ranked.groups.getOrNull(it) }?.channels.orEmpty()

    val size: Int get() = rows.size

    /** The key of the group, null without one. */
    val groupKey: String? = group?.let { ranked.groups.getOrNull(it) }?.key

    fun channel(line: Int): Channel = rows[line]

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
            return GuideRow(groupKey, line?.times.orEmpty(), from?.toEpochMilliseconds(), isRead = line != null)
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
