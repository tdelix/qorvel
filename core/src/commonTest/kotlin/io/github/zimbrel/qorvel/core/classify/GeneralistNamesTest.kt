package io.github.zimbrel.qorvel.core.classify

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

/** The large general channels, told by their names. */
class GeneralistNamesTest {

    private val bundled = ClassifyDictionaries.bundled
    private val names = GeneralistNames(bundled)

    @Test
    fun aNameOfTheListIsReadAsTheGuideMatchReadsIt() {
        mapOf(
            "UK| BBC One HD" to "GB", "BBC One HD" to "GB", "ZDF FHD" to "DE", "Das Erste +1" to "DE", "ZDF +24" to "DE", "DE: Das Erste" to "DE",
            "Rai 1 4K" to "IT", "Rai 1" to "IT", "SRF 1" to "CH", "La 1" to "ES", "NPO 1" to "NL", "ITV 1" to "GB", "3+" to "CH",
        ).forEach { (name, country) -> assertEquals(country, names.countryOf(name), name) }
    }

    @Test
    fun aFamilyCoversItsNameFollowedByOtherWords() {
        mapOf(
            "France 3 Alpes" to "FR", "France 3 Paris Île-de-France HD" to "FR", "FR| France 3 NoA +1" to "FR", "France3 Alpes" to "FR",
            "BBC One Scotland" to "GB", "ITV 1 London" to "GB", "NDR Niedersachsen" to "DE", "WDR HD" to "DE",
        ).forEach { (name, country) -> assertEquals(country, names.countryOf(name), name) }
    }

    @Test
    fun aRegionAfterTheNameOfARegionalFamilyMakesARegionalChannel() {
        listOf("France 3 Alpes", "|FR| FRANCE 3 PARIS ÎLE-DE-FRANCE HD", "FR| France 3 NoA +1").forEach { assertEquals(true, names.isRegional(it), it) }
        listOf("France 3", "|FR| France 3 FHD (DD+ 5.1)", "France 3 +1", "France 3 HDR RAW", "France 3 (backup)", "France 3 secours", "|FR| France 3 1080p", "|FR| France 3 Full HD", "France 3 H.265", "France 24", "NDR Niedersachsen", null)
            .forEach { assertEquals(false, names.isRegional(it), it) }
    }

    @Test
    fun aNameThatOnlyStartsWithTheSameLettersIsNotInTheList() {
        // French and Belgian channels are those of the app's own list.
        listOf("TF1", "La Une", "M6 Music", "Canal+ Sport", "France 24", "France 4", "ITV2", "BBC Three", "ZDFneo", "RTL 7", "Canal+", "12")
            .forEach { assertNull(names.countryOf(it), it) }
    }

    @Test
    fun aNameWithoutLetterOrGivenTwiceIsRefusedNamingTheFile() {
        fun names(vararg countries: Pair<String, GeneralistNamesOf>) = GeneralistNames(
            ClassifyDictionaries(bundled.countries, bundled.regions, bundled.themes, bundled.languages, bundled.adult, GeneralistDictionary(1, mapOf(*countries))),
        )
        listOf(
            arrayOf("DE" to GeneralistNamesOf(names = listOf("HD"))),
            arrayOf("DE" to GeneralistNamesOf(names = listOf("1"))),
            arrayOf("DE" to GeneralistNamesOf(names = listOf("ZDF")), "AT" to GeneralistNamesOf(names = listOf("ZDF HD"))),
            arrayOf("GB" to GeneralistNamesOf(names = listOf("BBC One"), families = listOf("BBC One"))),
        ).forEach { countries ->
            val error = assertFailsWith<DictionaryException> { names(*countries) }
            assertEquals(true, error.message?.startsWith(DictionaryParser.GENERALISTS), error.message)
        }
    }
}
