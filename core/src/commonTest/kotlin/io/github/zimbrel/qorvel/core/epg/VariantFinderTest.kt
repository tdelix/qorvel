package io.github.zimbrel.qorvel.core.epg

import io.github.zimbrel.qorvel.core.overlay.Channel
import kotlin.test.Test
import kotlin.test.assertEquals

/** The lines of several sources that are probably one channel. Fictive names only. */
class VariantFinderTest {

    /** "key|name|country|tvg-id|rank", "-" for none; of source `1`, `2` or `3`, by the first character of the key. */
    private fun line(row: String): ComparedLine {
        val (key, name, country, tvgId, rank) = (row.split('|') + listOf("-", "-", "6")).take(5).map { part -> part.takeIf { it != "-" } }
        return ComparedLine(Channel("${key!!.first()}", key), name, country, tvgId, rank?.toInt() ?: 6)
    }

    private fun find(vararg rows: String, accepted: List<String> = emptyList(), apart: Set<Set<String>> = emptySet()): List<String> =
        VariantFinder.find(rows.map(::line), accepted.map { one -> one.split(' ').map { Channel("${it.first()}", it) } }) { a, b -> setOf(a.key, b.key) in apart }
            .map { found -> "${found.channels.joinToString(" ") { it.key }} ${found.reason}" + found.accepted.joinToString("") { " +${it.key}" } }

    @Test
    fun theSameNameInSeveralSourcesIsOneChannel() {
        assertEquals(listOf("1a 2a 3a NAME"), find("1a|alpha|FR", "1b|beta|FR", "2a|alpha|FR", "2c|gamma|FR", "3a|alpha|FR"))
        assertEquals(listOf("1a 2a NAME"), find("1a|alpha|FR|alpha.fr", "2a|alpha|FR|other"), "each provider has its own identifiers")
    }

    @Test
    fun theBestQualityComesFirstThenTheOrderOfTheSources() {
        assertEquals(listOf("2a 1a 3a NAME"), find("1a|alpha|FR|-|4", "2a|alpha|FR|-|2", "3a|alpha|FR|-|4"))
    }

    @Test
    fun theSameNameInTwoCountriesIsTwoChannels() {
        assertEquals(listOf("1a 2a NAME"), find("1a|alpha|FR", "2a|alpha|-"), "a country only one of them tells")
        assertEquals(emptyList(), find("1a|alpha|FR", "2a|alpha|BE"))
        assertEquals(listOf("1a 2b NAME"), find("1a|alpha|FR", "2a|alpha|BE", "2b|alpha|FR", "3a|alpha|-"), "nothing tells which the last one is")
    }

    /** The qualities of one source are one line already: two lines of one name are two channels there. */
    @Test
    fun twoLinesOfOneSourceAreToldByTheirIdentifiersAlone() {
        assertEquals(emptyList(), find("1a|alpha|FR", "1b|alpha|FR", "2a|alpha|FR"))
        assertEquals(listOf("1b 2a NAME"), find("1a|alpha|FR|north", "1b|alpha|FR|south", "2a|alpha|FR|south"))
        assertEquals(emptyList(), find("1a|alpha|FR", "1b|alpha|FR"), "of one source, whatever they are")
    }

    @Test
    fun theSameIdentifierSaysNothingOfTwoNames() {
        assertEquals(emptyList(), find("1a|alpha|FR|x", "2a|alpha north|FR|x"), "a channel and its regional one often share it")
        assertEquals(emptyList(), find("1a|sport 1|FR|x", "2a|sport 2|FR|x"))
        assertEquals(emptyList(), find("1a|-|FR|x", "2a|-|FR|x"), "no name to compare")
    }

    /** Where the name leaves a doubt. */
    @Test
    fun theSameIdentifierTellsWhichOfThoseOfOneNameItIs() {
        assertEquals(listOf("1a 3a GUIDE"), find("1a|alpha|FR|x", "2a|alpha|BE|z", "3a|alpha|-|x"))
        assertEquals(emptyList(), find("1a|alpha|FR|x", "2a|alpha|BE|x"), "another country")
        assertEquals(emptyList(), find("1a|alpha|FR|x", "1b|alpha|BE|x", "2a|alpha|-|x"), "given to two channels")
    }

    /** A name that joins two of them, and an identifier that joins neither with another name; never two of one source. */
    @Test
    fun nameAndIdentifierGoTogether() {
        assertEquals(listOf("1a 2a NAME"), find("1a|alpha|FR|x", "2a|alpha|FR|y", "3a|alpha tv|FR|y"))
        assertEquals(listOf("1a 2a NAME"), find("1a|alpha|FR|x", "1b|beta|FR|y", "2a|alpha|FR|y"))
        assertEquals(listOf("1a 2a NAME"), find("1a|alpha|-|-", "2a|alpha|FR|y", "3a|alpha tv|BE|y"))
    }

    @Test
    fun whatWasSaidIsNotAskedAgain() {
        val rows = arrayOf("1a|alpha|FR", "2a|alpha|FR", "3a|alpha|FR")
        assertEquals(emptyList(), find("1a|alpha|FR", "2a|alpha|FR", accepted = listOf("1a 2a")))
        assertEquals(emptyList(), find("1a|alpha|FR", "2a|alpha|FR", apart = setOf(setOf("1a", "2a"))))
        assertEquals(listOf("2a 1a 3a NAME +2a +1a"), find(*rows, accepted = listOf("2a 1a")))
        assertEquals(emptyList(), find(*rows, accepted = listOf("2a 1a"), apart = setOf(setOf("3a", "1a"))), "apart from one is apart from all")
        assertEquals(listOf("1a 3a NAME"), find(*rows, apart = setOf(setOf("1a", "2a"))))
    }

    @Test
    fun twoVariantsAreNeverMadeOne() {
        assertEquals(emptyList(), find("1a|alpha|FR", "2a|beta|FR", "3a|alpha|FR", "4a|beta|FR", "1b|gamma|FR|z", accepted = listOf("1a 2a", "3a 4a")))
        assertEquals(emptyList(), find("1a|alpha|FR", "2a|alpha|FR", accepted = listOf("1a 3z", "2a 4z")), "whose others left")
    }

    @Test
    fun aNameWithoutALetterIsNone() = assertEquals(emptyList(), find("1a|-|FR", "2a|-|FR"))
}
