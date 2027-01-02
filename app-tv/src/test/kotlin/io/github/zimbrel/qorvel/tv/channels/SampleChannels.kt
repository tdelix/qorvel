package io.github.zimbrel.qorvel.tv.channels

import io.github.zimbrel.qorvel.core.model.ChannelRanking
import io.github.zimbrel.qorvel.core.model.ChannelRanking.COUNTRY
import io.github.zimbrel.qorvel.core.model.ChannelRanking.COUNTRY_THEME
import io.github.zimbrel.qorvel.core.model.ChannelRanking.THEME
import io.github.zimbrel.qorvel.core.overlay.Country
import io.github.zimbrel.qorvel.core.overlay.CountryTheme
import io.github.zimbrel.qorvel.tv.guide.SampleGuide

/**
 * Fictional channels in the three rankings. A channel is its row in [SampleGuide], which has its programmes; a group
 * key is `FAV`, a country, `T` and a theme, or a country and a theme, which is under its country.
 */
object SampleChannels {

    const val ARENA_2 = 3
    const val LAGUNE_KIDS = 4
    const val HEXA = 5
    const val INFO_24 = 6
    const val KICK_SPORT = 16
    const val SOL_TV = 17
    const val RITMO = 20

    private val FAVOURITES = listOf(INFO_24, ARENA_2, 12, 8)
    private val COUNTRIES = SampleGuide.rows.map { checkNotNull(it.section) }
    private val THEMES = listOf(
        "gen", "info", "sport", "sport", "kids",
        "gen", "info", "sport", "film", "doc",
        "gen", "info", "sport", "kids",
        "gen", "info", "sport",
        "gen", "info", "sport", "music",
    )
    private val THEME_ORDER = listOf("gen", "info", "sport", "kids", "film", "doc", "music")

    private val rankings: Map<ChannelRanking, List<ChannelGroup<Int>>> = mapOf(
        COUNTRY to ranked(COUNTRIES.distinct()) { COUNTRIES[it] },
        THEME to ranked(THEME_ORDER.map { "T$it" }) { "T${THEMES[it]}" },
        COUNTRY_THEME to ranked(COUNTRIES.distinct().flatMap { country -> THEME_ORDER.map { "$country/$it" } }) {
            "${COUNTRIES[it]}/${THEMES[it]}"
        }.map { group -> if (group.favourites) group else group.copy(country = Country(group.key.substringBefore('/'))) },
    )

    fun groups(ranking: ChannelRanking): List<ChannelGroup<Int>> = rankings.getValue(ranking)

    fun placeOf(channel: Int): CountryTheme = CountryTheme(COUNTRIES[channel], THEMES[channel])

    fun programmes(channel: Int): ChannelProgrammes = SampleGuide.rows[channel].let { ChannelProgrammes(it.programmes, it.replayFrom) }

    private fun ranked(keys: List<String>, keyOf: (Int) -> String): List<ChannelGroup<Int>> =
        listOf(ChannelGroup("FAV", FAVOURITES, favourites = true)) +
            keys.map { key -> ChannelGroup(key, COUNTRIES.indices.filter { keyOf(it) == key }) }.filter { it.channels.isNotEmpty() }
}
