package io.github.zimbrel.qorvel.ui.live

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.zimbrel.qorvel.core.model.ListGrouping
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.OrderContainer
import io.github.zimbrel.qorvel.core.overlay.PersonalGroup
import io.github.zimbrel.qorvel.ui.LiveGroup
import io.github.zimbrel.qorvel.ui.around

/**
 * The group the next and the previous channels are found in: the one the channel was launched from, in the list or in the guide, whatever
 * group is looked at since. The last launch decides, and a zap stays in its group. Held as long as the app is, and kept nowhere.
 */
class ZapRing {
    /** The grouping of the guide the channel was launched from; null when the list decides, in the ranking it shows. */
    var guideGrouping: ListGrouping? by mutableStateOf(null)
        private set

    /** Goes up at each launch, that of the same channel from another group included. */
    var launches by mutableIntStateOf(0)
        private set

    /** The group of the last launch, until the channels are looked for in it. */
    private var asked: String? = null

    /** The group the channel that plays was last seen in, and its row there. */
    private var seen: Pair<String, Int>? = null

    /** The key of the group gone round, null before the first one. */
    val group: String? get() = asked ?: seen?.first

    /** A channel is launched from [group] of the guide, whose groups are those of [grouping]. */
    fun launchedInGuide(grouping: ListGrouping, group: String) {
        seen = null
        asked = group
        guideGrouping = grouping
        launches++
    }

    /** A channel is launched from the list, or by a screen that has no groups of its own; [open] is the group open in the list, if any. */
    fun launchedInList(open: String?) {
        if (guideGrouping != null) seen = null
        asked = open
        guideGrouping = null
        launches++
    }

    /** Another profile watches: the group the one before launched from is not its own. */
    fun forget() {
        asked = null
        seen = null
        guideGrouping = null
    }

    /**
     * The channels gone round from [current], in the order of [groups]: those of the group of the launch if it has the channel, else of the
     * one it was in, else, as on the TV, of the first that is neither the favourites nor a group of the viewer. Gone from its group, the
     * channel keeps its row between those left; its group gone too, the first group is gone round.
     */
    fun of(groups: List<LiveGroup>, current: Channel): List<Channel> {
        val having = groups.filter { group -> group.channels.any { it.has(current) } }
        val own = having.firstOrNull { it.key == asked } ?: having.firstOrNull { it.key == seen?.first }
            ?: having.firstOrNull { !it.isTheViewers() } ?: having.firstOrNull { it.key != RECENT }
        asked = null
        if (own != null) return own.around(current).also { seen = own.key to it.indexOf(current) }
        val left = groups.firstOrNull { it.key == seen?.first && it.channels.isNotEmpty() }
        val row = seen?.second
        if (left == null || row == null) return groups.firstOrNull { it.key != RECENT && it.channels.isNotEmpty() }?.channels.orEmpty().map { it.channel }
        return left.channels.map { it.channel }.toMutableList().apply { add(row.coerceAtMost(size), current) }
    }

    private fun LiveGroup.isTheViewers(): Boolean =
        key == RECENT || key == OrderContainer.Favourites.encode() || OrderContainer.decode(key) is PersonalGroup

    private companion object {
        val RECENT = OrderContainer.Recent.encode()
    }
}
