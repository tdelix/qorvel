package io.github.zimbrel.qorvel.core.search

import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.EffectiveList
import io.github.zimbrel.qorvel.core.text.searchable

/**
 * Finds the channels of [list] by the names it gives them, those the user corrected included, and no other: what the profile does not see is
 * not in it. The names are made ready once, whole: to be made off the main thread, and kept as long as the list is.
 */
class ChannelSearch(list: EffectiveList) {
    private val channels: List<Channel> = list.groups.flatMapTo(LinkedHashSet()) { it.channels }.filter { it in list.channels }

    /** A space before each word: where one begins is where a space and it are. */
    private val names: List<String> = channels.map { " " + list.channels.getValue(it).name.searchable() }

    /** At most [count] channels, those whose name begins with the first word first, then in the order of the list. */
    fun find(query: SearchQuery, count: Int): List<Channel> {
        val beginnings = query.words.map { " $it" }
        val first = ArrayList<Channel>()
        val others = ArrayList<Channel>()
        for (index in names.indices) {
            if (first.size == count) break
            val name = names[index]
            if (beginnings.any { it !in name }) continue
            if (name.startsWith(beginnings.first())) first += channels[index] else if (others.size < count) others += channels[index]
        }
        return (first + others).take(count)
    }
}
