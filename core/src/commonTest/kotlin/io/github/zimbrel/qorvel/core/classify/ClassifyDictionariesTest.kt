package io.github.zimbrel.qorvel.core.classify

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ClassifyDictionariesTest {

    private val dictionaries = ClassifyDictionaries.bundled

    @Test
    fun bundledDictionariesLoadWithAVersion() {
        assertTrue(dictionaries.countries.version >= 1)
        assertTrue(dictionaries.regions.version >= 1)
        assertTrue(dictionaries.themes.version >= 1)
        assertTrue(dictionaries.adult.version >= 1)
    }

    @Test
    fun countriesAreTheIso3166Alpha2Codes() {
        val codes = dictionaries.countries.codes
        assertEquals(249, codes.size)
        assertTrue(codes.containsAll(listOf("FR", "BE", "GB")))
    }

    @Test
    fun regionalAliasesAreRegionsOfKnownCountries() {
        val regions = dictionaries.regions.regions
        assertTrue(regions.getValue("EX-YU").containsAll(listOf("HR", "RS")))
        assertTrue(regions.getValue("ARAB").containsAll(listOf("SA", "MA")))
        assertTrue(regions.getValue("LATAM").containsAll(listOf("MX", "AR")))
        val countries = dictionaries.countries.codes
        regions.forEach { (region, members) ->
            assertTrue(countries.containsAll(members), "region $region has an unknown member")
        }
    }

    @Test
    fun theBalticCountriesAndAfricaAreRegions() {
        val regions = dictionaries.regions.regions
        assertEquals(listOf("EE", "LV", "LT"), regions.getValue("BALTIC"))
        assertTrue(regions.getValue("AFRICA").containsAll(listOf("ZA", "SN", "NG", "MA")))
        assertTrue("AF" !in regions.getValue("AFRICA"), "Afghanistan is in Asia")
    }

    @Test
    fun labelsHaveTheirOwnPrefixesAndTheThreeLetterCodes() {
        assertEquals(mapOf("AR" to "ARAB", "AF" to "AFRICA", "LAT" to "LATAM", "BLT" to "BALTIC"), dictionaries.regions.labels)
        val alpha3 = dictionaries.countries.alpha3
        assertEquals(dictionaries.countries.codes.toSet(), alpha3.values.toSet())
        assertEquals(249, alpha3.size)
        assertEquals("MX", alpha3["MEX"])
        assertEquals("AR", alpha3["ARG"])
    }

    @Test
    fun everyThemeHasKeywordsInTheFiveLanguages() {
        val themes = dictionaries.themes.themes
        // The six first themes keep their keys: they are stored with the channels and the corrections.
        assertEquals(
            listOf("sport", "news", "kids", "movies", "music", "documentary", "general", "entertainment", "series", "religion", "other", "radio", "regional") + UNWORDED,
            themes.keys.toList(),
        )
        // Only what makes a channel a radio, or one of a platform, gives it that theme: no word of a genre does.
        val unworded = UNWORDED + "radio"
        assertTrue(unworded.all { theme -> themes.getValue(theme).values.all { it.isEmpty() } })
        assertTrue(dictionaries.themes.guide.keys.all { it in themes && it !in unworded })
        themes.filterKeys { it !in unworded }.forEach { (theme, byLanguage) ->
            DictionaryParser.LANGUAGES.forEach { language ->
                assertTrue(byLanguage[language].orEmpty().isNotEmpty(), "theme $theme lacks $language")
            }
        }
    }

    @Test
    fun everyCategoryOfTheIptvOrgDatabaseHasAThemeOrMakesAChannelAdult() {
        val categories = dictionaries.themes.categories
        assertEquals(IPTV_ORG_CATEGORIES, categories.keys)
        assertEquals(setOf("xxx"), categories.filterValues { it == ThemeDictionary.ADULT }.keys)
        assertTrue(categories.values.all { it == ThemeDictionary.ADULT || it in dictionaries.themes.themes }, "$categories")
        assertEquals("general", categories["public"])
        assertEquals("entertainment", categories["cooking"])
        assertEquals("other", categories["interactive"])
    }

    @Test
    fun theGeneralistsAreThoseOfSixCountriesAndAFamilyOfFrance() {
        val countries = dictionaries.generalists.countries
        listOf("CH", "GB", "DE", "ES", "IT", "NL").forEach { assertTrue(countries.getValue(it).names.size >= 3, it) }
        // France and Belgium have the app's own list.
        assertEquals(GeneralistNamesOf(families = listOf("France 3"), regional = listOf("France 3")), countries["FR"])
        assertEquals(null, countries["BE"])
        GeneralistNames(dictionaries)
    }

    @Test
    fun languagesPointToKnownCountriesOrRegions() {
        val languages = dictionaries.languages
        assertTrue(languages.version >= 1)
        listOf("fr", "fra", "french").forEach { assertEquals("FR", languages.languages[it], it) }
        val places = dictionaries.countries.codes.toSet() + dictionaries.regions.regions.keys
        languages.languages.forEach { (language, place) ->
            assertTrue(place in places, "language $language points to unknown $place")
        }
    }

    @Test
    fun aliasesCoverTheNonIsoSpellings() {
        assertEquals("GB", dictionaries.countries.aliases["UK"])
        assertEquals("EX-YU", dictionaries.regions.aliases["EXYU"])
    }

    private companion object {
        val UNWORDED = listOf("vod_entertainment", "vod_kids", "pluto_tv", "samsung_tv_plus", "rakuten_tv", "tf1_plus", "molotov", "m6_plus")

        /** The 30 categories of channels.csv of iptv-org/database in December 2026. */
        val IPTV_ORG_CATEGORIES = setOf(
            "animation", "auto", "business", "classic", "comedy", "cooking", "culture", "documentary", "education", "entertainment",
            "family", "general", "interactive", "kids", "legislative", "lifestyle", "movies", "music", "news", "outdoor", "public",
            "relax", "religious", "science", "series", "shop", "sports", "travel", "weather", "xxx",
        )
    }
}
