package io.github.zimbrel.qorvel.core.db

import io.github.zimbrel.qorvel.core.classify.CountryOrigin
import io.github.zimbrel.qorvel.core.classify.ThemeOrigin

/** Writes where channel [key] was found to belong, as if [ChannelClassifier] had, and leaves what was read of its name. */
internal fun ChannelQueries.updateClassification(
    country: String?,
    countryOrigin: CountryOrigin?,
    theme: String?,
    themeOrigin: ThemeOrigin?,
    adultFound: Long,
    sourceId: String,
    key: String,
) {
    val stored = selectToClassifyByKey(sourceId, key).executeAsOne()
    updateFound(country, countryOrigin, theme, themeOrigin, adultFound, stored.variant_key, stored.variant_rank, stored.variant_quality, stored.shown_name, sourceId, key)
}

/** Writes what was read of the name of channel [key], as if [ChannelClassifier] had, and leaves where it belongs. */
internal fun ChannelQueries.updateNameFacts(variantKey: String?, variantRank: Long, variantQuality: String?, shownName: String?, sourceId: String, key: String) {
    val stored = selectToClassifyByKey(sourceId, key).executeAsOne()
    updateFound(stored.country, stored.country_origin, stored.theme, stored.theme_origin, stored.adult_found, variantKey, variantRank, variantQuality, shownName, sourceId, key)
}
