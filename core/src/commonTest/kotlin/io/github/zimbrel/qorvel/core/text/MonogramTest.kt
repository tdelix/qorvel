package io.github.zimbrel.qorvel.core.text

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** The initials shown without a logo, on the names providers deliver. */
class MonogramTest {

    @Test
    fun theInitialsOfTheWordsAndWholeNumbers() {
        assertEquals("CS", monogram("Canal Sport"))
        assertEquals("F24", monogram("France 24"))
        assertEquals("TF1", monogram("TF1"))
        assertEquals("C", monogram("Canal+"))
        assertEquals("RT", monogram("rtl-tvi"))
    }

    @Test
    fun neverMoreThanThreeCharacters() {
        assertEquals("ABC", monogram("Alpha Bravo Charlie Delta"))
        assertEquals("E36", monogram("Eurosport 360"))
    }

    /** Every channel of a list would read `FR` otherwise. */
    @Test
    fun theCountryPrefixAndTheQualityAreLeftOut() {
        assertEquals("TF1", monogram("FR| TF1 HD"))
        assertEquals("LU", monogram("[BE] La Une FHD"))
        assertEquals("F2", monogram("|FR| France 2 4K"))
        assertEquals("BO", monogram("UK: BBC One"))
    }

    @Test
    fun aNameMadeOfThemAloneKeepsThem() {
        assertEquals("F", monogram("FR|"))
        assertEquals("H", monogram("HD"))
        assertEquals("FH", monogram("FR| HD"))
    }

    @Test
    fun anAccentWrittenApartStaysOnItsLetter() {
        assertEquals("ÉT", monogram("été tv"))
    }

    @Test
    fun aNameWithoutLetterNorDigitHasNone() {
        assertNull(monogram(""))
        assertNull(monogram(" *** "))
        assertNull(monogram("📺"))
    }
}
