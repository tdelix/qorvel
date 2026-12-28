package io.github.zimbrel.qorvel.core.search

import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.EffectiveList
import io.github.zimbrel.qorvel.core.text.searchable

/**
 * Finds the channels of [list] by the names it gives them, those the user corrected included, and no other: what the profile does not see is
 * not in it. The names are made ready once, whole: to be made off the main thread, and kept as long as the list is.
 */
class ChannelSearch(list: EffectiveList) {
    private val shown: Set<Channel> = LinkedHashSet<Channel>().apply {
        list.groups.forEach { group -> group.channels.filterTo(this) { it in list.channels } }
        // Those of a hidden group that the user put there; what is gone cannot be watched.
        list.playlists.forEach { playlist -> playlist.channels.forEach { if (!it.isMissing && it.channel in list.channels) add(it.channel) } }
    }
    private val channels: List<Channel> = shown.toList()

    /** A space before each word: where one begins is where a space and it are. */
    private val names: List<String> = channels.map { " " + list.channels.getValue(it).name.searchable() }

    /** Whether a group or a playlist of the list shows [channel]. */
    operator fun contains(channel: Channel): Boolean = channel in shown

    /** At most [count] channels, those whose name begins with the first word first, then in the order of the list, the playlists after the groups; none of [without]. */
    fun find(query: SearchQuery, count: Int, without: Set<Channel> = emptySet()): List<Channel> {
        val beginnings = query.words.map { " $it" }
        val first = ArrayList<Channel>()
        val others = ArrayList<Channel>()
        for (index in names.indices) {
            if (first.size == count) break
            val name = names[index]
            if (beginnings.any { it !in name } || channels[index] in without) continue
            if (name.startsWith(beginnings.first())) first += channels[index] else if (others.size < count) others += channels[index]
        }
        return (first + others).take(count)
    }
}
