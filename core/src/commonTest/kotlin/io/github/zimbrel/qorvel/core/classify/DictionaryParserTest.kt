package io.github.zimbrel.qorvel.core.classify

import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class DictionaryParserTest {

    private val countries = CountryDictionary(version = 1, codes = listOf("FR", "BE", "HR", "RS"))

    /** Every fault names its file: the message starts with it. */
    private fun failure(file: String, block: () -> Unit): String =
        assertFailsWith<DictionaryException> { block() }.message.orEmpty().also { assertContains(it, file) }

    private fun theme(languages: Map<String, List<String>>): String {
        val entries = languages.entries.joinToString(",") { (language, words) ->
            "\"$language\":[" + words.joinToString(",") { "\"$it\"" } + "]"
        }
        return """{"version":1,"themes":{"sport":{$entries}}}"""
    }

    private val allLanguages = DictionaryParser.LANGUAGES.associateWith { listOf("sport") }

    @Test
    fun malformedJsonIsRejectedWithTheFileName() {
        failure(DictionaryParser.COUNTRIES) { DictionaryParser.countries("{\"version\":1,") }
        failure(DictionaryParser.COUNTRIES) { DictionaryParser.countries("{}\"version\"") }
        failure(DictionaryParser.COUNTRIES) { DictionaryParser.countries("{\"a\\") }
    }

    @Test
    fun missingOrZeroVersionIsRejected() {
        assertContains(failure(DictionaryParser.COUNTRIES) { DictionaryParser.countries("""{"codes":["FR"]}""") }, "version")
        assertContains(failure(DictionaryParser.COUNTRIES) { DictionaryParser.countries("""{"version":0,"codes":["FR"]}""") }, "version")
    }

    @Test
    fun countryCodeMustBeTwoUppercaseLetters() {
        assertContains(failure(DictionaryParser.COUNTRIES) { DictionaryParser.countries("""{"version":1,"codes":["FR","uk"]}""") }, "uk")
        assertContains(failure(DictionaryParser.COUNTRIES) { DictionaryParser.countries("""{"version":1,"codes":["FRA"]}""") }, "FRA")
    }

    @Test
    fun duplicateCountryCodeIsRejected() {
        assertContains(failure(DictionaryParser.COUNTRIES) { DictionaryParser.countries("""{"version":1,"codes":["FR","BE","FR"]}""") }, "FR")
    }

    @Test
    fun regionMemberMustBeAKnownCountry() {
        val message = failure(DictionaryParser.REGIONS) {
            DictionaryParser.regions("""{"version":1,"regions":{"EX-YU":["HR","XK"]}}""", countries)
        }
        assertContains(message, "XK")
    }

    @Test
    fun duplicateRegionKeyIsRejected() {
        val message = failure(DictionaryParser.REGIONS) {
            DictionaryParser.regions("""{"version":1,"regions":{"EX-YU":["HR"],"EX-YU":["RS"]}}""", countries)
        }
        assertContains(message, "EX-YU")
    }

    @Test
    fun duplicateThemeOrLanguageKeyIsRejected() {
        val languages = DictionaryParser.LANGUAGES.joinToString(",") { "\"$it\":[\"sport\"]" }
        assertContains(
            failure(DictionaryParser.THEMES) {
                DictionaryParser.themes("""{"version":1,"themes":{"sport":{$languages},"sport":{$languages}}}""")
            },
            "sport",
        )
        assertContains(
            failure(DictionaryParser.THEMES) {
                DictionaryParser.themes("""{"version":1,"themes":{"sport":{$languages,"fr":["foot"]}}}""")
            },
            "fr",
        )
    }

    @Test
    fun escapedSpellingOfARepeatedKeyIsRejected() {
        val message = failure(DictionaryParser.REGIONS) {
            DictionaryParser.regions("""{"version":1,"regions":{"AB":["HR"],"\u0041B":["RS"]}}""", countries)
        }
        assertContains(message, "AB")
    }

    @Test
    fun keysRepeatedInSeparateObjectsOrInsideStringsAreAccepted() {
        val regions = DictionaryParser.regions(
            """{"version":1,"regions":{"EX-YU":["HR"],"B\"version\"":["RS"]}}""",
            countries,
        )
        assertEquals(2, regions.regions.size)
    }

    @Test
    fun validRegionsAreRead() {
        val regions = DictionaryParser.regions("""{"version":2,"regions":{"EX-YU":["HR","RS"]}}""", countries)
        assertEquals(2, regions.version)
        assertEquals(listOf("HR", "RS"), regions.regions["EX-YU"])
    }

    @Test
    fun themeMissingALanguageIsRejected() {
        val message = failure(DictionaryParser.THEMES) { DictionaryParser.themes(theme(allLanguages - "nl")) }
        assertContains(message, "nl")
    }

    @Test
    fun blankKeywordIsRejected() {
        val message = failure(DictionaryParser.THEMES) { DictionaryParser.themes(theme(allLanguages + ("de" to listOf("sport", " ")))) }
        assertContains(message, "sport")
        assertContains(message, "de")
    }

    @Test
    fun validThemesAreRead() {
        assertEquals(listOf("sport"), DictionaryParser.themes(theme(allLanguages)).themes.getValue("sport")["fr"])
    }

    @Test
    fun aCategoryMustLeadToAThemeOrToAdult() {
        val entries = allLanguages.entries.joinToString(",") { (language, words) -> "\"$language\":[\"${words.single()}\"]" }
        val read = DictionaryParser.themes("""{"version":1,"themes":{"sport":{$entries}},"categories":{"sports":"sport","xxx":"adult"}}""")
        assertEquals(mapOf("sports" to "sport", "xxx" to "adult"), read.categories)
        val message = failure(DictionaryParser.THEMES) {
            DictionaryParser.themes("""{"version":1,"themes":{"sport":{$entries}},"categories":{"news":"news"}}""")
        }
        assertContains(message, "news")
    }

    @Test
    fun aGeneralistOfAnUnknownCountryOrBlankIsRefused() {
        val countries = DictionaryParser.countries("""{"version":1,"codes":["FR","DE"]}""")
        failure(DictionaryParser.GENERALISTS) { DictionaryParser.generalists("""{"version":1,"countries":{"XX":{"names":["One"]}}}""", countries) }
        failure(DictionaryParser.GENERALISTS) { DictionaryParser.generalists("""{"version":1,"countries":{"DE":{"names":[" "]}}}""", countries) }
        failure(DictionaryParser.GENERALISTS) { DictionaryParser.generalists("""{"version":1,"countries":{"DE":{}}}""", countries) }
        val read = DictionaryParser.generalists("""{"version":1,"countries":{"DE":{"names":["ZDF"],"families":["NDR"]}}}""", countries)
        assertEquals(GeneralistNamesOf(listOf("ZDF"), listOf("NDR")), read.countries["DE"])
    }

    /** A form of the house list is one word with a letter, given once whatever its case. */
    @Test
    fun aHouseFormIsOneWordGivenOnce() {
        failure(DictionaryParser.CASING) { DictionaryParser.casing("""{"version":1,"forms":["Alpha Beta"]}""") }
        failure(DictionaryParser.CASING) { DictionaryParser.casing("""{"version":1,"forms":["42"]}""") }
        failure(DictionaryParser.CASING) { DictionaryParser.casing("""{"version":1,"forms":["XyZ","XYZ"]}""") }
        assertEquals(listOf("XyZ"), DictionaryParser.casing("""{"version":1,"forms":["XyZ"]}""").forms)
        assertEquals(emptyList(), ClassifyDictionaries.bundled.casing.forms, "empty to begin with")
    }

    private val regions = RegionDictionary(version = 1, regions = mapOf("EX-YU" to listOf("HR", "RS")))

    @Test
    fun countryAliasMustPointToAKnownCode() {
        failure(DictionaryParser.COUNTRIES) {
            DictionaryParser.countries("""{"version":1,"codes":["FR"],"aliases":{"UK":"GB"}}""")
        }
        val read = DictionaryParser.countries("""{"version":1,"codes":["GB"],"aliases":{"UK":"GB"}}""")
        assertEquals(mapOf("UK" to "GB"), read.aliases)
    }

    @Test
    fun regionAliasMustPointToARegionOfTheFile() {
        failure(DictionaryParser.REGIONS) {
            DictionaryParser.regions("""{"version":1,"regions":{"EX-YU":["HR"]},"aliases":{"ARABIC":"ARAB"}}""", countries)
        }
        val read = DictionaryParser.regions("""{"version":1,"regions":{"EX-YU":["HR"]},"aliases":{"EXYU":"EX-YU"}}""", countries)
        assertEquals(mapOf("EXYU" to "EX-YU"), read.aliases)
    }

    @Test
    fun aThreeLetterCodeMustBeThreeCapitalsLeadingToAKnownCode() {
        listOf(""""MEXI":"MX"""", """"mex":"MX"""", """"MEX":"XX"""").forEach { entry ->
            failure(DictionaryParser.COUNTRIES) { DictionaryParser.countries("""{"version":1,"codes":["MX"],"alpha3":{$entry}}""") }
        }
        val read = DictionaryParser.countries("""{"version":1,"codes":["MX"],"alpha3":{"MEX":"MX"}}""")
        assertEquals(mapOf("MEX" to "MX"), read.alpha3)
    }

    @Test
    fun aPrefixOfLabelsMustLeadToARegionOfTheFile() {
        failure(DictionaryParser.REGIONS) {
            DictionaryParser.regions("""{"version":1,"regions":{"EX-YU":["HR"]},"labels":{"AR":"ARAB"}}""", countries)
        }
        val read = DictionaryParser.regions("""{"version":1,"regions":{"EX-YU":["HR"]},"labels":{"YUG":"EX-YU"}}""", countries)
        assertEquals(mapOf("YUG" to "EX-YU"), read.labels)
    }

    @Test
    fun languageMustPointToAKnownCountryOrRegion() {
        failure(DictionaryParser.LANGUAGES_FILE) {
            DictionaryParser.languages("""{"version":1,"languages":{"fr":"XX"}}""", countries, regions)
        }
        failure(DictionaryParser.LANGUAGES_FILE) {
            DictionaryParser.languages("""{"version":1,"languages":{}}""", countries, regions)
        }
        val read = DictionaryParser.languages("""{"version":1,"languages":{"fr":"FR","sr":"EX-YU"}}""", countries, regions)
        assertEquals(mapOf("fr" to "FR", "sr" to "EX-YU"), read.languages)
    }

    @Test
    fun anAdultDictionaryThatTellsNothingIsRejected() {
        fun adult(words: String = "\"xxx\"", stems: String = "\"porn\"", exceptions: String = "", version: Int = 1) =
            DictionaryParser.adult("""{"version":$version,"words":[$words],"stems":[$stems],"exceptions":[$exceptions]}""")

        assertEquals(listOf("porn"), adult().stems)
        assertContains(failure(DictionaryParser.ADULT) { adult(version = 0) }, "version")
        assertContains(failure(DictionaryParser.ADULT) { adult(words = "") }, "no word")
        assertContains(failure(DictionaryParser.ADULT) { adult(stems = "") }, "no stem")
        assertContains(failure(DictionaryParser.ADULT) { adult(words = "\" - \"") }, "' - '")
        assertContains(failure(DictionaryParser.ADULT) { adult(exceptions = "\"\"") }, "''")
        // Compared to folded words: it would never match.
        listOf("Porn", "porn star", "érot").forEach { stem ->
            assertContains(failure(DictionaryParser.ADULT) { adult(stems = "\"$stem\"") }, stem)
        }
    }
}
