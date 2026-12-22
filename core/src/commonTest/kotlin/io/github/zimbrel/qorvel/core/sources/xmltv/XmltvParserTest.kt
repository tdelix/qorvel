package io.github.zimbrel.qorvel.core.sources.xmltv

import io.ktor.utils.io.ByteChannel
import io.ktor.utils.io.ByteReadChannel
import io.ktor.utils.io.writeStringUtf8
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class XmltvParserTest {

    private class Collected {
        val items = mutableListOf<Any>()
        val channels get() = items.filterIsInstance<XmltvChannel>()
        val programmes get() = items.filterIsInstance<XmltvProgramme>()
    }

    private suspend fun read(text: String, maxElementBytes: Int = XmltvParser.MAX_ELEMENT_BYTES): Pair<Collected, XmltvReadSummary> =
        read(text.encodeToByteArray(), maxElementBytes)

    private suspend fun read(bytes: ByteArray, maxElementBytes: Int = XmltvParser.MAX_ELEMENT_BYTES): Pair<Collected, XmltvReadSummary> {
        val collected = Collected()
        val summary = XmltvParser.read(ByteReadChannel(bytes), { collected.items += it }, { collected.items += it }, maxElementBytes)
        return collected to summary
    }

    private fun guide(body: String) = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<tv generator-info-name=\"fictive\">\n$body\n</tv>\n"

    private fun programme(channel: String = "one.fictive", start: String = "20261212203000 +0100", title: String = "Fictive news") =
        "<programme start=\"$start\" stop=\"20261212210000 +0100\" channel=\"$channel\"><title>$title</title></programme>"

    @Test
    fun aChannelKeepsItsNamesInOrderAndItsIcon() = runTest {
        val (collected, _) = read(
            guide(
                """
                <channel id="one.fictive">
                  <display-name lang="fr">Une Fictive</display-name>
                  <display-name lang="en">Fictive One</display-name>
                  <icon src="http://logo.invalid/one.png"/>
                  <url>http://www.invalid/</url>
                </channel>
                """.trimIndent(),
            ),
        )

        assertEquals(
            listOf(
                XmltvChannel(
                    id = "one.fictive",
                    displayNames = listOf(XmltvText("Une Fictive", "fr"), XmltvText("Fictive One", "en")),
                    iconUrl = "http://logo.invalid/one.png",
                ),
            ),
            collected.channels,
        )
    }

    @Test
    fun aProgrammeKeepsItsTextsByLanguageItsCategoriesAndItsRating() = runTest {
        val (collected, summary) = read(
            guide(
                """
                <programme start="20261212203000 +0100" stop="20261212213000 +0100" channel="one.fictive">
                  <title lang="fr">  Le Journal  </title>
                  <title lang="en">The News</title>
                  <sub-title lang="fr">Édition du soir</sub-title>
                  <desc lang="fr">Résumé fictif.</desc>
                  <desc lang="en">Fictive summary.</desc>
                  <category lang="fr">Information</category>
                  <category>News</category>
                  <episode-num system="onscreen">E1</episode-num>
                  <icon src="http://img.invalid/p.jpg"/>
                  <rating system="CSA"><value>-12</value></rating>
                </programme>
                """.trimIndent(),
            ),
        )

        assertEquals(
            XmltvProgramme(
                channelId = "one.fictive",
                startMillis = AT_1930_UTC,
                stopMillis = AT_2030_UTC,
                titles = listOf(XmltvText("Le Journal", "fr"), XmltvText("The News", "en")),
                subTitles = listOf(XmltvText("Édition du soir", "fr")),
                descriptions = listOf(XmltvText("Résumé fictif.", "fr"), XmltvText("Fictive summary.", "en")),
                categories = listOf(XmltvText("Information", "fr"), XmltvText("News")),
                ratings = listOf(XmltvRating("CSA", "-12")),
                iconUrl = "http://img.invalid/p.jpg",
            ),
            collected.programmes.single(),
        )
        assertEquals(XmltvReadSummary(channels = 0, programmes = 1, skipped = 0), summary)
    }

    @Test
    fun aMissingOrUnreadableStopKeepsTheProgrammeWithoutEnd() = runTest {
        val (collected, summary) = read(
            guide(
                "<programme start=\"20261212203000 +0100\" channel=\"a\"><title>No stop</title></programme>" +
                    "<programme start=\"20261212203000 +0100\" stop=\"soon\" channel=\"a\"><title>Bad stop</title></programme>",
            ),
        )

        assertEquals(listOf(AT_1930_UTC to null, AT_1930_UTC to null), collected.programmes.map { it.startMillis to it.stopMillis })
        assertEquals(0, summary.skipped)
    }

    @Test
    fun entitiesAndCdataAreRenderedInTheText() = runTest {
        val (collected, _) = read(guide(programme(title = "Tom &amp; Jerry, caf&#233; <![CDATA[<live>]]>")))

        assertEquals("Tom & Jerry, café <live>", collected.programmes.single().titles.single().text)
    }

    @Test
    fun elementsComeInTheOrderOfTheFile() = runTest {
        val (collected, _) = read(
            guide("<channel id=\"a\"><display-name>A</display-name></channel>${programme("a")}<channel id=\"b\"/>${programme("b")}"),
        )

        assertEquals(listOf("channel a", "programme a", "channel b", "programme b"), collected.items.map {
            when (it) {
                is XmltvChannel -> "channel ${it.id}"
                is XmltvProgramme -> "programme ${it.channelId}"
                else -> error("unexpected $it")
            }
        })
    }

    @Test
    fun aChannelIsHandedOutBeforeTheRestOfTheBodyArrives() = runTest {
        val body = ByteChannel()
        val firstReceived = CompletableDeferred<Unit>()
        launch {
            body.writeStringUtf8("<tv><channel id=\"a\"><display-name>A</display-name></channel>")
            body.flush()
            firstReceived.await()
            body.writeStringUtf8("${programme("a")}</tv>")
            body.flushAndClose()
        }
        var channels = 0

        val summary = XmltvParser.read(body, { channels++; firstReceived.complete(Unit) }, {})

        assertEquals(1, channels)
        assertEquals(XmltvReadSummary(channels = 1, programmes = 1, skipped = 0), summary)
    }

    @Test
    fun malformedProgrammesAreSkippedAndTheNextOnesRead() = runTest {
        val (collected, summary) = read(
            guide(
                listOf(
                    programme(title = "Unknown &nbsp; entity"),
                    programme(start = "yesterday"),
                    "<programme start=\"20261212203000 +0100\"><title>No channel</title></programme>",
                    "<programme start=\"20261212203000 +0100\" channel=\"x\"><title><desc>Crossed</title></desc></programme>",
                    programme(title = "Kept"),
                ).joinToString("\n"),
            ),
        )

        assertEquals(listOf(listOf(XmltvText("Kept"))), collected.programmes.map { it.titles })
        assertEquals(XmltvReadSummary(channels = 0, programmes = 1, skipped = 4), summary)
    }

    @Test
    fun aProgrammeNeverClosedIsSkippedAndTheNextOneRead() = runTest {
        val (collected, summary) = read(
            guide("<programme start=\"20261212203000\" channel=\"a\"><title>Open</title>\n${programme(title = "Next")}"),
        )

        assertEquals(listOf("Next"), collected.programmes.map { it.titles.single().text })
        assertEquals(1, summary.skipped)
    }

    @Test
    fun anElementOverTheBoundIsSkippedAndTheNextOneRead() = runTest {
        val (collected, summary) = read(
            guide(programme(title = "x".repeat(4096)) + programme(title = "Small")),
            maxElementBytes = 1024,
        )

        assertEquals(listOf("Small"), collected.programmes.map { it.titles.single().text })
        assertEquals(1, summary.skipped)
    }

    @Test
    fun cdataCommentsAndQuotedValuesDoNotCutAnElement() = runTest {
        val (collected, summary) = read(
            """
            <?xml version="1.0"?>
            <!DOCTYPE tv SYSTEM "xmltv.dtd" [ <!ENTITY fictive "x"> <!-- </programme> --> ]>
            <!-- <programme start="20261212203000" channel="ghost"> -->
            <?fictive instruction?>
            <tv>
            <programme start="20261212203000" channel="a" note="</programme> > <channel>">
              <title><![CDATA[Tom & Jerry </programme> ]]></title>
              <!-- </programme> -->
              <desc lang="en">After</desc>
            </programme>
            </tv>
            """.trimIndent(),
        )

        val kept = collected.programmes.single()
        assertEquals("Tom & Jerry </programme>", kept.titles.single().text)
        assertEquals(listOf(XmltvText("After", "en")), kept.descriptions)
        assertEquals(0, summary.skipped)
    }

    @Test
    fun aBracketInAProcessingInstructionDoesNotSwallowTheGuide() = runTest {
        val (collected, summary) = read(
            """
            <?xml version="1.0"?>
            <?fictive-stylesheet href="a[1].xsl"?>
            <tv>
            <?fictive [ ?>
            ${programme(channel = "a")}
            ${programme(channel = "b")}
            </tv>
            """.trimIndent(),
        )

        assertEquals(listOf("a", "b"), collected.programmes.map { it.channelId })
        assertEquals(0, summary.skipped)
    }

    @Test
    fun invalidUtf8IsReplacedAndTheProgrammeKept() = runTest {
        val head = guide(programme(title = "Bad_byte")).encodeToByteArray()
        val at = head.indexOfSlice("_".encodeToByteArray())
        head[at] = 0xC3.toByte() // a lead byte followed by an ASCII one: invalid sequence

        val (collected, _) = read(head)

        assertEquals("Bad�byte", collected.programmes.single().titles.single().text)
    }

    @Test
    fun aBodyEndingInsideAProgrammeIsTruncatedAfterTheCompleteOnes() = runTest {
        val collected = Collected()
        val text = "<tv>${programme(title = "Whole")}<programme start=\"20261212203000\" channel=\"a\"><title>Cut"

        assertFailsWith<XmltvException.Truncated> {
            XmltvParser.read(ByteReadChannel(text.encodeToByteArray()), { collected.items += it }, { collected.items += it })
        }
        assertEquals(listOf("Whole"), collected.programmes.map { it.titles.single().text })
    }

    @Test
    fun aBodyWithoutTheClosingTvIsTruncated() = runTest {
        assertFailsWith<XmltvException.Truncated> { read("<tv>${programme()}\n") }
    }

    @Test
    fun aBodyWithoutTvRootIsNotAGuide() = runTest {
        assertFailsWith<XmltvException.NotXmltv> { read("<html><body>Error 403</body></html>") }
        assertFailsWith<XmltvException.NotXmltv> { read(byteArrayOf(0x1f, 0x8b.toByte(), 8, 0, 0, 0)) }
    }

    @Test
    fun noAddressAndNoTextOfTheGuideIsQuoted() = runTest {
        val icon = "http://img.invalid/fictive-user/fictive-secret/p.jpg"
        val channel = XmltvChannel("a", listOf(XmltvText("A")), icon)
        val programme = XmltvProgramme("a", 0, iconUrl = icon)

        assertFalse(icon in channel.toString())
        assertFalse(icon in programme.toString())
        assertEquals("guide truncated", XmltvException.Truncated().message)
        assertEquals("not an XMLTV guide", XmltvException.NotXmltv().message)
        val failure = assertFailsWith<XmltvException.Truncated> { read("<tv><programme channel=\"fictive-secret\"") }
        assertTrue(failure.cause == null && "fictive-secret" !in failure.message.orEmpty())
    }

    private fun ByteArray.indexOfSlice(slice: ByteArray): Int =
        (0..size - slice.size).first { start -> slice.indices.all { this[start + it] == slice[it] } }

    private companion object {
        const val AT_1930_UTC = 1797103800000L // 2026-12-12T19:30:00Z
        const val AT_2030_UTC = 1797107400000L // 2026-12-12T20:30:00Z
    }
}
