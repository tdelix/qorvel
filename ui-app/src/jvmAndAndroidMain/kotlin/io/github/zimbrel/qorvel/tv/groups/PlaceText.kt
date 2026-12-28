package io.github.zimbrel.qorvel.tv.groups

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import io.github.zimbrel.qorvel.core.classify.ClassifyDictionaries
import io.github.zimbrel.qorvel.core.db.ChannelOrigins
import io.github.zimbrel.qorvel.core.db.PlaceOrigin
import io.github.zimbrel.qorvel.core.model.GroupMode
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.CountryTheme
import io.github.zimbrel.qorvel.core.overlay.EffectiveChannel
import io.github.zimbrel.qorvel.core.overlay.ProviderGroup
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.groups_about_country
import io.github.zimbrel.qorvel.resources.groups_about_global
import io.github.zimbrel.qorvel.resources.groups_about_provider
import io.github.zimbrel.qorvel.resources.groups_mode_country
import io.github.zimbrel.qorvel.resources.groups_mode_global
import io.github.zimbrel.qorvel.resources.groups_mode_provider
import io.github.zimbrel.qorvel.resources.groups_origin
import io.github.zimbrel.qorvel.resources.groups_origin_catch_up_bundle
import io.github.zimbrel.qorvel.resources.groups_origin_chosen
import io.github.zimbrel.qorvel.resources.groups_origin_event_slot
import io.github.zimbrel.qorvel.resources.groups_origin_family
import io.github.zimbrel.qorvel.resources.groups_origin_generalist_list
import io.github.zimbrel.qorvel.resources.groups_origin_group
import io.github.zimbrel.qorvel.resources.groups_origin_guide_category
import io.github.zimbrel.qorvel.resources.groups_origin_guide_id
import io.github.zimbrel.qorvel.resources.groups_origin_guide_mix
import io.github.zimbrel.qorvel.resources.groups_origin_guide_text
import io.github.zimbrel.qorvel.resources.groups_origin_iptv_org
import io.github.zimbrel.qorvel.resources.groups_origin_iptv_org_near
import io.github.zimbrel.qorvel.resources.groups_origin_iptv_org_network
import io.github.zimbrel.qorvel.resources.groups_origin_iptv_org_other_country
import io.github.zimbrel.qorvel.resources.groups_origin_name
import io.github.zimbrel.qorvel.resources.groups_origin_none
import io.github.zimbrel.qorvel.resources.groups_origin_platform
import io.github.zimbrel.qorvel.resources.groups_origin_provider_section
import io.github.zimbrel.qorvel.resources.groups_origin_radio
import io.github.zimbrel.qorvel.resources.groups_origin_tvg_country
import io.github.zimbrel.qorvel.resources.groups_origin_tvg_language
import io.github.zimbrel.qorvel.resources.groups_origin_unknown
import io.github.zimbrel.qorvel.resources.groups_origin_variant
import io.github.zimbrel.qorvel.resources.groups_origin_qorvel_list
import io.github.zimbrel.qorvel.resources.groups_origin_vod
import io.github.zimbrel.qorvel.resources.groups_unnamed
import io.github.zimbrel.qorvel.resources.hidden_items_country
import io.github.zimbrel.qorvel.resources.hidden_items_theme
import io.github.zimbrel.qorvel.tv.ui.text.countryName
import io.github.zimbrel.qorvel.tv.ui.text.countryTitle
import io.github.zimbrel.qorvel.tv.ui.text.groupTitle
import io.github.zimbrel.qorvel.tv.ui.text.themeTitle
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import java.text.Collator
import java.util.Locale

/** A [place], each part with what tells it. */
@Composable
fun placeText(place: CountryTheme, origins: ChannelOrigins?): String =
    originText(countryTitle(place.country), listOfNotNull(origins?.country)) + " · " + originText(themeTitle(place.theme), listOfNotNull(origins?.theme))

/** [what], then what tells it when that is known. */
@Composable
fun originText(what: String, origins: List<PlaceOrigin>): String =
    if (origins.isEmpty()) what else stringResource(Res.string.groups_origin, what, origins.map { stringResource(it.title) }.joinToString(", "))

@Composable
fun providerGroupTitle(name: String): String = name.ifEmpty { stringResource(Res.string.groups_unnamed) }

@Composable
fun ShownGroup.title(): String = when (val group = container) {
    is ProviderGroup -> providerGroupTitle(name ?: group.key)
    else -> groupTitle(group, name)
}

/** What tells the country and the theme of [channels], null when nothing is known of it. */
@Composable
fun originsText(channels: List<Channel>, origins: Map<Channel, ChannelOrigins>): String? {
    val told = remember(channels, origins) { originsOf(channels, origins) { it.country } to originsOf(channels, origins) { it.theme } }
    return listOf(Res.string.hidden_items_country to told.first, Res.string.hidden_items_theme to told.second).filter { it.second.isNotEmpty() }
        .map { (what, from) -> originText(stringResource(what), from) }.joinToString(" · ").ifEmpty { null }
}

val GroupMode.title: StringResource
    get() = when (this) {
        GroupMode.PROVIDER -> Res.string.groups_mode_provider
        GroupMode.COUNTRY -> Res.string.groups_mode_country
        GroupMode.GLOBAL -> Res.string.groups_mode_global
    }

val GroupMode.about: StringResource
    get() = when (this) {
        GroupMode.PROVIDER -> Res.string.groups_about_provider
        GroupMode.COUNTRY -> Res.string.groups_about_country
        GroupMode.GLOBAL -> Res.string.groups_about_global
    }

val PlaceOrigin.title: StringResource
    get() = when (this) {
        PlaceOrigin.CHOSEN -> Res.string.groups_origin_chosen
        PlaceOrigin.CHOSEN_FOR_GROUP -> Res.string.groups_origin_group
        PlaceOrigin.QORVEL_LIST -> Res.string.groups_origin_qorvel_list
        PlaceOrigin.IPTV_ORG -> Res.string.groups_origin_iptv_org
        PlaceOrigin.GENERALIST_LIST -> Res.string.groups_origin_generalist_list
        PlaceOrigin.GUIDE_MIX -> Res.string.groups_origin_guide_mix
        PlaceOrigin.TVG_COUNTRY -> Res.string.groups_origin_tvg_country
        PlaceOrigin.GUIDE_ID -> Res.string.groups_origin_guide_id
        PlaceOrigin.GROUP_OR_NAME -> Res.string.groups_origin_name
        PlaceOrigin.TVG_LANGUAGE -> Res.string.groups_origin_tvg_language
        PlaceOrigin.GUIDE_CATEGORY -> Res.string.groups_origin_guide_category
        PlaceOrigin.PROVIDER_SECTION -> Res.string.groups_origin_provider_section
        PlaceOrigin.IPTV_ORG_NEAR -> Res.string.groups_origin_iptv_org_near
        PlaceOrigin.IPTV_ORG_OTHER_COUNTRY -> Res.string.groups_origin_iptv_org_other_country
        PlaceOrigin.IPTV_ORG_NETWORK -> Res.string.groups_origin_iptv_org_network
        PlaceOrigin.VARIANT -> Res.string.groups_origin_variant
        PlaceOrigin.FAMILY -> Res.string.groups_origin_family
        PlaceOrigin.GUIDE_TEXT -> Res.string.groups_origin_guide_text
        PlaceOrigin.RADIO -> Res.string.groups_origin_radio
        PlaceOrigin.EVENT_SLOT -> Res.string.groups_origin_event_slot
        PlaceOrigin.CATCH_UP_BUNDLE -> Res.string.groups_origin_catch_up_bundle
        PlaceOrigin.PLATFORM -> Res.string.groups_origin_platform
        PlaceOrigin.VOD -> Res.string.groups_origin_vod
        PlaceOrigin.UNDETERMINED -> Res.string.groups_origin_none
        PlaceOrigin.NOT_LOOKED_FOR -> Res.string.groups_origin_unknown
    }

/** The countries and the regions with their names, by these: those of the [listed] first, for most of what is looked for to be there. */
fun offeredCountries(listed: Collection<EffectiveChannel>, reader: Locale): List<Pair<String, String>> {
    val dictionaries = ClassifyDictionaries.bundled
    val known = (dictionaries.countries.codes + dictionaries.regions.regions.keys).toSet()
    val present = listed.mapNotNullTo(HashSet()) { it.place.country }
    val byName = compareBy(Collator.getInstance(reader)) { country: Pair<String, String> -> country.second }
    fun Set<String>.named() = map { it to (countryName(it, reader) ?: it) }.sortedWith(byName)
    return present.named() + (known - present).named()
}
