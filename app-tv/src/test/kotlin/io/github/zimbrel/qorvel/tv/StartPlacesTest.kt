package io.github.zimbrel.qorvel.tv

import io.github.zimbrel.qorvel.core.model.ChannelRanking
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.tv.channels.ChannelListFocus
import io.github.zimbrel.qorvel.tv.channels.ChannelListState
import io.github.zimbrel.qorvel.tv.channels.ListedSample
import io.github.zimbrel.qorvel.tv.channels.listsOf
import io.github.zimbrel.qorvel.tv.channels.withQualities
import io.github.zimbrel.qorvel.tv.live.LiveSwitch
import io.github.zimbrel.qorvel.tv.live.openLive
import org.junit.Assert.assertEquals
import org.junit.Test

/** What played as the adult channels were locked again. Fictive values only. */
class StartPlacesTest {

    private val line = ListedSample(1, "Un", "FR", null)
    private val other = ListedSample(2, "Un", "FR", null, source = "t")
    private val fallback = ChannelListState<Channel>(ChannelRanking.COUNTRY, ChannelListFocus.CHANNELS, channel = null)

    private fun variantLeft(variant: Channel?, vararg shown: ListedSample) =
        KeptPlace(null, null, openLive(line.channel).copy(variant = variant)).within(listsOf(shown.toList(), channels = { withQualities(it, 1) }).channels, fallback).playing?.variant

    @Test
    fun whatPlayedInPlaceOfALineComesBackOnlyWhereItStillShows() {
        assertEquals(other.channel, variantLeft(other.channel, line, other))
        assertEquals("locked again", null, variantLeft(other.channel, line))
        val quality = Channel("s", "1-HD")
        assertEquals(quality, variantLeft(quality, line))
        assertEquals("a quality that is gone", null, variantLeft(Channel("s", "1-4K"), line))
    }

    /** Where what took its place shows no more, the quality the viewer had chosen comes back, unless it is gone too. */
    @Test
    fun theQualityChosenByHandComesBackWithItsLine() {
        fun left(chosen: Channel?) = openLive(line.channel).copy(variant = other.channel, switch = LiveSwitch(chosen, other.channel))
            .within(listsOf(listOf(line), channels = { withQualities(it, 1) }).channels)
        val quality = Channel("s", "1-HD")
        assertEquals(openLive(line.channel).copy(variant = quality), left(quality))
        assertEquals(openLive(line.channel), left(Channel("s", "1-4K")))
        assertEquals(openLive(line.channel), left(null))
    }
}
