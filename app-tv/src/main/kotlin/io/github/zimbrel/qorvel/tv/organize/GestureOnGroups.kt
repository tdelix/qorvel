package io.github.zimbrel.qorvel.tv.organize

import io.github.zimbrel.qorvel.core.overlay.Country
import io.github.zimbrel.qorvel.core.overlay.CountryTheme
import io.github.zimbrel.qorvel.core.overlay.Theme
import io.github.zimbrel.qorvel.tv.channels.ChannelGroup
import io.github.zimbrel.qorvel.tv.channels.MovedBlock
import io.github.zimbrel.qorvel.tv.channels.moving

/**
 * Whether the list loses [channel] from [group], or the group itself when [channel] is null. What the user put in a group of their own, or in a playlist,
 * stays there when its country or its theme is hidden.
 */
internal fun <C : Any> OrganizeGesture.Undoable<C>.removes(group: ChannelGroup<C>, channel: C?, placeOf: (C) -> CountryTheme): Boolean =
    when (this) {
        is OrganizeGesture.HideChannel -> channel == this.channel
        is OrganizeGesture.HideGroup -> group.key == this.group
        is OrganizeGesture.DeleteGroup -> group.key == this.group
        is OrganizeGesture.HideCountry -> !group.isOfUser() && channel != null && placeOf(channel).country == country
        is PlaylistGesture.Delete -> group.key == playlist
        is PlaylistGesture.Remove -> group.key == playlist && channel == this.channel
        is OrganizeGesture.HideTheme -> !group.isOfUser() && channel != null && placeOf(channel).theme == theme
        is OrganizeGesture.HideAll -> group.key in groups || (!group.isOfUser() && group.country?.encode() in groups) ||
            channel != null && (channel in channels || !group.isOfUser() && placeOf(channel).let { Country(it.country).encode() in groups || Theme(it.theme).encode() in groups })
        is OrganizeGesture.RemoveFavourites -> group.favourites && channel in channels
        is OrganizeGesture.RemoveFromRecent -> group.recent && channel in channels
        is OrganizeGesture.RemoveAllFromGroup -> group.key == this.group && channel in channels
        // What they add or move stays where it is.
        is OrganizeGesture.AddFavourites, is OrganizeGesture.AddAllToGroup, is OrganizeGesture.NewGroupOf,
        is OrganizeGesture.MoveChannels, is OrganizeGesture.MoveGroups, is PlaylistGesture.AddAll, is PlaylistGesture.MakeOf -> false
    }

private fun ChannelGroup<*>.isOfUser() = favourites || personal || playlist

/** The list [groups] of a ranking once this is made, [groups] itself when they are in that order already. */
internal fun <C : Any> OrganizeGesture.Move<C>.on(groups: List<ChannelGroup<C>>): List<ChannelGroup<C>> = when (this) {
    is OrganizeGesture.MoveGroup -> groups.map { it.key }.let { keys ->
        val moved = keys.moving(group, after, before)
        if (moved === keys) groups else groups.associateBy { it.key }.let { byKey -> moved.map(byKey::getValue) }
    }
    is OrganizeGesture.MoveChannel -> groups.indexOfFirst { it.key == group }.let { at ->
        val channels = groups.getOrNull(at)?.channels ?: return groups
        val moved = channels.moving(channel, after, before)
        if (moved === channels) groups else groups.toMutableList().also { it[at] = it[at].copy(channels = moved) }
    }
    is OrganizeGesture.MoveGroups -> {
        val byKey = groups.associateBy { it.key }
        val block = this.groups.mapNotNull(byKey::get)
        val others = groups.filter { it !in block }
        val to = after?.let { key -> others.indexOfFirst { it.key == key } + 1 }?.takeIf { it > 0 }
            ?: before?.let { key -> others.indexOfFirst { it.key == key } }?.takeIf { it >= 0 }
        if (block.isEmpty() || to == null) groups else others.subList(0, to) + block + others.subList(to, others.size)
    }
    is OrganizeGesture.MoveChannels -> groups.indexOfFirst { it.key == group }.let { at ->
        val moved = groups.getOrNull(at)?.channels?.let { MovedBlock.of(it, channels, after, before) } ?: return groups
        groups.toMutableList().also { it[at] = it[at].copy(channels = moved) }
    }
}
