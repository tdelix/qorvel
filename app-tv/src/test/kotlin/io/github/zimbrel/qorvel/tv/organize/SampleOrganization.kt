package io.github.zimbrel.qorvel.tv.organize

import io.github.zimbrel.qorvel.core.model.ChannelRanking
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.Country
import io.github.zimbrel.qorvel.core.overlay.ListItem
import io.github.zimbrel.qorvel.core.overlay.ProviderGroup
import io.github.zimbrel.qorvel.core.overlay.Theme
import io.github.zimbrel.qorvel.tv.channels.ChannelGroup
import io.github.zimbrel.qorvel.tv.channels.MovedBlock
import io.github.zimbrel.qorvel.tv.channels.SampleChannels

/** What a user made of [SampleChannels], each gesture carried out at once, as the app does by writing it. */
data class SampleOrganization(
    private val favourites: List<Int> = SampleChannels.groups(ChannelRanking.COUNTRY).first().channels,
    private val personal: Map<String, List<Int>> = emptyMap(),
    private val made: Int = 0,
    private val hidden: List<ListItem> = emptyList(),
    private val channelOrders: Map<String, List<Int>> = emptyMap(),
    private val groupOrder: List<String> = emptyList(),
    private val previous: SampleOrganization? = null,
) {
    /** Channels, then groups, countries and themes, each in the order they were hidden. */
    fun hiddenItems(): List<ListItem> = KINDS.flatMap { kind -> hidden.filter { it::class == kind } }

    fun groups(ranking: ChannelRanking): List<ChannelGroup<Int>> {
        val detected = SampleChannels.groups(ranking).drop(1).filter { group(it.key) !in hidden }
            .sortedBy { group -> groupOrder.indexOf(group.key).let { if (it < 0) Int.MAX_VALUE else it } }
        val all = listOf(ChannelGroup("FAV", favourites, favourites = true)) +
            personal.map { (key, channels) -> ChannelGroup(key, channels, personal = true) } + detected
        return all.map { it.copy(channels = ordered(it.key, it.channels.filter { channel -> isVisible(channel, isPicked = it.favourites || it.personal) })) }
            .filter { it.personal || it.channels.isNotEmpty() }
    }

    fun after(gesture: OrganizeGesture<Int>, ranking: ChannelRanking): SampleOrganization = when (gesture) {
        is OrganizeGesture.AddFavourite -> copy(favourites = favourites + gesture.channel)
        is OrganizeGesture.RemoveFavourite -> copy(favourites = favourites - gesture.channel)
        is OrganizeGesture.AddToGroup -> copy(personal = personal + (gesture.group to personal.getValue(gesture.group) + gesture.channel))
        is OrganizeGesture.RemoveFromGroup -> copy(personal = personal + (gesture.group to personal.getValue(gesture.group) - gesture.channel))
        is OrganizeGesture.NewGroup -> copy(personal = personal + ("M${made + 1}" to listOfNotNull(gesture.channel)), made = made + 1)
        is OrganizeGesture.RenameChannel, is OrganizeGesture.ChangeLogo, is OrganizeGesture.RenameGroup, is OrganizeGesture.SetAlone, is OrganizeGesture.ChooseEngine -> this
        is OrganizeGesture.MoveChannel -> {
            val channels = groups(ranking).first { it.key == gesture.group }.channels
            copy(channelOrders = channelOrders + (gesture.group to channels.moved(gesture.channel, gesture.after, gesture.before)))
        }
        is OrganizeGesture.MoveGroup -> {
            val isPersonal = gesture.group in personal
            val alike = groups(ranking).filter { !it.favourites && it.personal == isPersonal }
            val country = alike.first { it.key == gesture.group }.country
            val themes = alike.filter { it.country == country }.map { it.key }
            val keys = alike.map { it.key }.moved(gesture.group, gesture.after, gesture.before, themes)
            if (isPersonal) copy(personal = keys.associateWith(personal::getValue)) else copy(groupOrder = keys)
        }
        is OrganizeGesture.HideChannel -> hide(Channel("s", "${gesture.channel}"))
        is OrganizeGesture.HideGroup -> hide(group(gesture.group))
        is OrganizeGesture.HideCountry -> hide(Country(gesture.country))
        is OrganizeGesture.HideTheme -> hide(Theme(gesture.theme))
        is OrganizeGesture.DeleteGroup -> copy(personal = personal - gesture.group, previous = this)
        is OrganizeGesture.Show -> copy(hidden = hidden - gesture.item)
        is OrganizeGesture.ShowAll -> copy(hidden = hidden - gesture.items)
        is OrganizeGesture.Undo -> checkNotNull(previous)
        is OrganizeGesture.HideAll -> copy(
            hidden = hidden + gesture.channels.map { Channel("s", "$it") } + gesture.groups.map { key -> ListItem.decode(key) as? Country ?: group(key) },
            previous = this,
        )
        is OrganizeGesture.AddFavourites -> copy(favourites = favourites + gesture.channels.filter { it !in favourites }, previous = this)
        is OrganizeGesture.RemoveFavourites -> copy(favourites = favourites - gesture.channels, previous = this)
        is OrganizeGesture.AddAllToGroup -> personal.getValue(gesture.group).let { members ->
            copy(personal = personal + (gesture.group to members + gesture.channels.filter { it !in members }), previous = this)
        }
        // Named at once, as the screen asks.
        is OrganizeGesture.NewGroupOf -> copy(personal = personal + ("M${made + 1}" to gesture.channels.toList()), made = made + 1, previous = this)
        is OrganizeGesture.RemoveAllFromGroup -> copy(personal = personal + (gesture.group to personal.getValue(gesture.group) - gesture.channels), previous = this)
        is OrganizeGesture.MoveChannels -> {
            val channels = groups(ranking).first { it.key == gesture.group }.channels
            copy(channelOrders = channelOrders + (gesture.group to MovedBlock.of(channels, gesture.channels, gesture.after, gesture.before).toList()), previous = this)
        }
        is OrganizeGesture.MoveGroups -> {
            val isPersonal = gesture.groups.first() in personal
            val all = groups(ranking).filter { !it.favourites && it.personal == isPersonal }.map { it.key }
            val keys = MovedBlock.of(all, gesture.groups, gesture.after, gesture.before).toList()
            if (isPersonal) copy(personal = keys.associateWith(personal::getValue), previous = this) else copy(groupOrder = keys, previous = this)
        }
        // A question alone.
        is SameGesture.Ask -> this
        is OrganizeGesture.ChooseGuide, is OrganizeGesture.PlaceChannel, is OrganizeGesture.PlaceGroup, is OrganizeGesture.TakeRenamed, is OrganizeGesture.RefuseRenamed,
        is OrganizeGesture.RemoveFromRecent, is SameGesture, is PlaylistGesture, is Given, is Unlocked, is FromList -> error("No key asks for it")
    }

    private fun hide(item: ListItem) = copy(hidden = hidden + item, previous = this)

    private fun group(key: String): ListItem = ProviderGroup("s", key)

    /** One that [isPicked], put there by the user, outlives what hides its country or its theme. */
    private fun isVisible(channel: Int, isPicked: Boolean): Boolean = SampleChannels.placeOf(channel).let { (country, theme) ->
        Channel("s", "$channel") !in hidden && (isPicked || listOf(Country(country), Theme(theme)).none { it in hidden })
    }

    private fun ordered(key: String, channels: List<Int>): List<Int> =
        channelOrders[key]?.let { order -> channels.sortedBy(order::indexOf) } ?: channels

    /** [among] those it moves among: a theme shown again may be far from the others of its country. */
    private fun <T> List<T>.moved(item: T, after: T?, before: T?, among: List<T> = this): List<T> {
        val others = this - listOf(item).toSet()
        // A theme first of its country is before the next one of it, not first of the list.
        val at = if (after != null) others.indexOf(after) + 1 else if (before != null) others.indexOf(before) else 0
        val beside = among - listOf(item).toSet()
        check(beside.getOrNull(beside.indexOf(after) + 1) == before) { "$item is not between $after and $before" }
        return others.take(at) + item + others.drop(at)
    }

    private companion object {
        val KINDS = listOf(Channel::class, ProviderGroup::class, Country::class, Theme::class)
    }
}
