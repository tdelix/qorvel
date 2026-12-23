package io.github.zimbrel.qorvel.core.search

import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.EffectiveList
import io.github.zimbrel.qorvel.core.text.searchable

/**
 * Finds the channels of [list] by the names it gives them, those the user corrected included, and no other: what the profile does not see is
 * not in it. The names are made ready once, whole: to be made off the main thread, and kept as long as the list is.
 */
class ChannelSearch(list: EffectiveList) {
    private val shown: Set<Channel> = list.groups.flatMapTo(LinkedHashSet()) { group -> group.channels.filter { it in list.channels } }
    private val channels: List<Channel> = shown.toList()

    /** A space before each word: where one begins is where a space and it are. */
    private val names: List<String> = channels.map { " " + list.channels.getValue(it).name.searchable() }

    /** Whether a group of the list shows [channel]: one that is only in the lists the user made is not to be found. */
    operator fun contains(channel: Channel): Boolean = channel in shown

    /** At most [count] channels, those whose name begins with the first word first, then in the order of the list; none of [without]. */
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
