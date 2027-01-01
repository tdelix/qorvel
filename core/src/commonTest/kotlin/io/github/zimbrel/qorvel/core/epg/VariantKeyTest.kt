package io.github.zimbrel.qorvel.core.epg

import io.github.zimbrel.qorvel.core.classify.ClassifyDictionaries
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.Variant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The qualities of one channel are known by their names alone, in one country. Fictive names of real-looking forms. */
class VariantKeyTest {
    private val names = VariantNames(ClassifyDictionaries.bundled)

    private fun key(name: String, country: String? = "FR") = names.of(name, country).key

    private fun rank(name: String) = names.of(name, "FR").rank

    @Test
    fun theQualitiesOfAChannelShareItsKey() {
        assertSame(key("|FR| TF1 FHD"), key("|FR| TF1 HD"), key("|FR| TF1 SD"), key("TF1"))
        assertSame(key("France 2"), key("France 2 HD"), key("France 2 (secours)"), key("France 2 backup"))
        assertSame(key("Canal+ 4K"), key("Canal+ HEVC"), key("Canal+"), key("Canal+ UHD"))
        assertNotNull(key("TF1"))
    }

    @Test
    fun otherChannelsKeepTheirOwnKey() {
        assertNotEquals(key("TF1"), key("TF1 +1"))
        assertNotEquals(key("TF1"), key("TF1 Séries Films"))
        assertNotEquals(key("Canal+"), key("Canal"))
    }

    /** The prefix of a country is no part of the name, the country found is. */
    @Test
    fun theSameNameInTwoCountriesIsTwoChannels() {
        assertNotEquals(key("|DE| Sport X", "DE"), key("|FR| Sport X", "FR"))
        assertEquals(key("|FR| Sport X", "FR"), key("Sport X HD", "FR"))
    }

    @Test
    fun aNameWithoutALetterIsAlone() {
        assertNull(key("12"))
        assertNull(key("HD"))
        assertNull(key("(secours)"))
    }

    @Test
    fun theDeclaredRanksGoFromTheBestToTheBackup() {
        val ranks = listOf("TF1 4K", "TF1 FHD", "TF1 HD", "TF1", "TF1 SD", "TF1 (secours)").map(::rank)
        assertEquals(ranks.sorted(), ranks)
        assertEquals(ranks.distinct(), ranks)
        assertEquals(rank("TF1 UHD"), rank("TF1 8K"))
        assertTrue(rank("TF1 HD") < rank("TF1 HD HEVC") && rank("TF1 HD HEVC") < rank("TF1"))
    }

    @Test
    fun theLightLevelPlaysWhatIsHeavyLast() {
        val names = listOf("Canal+ 4K", "Canal+ FHD", "Canal+ HD HEVC", "Canal+ HD", "Canal+", "Canal+ SD")
        fun order(isLight: Boolean) = names.sortedBy { VariantRank.playOrder(rank(it), isLight) }

        assertEquals(listOf("Canal+ 4K", "Canal+ FHD", "Canal+ HD", "Canal+ HD HEVC", "Canal+", "Canal+ SD"), order(isLight = false))
        assertEquals(listOf("Canal+ FHD", "Canal+ HD", "Canal+", "Canal+ SD", "Canal+ 4K", "Canal+ HD HEVC"), order(isLight = true))
    }

    @Test
    fun theQualityShownIsTheDefinitionThenAHeavyCodec() {
        assertEquals("FHD", names.of("TF1 FHD", "FR").quality)
        assertEquals("4K", names.of("Canal+ 4K", "FR").quality)
        assertEquals("HD HEVC", names.of("Canal+ HD HEVC", "FR").quality)
        assertEquals("HEVC", names.of("Canal+ HEVC", "FR").quality)
        assertNull(names.of("TF1", "FR").quality)
    }

    /** A high and a low quality of a stream rank as `HD` and `SD`, and are one line with it. */
    @Test
    fun highAndLowQualitiesAreQualitiesOfTheChannel() {
        assertSame(key("|FR| Alpha HQ"), key("|FR| Alpha LQ"), key("Alpha"))
        assertEquals(rank("Alpha HD"), rank("Alpha HQ"))
        assertEquals(rank("Alpha SD"), rank("Alpha LQ"))
        assertEquals("HQ", names.of("Alpha HQ", "FR").quality)
        assertEquals("LQ", names.of("Alpha LQ", "FR").quality)
    }

    /** The names received are told where they say more than the marks do, whatever the lists show. */
    @Test
    fun theNameReceivedIsToldWhereItTellsTheQualitiesApart() {
        fun received(vararg delivered: String) = receivedNames(delivered.mapIndexed { at, name -> Variant(Channel("s", "$at"), "Alpha", at, true, names.of(name, "FR").quality, deliveredName = name) })
        assertEquals(listOf("EVENT| Alpha 4K", "FR| Alpha HD"), received("EVENT| Alpha 4K", "FR| Alpha HD"))
        assertEquals(listOf("Alpha HD", "Alpha (backup) HD"), received("Alpha  HD", "Alpha (backup) HD"))
        assertEquals(listOf(null, null, null), received("FR| Alpha 4K", "fr| ALPHA  HD", "FR| Alpha"))
        assertEquals(listOf(null, null), received("Alpha HD", "Alpha HD"))

        val shown = Variant(Channel("s", "1"), "Alpha", 1, true, null)
        assertEquals(listOf("Alpha", "Event 4K"), receivedNames(listOf(shown, shown.copy(name = "Event", deliveredName = "Event 4K"))), "that of the list where it is the one received")
    }

    private fun assertSame(vararg keys: String?) = assertEquals(1, keys.toSet().size, keys.joinToString())
}
