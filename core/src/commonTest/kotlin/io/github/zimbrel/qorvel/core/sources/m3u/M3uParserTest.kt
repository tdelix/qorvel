package io.github.zimbrel.qorvel.core.sources.m3u

import kotlinx.io.Buffer
import kotlinx.io.writeString
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class M3uParserTest {

    @Test
    fun parsesStandardEntryWithAttributes() {
        val playlist = M3uParser.parse(
            """
            #EXTM3U url-tvg="http://guide.example/epg.xml.gz"
            #EXTINF:-1 tvg-id="la1.be" tvg-name="La Une" tvg-logo="http://logo.example/la1.png" tvg-country="BE" group-title="Belgique",La Une HD
            http://stream.example/live/1.ts
            """.trimIndent(),
        )

        val channel = playlist.channels.single()
        assertEquals("La Une HD", channel.name)
        assertEquals("http://stream.example/live/1.ts", channel.streamUrl)
        assertEquals("Belgique", channel.group)
        assertEquals("la1.be", channel.tvgId)
        assertEquals("La Une", channel.tvgName)
        assertEquals("http://logo.example/la1.png", channel.logoUrl)
        assertEquals("BE", channel.country)
        assertEquals(listOf("http://guide.example/epg.xml.gz"), playlist.guideUrls)
    }

    @Test
    fun keepsCommasInsideQuotedValues() {
        val playlist = M3uParser.parse(
            """
            #EXTM3U
            #EXTINF:-1 group-title="News, World",CNN, International
            http://s/1
            """.trimIndent(),
        )

        val channel = playlist.channels.single()
        assertEquals("News, World", channel.group)
        assertEquals("CNN, International", channel.name)
    }

    @Test
    fun acceptsCrlfBomAndMissingHeader() {
        val playlist = M3uParser.parse("﻿#EXTINF:-1,One\r\nhttp://s/1\r\n#EXTINF:-1,Two\r\nhttp://s/2\r\n")

        assertEquals(listOf("One", "Two"), playlist.channels.map { it.name })
        assertEquals(listOf("http://s/1", "http://s/2"), playlist.channels.map { it.streamUrl })
    }

    @Test
    fun readsExtGrpWhenGroupTitleIsMissing() {
        val playlist = M3uParser.parse(
            """
            #EXTM3U
            #EXTINF:-1,Radio One
            #EXTGRP:Radio
            http://s/r1
            """.trimIndent(),
        )

        assertEquals("Radio", playlist.channels.single().group)
    }

    @Test
    fun groupTitleWinsOverExtGrp() {
        val playlist = M3uParser.parse(
            """
            #EXTINF:-1 group-title="Sport",Match
            #EXTGRP:Other
            http://s/m
            """.trimIndent(),
        )

        assertEquals("Sport", playlist.channels.single().group)
    }

    @Test
    fun keepsVlcOptionsAsAttributes() {
        val playlist = M3uParser.parse(
            """
            #EXTINF:-1,Channel
            #EXTVLCOPT:http-user-agent=Mozilla/5.0
            http://s/c
            """.trimIndent(),
        )

        assertEquals("Mozilla/5.0", playlist.channels.single().attributes["vlc:http-user-agent"])
    }

    @Test
    fun bareUrlBecomesAnUnnamedChannel() {
        // The address may carry the provider's credentials: it never becomes a display name.
        val playlist = M3uParser.parse("http://s/live/fictive-user/fictive-secret/1.ts")

        val channel = playlist.channels.single()
        assertEquals("", channel.name)
        assertEquals("http://s/live/fictive-user/fictive-secret/1.ts", channel.streamUrl)
        assertNull(channel.group)
    }

    @Test
    fun playlistToStringLeavesOutTheGuideAddresses() {
        val playlist = M3uParser.parse("#EXTM3U url-tvg=\"http://example.invalid/xmltv.php?username=fictive-user&password=fictive-secret\"")

        val text = playlist.toString()

        assertTrue("fictive-secret" !in text && "example.invalid" !in text, "toString leaks an address: $text")
    }

    @Test
    fun pendingEntryToStringLeavesOutTheAttributeValues() {
        val line = "#EXTINF:-1 tvg-id=\"one.fictive\" catchup-source=\"http://example.invalid/fictive-secret/{utc}\",Fictive One"

        val text = M3uParser.parseExtInf(line, carried = null).toString()

        assertTrue("fictive-secret" !in text && "example.invalid" !in text, "toString leaks an address: $text")
    }

    @Test
    fun fallsBackToTvgIdWhenTitleAndTvgNameAreEmpty() {
        val playlist = M3uParser.parse("#EXTINF:-1 tvg-id=\"arte.fr\",\nhttp://s/live/fictive-user/fictive-secret/2.ts")

        assertEquals("arte.fr", playlist.channels.single().name)
    }

    @Test
    fun fallsBackToTvgNameWhenTitleIsEmpty() {
        val playlist = M3uParser.parse("#EXTINF:-1 tvg-name=\"Arte\",\nhttp://s/arte")

        assertEquals("Arte", playlist.channels.single().name)
    }

    @Test
    fun readsUnquotedAttributesAndLowercasesKeys() {
        val attributes = M3uParser.parseAttributes(" tvg-ID=abc.fr Group-Title=\"Films\" catchup-days=7")

        assertEquals("abc.fr", attributes["tvg-id"])
        assertEquals("Films", attributes["group-title"])
        assertEquals("7", attributes["catchup-days"])
    }

    @Test
    fun mergesGuideUrlsFromBothHeaderKeysWithoutDuplicates() {
        val playlist = M3uParser.parse("#EXTM3U url-tvg=\"http://a/1.xml,http://a/2.xml\" x-tvg-url=\"http://a/1.xml\"")

        assertEquals(listOf("http://a/1.xml", "http://a/2.xml"), playlist.guideUrls)
        assertTrue(playlist.channels.isEmpty())
    }

    // --- Streaming entry ---

    private fun read(bytes: ByteArray): Pair<List<io.github.zimbrel.qorvel.core.model.Channel>, List<String>> {
        val reading = M3uParser.read(Buffer().apply { write(bytes) })
        val channels = reading.channels.toList()
        return channels to reading.guideUrls
    }

    private fun read(text: String) = read(text.encodeToByteArray())

    @Test
    fun streamingReadGivesWhatParseGives() {
        val text = "﻿#EXTM3U x-tvg-url=\"http://a/1.xml\"\r\n" +
            "#EXTINF:-1 tvg-id=\"one.fr\" group-title=\"News, World\",One\r\n#EXTVLCOPT:http-referrer=http://r/\r\nhttp://s/1\r\n" +
            "#EXTINF:-1,Two\n#EXTGRP:Radio\nhttp://s/2"
        val parsed = M3uParser.parse(text)

        val (channels, guides) = read(text)

        assertEquals(parsed.channels, channels)
        assertEquals(parsed.guideUrls, guides)
        assertEquals(2, channels.size)
    }

    @Test
    fun loneCarriageReturnsEndLinesToo() {
        val (channels, _) = read("#EXTM3U\r#EXTINF:-1,One\rhttp://s/1\r#EXTINF:-1,Two\r\nhttp://s/2\r")

        assertEquals(listOf("One", "Two"), channels.map { it.name })
        assertEquals(listOf("http://s/1", "http://s/2"), channels.map { it.streamUrl })
    }

    @Test
    fun vlcOptionBeforeItsExtInfIsKept() {
        val (channels, _) = read("#EXTM3U\n#EXTVLCOPT:http-user-agent=FictiveAgent/1.0\n#EXTINF:-1,Channel\nhttp://s/c\n")

        assertEquals("FictiveAgent/1.0", channels.single().attributes["vlc:http-user-agent"])
    }

    @Test
    fun extGrpBeforeItsExtInfIsKeptUnlessGroupTitleIsSet() {
        val (channels, _) = read(
            "#EXTGRP:Radio\n#EXTINF:-1,Radio One\nhttp://s/r1\n" +
                "#EXTGRP:Other\n#EXTINF:-1 group-title=\"Sport\",Match\nhttp://s/m\n",
        )

        assertEquals(listOf("Radio", "Sport"), channels.map { it.group })
    }

    @Test
    fun aSecondExtInfDoesNotInheritFromAnEntryLeftWithoutAddress() {
        val (channels, _) = read(
            "#EXTINF:-1 group-title=\"Lost\",Lost\n#EXTVLCOPT:http-user-agent=Old\n#EXTINF:-1,Kept\nhttp://s/k\n",
        )

        val channel = channels.single()
        assertEquals("Kept", channel.name)
        assertNull(channel.group)
        assertNull(channel.attributes["vlc:http-user-agent"])
    }

    @Test
    fun aListCutInsideAnExtInfKeepsTheEntriesBefore() {
        val (channels, _) = read("#EXTINF:-1,One\nhttp://s/1\n#EXTINF:-1 tvg-id=\"tw")

        assertEquals(listOf("One"), channels.map { it.name })
    }

    @Test
    fun aLastAddressWithoutLineEndIsRead() {
        val (channels, _) = read("#EXTINF:-1,One\nhttp://s/1\n#EXTINF:-1,Two\nhttp://s/2")

        assertEquals(listOf("http://s/1", "http://s/2"), channels.map { it.streamUrl })
    }

    @Test
    fun invalidUtf8IsReplacedAndTheListGoesOn() {
        val bytes = "#EXTINF:-1,Bad ".encodeToByteArray() + byteArrayOf(0xFF.toByte(), 0xFE.toByte()) +
            " name\nhttp://s/1\n#EXTINF:-1,Good\nhttp://s/2\n".encodeToByteArray()

        val (channels, _) = read(bytes)

        assertEquals(2, channels.size)
        assertTrue('�' in channels[0].name, "malformed bytes not replaced: ${channels[0].name}")
        assertEquals("Good", channels[1].name)
    }

    @Test
    fun anOverlongLineIsSkippedAndTheNextEntryRead() {
        val text = "#EXTINF:-1,Huge " + "x".repeat(MIB + 10) + "\nhttp://s/huge\n#EXTINF:-1,Next\nhttp://s/next\n"

        val (channels, _) = read(text)

        // The overlong #EXTINF is dropped: its address becomes an unnamed entry, never a name.
        assertEquals(listOf("", "Next"), channels.map { it.name })
        assertEquals(listOf("http://s/huge", "http://s/next"), channels.map { it.streamUrl })
    }

    @Test
    fun catchupAttributesAreKept() {
        val (channels, _) = read(
            "#EXTINF:-1 catchup=\"shift\" catchup-days=\"3\" catchup-source=\"http://example.invalid/{utc}\",C\nhttp://s/c\n",
        )

        val attributes = channels.single().attributes
        assertEquals("shift", attributes["catchup"])
        assertEquals("3", attributes["catchup-days"])
        assertEquals("http://example.invalid/{utc}", attributes["catchup-source"])
    }

    @Test
    fun atMost64VlcOptionLinesCountPerEntry() {
        val before = (0 until 40).joinToString("") { "#EXTVLCOPT:opt-$it=v\n" }
        val after = (40 until 70).joinToString("") { "#EXTVLCOPT:opt-$it=v\n" }
        val (channels, _) = read("${before}#EXTINF:-1,Busy\n${after}http://s/b\n#EXTVLCOPT:next=1\n#EXTINF:-1,Next\nhttp://s/n\n")

        val busy = channels[0].attributes.keys.filter { it.startsWith("vlc:") }
        assertEquals((0 until 64).map { "vlc:opt-$it" }, busy)
        assertEquals("1", channels[1].attributes["vlc:next"], "the count starts again for each entry")
    }

    @Test
    fun aRepeatedVlcOptionLineCountsTowardTheCap() {
        val repeats = "#EXTVLCOPT:http-user-agent=Same\n".repeat(64)
        val (channels, _) = read("#EXTINF:-1,C\n${repeats}#EXTVLCOPT:http-referrer=http://r/\nhttp://s/c\n")

        assertEquals("Same", channels.single().attributes["vlc:http-user-agent"])
        assertNull(channels.single().attributes["vlc:http-referrer"])
    }

    @Test
    fun vlcOptionAfterExtInfOverridesItsAttribute() {
        val (channels, _) = read("#EXTVLCOPT:a=before\n#EXTINF:-1 vlc:a=extinf,C\n#EXTVLCOPT:b=after\nhttp://s/c\n")

        val attributes = channels.single().attributes
        assertEquals("extinf", attributes["vlc:a"], "an #EXTINF attribute wins over an option read before it")
        assertEquals("after", attributes["vlc:b"])
    }

    @Test
    fun atMost16GuideUrlsAreKeptFromRepeatedHeaders() {
        val headers = (0 until 20).joinToString("") { "#EXTM3U url-tvg=\"http://g/$it.xml\"\n" }
        val (_, guides) = read("${headers}#EXTM3U x-tvg-url=\"http://g/0.xml\"\n#EXTINF:-1,C\nhttp://s/c\n")

        assertEquals((0 until 16).map { "http://g/$it.xml" }, guides)
    }

    private companion object {
        const val MIB = 1024 * 1024
    }
}
