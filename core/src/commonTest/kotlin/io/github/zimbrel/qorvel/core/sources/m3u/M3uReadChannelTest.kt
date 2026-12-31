package io.github.zimbrel.qorvel.core.sources.m3u

import io.github.zimbrel.qorvel.core.sources.Catchup
import io.github.zimbrel.qorvel.core.sources.CatchupMode
import io.github.zimbrel.qorvel.core.sources.StreamRef
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class M3uReadChannelTest {

    private fun readOne(line: String) =
        M3uParser.parse("$line\nhttp://example.invalid/live/fictive-user/fictive-secret/1.ts").channels.single().toReadChannel("k")

    @Test
    fun aKnownCatchupModeIsReadWithItsDaysAndSource() {
        val channel = readOne("#EXTINF:-1 catchup=\"SHIFT\" catchup-days=\"3\" catchup-source=\"http://example.invalid/{utc}\",C")

        assertEquals(Catchup(CatchupMode.SHIFT, 3, "http://example.invalid/{utc}"), channel.catchup)
    }

    // A guessed replay would build a wrong address behind a "watch again" icon.
    @Test
    fun anUnknownCatchupModeGivesNoReplay() {
        assertNull(readOne("#EXTINF:-1 catchup=\"xc\" catchup-days=\"7\",C").catchup)
    }

    // The stored flag is all a list of channels reads: an address that cannot be written must not be announced.
    @Test
    fun aReplayWhoseAddressCannotBeWrittenIsNotAnnounced() {
        listOf(
            "catchup=\"default\"",
            "catchup=\"append\" catchup-source=\" \"",
            "catchup=\"append\" catchup-source=\"?id={catchup-id}\"",
            "catchup=\"flussonic\"",
        ).forEach { assertNull(readOne("#EXTINF:-1 $it,C").catchup, it) }
    }

    @Test
    fun withoutCatchupAttributeThereIsNoReplay() {
        assertNull(readOne("#EXTINF:-1 catchup-days=\"7\" catchup-source=\"http://example.invalid/{utc}\",C").catchup)
    }

    @Test
    fun httpVlcOptionsBecomeHeadersAndOtherOptionsDoNot() {
        val channel = M3uParser.parse(
            "#EXTINF:-1,C\n#EXTVLCOPT:http-user-agent=FictiveAgent/1.0\n#EXTVLCOPT:http-referrer=http://r.invalid/\n" +
                "#EXTVLCOPT:network-caching=1000\nhttp://s/c",
        ).channels.single().toReadChannel("k")

        assertEquals(mapOf("http-user-agent" to "FictiveAgent/1.0", "http-referrer" to "http://r.invalid/"), channel.headers)
    }

    @Test
    fun groupLogoTvgIdAndAddressAreCarried() {
        val channel = readOne("#EXTINF:-1 tvg-id=\"one.fr\" tvg-logo=\"http://logo.invalid/1.png\" group-title=\"News\",One")

        assertEquals("k", channel.key)
        assertEquals("One", channel.name)
        assertEquals("News", channel.groupKey)
        assertEquals("http://logo.invalid/1.png", channel.logoUrl)
        assertEquals("one.fr", channel.tvgId)
        assertEquals(StreamRef.Address("http://example.invalid/live/fictive-user/fictive-secret/1.ts"), channel.stream)
    }

    @Test
    fun theCountryAndTheLanguageAreCarriedAsWritten() {
        val channel = readOne("#EXTINF:-1 tvg-country=\"INT;FR\" tvg-language=\"French\",One")

        assertEquals("INT;FR", channel.tvgCountry)
        assertEquals("French", channel.tvgLanguage)
        readOne("#EXTINF:-1 tvg-country=\"\",One").let { assertEquals(null to null, it.tvgCountry to it.tvgLanguage) }
    }

    @Test
    fun aPositiveWholeChannelNumberIsCarriedWithoutItsLeadingZeros() {
        assertEquals(105, readOne("#EXTINF:-1 tvg-chno=\"105\",One").number)
        assertEquals(5, readOne("#EXTINF:-1 tvg-chno=\"005\",One").number)
        assertEquals(12, readOne("#EXTINF:-1 tvg-chno=\" 12 \",One").number)
        assertEquals(999_999, readOne("#EXTINF:-1 tvg-chno=999999,One").number)
    }

    // Such a channel keeps its rank: no remote can type a number of more than six digits, nor a zero, a sign or a dot.
    @Test
    fun aChannelNumberThatIsNoneOrCannotBeTypedIsIgnored() {
        listOf("", "tvg-chno=\"\"", "tvg-chno=\"0\"", "tvg-chno=\"-3\"", "tvg-chno=\"5.1\"", "tvg-chno=\"abc\"", "tvg-chno=\"1000000\"", "tvg-chno=\"99999999999\"")
            .forEach { assertNull(readOne("#EXTINF:-1 $it,One").number, it) }
    }
}
