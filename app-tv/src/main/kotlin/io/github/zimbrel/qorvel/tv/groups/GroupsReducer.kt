package io.github.zimbrel.qorvel.tv.groups

import io.github.zimbrel.qorvel.core.model.GroupMode

/** Keys the groups react to; the screen translates the resolved remote actions into them. */
enum class GroupsKey { UP, DOWN, LEFT, RIGHT, OK, BACK }

/** The part of the screen the keys act on: the selector of the mode tops the column of the groups. */
enum class GroupsFocus { MODE, GROUPS, ENTRIES }

/**
 * A group and what it holds, in the order shown: channels as delivered by the provider, themes of a country, or
 * countries of a theme. [key] is unique within a mode, an entry within its group.
 */
data class GroupsRow<E : Any>(val key: String, val entries: List<E>)

/**
 * Where the screen stands. Group and entry are known by themselves, not by an index: the groups change while the screen
 * is open (refresh, classification, corrections). Read it through [positionIn].
 */
data class GroupsState<E : Any>(
    val mode: GroupMode,
    val focus: GroupsFocus,
    /** Null for the first group, whichever it is. */
    val group: String? = null,
    /** Index of [group] as of the last key; used only when it is gone. */
    val row: Int = 0,
    /** Null out of the column of the entries. */
    val entry: E? = null,
    /** Index of [entry] as of the last key; used only when it is gone. */
    val entryRow: Int = 0,
)

/** What is selected: indexes of the group and of its entry, null where there is none, and the column that has the cursor. */
data class GroupsPosition(val focus: GroupsFocus, val group: Int?, val entry: Int?)

/** The state after a key; [closes] when that key leaves the screen. */
data class GroupsStep<E : Any>(val state: GroupsState<E>, val closes: Boolean = false)

fun <E : Any> openGroups(mode: GroupMode): GroupsState<E> = GroupsState(mode, GroupsFocus.GROUPS)

/** The navigation of the groups; [groups] are those of the state's mode, empty while they are not read yet. */
fun <E : Any> stepGroups(groups: List<GroupsRow<E>>, state: GroupsState<E>, key: GroupsKey): GroupsStep<E> {
    val position = state.positionIn(groups)
    val current = state.at(groups, position)
    return when (position.focus) {
        GroupsFocus.MODE -> current.onMode(groups, key)
        GroupsFocus.GROUPS -> current.onGroups(groups, position.group, key)
        GroupsFocus.ENTRIES -> GroupsStep(current.onEntries(groups, position, key))
    }
}

/**
 * The selection, found again in groups that may have changed. Once its group is gone or empty, an entry gives the cursor
 * back to the column of the groups: the next key would otherwise act in a group the viewer did not open.
 */
fun <E : Any> GroupsState<E>.positionIn(groups: List<GroupsRow<E>>): GroupsPosition {
    val at = if (group == null) 0 else groups.indexOfFirst { it.key == group }
    if (at !in groups.indices) {
        val neighbour = row.coerceAtMost(groups.lastIndex).takeIf { it >= 0 }
        return GroupsPosition(if (focus == GroupsFocus.MODE) focus else GroupsFocus.GROUPS, neighbour, null)
    }
    if (focus != GroupsFocus.ENTRIES) return GroupsPosition(focus, at, null)
    val entries = groups[at].entries
    if (entries.isEmpty()) return GroupsPosition(GroupsFocus.GROUPS, at, null)
    return GroupsPosition(focus, at, entries.indexOf(entry).takeIf { it >= 0 } ?: entryRow.coerceAtMost(entries.lastIndex))
}

private fun <E : Any> GroupsState<E>.onMode(groups: List<GroupsRow<E>>, key: GroupsKey): GroupsStep<E> = when (key) {
    GroupsKey.LEFT -> GroupsStep(toMode(-1))
    GroupsKey.RIGHT -> GroupsStep(toMode(1))
    GroupsKey.DOWN, GroupsKey.OK -> GroupsStep(if (groups.isEmpty()) this else toGroup(groups, 0))
    GroupsKey.UP -> GroupsStep(this)
    GroupsKey.BACK -> GroupsStep(this, closes = true)
}

private fun <E : Any> GroupsState<E>.onGroups(groups: List<GroupsRow<E>>, at: Int?, key: GroupsKey): GroupsStep<E> = when (key) {
    GroupsKey.UP -> GroupsStep(if (at == null || at == 0) GroupsState(mode, GroupsFocus.MODE) else toGroup(groups, at - 1))
    GroupsKey.DOWN -> GroupsStep(if (at == null) this else toGroup(groups, at + 1))
    GroupsKey.RIGHT, GroupsKey.OK ->
        GroupsStep(if (at == null || groups[at].entries.isEmpty()) this else toEntry(groups, at, 0))
    GroupsKey.LEFT -> GroupsStep(this)
    GroupsKey.BACK -> GroupsStep(this, closes = true)
}

private fun <E : Any> GroupsState<E>.onEntries(groups: List<GroupsRow<E>>, position: GroupsPosition, key: GroupsKey): GroupsState<E> {
    val group = position.group ?: return this
    val entry = position.entry ?: return this
    return when (key) {
        GroupsKey.UP -> toEntry(groups, group, entry - 1)
        GroupsKey.DOWN -> toEntry(groups, group, entry + 1)
        GroupsKey.LEFT, GroupsKey.BACK -> toGroup(groups, group)
        GroupsKey.RIGHT, GroupsKey.OK -> this
    }
}

/** The state on [position]: what it fell back on becomes the selection. */
private fun <E : Any> GroupsState<E>.at(groups: List<GroupsRow<E>>, position: GroupsPosition): GroupsState<E> = when {
    position.group == null || position.focus == GroupsFocus.MODE -> GroupsState(mode, position.focus)
    position.entry == null -> toGroup(groups, position.group)
    else -> toEntry(groups, position.group, position.entry)
}

private fun <E : Any> GroupsState<E>.toMode(offset: Int): GroupsState<E> =
    GroupsState(GroupMode.entries[(mode.ordinal + offset).coerceIn(GroupMode.entries.indices)], GroupsFocus.MODE)

private fun <E : Any> GroupsState<E>.toGroup(groups: List<GroupsRow<E>>, target: Int): GroupsState<E> {
    val row = target.coerceIn(groups.indices)
    return GroupsState(mode, GroupsFocus.GROUPS, groups[row].key, row)
}

private fun <E : Any> GroupsState<E>.toEntry(groups: List<GroupsRow<E>>, group: Int, target: Int): GroupsState<E> {
    val entries = groups[group].entries
    val row = target.coerceIn(entries.indices)
    return GroupsState(mode, GroupsFocus.ENTRIES, groups[group].key, group, entries[row], row)
}
