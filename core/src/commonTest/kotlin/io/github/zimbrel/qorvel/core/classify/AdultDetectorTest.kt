package io.github.zimbrel.qorvel.core.classify

import kotlin.test.Test
import kotlin.test.assertEquals

class AdultDetectorTest {

    private val detector = AdultDetector(ClassifyDictionaries.bundled.adult)

    private fun assertAdult(expected: Boolean, vararg labels: String?) =
        labels.forEach { assertEquals(expected, detector.isAdult(it), "for $it") }

    @Test
    fun knownNamesOfAdultGroupsAndChannels() {
        // The no-regression set: it only grows with reports, an expected value never changes.
        assertAdult(
            true,
            "XXX", "XXX 1", "|XXX| Alpha", "##### XXX #####", "XXX1", "18+HD", "xxxhd",
            // "No" is Norway first.
            "NO| XXX", "NO: Adult", "NO - Adults", "FR| ADULTES", "Adulte", "Adult", "For Adults", "Adults-only", "ADULT_TV", "ADULTE+18",
            "NL| Volwassenen", "DE| Erwachsene", "ES| ADULTOS", "IT| Adulti", "Взрослые", "AR| للكبار",
            "18+", "VOD (18+)", "[+18] Alpha", "TV +18", "-18 ans", "Alpha (-18)", "FSK 18", "fsk18",
            "Porno", "PornHub", "Érotique", "EROTIK", "Erotisch", "Erótico", "X-Rated",
            "Playboy TV", "Red Light TV", "Private TV",
        )
    }

    @Test
    fun namesThatOnlyLookLikeIt() {
        assertAdult(
            false,
            null, "", " ", "News", "Adult Swim", "US: ADULT-SWIM HD", "Adult Contemporary", "Young Adult", "FR| Sans adultes",
            "Pornic TV", "TV Pornichet", "Sex and the City 24/7", "Sex Education", "Super Bowl XXX", "Super Bowl XXXIV",
            "Essex", "Sussex TV", "Middlesex", "Adulthood", "Private Equity", "Hot 97", "Vivid",
            "CANAL+ 18", "CANAL+18", "Channel 18", "Channel 18 +1", "Channel 18+1", "+180", "Foot 17h -18h", "16:00 -18:00", "-18°C", "180+", "1-18", "18-24",
        )
    }

    /** The exceptions are taken out of the name, and the rest of it tells. */
    @Test
    fun whatIsLeftOfAnExceptionStillTells() {
        assertAdult(true, "Adult Swim XXX", "Adults | Adult Swim", "Pornic Porno")
        // The words on each side of it do not meet.
        val words = AdultDictionary(version = 1, words = listOf("red light"), stems = listOf("stem"), exceptions = listOf("and"))
        assertEquals(false, AdultDetector(words).isAdult("Red and Light"))
    }

    @Test
    fun theWordsOfALabelKeepTheSignOfAnAge() {
        mapOf(
            "FR| Été 18+" to listOf("fr", "ete", "18+"),
            "+18 TV" to listOf("+18", "tv"),
            "18+1" to listOf("18", "1"),
            "CANAL+18" to listOf("canal", "18"),
            "fsk18" to listOf("fsk", "18"),
            "18+HD" to listOf("18+", "hd"),
        ).forEach { (label, words) -> assertEquals(words, label.labelWords(), label) }
    }
}
