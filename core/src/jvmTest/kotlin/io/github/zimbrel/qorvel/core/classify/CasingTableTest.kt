package io.github.zimbrel.qorvel.core.classify

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The table of how the database writes its words, made with the copy of it and carried beside it. Fictive base, then the real copy. */
class CasingTableTest {

    private fun base(vararg names: Pair<String, String>): String = buildString {
        append(Csv.line(ChannelDatabaseReduction.HEADER))
        names.forEachIndexed { index, (name, altNames) -> append(Csv.line(listOf("Fictive$index.fr", name, altNames, "FR", "general", ""))) }
    }

    private fun table(vararg names: Pair<String, String>): Map<String, String> = CasingTable.read(CasingTable.of(base(*names)))

    @Test
    fun eachWordTakesTheFormTheDatabaseWritesItMostIn() {
        val found = table(
            "XAB Alpha" to "XAB Beta;Alpha de Beta",
            "Gamma de XAB" to "",
            "OmegaTV" to "",
            "Xab Delta" to "",
            "XAB Epsilon" to "",
        )
        assertEquals("XAB", found["XAB"], "four in five, an acronym")
        assertEquals("de", found["DE"])
        assertEquals("OmegaTV", found["OMEGATV"])
    }

    /** Below four in five, a word is read by the rules, as one the database does not know. */
    @Test
    fun aWordWrittenTwoWaysIsLeftOut() {
        val found = table("ZEB Alpha" to "", "ZEB Beta" to "", "Zeb Gamma" to "")
        assertNull(found["ZEB"])
    }

    /** What the rules give anyway is not carried: `Alpha` in title case, `XTV` without vowel, `X3` with a digit. */
    @Test
    fun whatTheRulesGiveAnywayIsLeftOut() {
        val found = table("Alpha XTV X3" to "", "Alpha Gamma" to "")
        assertTrue(found.isEmpty(), "$found")
    }

    /** The same copy gives the same table; another one, another table. */
    @Test
    fun theTableFollowsTheDatabase() {
        val one = base("XAB Alpha" to "")
        assertEquals(CasingTable.of(one), CasingTable.of(one))
        assertFalse(CasingTable.of(one) == CasingTable.of(base("Xab Alpha" to "")))
    }

    /**
     * A whole name is found by its key, as the database writes it when not all in capitals: a name before an other name, the first by id
     * before the next.
     */
    @Test
    fun aWholeNameIsFoundAsTheDatabaseWritesIt() {
        val database = ChannelDatabase.read(
            base("ALPHA TV" to "", "Alpha Tv" to "", "AlphaTV" to "", "Beta" to "BetaPlus", "BETAPLUS" to "", "Gamma" to "GammaNews;GAMMA NEWS", "Epsilon" to "ZetaOne", "Zeta One" to ""),
            list = "",
            source = "",
            dictionaries = ClassifyDictionaries.bundled,
        )
        assertEquals("Alpha Tv", database.casedName("ALPHA TV"))
        assertEquals("BetaPlus", database.casedName("BETAPLUS"))
        assertEquals("GammaNews", database.casedName("GAMMA NEWS"))
        assertEquals("Zeta One", database.casedName("ZETA ONE"), "a name before an other name found first")
        assertNull(database.casedName("DELTA"))
    }

    /** The table the app carries is the one its copy of the database gives: a copy changed by hand would leave it behind. */
    @Test
    fun theCarriedTableIsTheOneOfTheCarriedCopy() {
        val carried = readBundledChannelDatabase(CasingTable.FILE)
        assertEquals(CasingTable.of(readBundledChannelDatabase(ChannelDatabase.CHANNELS)), carried)
        assertTrue(ChannelDatabase.bundled.casing.size > 1_000, "${ChannelDatabase.bundled.casing.size} words")
    }
}
