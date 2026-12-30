package io.github.zimbrel.qorvel.ui.groups

import androidx.compose.runtime.Immutable
import io.github.zimbrel.qorvel.core.model.GroupMode
import io.github.zimbrel.qorvel.core.model.ListGrouping
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.EffectiveChannel
import io.github.zimbrel.qorvel.core.overlay.EffectiveList
import io.github.zimbrel.qorvel.tv.groups.GroupsContent
import io.github.zimbrel.qorvel.tv.groups.groupsContent

/** The list of a profile in every way the pages of the groups look at it. */
@Immutable
class GroupLists(val channels: Map<Channel, EffectiveChannel>, private val modes: Map<GroupMode, GroupsContent>) {
    operator fun get(mode: GroupMode): GroupsContent = modes.getValue(mode)

    companion object {
        /** To be called off the main thread. */
        fun of(lists: Map<ListGrouping, EffectiveList>): GroupLists {
            val channels = lists.getValue(ListGrouping.PROVIDER).channels
            return GroupLists(channels, GroupMode.entries.associateWith { mode -> groupsContent(channels, mode) { lists.getValue(it).groups } })
        }
    }
}
