package io.github.zimbrel.qorvel.tv.organize

import io.github.zimbrel.qorvel.core.device.EngineChoice
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.Country
import io.github.zimbrel.qorvel.core.overlay.CountryTheme
import io.github.zimbrel.qorvel.core.overlay.GroupCorrection
import io.github.zimbrel.qorvel.core.overlay.GuideChannel
import io.github.zimbrel.qorvel.core.overlay.ListItem
import io.github.zimbrel.qorvel.core.overlay.OrderContainer
import io.github.zimbrel.qorvel.core.overlay.ProviderGroup
import io.github.zimbrel.qorvel.core.overlay.ProviderItem
import io.github.zimbrel.qorvel.core.overlay.Theme
import io.github.zimbrel.qorvel.tv.channels.ChannelGroup
import io.github.zimbrel.qorvel.tv.channels.MovedBlock
import io.github.zimbrel.qorvel.tv.channels.moving

/** What the user asks to change. A group is known by its key; the screen writes it, or asks for what is missing first ([Asking]). */
sealed interface OrganizeGesture<out C : Any> {
    /** A gesture that hides or deletes: Back takes it back. */
    sealed interface Undoable<out C : Any> : OrganizeGesture<C>

    /** A gesture that changes an order. */
    sealed interface Move<out C : Any> : OrganizeGesture<C>

    /**
     * A gesture on what is ticked, each item present in the list when it was asked for: Back takes all of it back at once, and
     * gives what was ticked back.
     */
    sealed interface Batch<out C : Any> : Undoable<C>

    /** A gesture that lacks a text, as a name: the screen asks for it, and writes [Given]. */
    sealed interface Asking<out C : Any> : OrganizeGesture<C>

    data class AddFavourite<C : Any>(val channel: C) : OrganizeGesture<C>
    data class RemoveFavourite<C : Any>(val channel: C) : OrganizeGesture<C>
    data class AddToGroup<C : Any>(val group: String, val channel: C) : OrganizeGesture<C>
    data class RemoveFromGroup<C : Any>(val group: String, val channel: C) : OrganizeGesture<C>

    /** A personal group with [channel] in it, or empty; see [onGroupMade] for an empty one. */
    data class NewGroup<C : Any>(val channel: C?) : Asking<C>
    data class RenameChannel<C : Any>(val channel: C) : Asking<C>
    data class ChangeLogo<C : Any>(val channel: C) : Asking<C>

    /** A personal group, or one of a provider. */
    data class RenameGroup(val group: String) : Asking<Nothing>

    /** [channel] goes between [after] and [before] in [group]; null at its ends. */
    data class MoveChannel<C : Any>(val group: String, val channel: C, val after: C?, val before: C?) : Move<C>

    /** [group] goes between [after] and [before], groups of its kind; null at the ends of these. */
    data class MoveGroup(val group: String, val after: String?, val before: String?) : Move<Nothing>

    data class HideChannel<C : Any>(val channel: C) : Undoable<C>
    data class HideGroup(val group: String) : Undoable<Nothing>

    /** A null [country] hides the channels without one; likewise for a theme. */
    data class HideCountry(val country: String?) : Undoable<Nothing>
    data class HideTheme(val theme: String?) : Undoable<Nothing>
    data class DeleteGroup(val group: String) : Undoable<Nothing>

    /** Hides [channels] and the groups with those [groups] keys: of the ranking, or of countries folded ([Country] keys). */
    data class HideAll<C : Any>(val channels: Set<C>, val groups: Set<String>) : Batch<C>

    /** [channels], in the order they show, come at the end of the favourites; those that are already stay. */
    data class AddFavourites<C : Any>(val channels: List<C>) : Batch<C>
    data class RemoveFavourites<C : Any>(val channels: Set<C>) : Batch<C>

    /** Out of the group of the channels watched last, each until it is watched again: a setting of the device, and no change of the list. */
    data class RemoveFromRecent<C : Any>(val channels: Set<C>) : Batch<C>

    /** Into the personal group [group]; those already in it stay as they are. */
    data class AddAllToGroup<C : Any>(val group: String, val channels: Set<C>) : Batch<C>

    /** A personal group with all of [channels], once named. */
    data class NewGroupOf<C : Any>(val channels: Set<C>) : Asking<C>, Batch<C>
    data class RemoveAllFromGroup<C : Any>(val group: String, val channels: Set<C>) : Batch<C>

    /** [channels], in their order, go together between [after] and [before] in [group]; null at its ends. */
    data class MoveChannels<C : Any>(val group: String, val channels: List<C>, val after: C?, val before: C?) : Move<C>, Batch<C>

    /** [groups], in their order, go together between [after] and [before], groups of their kind; null at the ends of these. */
    data class MoveGroups(val groups: List<String>, val after: String?, val before: String?) : Move<Nothing>, Batch<Nothing>

    /** Gives [channel] a line of its own, out of that of its other qualities, or puts it back there. */
    data class SetAlone<C : Any>(val channel: C, val isAlone: Boolean) : OrganizeGesture<C>

    /** [engine] reads the line of [channels], its qualities, on this device: a setting of it, and no change of the list. */
    data class ChooseEngine<C : Any>(val channels: List<C>, val engine: EngineChoice) : OrganizeGesture<C>

    /** [channel] shows the programmes of [guide], a channel of a guide of its source; null for the one that is found for it. */
    data class ChooseGuide<C : Any>(val channel: C, val guide: GuideChannel?) : OrganizeGesture<C>

    /** [channel] goes to the country, or to the theme, of [place]: what was found for it when that has none. */
    data class PlaceChannel<C : Any>(val channel: C, val place: GroupCorrection) : OrganizeGesture<C>

    /** The same for the channels that a provider delivers in [group], but those placed one by one. */
    data class PlaceGroup(val group: ProviderGroup, val place: GroupCorrection) : OrganizeGesture<Nothing>

    /** [gone], which its provider renamed [new], is [new] from then on, in every profile. */
    data class TakeRenamed(val gone: ProviderItem, val new: ProviderItem) : OrganizeGesture<Nothing>

    /** [gone] is not [new], and that is not to be proposed again. */
    data class RefuseRenamed(val gone: ProviderItem, val new: ProviderItem) : OrganizeGesture<Nothing>
    data class Show(val item: ListItem) : OrganizeGesture<Nothing>

    /** [Show] for all of [items], at once. */
    data class ShowAll(val items: Set<ListItem>) : OrganizeGesture<Nothing>
    data class Undo<C : Any>(val gesture: Undoable<C>) : OrganizeGesture<C>
}

/** [gesture] with the [text] it lacked; null for what the provider gives, where there is something to go back to. */
data class Given<C : Any>(val gesture: OrganizeGesture.Asking<C>, val text: String?) : OrganizeGesture<C> {
    // The address of a logo may hold credentials.
    override fun toString() = "Given($gesture)"
}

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

/** What this hides. A country, or a theme, is the same item from its group in the ranking by it and from one of its channels. */
internal fun OrganizeGesture.Undoable<Channel>.hidden(): ListItem = when (this) {
    is OrganizeGesture.HideChannel -> channel
    is OrganizeGesture.HideGroup -> OrderContainer.decode(group) as ListItem
    is OrganizeGesture.HideCountry -> Country(country)
    is OrganizeGesture.HideTheme -> Theme(theme)
    is OrganizeGesture.DeleteGroup, is PlaylistGesture<*> -> error("Not hidden")
    is OrganizeGesture.Batch -> error("Taken back as a whole")
}
