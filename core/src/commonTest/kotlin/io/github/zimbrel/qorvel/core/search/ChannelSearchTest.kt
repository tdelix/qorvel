package io.github.zimbrel.qorvel.core.search

import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.CountryTheme
import io.github.zimbrel.qorvel.core.overlay.EffectiveChannel
import io.github.zimbrel.qorvel.core.overlay.EffectiveGroup
import io.github.zimbrel.qorvel.core.overlay.EffectiveList
import io.github.zimbrel.qorvel.core.overlay.OrderContainer
import io.github.zimbrel.qorvel.core.overlay.ProviderGroup
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.TimeSource

class ChannelSearchTest {

    private val names = listOf("FR: Canal Cinéma", "Télé Monde HD", "Cinéma Plus", "M6", "Monde Cinema")

    /** The channels in the order of their names above, the third one a favourite. */
    private val search = ChannelSearch(
        EffectiveList(
            listOf(
                EffectiveGroup(OrderContainer.Favourites, null, listOf(channel(2))),
                EffectiveGroup(ProviderGroup("s", "all"), "All", names.indices.map(::channel)),
            ),
            // In no order: that of the groups tells.
            names.indices.reversed().associate { channel(it) to EffectiveChannel(names[it], it, CountryTheme(null, null), hasReplay = false, replayDays = null) },
            isCurrent = true,
            readAt = TimeSource.Monotonic.markNow(),
            showsNumbers = true,
        ),
    )

    private fun channel(index: Int) = Channel("s", "$index")

    private fun find(text: String, count: Int = 10) = search.find(SearchQuery.of(text)!!, count).map { names[it.key.toInt()] }

    @Test
    fun aNameIsFoundWithoutItsAccentsByTheBeginningOfAnyOfItsWords() {
        assertEquals(listOf("Télé Monde HD"), find("tele"))
        assertEquals(listOf("Télé Monde HD"), find("hd mon"))
        assertEquals(emptyList(), find("onde"))
        assertEquals(emptyList(), find("tele cinema"))
    }

    @Test
    fun thoseThatBeginWithItComeFirstThenInTheOrderOfTheListEachOnce() {
        assertEquals(listOf("Cinéma Plus", "FR: Canal Cinéma", "Monde Cinema"), find("CINÉ"))
        assertEquals(listOf("Cinéma Plus", "FR: Canal Cinéma"), find("cine", count = 2))
    }
}
