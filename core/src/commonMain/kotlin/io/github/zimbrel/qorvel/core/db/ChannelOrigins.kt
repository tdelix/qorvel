package io.github.zimbrel.qorvel.core.db

import io.github.zimbrel.qorvel.core.classify.CountryOrigin
import io.github.zimbrel.qorvel.core.classify.ThemeOrigin

/** What tells the country, or the theme, the list has a channel in. */
enum class PlaceOrigin {
    /** The user chose it for the channel. */
    CHOSEN,

    /** The user chose it for the group its provider delivers it in. */
    CHOSEN_FOR_GROUP,

    /** The app's own list of channels. */
    QORVEL_LIST,

    /** The channel database (iptv-org). */
    IPTV_ORG,

    /** The list of large general channels. */
    GENERALIST_LIST,

    /** Programmes of all kinds in the guide. */
    GUIDE_MIX,
    TVG_COUNTRY,
    GUIDE_ID,
    GROUP_OR_NAME,
    TVG_LANGUAGE,
    GUIDE_CATEGORY,

    /** The label of the part of its group the provider put the channel in. */
    PROVIDER_SECTION,

    /** The channel database, by a wider search in the country of the channel. */
    IPTV_ORG_NEAR,

    /** The channel database, by the same name in other countries only. */
    IPTV_ORG_OTHER_COUNTRY,

    /** The channel database, by the network the name begins with. */
    IPTV_ORG_NETWORK,

    /** The other qualities of the channel. */
    VARIANT,

    /** The numbered channels of the same name. */
    FAMILY,

    /** The genre the texts of its programmes begin with. */
    GUIDE_TEXT,

    /** A radio. */
    RADIO,

    /** A slot of events. */
    EVENT_SLOT,

    /** A channel of a catch-up or FAST bundle. */
    CATCH_UP_BUNDLE,

    /** A free platform its channels are of. */
    PLATFORM,

    /** A video on demand. */
    VOD,

    /** Nothing does. */
    UNDETERMINED,

    /** It was not looked for yet. */
    NOT_LOOKED_FOR,
}

/** Those of one channel. */
data class ChannelOrigins(val country: PlaceOrigin, val theme: PlaceOrigin)

internal fun CountryOrigin?.asPlaceOrigin(): PlaceOrigin = when (this) {
    null -> PlaceOrigin.NOT_LOOKED_FOR
    CountryOrigin.TVG_COUNTRY -> PlaceOrigin.TVG_COUNTRY
    CountryOrigin.EPG_ID_SUFFIX -> PlaceOrigin.GUIDE_ID
    CountryOrigin.GROUP_OR_NAME -> PlaceOrigin.GROUP_OR_NAME
    CountryOrigin.TVG_LANGUAGE -> PlaceOrigin.TVG_LANGUAGE
    CountryOrigin.UNDETERMINED -> PlaceOrigin.UNDETERMINED
    CountryOrigin.IPTV_ORG -> PlaceOrigin.IPTV_ORG
    CountryOrigin.QORVEL_LIST -> PlaceOrigin.QORVEL_LIST
}

internal fun ThemeOrigin?.asPlaceOrigin(): PlaceOrigin = when (this) {
    null -> PlaceOrigin.NOT_LOOKED_FOR
    ThemeOrigin.GROUP_OR_NAME -> PlaceOrigin.GROUP_OR_NAME
    ThemeOrigin.GUIDE_CATEGORY -> PlaceOrigin.GUIDE_CATEGORY
    ThemeOrigin.UNDETERMINED -> PlaceOrigin.UNDETERMINED
    ThemeOrigin.IPTV_ORG -> PlaceOrigin.IPTV_ORG
    ThemeOrigin.QORVEL_LIST -> PlaceOrigin.QORVEL_LIST
    ThemeOrigin.GENERALIST_LIST -> PlaceOrigin.GENERALIST_LIST
    ThemeOrigin.GUIDE_MIX -> PlaceOrigin.GUIDE_MIX
    ThemeOrigin.PROVIDER_SECTION -> PlaceOrigin.PROVIDER_SECTION
    ThemeOrigin.IPTV_ORG_NEAR -> PlaceOrigin.IPTV_ORG_NEAR
    ThemeOrigin.IPTV_ORG_OTHER_COUNTRY -> PlaceOrigin.IPTV_ORG_OTHER_COUNTRY
    ThemeOrigin.IPTV_ORG_NETWORK -> PlaceOrigin.IPTV_ORG_NETWORK
    ThemeOrigin.VARIANT -> PlaceOrigin.VARIANT
    ThemeOrigin.FAMILY -> PlaceOrigin.FAMILY
    ThemeOrigin.GUIDE_TEXT -> PlaceOrigin.GUIDE_TEXT
    ThemeOrigin.RADIO -> PlaceOrigin.RADIO
    ThemeOrigin.EVENT_SLOT -> PlaceOrigin.EVENT_SLOT
    ThemeOrigin.CATCH_UP_BUNDLE -> PlaceOrigin.CATCH_UP_BUNDLE
    ThemeOrigin.PLATFORM -> PlaceOrigin.PLATFORM
    ThemeOrigin.VOD -> PlaceOrigin.VOD
}
