package io.github.zimbrel.qorvel.tv.groups

import io.github.zimbrel.qorvel.core.db.ChannelOrigins
import io.github.zimbrel.qorvel.core.db.PlaceOrigin
import io.github.zimbrel.qorvel.core.model.GroupMode
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.Country
import io.github.zimbrel.qorvel.core.overlay.ProviderGroup
import io.github.zimbrel.qorvel.core.overlay.Theme
import io.github.zimbrel.qorvel.tv.channels.ListedSample
import io.github.zimbrel.qorvel.tv.channels.listsOf
import org.junit.Assert.assertEquals
import org.junit.Test

/** The groups of the list in each mode, and what they say of their origin. Fictive channels only. */
class GroupsContentTest {

    private val samples = listOf(
        ListedSample(1, "Arena", "BE", "sport", group = "BE| SPORT"),
        ListedSample(2, "Info", "FR", "news", group = "FR| NEWS"),
        ListedSample(3, "Stade", "FR", "sport", group = "Sport"),
        ListedSample(4, "Mystery", null, null, group = "Sport"),
        ListedSample(5, "Match", "FR", "sport", group = "Sport"),
    )
    private val lists = listsOf(samples, favourites = listOf(1), personal = mapOf("Mine" to listOf(2)))

    private fun told(mode: GroupMode) = groupsContent(lists, mode).groups.map { group -> group.container to group.row.entries.map { entry -> entry to group.channelsOf(entry).map { it.key } } }

    private fun itself(number: Int) = Channel("s", "$number") to listOf("$number")

    @Test
    fun theGroupsOfTheProviderHoldTheirChannels() {
        assertEquals(
            listOf(
                ProviderGroup("s", "BE| SPORT") to listOf(itself(1)),
                ProviderGroup("s", "FR| NEWS") to listOf(itself(2)),
                ProviderGroup("s", "Sport") to listOf(itself(3), itself(4), itself(5)),
            ),
            told(GroupMode.PROVIDER),
        )
        assertEquals(listOf("BE| SPORT", "FR| NEWS", "Sport"), groupsContent(lists, GroupMode.PROVIDER).groups.map { it.name })
    }

    @Test
    fun aCountryHoldsItsThemes() = assertEquals(
        listOf(
            Country("BE") to listOf(Theme("sport") to listOf("1")),
            Country("FR") to listOf(Theme("sport") to listOf("3", "5"), Theme("news") to listOf("2")),
            Country(null) to listOf(Theme(null) to listOf("4")),
        ),
        told(GroupMode.COUNTRY),
    )

    @Test
    fun aThemeHoldsItsCountriesInTheirOrder() = assertEquals(
        listOf(
            Theme("sport") to listOf(Country("BE") to listOf("1"), Country("FR") to listOf("3", "5")),
            Theme("news") to listOf(Country("FR") to listOf("2")),
            Theme(null) to listOf(Country(null) to listOf("4")),
        ),
        told(GroupMode.GLOBAL),
    )

    @Test
    fun theOriginOfMostOfTheChannelsComesFirst() {
        val origins = listOf(PlaceOrigin.TVG_COUNTRY, PlaceOrigin.GROUP_OR_NAME, PlaceOrigin.GROUP_OR_NAME)
            .mapIndexed { index, origin -> samples[index].channel to ChannelOrigins(origin, PlaceOrigin.UNDETERMINED) }.toMap()
        // One that is not known yet says nothing.
        val channels = samples.map { it.channel }
        assertEquals(listOf(PlaceOrigin.GROUP_OR_NAME, PlaceOrigin.TVG_COUNTRY), originsOf(channels, origins) { it.country })
        assertEquals(listOf(PlaceOrigin.UNDETERMINED), originsOf(channels, origins) { it.theme })
    }
}
