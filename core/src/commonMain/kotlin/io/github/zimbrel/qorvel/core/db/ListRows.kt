package io.github.zimbrel.qorvel.core.db

import io.github.zimbrel.qorvel.core.model.ListGrouping
import io.github.zimbrel.qorvel.core.overlay.ArrangedChannel
import io.github.zimbrel.qorvel.core.overlay.ArrangedGroup
import io.github.zimbrel.qorvel.core.overlay.ArrangedList
import io.github.zimbrel.qorvel.core.overlay.Channel

/** The rows of one list, by what tells them: those of the tables `effective_group`, `effective_channel`, `effective_member` and `effective_variant`. */
internal class ListRows {
    private val groups = HashMap<GroupKey, SelectGroupRows>()
    private val channels = HashMap<Channel, SelectChannelRows>()
    private val members = HashMap<Long, List<Channel>>()
    private val lines = HashMap<Channel, List<String>>()
    private var nextId = 0L

    private data class GroupKey(val grouping: ListGrouping?, val key: String)

    /** What to delete, then to insert, for the rows to be those of another list. */
    class Changes {
        val groupsOut = ArrayList<SelectGroupRows>()
        val groupsIn = ArrayList<SelectGroupRows>()
        val channelsOut = ArrayList<SelectChannelRows>()
        val channelsIn = ArrayList<SelectChannelRows>()

        /** By group, the channels it had, then those it has; null for none. */
        val members = HashMap<Long, Pair<List<Channel>?, List<Channel>?>>()

        /** By channel, the qualities its line had, then those it has; null for none. */
        val lines = HashMap<Channel, Pair<List<String>?, List<String>?>>()

        /** The rows written, deleted or inserted. */
        val count: Int
            get() = groupsOut.size + groupsIn.size + channelsOut.size + channelsIn.size +
                (members.values + lines.values).sumOf { (was, now) -> was.orEmpty().size + now.orEmpty().size }

        /** The channels that may no longer read as they did. */
        val touched: Set<Channel>
            get() = lines.keys.toHashSet().also { touched -> (channelsOut + channelsIn).forEach { touched += it.channel() } }
    }

    /** What makes these rows those of [list], looking only at what it says changed; [isWhole] when they are not those of the last time it was arranged. */
    fun changesTo(list: ArrangedList, isWhole: Boolean): Changes = Changes().apply {
        val changed = list.changed.takeUnless { isWhole }
        val ids = groupsTo(list)
        val ranks = ranksTo(list, ids, changed == null)
        val touched: Collection<ArrangedChannel> = if (changed == null) list.channels else LinkedHashSet(changed).also { all -> ranks.forEach { all += it.keys } }
        touched.forEach { channel ->
            val was = channels[channel.channel]
            val now = if (channel.isShown) channel.row(was, ids, ranks) else null
            if (was != now) {
                was?.let(channelsOut::add)
                now?.let(channelsIn::add)
            }
            compareLine(channel.channel, if (channel.isShown) channel.qualities.map { it.key } else emptyList())
        }
        if (changed == null) {
            val shown = list.channels.mapTo(HashSet()) { it.channel }
            channels.forEach { (channel, row) -> if (channel !in shown) channelsOut += row }
            this@ListRows.lines.keys.forEach { if (it !in shown) compareLine(it, emptyList()) }
        }
    }

    /** Fills the groups and their members; gives the number of each group, that it had if it was there. */
    private fun Changes.groupsTo(list: ArrangedList): Map<GroupKey, Long> {
        val gone = HashMap(groups)
        val keys = list.groups.map { GroupKey(it.grouping, it.container.encode()) }
        val positions = SpacedRanks.of(LongArray(keys.size) { groups[keys[it]]?.position ?: SpacedRanks.NONE })
        val ids = HashMap<GroupKey, Long>()
        list.groups.forEachIndexed { index, group ->
            val key = keys[index]
            val was = gone.remove(key)
            val now = SelectGroupRows(was?.id ?: nextId++, group.grouping, positions[index], key.key, group.defaultPlace)
            ids[key] = now.id
            if (was != now) {
                was?.let(groupsOut::add)
                groupsIn += now
            }
            if (group.grouping == null) compareMembers(now.id, group.channels.map { it.channel })
        }
        gone.values.forEach {
            groupsOut += it
            compareMembers(it.id, emptyList())
        }
        return ids
    }

    private fun Changes.compareMembers(group: Long, now: List<Channel>) {
        val was = this@ListRows.members[group].orEmpty()
        if (was != now) members[group] = was.ifEmpty { null } to now.ifEmpty { null }
    }

    private fun Changes.compareLine(channel: Channel, now: List<String>) {
        val was = this@ListRows.lines[channel].orEmpty()
        if (was != now) lines[channel] = was.ifEmpty { null } to now.ifEmpty { null }
    }

    /** By [ListGrouping], the ranks of the channels that no longer have the one they had there. */
    private fun ranksTo(list: ArrangedList, ids: Map<GroupKey, Long>, isWhole: Boolean): List<Map<ArrangedChannel, Long>> {
        val ranks = ListGrouping.entries.map { HashMap<ArrangedChannel, Long>() }
        list.groups.forEach { group ->
            val grouping = group.grouping ?: return@forEach
            if (!isWhole && !group.isChanged) return@forEach
            val id = ids.getValue(group.key())
            val former = LongArray(group.channels.size) { index ->
                channels[group.channels[index].channel]?.takeIf { it.group(grouping) == id }?.rank(grouping) ?: SpacedRanks.NONE
            }
            val now = SpacedRanks.of(former)
            now.forEachIndexed { index, rank -> if (rank != former[index]) ranks[grouping.ordinal][group.channels[index]] = rank }
        }
        return ranks
    }

    private fun ArrangedGroup.key() = GroupKey(grouping, container.encode())

    private fun ArrangedChannel.row(was: SelectChannelRows?, ids: Map<GroupKey, Long>, ranks: List<Map<ArrangedChannel, Long>>): SelectChannelRows {
        // One that only the groups of the user show tells its country and its theme.
        fun id(grouping: ListGrouping) = (if (isOutOfGroups) place.both else containerIn(grouping)).let { ids.getValue(GroupKey(it.grouping, it.key)) }
        fun rank(grouping: ListGrouping) = if (isOutOfGroups) SpacedRanks.NONE else ranks[grouping.ordinal][this] ?: checkNotNull(was).rank(grouping)
        return SelectChannelRows(
            channel.sourceId, channel.key,
            id(ListGrouping.PROVIDER), rank(ListGrouping.PROVIDER), id(ListGrouping.COUNTRY), rank(ListGrouping.COUNTRY),
            id(ListGrouping.THEME), rank(ListGrouping.THEME), id(ListGrouping.COUNTRY_THEME), rank(ListGrouping.COUNTRY_THEME),
        )
    }

    fun apply(changes: Changes) {
        changes.groupsOut.forEach { groups.remove(it.groupKey()) }
        changes.groupsIn.forEach(::add)
        changes.channelsOut.forEach { channels.remove(it.channel()) }
        changes.channelsIn.forEach(::add)
        changes.members.forEach { (group, change) -> members.putOrRemove(group, change.second) }
        changes.lines.forEach { (channel, change) -> lines.putOrRemove(channel, change.second) }
    }

    private fun <K, V> MutableMap<K, V>.putOrRemove(key: K, value: V?) {
        if (value == null) remove(key) else put(key, value)
    }

    private fun add(row: SelectGroupRows) {
        groups[row.groupKey()] = row
        nextId = maxOf(nextId, row.id + 1)
    }

    private fun add(row: SelectChannelRows) {
        channels[row.channel()] = row
    }

    private fun SelectGroupRows.groupKey() = GroupKey(grouping, key)

    /** The rows as a change that inserts them all, the channels in the order of [list], whose rows they are. */
    fun all(list: ArrangedList): Changes = Changes().also { all ->
        all.groupsIn += groups.values
        list.channels.forEach { channel -> channels[channel.channel]?.let(all.channelsIn::add) }
        members.forEach { (group, its) -> all.members[group] = null to its }
        lines.forEach { (channel, its) -> all.lines[channel] = null to its }
    }

    companion object {
        /** The rows of list [listId]. */
        fun of(lists: EffectiveListQueries, listId: Long): ListRows = ListRows().apply {
            // The same few sources come back on every row.
            val sources = HashMap<String, String>()
            fun channel(source: String, key: String) = Channel(sources.getOrPut(source) { source }, key)
            lists.selectGroupRows(listId).executeAsList().forEach(::add)
            lists.selectChannelRows(listId).executeAsList().forEach(::add)
            lists.selectMemberRows(listId).executeAsList().groupByTo(HashMap(), { it.group_id }, { channel(it.source_id, it.channel_key) }).let(members::putAll)
            lists.selectVariantRows(listId).executeAsList().groupByTo(HashMap(), { channel(it.source_id, it.channel_key) }, { it.member_key }).let(lines::putAll)
        }
    }
}

internal fun SelectChannelRows.channel() = Channel(source_id, channel_key)

private fun SelectChannelRows.group(grouping: ListGrouping): Long = when (grouping) {
    ListGrouping.PROVIDER -> provider_group
    ListGrouping.COUNTRY -> country_group
    ListGrouping.THEME -> theme_group
    ListGrouping.COUNTRY_THEME -> country_theme_group
}

private fun SelectChannelRows.rank(grouping: ListGrouping): Long = when (grouping) {
    ListGrouping.PROVIDER -> provider_position
    ListGrouping.COUNTRY -> country_position
    ListGrouping.THEME -> theme_position
    ListGrouping.COUNTRY_THEME -> country_theme_position
}
