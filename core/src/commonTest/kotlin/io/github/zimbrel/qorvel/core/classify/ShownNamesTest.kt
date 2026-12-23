package io.github.zimbrel.qorvel.core.classify

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** The name a list shows: what the provider adds for the country and the quality goes, what tells two channels apart stays. Fictive names. */
class ShownNamesTest {
    private val countries = CountryDetector(ClassifyDictionaries.bundled)

    private fun shown(name: String) = ShownNames.of(name, countries.namePrefix(name))

    @Test
    fun theCountryPrefixAndTheQualityMarksGo() {
        assertEquals("Alpha", shown("|FR| Alpha FHD"))
        assertEquals("Beta", shown("|EX-YU| Beta HD"))
        assertEquals("Gamma 24", shown("|MEX|  Gamma 24 HD"))
        assertEquals("Delta", shown("|KRD| Delta"))
    }

    /** Other providers write the prefix otherwise; it goes when it is a place. */
    @Test
    fun aPrefixOfAnotherFormGoesWhenItIsAPlace() {
        assertEquals("Delta", shown("FR: Delta"))
        assertEquals("Delta", shown("[BE] Delta"))
        assertEquals("Delta", shown("BE - Delta"))
        assertEquals("Canal: Alpha", shown("Canal: Alpha"))
        // A bare code leading a name is a word of it.
        assertEquals("AL Alpha", shown("AL Alpha"))
    }

    @Test
    fun thePrefixRepeatedGoesWhole() {
        assertEquals("Alpha", shown("|FR| Alpha (FR)"))
        assertEquals("Alpha", shown("|FR| |FR| Alpha"))
    }

    /** An offer, another schedule and the words of a name stay. */
    @Test
    fun whatIsNoQualityStays() {
        assertEquals("Alpha HD+", shown("|FR| Alpha HD+"))
        assertEquals("Alpha +1", shown("|FR| Alpha +1 HD"))
        assertEquals("360", shown("|FR| 360 HD"))
        assertEquals("AlphaHD", shown("|FR| AlphaHD"))
        assertEquals("Alpha", shown("|FR| HD Alpha"))
    }

    @Test
    fun theTagsOfTheStreamGoButThoseOfItsPlatform() {
        assertEquals("Alpha", shown("|FR| Alpha 4K HDR (DD+ 5.1)"))
        assertEquals("Alpha [X.TV]", shown("|FR| Alpha [X.TV]"))
    }

    /** It tells two lines of one group apart. */
    @Test
    fun aPlaceAtTheEndOtherThanThePrefixStays() {
        assertEquals("Alpha (Senegal)", shown("|AF| Alpha (Senegal) HD"))
        assertEquals("Alpha | RS", shown("|EX-YU| Alpha HD | RS"))
        assertEquals("Alpha EGY", shown("|AR| Alpha EGY FHD"))
    }

    @Test
    fun aNameWithNothingLeftIsShownAsDelivered() {
        assertEquals("|FR| HD", shown("|FR| HD"))
        val long = "Alpha ".repeat(50).trim()
        assertEquals("|FR| $long", shown("|FR| $long"))
    }

    @Test
    fun theCodeOfThePrefixTellsCollidingLinesApart() {
        assertEquals("ARG", ShownNames.prefixCode("|ARG| Beta"))
        assertEquals("EX-YU", ShownNames.prefixCode("|EX-YU|  Beta HD"))
        assertEquals("BE", ShownNames.prefixCode("[BE] Beta"))
        assertEquals("FR", ShownNames.prefixCode("FR: Beta"))
        assertNull(ShownNames.prefixCode("Beta"))
    }
}
