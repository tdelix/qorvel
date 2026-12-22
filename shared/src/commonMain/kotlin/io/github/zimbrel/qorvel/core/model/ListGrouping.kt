package io.github.zimbrel.qorvel.core.model

/**
 * How the list of the channels is grouped; OK on its selector goes through them in this order.
 *
 * @property code what the overlay keeps of it: never changed, whatever the name becomes.
 */
enum class ChannelRanking(val code: String) { COUNTRY("country"), THEME("theme"), COUNTRY_THEME("country_theme") }

/**
 * What the Groups screen shows: the groups as delivered, by country then theme, or by theme alone.
 *
 * @property code as that of [ChannelRanking].
 */
enum class GroupMode(val code: String) { PROVIDER("provider"), COUNTRY("country"), GLOBAL("global") }

/** Every way the channels are grouped: as their provider delivers them, then those of [ChannelRanking]. The names are stored in the cache. */
enum class ListGrouping { PROVIDER, COUNTRY, THEME, COUNTRY_THEME }

val ChannelRanking.grouping: ListGrouping
    get() = when (this) {
        ChannelRanking.COUNTRY -> ListGrouping.COUNTRY
        ChannelRanking.THEME -> ListGrouping.THEME
        ChannelRanking.COUNTRY_THEME -> ListGrouping.COUNTRY_THEME
    }
