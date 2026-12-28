package io.github.zimbrel.qorvel.tv.channels

import androidx.compose.runtime.Immutable

/** A line of the column of the channels, in the group at [group] of its ranking. */
@Immutable
sealed interface ChannelLine {
    val group: Int

    data class Row(override val group: Int, val channel: Int) : ChannelLine

    /** Stands for the channels of a group that has none. */
    data class Empty(override val group: Int) : ChannelLine
}

/**
 * The column of the channels: those of the group at [group] alone, or the line that says it has none. Its name, and its country where
 * there are two levels, are said above it. A line is made when it is asked for: a group may hold tens of thousands.
 */
@Immutable
class ChannelLines(private val list: RankedList, val group: Int) {
    private val channels = list.groups[group].channels

    val size: Int = channels.size.coerceAtLeast(1)

    operator fun get(index: Int): ChannelLine = if (channels.isEmpty()) ChannelLine.Empty(group) else ChannelLine.Row(group, index)

    /** The line of the selected channel, or the one that says its group is empty. */
    fun indexOf(position: ChannelListPosition): Int = position.channel ?: 0

    /** What stays the same for a line that moves. */
    fun key(index: Int): String = when (val line = get(index)) {
        is ChannelLine.Row -> "r ${list.groups[group].key} ${channels[line.channel].encode()}"
        is ChannelLine.Empty -> "e ${list.groups[group].key}"
    }

    /**
     * The first of the [shown] lines of the column for the line [selected] to be among them, with [LINES_ABOVE] before it where it can.
     * The column stays full at the end of the group.
     */
    fun windowStart(selected: Int, shown: Int): Int =
        minOf(selected - LINES_ABOVE, size - shown).coerceAtLeast(selected - shown + 1).coerceAtLeast(0)

    override fun equals(other: Any?) = other is ChannelLines && other.list === list && other.group == group

    override fun hashCode() = 31 * System.identityHashCode(list) + group

    private companion object {
        /** Enough to see where a move up leads. */
        const val LINES_ABOVE = 2
    }
}
