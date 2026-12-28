package io.github.zimbrel.qorvel.tv.groups

import io.github.zimbrel.qorvel.core.model.ChannelRanking
import io.github.zimbrel.qorvel.core.model.GroupMode
import io.github.zimbrel.qorvel.core.model.ListGrouping
import io.github.zimbrel.qorvel.core.model.grouping
import io.github.zimbrel.qorvel.tv.channels.ChannelLists

/** To be called off the main thread. */
internal fun groupsContent(lists: ChannelLists, mode: GroupMode): GroupsContent = groupsContent(lists.channels, mode) { grouping ->
    if (grouping == ListGrouping.PROVIDER) lists.delivered else lists.of(ChannelRanking.entries.first { it.grouping == grouping }).effective
}
