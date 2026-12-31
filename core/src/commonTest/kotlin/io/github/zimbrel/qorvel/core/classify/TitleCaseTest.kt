package io.github.zimbrel.qorvel.core.classify

import kotlin.test.Test
import kotlin.test.assertEquals

/** A name written all in capitals is read as one writes it, its acronyms kept. Fictive names and words only. */
class TitleCaseTest {

    /** As the copy of the database writes them: `de` in lowercase, `XyZ` in mixed case. */
    private val table = mapOf("DE" to "de", "XYZ" to "XyZ", "BETA" to "Beta", "OMEGA" to "OMEGA")

    /** Whole names of the database, by the name read in capitals. */
    private val wholeNames = mapOf("ALPHATV" to "AlphaTV", "ALPHA BETA GAMMA" to "Alpha Beta Gamma")

    private val titleCase = TitleCase(table, house = emptyList()) { wholeNames[it] }

    @Test
    fun theWordsOfANameInCapitalsGoInTitleCase() {
        assertEquals("Alpha Sport 2", titleCase.of("ALPHA SPORT 2"))
        assertEquals("Alpha-Gamma", titleCase.of("ALPHA-GAMMA"))
    }

    /** Without any vowel, with a digit or a point inside, a word is an acronym or a code. */
    @Test
    fun aWordWithoutVowelWithADigitOrAPointStaysInCapitals() {
        assertEquals("XTV Alpha", titleCase.of("XTV ALPHA"))
        assertEquals("Alpha X3", titleCase.of("ALPHA X3"))
        assertEquals("X.Y Alpha", titleCase.of("X.Y ALPHA"))
        assertEquals("Alpha.", titleCase.of("ALPHA."))
    }

    /** Two letters are an acronym, unless they are a little word of one of the languages of the lists. */
    @Test
    fun aWordOfTwoLettersStaysInCapitalsUnlessItIsAFunctionWord() {
        assertEquals("Alpha EQ", titleCase.of("ALPHA EQ"))
        assertEquals("La Alpha", titleCase.of("LA ALPHA"))
    }

    /** A word the database knows takes the form it writes it in, even an acronym with a vowel; a function word stays first in capital. */
    @Test
    fun aWordTheDatabaseKnowsTakesItsForm() {
        assertEquals("Alpha de Beta", titleCase.of("ALPHA DE BETA"))
        assertEquals("De Alpha", titleCase.of("DE ALPHA"))
        assertEquals("XyZ+ Alpha", titleCase.of("XYZ+ ALPHA"))
        assertEquals("OMEGA Alpha", titleCase.of("OMEGA ALPHA"))
    }

    @Test
    fun anElisionIsSplitAtTheApostrophe() {
        assertEquals("L'Alpha", titleCase.of("L'ALPHA"))
        assertEquals("D'XTV", titleCase.of("D'XTV"))
        assertEquals("Alpha d'Beta", TitleCase(table + ("D" to "d")).of("ALPHA D'BETA"))
    }

    /** The name the database writes whole wins, its letters one for one; what the provider puts between them stays. */
    @Test
    fun aWholeNameOfTheDatabaseTakesItsCase() {
        assertEquals("AlphaTV", titleCase.of("ALPHATV"))
        assertEquals("Alpha-Beta Gamma", titleCase.of("ALPHA-BETA GAMMA") { "Alpha Beta Gamma" })
        // Other letters (an accent, a place kept at the end): the words are read one by one.
        assertEquals("Alpha Beta (Gamma)", titleCase.of("ALPHA BETA (GAMMA)") { "Alpha Beta" })
        assertEquals("Cine Alpha", titleCase.of("CINE ALPHA") { "Ciné Alpha" })
    }

    /** The house list corrects the database, word by word, whole names included. */
    @Test
    fun theHouseListComesFirst() {
        val house = TitleCase(table, house = listOf("BETA", "alphatv")) { wholeNames[it] }
        assertEquals("Alpha BETA", house.of("ALPHA BETA"))
        assertEquals("alphatv", house.of("ALPHATV"))
        assertEquals("Alpha BETA Gamma", house.of("ALPHA BETA GAMMA"))
    }

    /** What the provider wrote in mixed case, another script, or no name at all, is shown as delivered. */
    @Test
    fun aNameNotAllInLatinCapitalsStaysAsItIs() {
        assertEquals("Alpha BETA", titleCase.of("Alpha BETA"))
        assertEquals("ΑΛΦΑ", titleCase.of("ΑΛΦΑ"))
        assertEquals("ALPHA ΑΛΦΑ", titleCase.of("ALPHA ΑΛΦΑ"))
        assertEquals("24", titleCase.of("24"))
        val long = "ALPHA ".repeat(50)
        assertEquals(long, titleCase.of(long))
    }

    /** The case of a letter never depends on the language of the device: `I` stays `i`. */
    @Test
    fun theCaseIsTheSameInEveryLanguage() {
        assertEquals("Iota Bilim", titleCase.of("IOTA BILIM"))
    }

    private fun TitleCase.of(name: String, wholeName: (String) -> String?): String =
        TitleCase(table, house = emptyList(), wholeName).of(name)
}
