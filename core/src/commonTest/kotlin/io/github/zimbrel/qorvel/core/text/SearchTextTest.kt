package io.github.zimbrel.qorvel.core.text

import kotlin.test.Test
import kotlin.test.assertEquals

class SearchTextTest {

    @Test
    fun accentsAndCaseAreLeftOut() = assertReads("le grand debat", "Le Grand Débat")

    @Test
    fun whatIsNeitherALetterNorADigitCutsTheWords() {
        assertReads("l ete a l opera n 2", "L'Été à l’Opéra : n°2")
        assertReads("24 2 eme saison", "  24\t(2-ème_saison)... ")
        assertReads("a b", "a\u0000b")
    }

    @Test
    fun theLettersThatAreTwoReadAsTwo() = assertReads("fussball oeuvre", "Fußball Œuvre")

    @Test
    fun accentsWrittenApartAreLeftOut() = assertReads("debat", "Débat")

    /** Their vowels are marks: without them the words would be cut in pieces. */
    @Test
    fun theOtherScriptsKeepTheirWords() {
        assertReads("новости дня", "Новости, дня!")
        assertReads("الأخبار", "«الأخبار»")
        assertReads("हिन्दी", "हिन्दी")
    }

    @Test
    fun aTextWithoutAWordIsEmpty() = listOf("", "  ", "*\"'()-:…", "📺").forEach { assertReads("", it) }

    private fun assertReads(expected: String, text: String) = assertEquals(expected, text.searchable())
}
