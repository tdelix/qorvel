package io.github.zimbrel.qorvel.tv.groups

import androidx.compose.runtime.Immutable
import io.github.zimbrel.qorvel.core.db.ChannelOrigins
import io.github.zimbrel.qorvel.core.db.PlaceOrigin
import io.github.zimbrel.qorvel.core.model.GroupMode
import io.github.zimbrel.qorvel.core.model.ListGrouping
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.Country
import io.github.zimbrel.qorvel.core.overlay.CountryTheme
import io.github.zimbrel.qorvel.core.overlay.EffectiveChannel
import io.github.zimbrel.qorvel.core.overlay.EffectiveGroup
import io.github.zimbrel.qorvel.core.overlay.ListItem
import io.github.zimbrel.qorvel.core.overlay.OrderContainer
import io.github.zimbrel.qorvel.core.overlay.ProviderGroup
import io.github.zimbrel.qorvel.core.overlay.Theme

/**
 * A group and what it holds, in the order shown: channels as delivered by the provider, themes of a country, or
 * countries of a theme. [key] is unique within a mode, an entry within its group.
 */
data class GroupsRow<E : Any>(val key: String, val entries: List<E>)

/** A group of a mode: one of a provider, a country or a theme. [name] is the one it was given, null for what the app names itself. */
@Immutable
class ShownGroup(val container: OrderContainer, val name: String?, val channels: List<Channel>, private val parts: Map<ListItem, List<Channel>>?) {
    val row: GroupsRow<ListItem> = GroupsRow(container.encode(), parts?.keys?.toList() ?: channels)

    /** Those that [entry] stands for: itself, or all of a theme or of a country. */
    fun channelsOf(entry: ListItem): List<Channel> = if (parts == null) listOf(entry as Channel) else parts[entry].orEmpty()
}

/** The groups of the list as the screen shows them in one [mode]: without those the profile made, nor what it hid. */
@Immutable
class GroupsContent(val groups: List<ShownGroup>) {
    val rows: List<GroupsRow<ListItem>> = groups.map { it.row }
}

/** Of the groups [of] each ranking and what [channels] say of themselves. To be called off the main thread. */
fun groupsContent(channels: Map<Channel, EffectiveChannel>, mode: GroupMode, of: (ListGrouping) -> List<EffectiveGroup>): GroupsContent = GroupsContent(
    when (mode) {
        GroupMode.PROVIDER -> of(ListGrouping.PROVIDER).filter { it.container is ProviderGroup }.map { ShownGroup(it.container, it.name, it.channels, parts = null) }
        GroupMode.COUNTRY -> of(ListGrouping.COUNTRY_THEME).filter { it.container is CountryTheme }
            .groupBy { (it.container as CountryTheme).country }
            .map { (country, themes) ->
                ShownGroup(Country(country), name = null, themes.flatMap { it.channels }, themes.associate { Theme((it.container as CountryTheme).theme) to it.channels })
            }
        GroupMode.GLOBAL -> {
            val ranks = of(ListGrouping.COUNTRY).withIndex().associate { (rank, it) -> it.container to rank }
            of(ListGrouping.THEME).filter { it.container is Theme }.map { theme ->
                val countries = theme.channels.groupBy { Country(channels[it]?.place?.country) }
                ShownGroup(theme.container, name = null, theme.channels, countries.entries.sortedBy { ranks[it.key] ?: Int.MAX_VALUE }.associate { it.toPair() })
            }
        }
    },
)

/** What tells the country, or the theme, of [channels], what tells most of them first. */
fun originsOf(channels: List<Channel>, origins: Map<Channel, ChannelOrigins>, which: (ChannelOrigins) -> PlaceOrigin): List<PlaceOrigin> =
    channels.mapNotNull { origins[it]?.let(which) }.groupingBy { it }.eachCount().entries.sortedByDescending { it.value }.map { it.key }
