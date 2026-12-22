package io.github.zimbrel.qorvel.core.classify

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** The ratings of the guides on one scale, the age from which a programme is meant to be seen. */
class RatingAgeTest {

    private fun assertAges(system: String, vararg ages: Pair<String, Int?>) =
        assertEquals(ages.toMap(), ages.associate { (value, _) -> value to ageOf(system, value) }, system)

    @Test
    fun theFrenchOnesAreAges() = assertAges(
        "CSA", "Tout public" to 0, "TP" to 0, "-10" to 10, "-12" to 12, "-16" to 16, "-18" to 18, "12" to 12, "12 / 16" to 16, "Déconseillé aux moins de 16 ans" to 16,
    )

    @Test
    fun theGermanOnesAreAges() = assertAges("FSK", "0" to 0, "6" to 6, "ab 12" to 12, "FSK 16" to 16, "18+" to 18)

    /** The guides give those of the TV channels under the name of the cinema, and the other way round. */
    @Test
    fun theAmericanOnesAreNames() = listOf("MPAA", "VCHIP").forEach { system ->
        assertAges(
            system, "G" to 0, "PG" to 10, "PG-13" to 13, "R" to 17, "NC-17" to 18,
            "TV-Y" to 0, "TV-Y7" to 7, "TV-Y7-FV" to 7, "TV-G" to 0, "TV-PG" to 10, "TV-14" to 14, "TV-MA" to 17,
            // With what it warns of, or in full.
            "TV-MA-LSV" to 17, "TV-14 (DLSV)" to 14, "TV-PG-V" to 10, "Rated R" to 17, "Rated PG-13" to 13,
            // A number there is no age.
            "14" to null, "Season 7" to null,
        )
    }

    @Test
    fun thoseOfTheGamesAreAges() = assertAges("PEGI", "3" to 3, "7" to 7, "12" to 12, "PEGI 16" to 16, "18" to 18)

    @Test
    fun theDutchSpanishAndBritishOnesAreBoth() {
        assertAges("Kijkwijzer", "AL" to 0, "6" to 6, "9" to 9, "12" to 12, "14" to 14, "16" to 16, "18" to 18)
        assertAges("ICAA", "A" to 0, "TP" to 0, "7" to 7, "12" to 12, "16" to 16, "18" to 18, "X" to 18)
        assertAges("NICAM", "Alle leeftijden" to 0)
        assertAges("BBFC", "U" to 0, "PG" to 8, "12" to 12, "12A" to 12, "15" to 15, "18" to 18, "R18" to 18)
    }

    @Test
    fun aSystemIsKnownHoweverItIsWritten() {
        for (system in listOf("csa", " CSA ", "V-Chip", "TV Parental Guidelines", "USA Parental Rating", "Motion Picture Association of America", "mpaa")) assertEquals(0, ageOf(system, if ("csa" in system.lowercase()) "TP" else "TV-G"), system)
    }

    /** Its values may mean anything: a stranger's 12 may be a score. */
    @Test
    fun aSystemThatIsNotKnownOrNotToldRatesNothing() {
        for (system in listOf("IMDB", "CHVRS", "", null)) for (value in listOf("12", "-12", "PG", "G", "TP")) assertNull(ageOf(system, value), "$system $value")
    }

    @Test
    fun whatIsNoRatingOfItsSystemRatesNothing() {
        for (value in listOf("", "NR", "Unrated", "?", "2012", "99999999999")) {
            assertNull(ageOf("CSA", value), value)
            assertNull(ageOf("MPAA", value), value)
        }
    }

    @Test
    fun aProgrammeTakesTheHighestOfItsRatings() {
        assertEquals(16, ageOf("CSA\t-12\nFSK\t16\nMPAA\tPG"))
        assertEquals(12, ageOf("CSA\t-12\nIMDB\t18\n\t18\nMPAA\tNR"), "those that are not known do not count")
        assertEquals(0, ageOf("CSA\tTout public"))
        for (none in listOf(null, "", "IMDB\t18", "\t12", "CSA")) assertNull(ageOf(none), none)
    }
}
