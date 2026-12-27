package io.github.zimbrel.qorvel.tv.groups

import androidx.compose.runtime.Immutable
import io.github.zimbrel.qorvel.core.db.ChannelOrigins
import io.github.zimbrel.qorvel.core.db.PlaceOrigin
import io.github.zimbrel.qorvel.core.model.ChannelRanking
import io.github.zimbrel.qorvel.core.model.GroupMode
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.Country
import io.github.zimbrel.qorvel.core.overlay.CountryTheme
import io.github.zimbrel.qorvel.core.overlay.ListItem
import io.github.zimbrel.qorvel.core.overlay.OrderContainer
import io.github.zimbrel.qorvel.core.overlay.Theme
import io.github.zimbrel.qorvel.tv.channels.ChannelLists

/** A group of a mode: one of a provider, a country or a theme. [name] is the one it was given, null for what the app names itself. */
@Immutable
internal class ShownGroup(val container: OrderContainer, val name: String?, val channels: List<Channel>, private val parts: Map<ListItem, List<Channel>>?) {
    val row: GroupsRow<ListItem> = GroupsRow(container.encode(), parts?.keys?.toList() ?: channels)

    /** Those that [entry] stands for: itself, or all of a theme or of a country. */
    fun channelsOf(entry: ListItem): List<Channel> = if (parts == null) listOf(entry as Channel) else parts[entry].orEmpty()
}

/** The groups of the list as the screen shows them in one [mode]: without those the profile made, nor what it hid. */
@Immutable
internal class GroupsContent(val groups: List<ShownGroup>) {
    val rows: List<GroupsRow<ListItem>> = groups.map { it.row }
}

/** To be called off the main thread. */
internal fun groupsContent(lists: ChannelLists, mode: GroupMode): GroupsContent = GroupsContent(
    when (mode) {
        GroupMode.PROVIDER -> lists.delivered.map { ShownGroup(it.container, it.name, it.channels, parts = null) }
        GroupMode.COUNTRY -> lists.of(ChannelRanking.COUNTRY_THEME).effective.filter { it.container is CountryTheme }
            .groupBy { (it.container as CountryTheme).country }
            .map { (country, themes) ->
                ShownGroup(Country(country), name = null, themes.flatMap { it.channels }, themes.associate { Theme((it.container as CountryTheme).theme) to it.channels })
            }
        GroupMode.GLOBAL -> {
            val ranks = lists.of(ChannelRanking.COUNTRY).effective.withIndex().associate { (rank, it) -> it.container to rank }
            lists.of(ChannelRanking.THEME).effective.filter { it.container is Theme }.map { theme ->
                val countries = theme.channels.groupBy { Country(lists.channels[it]?.place?.country) }
                ShownGroup(theme.container, name = null, theme.channels, countries.entries.sortedBy { ranks[it.key] ?: Int.MAX_VALUE }.associate { it.toPair() })
            }
        }
    },
)

/** What tells the country, or the theme, of [channels], what tells most of them first. */
internal fun originsOf(channels: List<Channel>, origins: Map<Channel, ChannelOrigins>, which: (ChannelOrigins) -> PlaceOrigin): List<PlaceOrigin> =
    channels.mapNotNull { origins[it]?.let(which) }.groupingBy { it }.eachCount().entries.sortedByDescending { it.value }.map { it.key }
