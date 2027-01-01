package io.github.zimbrel.qorvel.tv.groups

import io.github.zimbrel.qorvel.core.model.ChannelRanking
import io.github.zimbrel.qorvel.core.model.GroupMode
import io.github.zimbrel.qorvel.tv.channels.SampleChannels

/**
 * The channels of [SampleChannels] in the three modes. As delivered, a group holds the channels of one country and one
 * theme: its key is both, and its entries are channel indexes. Else groups and entries are countries or themes.
 */
object SampleGroups {

    private val countries = keysOf(ChannelRanking.COUNTRY)
    private val themes = keysOf(ChannelRanking.THEME).map { it.removePrefix("T") }
    private val places = SampleChannels.groups(ChannelRanking.COUNTRY).filterNot { it.favourites }
        .flatMap { it.channels }.associateWith { SampleChannels.placeOf(it).run { country to theme } }

    private val modes: Map<GroupMode, List<GroupsRow<String>>> = mapOf(
        GroupMode.PROVIDER to places.entries.groupBy({ (_, place) -> "${place.first}/${place.second}" }, { it.key.toString() })
            .map { (key, channels) -> GroupsRow(key, channels) },
        GroupMode.COUNTRY to countries.map { country -> GroupsRow(country, themes.filter { country to it in places.values }) },
        GroupMode.GLOBAL to themes.map { theme -> GroupsRow(theme, countries.filter { it to theme in places.values }) },
    )

    fun groups(mode: GroupMode): List<GroupsRow<String>> = modes.getValue(mode)

    private fun keysOf(ranking: ChannelRanking) = SampleChannels.groups(ranking).filterNot { it.favourites }.map { it.key }
}
