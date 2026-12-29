package io.github.zimbrel.qorvel.ui.groups

import androidx.compose.runtime.CompositionLocalProvider
import io.github.zimbrel.qorvel.core.db.ChannelOrigins
import io.github.zimbrel.qorvel.core.db.PlaceOrigin
import io.github.zimbrel.qorvel.core.model.GroupMode
import io.github.zimbrel.qorvel.core.model.ListGrouping
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.Country
import io.github.zimbrel.qorvel.core.overlay.CountryTheme
import io.github.zimbrel.qorvel.core.overlay.EffectiveChannel
import io.github.zimbrel.qorvel.core.overlay.EffectiveGroup
import io.github.zimbrel.qorvel.core.overlay.EffectiveList
import io.github.zimbrel.qorvel.core.overlay.GroupCorrections
import io.github.zimbrel.qorvel.core.overlay.OrderContainer
import io.github.zimbrel.qorvel.core.overlay.ProviderGroup
import io.github.zimbrel.qorvel.core.overlay.Theme
import io.github.zimbrel.qorvel.tv.groups.GroupsContent
import io.github.zimbrel.qorvel.ui.LocalViewerLocale
import io.github.zimbrel.qorvel.ui.capture
import io.github.zimbrel.qorvel.ui.live.ListEditing
import io.github.zimbrel.qorvel.ui.live.ListEdits
import java.util.Locale
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.time.TimeSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.flowOf

/** The pages the groups are corrected from, on a phone, with large texts and on a computer. Fictive names only. */
class GroupsPagesCaptureTest {
    private val scope = CoroutineScope(Dispatchers.Default)
    private val editing = ListEditing(flowOf(emptyList()), ListEdits(scope) { error("nothing is changed here") })

    @AfterTest
    fun stop() = scope.cancel()

    private val names = listOf("Canal Aurore", "Aurore Info", "Stade Bleu", "Stade Bleu 2", "Nordlicht", "Mittag TV", "Radio Phare")
    private val places = listOf("FR" to "general", "FR" to "news", "FR" to "sport", "BE" to "sport", "DE" to "general", "DE" to "news", null to "music")
    private val all = names.indices.map { Channel("salon", "c$it") }
    private val byName = all.zip(names).toMap()
    private val channels = all.mapIndexed { at, channel ->
        channel to EffectiveChannel(names[at], number = at + 1, CountryTheme(places[at].first, places[at].second), hasReplay = false, replayDays = null)
    }.toMap()
    private val general = ProviderGroup("salon", "FR| General")
    private val evening = ProviderGroup("salon", "Evening")
    private val lists = GroupLists.of(
        mapOf(
            ListGrouping.PROVIDER to list(listOf(EffectiveGroup(OrderContainer.Favourites, null, all.take(1)), EffectiveGroup(general, "FR| General", all.take(4)), EffectiveGroup(evening, "Soirée", all.drop(4)))),
            ListGrouping.COUNTRY to list(all.by { Country(it.first) }),
            ListGrouping.THEME to list(all.by { Theme(it.second) }),
            ListGrouping.COUNTRY_THEME to list(all.by { CountryTheme(it.first, it.second) }),
        ),
    )
    private val origins = all.associateWith { ChannelOrigins(PlaceOrigin.GROUP_OR_NAME, PlaceOrigin.IPTV_ORG) } + (all[3] to ChannelOrigins(PlaceOrigin.CHOSEN, PlaceOrigin.CHOSEN_FOR_GROUP))

    private fun List<Channel>.by(place: (Pair<String?, String?>) -> OrderContainer) = groupBy { place(places[indexOf(it)]) }.map { (container, its) -> EffectiveGroup(container, null, its) }

    private fun list(groups: List<EffectiveGroup>) = EffectiveList(groups, channels, isCurrent = true, TimeSource.Monotonic.markNow(), showsNumbers = false)

    private fun pages(name: String, mode: GroupMode, vararg open: GroupsPage, width: Int = 360, fontScale: Float = 1f, language: String = "en", isEmpty: Boolean = false) {
        val before = Locale.getDefault()
        Locale.setDefault(Locale.forLanguageTag(language))
        try {
            capture(name, width, if (fontScale > 1f) 760 else 640, fontScale) {
                CompositionLocalProvider(LocalViewerLocale provides Locale.forLanguageTag(language)) {
                    GroupsPagesAt(
                        if (isEmpty) GroupLists(emptyMap(), GroupMode.entries.associateWith { GroupsContent(emptyList()) }) else lists,
                        mode, origins, { GroupCorrections("Soirée", country = null, theme = "sport", deliveredName = "DE| Abend") }, editing, onMode = {}, onClose = {}, first = open.toList(),
                    )
                }
            }
        } finally {
            Locale.setDefault(before)
        }
    }

    private val france = Country("FR").encode()
    private val stadium = GroupsPage.OfChannel(all[3], byName.getValue(all[3]))
    private val named = GroupsPage.OfGroup(evening, "Soirée")

    @Test fun byCountry() = pages("groups-country-360", GroupMode.COUNTRY)

    @Test fun byCountryInFrench() = pages("groups-country-360-fr", GroupMode.COUNTRY, language = "fr")

    @Test fun byProviderInGermanAt130PercentText() = pages("groups-provider-360-de-text130", GroupMode.PROVIDER, fontScale = 1.3f, language = "de")

    @Test fun byProviderOnAComputer() = pages("groups-provider-1024-fr", GroupMode.PROVIDER, width = 1024, language = "fr")

    @Test fun nothingListed() = pages("groups-none-360", GroupMode.GLOBAL, isEmpty = true)

    @Test fun themesOfACountry() = pages("groups-themes-360-fr", GroupMode.COUNTRY, GroupsPage.InGroup(france), language = "fr")

    @Test fun channelsOfAGroupAt130PercentText() = pages("groups-channels-360-fr-text130", GroupMode.PROVIDER, GroupsPage.InGroup(general.encode()), fontScale = 1.3f, language = "fr")

    @Test fun channelsOfAGroupOnAComputer() = pages("groups-channels-1024-fr", GroupMode.PROVIDER, GroupsPage.InGroup(general.encode()), width = 1024, language = "fr")

    @Test fun aChannel() = pages("groups-channel-360-fr", GroupMode.COUNTRY, stadium, language = "fr")

    @Test fun aGroupAt130PercentText() = pages("groups-group-360-fr-text130", GroupMode.PROVIDER, named, fontScale = 1.3f, language = "fr")

    @Test fun aCountry() = pages("groups-place-country-360-fr", GroupMode.COUNTRY, stadium, GroupsPage.PlacingCountry(stadium), language = "fr")

    @Test fun aThemeForAGroup() = pages("groups-place-theme-360", GroupMode.PROVIDER, named, GroupsPage.PlacingTheme(named))
}
