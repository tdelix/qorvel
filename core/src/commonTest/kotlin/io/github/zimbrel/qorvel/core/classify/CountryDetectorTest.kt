package io.github.zimbrel.qorvel.core.classify

import io.github.zimbrel.qorvel.core.classify.CountryOrigin.EPG_ID_SUFFIX
import io.github.zimbrel.qorvel.core.classify.CountryOrigin.GROUP_OR_NAME
import io.github.zimbrel.qorvel.core.classify.CountryOrigin.TVG_COUNTRY
import io.github.zimbrel.qorvel.core.classify.CountryOrigin.TVG_LANGUAGE
import io.github.zimbrel.qorvel.core.classify.CountryOrigin.UNDETERMINED
import io.github.zimbrel.qorvel.core.classify.DetectedPlace.Country
import io.github.zimbrel.qorvel.core.classify.DetectedPlace.Region
import io.github.zimbrel.qorvel.core.classify.DetectedPlace.Undetermined
import kotlin.test.Test
import kotlin.test.assertEquals

class CountryDetectorTest {

    private val detector = CountryDetector(ClassifyDictionaries.bundled)

    private data class Case(
        val group: String? = null,
        val name: String = "",
        val tvgId: String? = null,
        val tvgCountry: String? = null,
        val tvgLanguage: String? = null,
        val guideId: String? = null,
    )

    private fun detect(case: Case) =
        detector.detect(
            tvgCountry = case.tvgCountry,
            epgId = case.tvgId,
            group = case.group,
            name = case.name,
            tvgLanguage = case.tvgLanguage,
            guideId = case.guideId,
        )

    private fun assertDetects(expected: CountryDetection, vararg cases: Case) =
        cases.forEach { case -> assertEquals(expected, detect(case), "for $case") }

    @Test
    fun knownCasesKeepTheirCountryAndOrigin() {
        // The no-regression set: it only grows with reports, an expected value never changes.
        val table = listOf(
            Case(group = "FR| SPORTS") to CountryDetection(Country("FR"), GROUP_OR_NAME),
            Case(group = "UK: News") to CountryDetection(Country("GB"), GROUP_OR_NAME),
            Case(group = "|BE| RTBF") to CountryDetection(Country("BE"), GROUP_OR_NAME),
            Case(group = "[BE] RTBF") to CountryDetection(Country("BE"), GROUP_OR_NAME),
            Case(group = "fr| sports") to CountryDetection(Country("FR"), GROUP_OR_NAME),
            Case(group = "Sport FR HD") to CountryDetection(Country("FR"), GROUP_OR_NAME),
            Case(group = "EX-YU") to CountryDetection(Region("EX-YU"), GROUP_OR_NAME),
            Case(group = "EXYU| Sport") to CountryDetection(Region("EX-YU"), GROUP_OR_NAME),
            Case(group = "EX YU: Film") to CountryDetection(Region("EX-YU"), GROUP_OR_NAME),
            Case(group = "ARAB") to CountryDetection(Region("ARAB"), GROUP_OR_NAME),
            Case(group = "ARABIC| News") to CountryDetection(Region("ARAB"), GROUP_OR_NAME),
            Case(group = "LATAM - Deportes") to CountryDetection(Region("LATAM"), GROUP_OR_NAME),
            Case(tvgId = "TF1.fr") to CountryDetection(Country("FR"), EPG_ID_SUFFIX),
            Case(tvgId = "BBCOne.uk") to CountryDetection(Country("GB"), EPG_ID_SUFFIX),
            Case(tvgId = "TF1.fr@SD") to CountryDetection(Country("FR"), EPG_ID_SUFFIX),
            Case(tvgCountry = "be") to CountryDetection(Country("BE"), TVG_COUNTRY),
            Case(tvgCountry = "UK") to CountryDetection(Country("GB"), TVG_COUNTRY),
            Case(tvgCountry = "INT;FR") to CountryDetection(Country("FR"), TVG_COUNTRY),
            Case(tvgLanguage = "French") to CountryDetection(Country("FR"), TVG_LANGUAGE),
            Case(tvgLanguage = "fra") to CountryDetection(Country("FR"), TVG_LANGUAGE),
            Case(tvgLanguage = "Arabic") to CountryDetection(Region("ARAB"), TVG_LANGUAGE),
            Case(name = "BBC One UK") to CountryDetection(Country("GB"), GROUP_OR_NAME),
        )
        table.forEach { (case, expected) -> assertEquals(expected, detect(case), "for $case") }
    }

    @Test
    fun higherConfidenceSourceWins() {
        val all = Case(group = "FR| X", tvgId = "TF1.fr", tvgCountry = "BE", tvgLanguage = "French")
        assertDetects(CountryDetection(Country("BE"), TVG_COUNTRY), all)
        assertDetects(CountryDetection(Country("FR"), EPG_ID_SUFFIX), all.copy(group = "UK: X", tvgCountry = null))
        assertDetects(CountryDetection(Country("GB"), GROUP_OR_NAME), Case(group = "UK: News", tvgLanguage = "French"))
        assertDetects(CountryDetection(Country("FR"), GROUP_OR_NAME), Case(group = "FR| X", name = "BBC One UK"))
    }

    @Test
    fun unknownHintHandsOverToTheNextOne() {
        assertDetects(CountryDetection(Country("FR"), EPG_ID_SUFFIX), Case(tvgCountry = "XX", tvgId = "TF1.fr"))
    }

    @Test
    fun noHintIsUndetermined() {
        assertDetects(
            CountryDetection(Undetermined, UNDETERMINED),
            Case(),
            Case(group = "", name = "", tvgId = "", tvgCountry = " ", tvgLanguage = ""),
            Case(group = "Sports"),
            Case(name = "Canal de Historia"),
            Case(name = "Canal de"),
            Case(name = "AL JAZEERA"),
            Case(name = "MY CUISINE"),
            Case(name = "IT Crowd"),
            Case(name = "TV Breizh"),
            Case(group = "TV| Généralistes"),
            Case(name = "Discovery"),
            Case(tvgId = "CNN.tv"),
            Case(tvgId = "ABC.com"),
        )
    }

    /** `SD` is Sudan too; the forms are tried for every mark, whatever the dictionary gains later. */
    @Test
    fun aQualityMarkIsNeverAPlaceInALabel() {
        QUALITY_MARKS.forEach { mark ->
            listOf("TF1 [$mark]", "TF1 ($mark)", "TF1 | $mark", "TF1 - $mark", "TF1 $mark", "$mark| TF1", "[$mark] TF1", "$mark: TF1", mark, mark.lowercase())
                .forEach { label ->
                    assertDetects(CountryDetection(Undetermined, UNDETERMINED), Case(name = label), Case(group = label))
                    assertEquals(label, detector.withoutPlace(label), label)
                }
            listOf("TF1 (FR) [$mark]", "FR| TF1 [$mark]", "TF1 FR [$mark]", "FR $mark| TF1", "$mark| FR| TF1", "[$mark] [FR] TF1")
                .forEach { label -> assertDetects(CountryDetection(Country("FR"), GROUP_OR_NAME), Case(name = label), Case(group = label)) }
        }
    }

    /** Micronesia and the Cocos Islands, but a radio band and closed captions in every list. */
    @Test
    fun codesThatAreCommonWordsAreReadInTheCountryFieldOnly() {
        listOf("TV", "FM", "CC").forEach { code ->
            assertDetects(
                CountryDetection(Undetermined, UNDETERMINED),
                Case(name = "Nostalgie $code"), Case(name = "Nostalgie [$code]"), Case(group = "$code| Nostalgie"), Case(tvgId = "Nostalgie.${code.lowercase()}"),
            )
            assertDetects(CountryDetection(Country(code), TVG_COUNTRY), Case(tvgCountry = code))
        }
    }

    /** Guides write the country of an identifier in lower case: in capitals, `SD` is what the list adds. */
    @Test
    fun sudanIsStillReadWhereItIsACountry() {
        assertDetects(CountryDetection(Country("SD"), TVG_COUNTRY), Case(tvgCountry = "SD"))
        assertDetects(CountryDetection(Country("SD"), EPG_ID_SUFFIX), Case(tvgId = "SudanTV.sd"))
        assertDetects(CountryDetection(Undetermined, UNDETERMINED), Case(tvgId = "TF1.SD"))
        assertDetects(CountryDetection(Country("FR"), GROUP_OR_NAME), Case(tvgId = "TF1.SD", name = "FR| TF1"))
    }

    /** The list speaks of its own channel: the guide it was matched to comes after. */
    @Test
    fun theIdentifierOfTheGuideIsReadWhenThatOfTheListTellsNothing() {
        assertDetects(
            CountryDetection(Country("BE"), EPG_ID_SUFFIX),
            Case(guideId = "LaUne.be", name = "La Une"),
            Case(tvgId = "193", guideId = "LaUne.be"),
            Case(tvgId = "LaUne.be", guideId = "LaUne.fr"),
        )
        assertDetects(CountryDetection(Country("CH"), TVG_COUNTRY), Case(tvgCountry = "CH", guideId = "LaUne.be"))
        assertDetects(CountryDetection(Country("FR"), GROUP_OR_NAME), Case(guideId = "193", name = "FR| La Une"))
        // The guide it was matched to is an identifier of a guide too: the prefix the provider wrote comes first.
        assertDetects(CountryDetection(Country("FR"), GROUP_OR_NAME), Case(guideId = "LaUne.be", name = "FR| La Une"))
    }

    /** Providers reuse the guide of a channel of another country; the country they write before the name is theirs. */
    @Test
    fun aDelimitedPrefixOfTheNameComesBeforeAnOpposedGuideIdentifier() {
        assertDetects(CountryDetection(Country("DE"), GROUP_OR_NAME), Case(name = "|DE| Eagle Cinema", tvgId = "EagleAktion.fr"))
        assertDetects(CountryDetection(Country("ES"), GROUP_OR_NAME), Case(name = "|ES| Taquilla 1 HD", tvgId = "Taquilla1.fr"))
        assertDetects(CountryDetection(Country("IT"), GROUP_OR_NAME), Case(name = "|IT| Sky Film", tvgId = "Sky.fr"))
        assertDetects(CountryDetection(Country("DE"), GROUP_OR_NAME), Case(name = "DE - Eagle", tvgId = "Eagle.fr"), Case(name = "[DE] Eagle", tvgId = "Eagle.fr"))
        assertDetects(CountryDetection(Country("BE"), TVG_COUNTRY), Case(name = "|DE| X", tvgId = "X.fr", tvgCountry = "BE"))
        assertDetects(CountryDetection(Region("ARAB"), GROUP_OR_NAME), Case(name = "|AR| X", tvgId = "X.fr"), Case(name = "|AR| X", tvgId = "X.ar"))
    }

    /** The guide is more precise when its country belongs to the region of the prefix, or is the same one. */
    @Test
    fun aGuideIdentifierThatAgreesWithThePrefixKeepsItsCountry() {
        assertDetects(CountryDetection(Country("QA"), EPG_ID_SUFFIX), Case(name = "|AR| Al Jazeera", tvgId = "AlJazeera.qa"))
        assertDetects(CountryDetection(Country("RS"), EPG_ID_SUFFIX), Case(name = "|EX-YU| X", tvgId = "X.rs"))
        assertDetects(CountryDetection(Country("GB"), EPG_ID_SUFFIX), Case(name = "|UK| X", tvgId = "X.uk"))
        // A country is more precise than the region of a guide.
        assertDetects(CountryDetection(Country("RS"), GROUP_OR_NAME), Case(name = "|RS| X", tvgId = "X.yu"))
    }

    /** Only the name is promoted: a group with a prefix still gives way to the guide. */
    @Test
    fun theNameComesBeforeTheGroupAndTheGroupIsNotPromoted() {
        assertDetects(CountryDetection(Country("DE"), GROUP_OR_NAME), Case(group = "FR| X", name = "|DE| Y"))
        assertDetects(CountryDetection(Country("FR"), EPG_ID_SUFFIX), Case(group = "UK: X", tvgId = "TF1.fr"))
    }

    /** What a provider means by a prefix of its labels; the country field and the guide keep the ISO codes. */
    @Test
    fun theTableOfPrefixesIsReadInLabelsOnly() {
        assertDetects(CountryDetection(Region("ARAB"), GROUP_OR_NAME), Case(name = "|AR| X"), Case(group = "AR| Sport"))
        assertDetects(CountryDetection(Region("AFRICA"), GROUP_OR_NAME), Case(name = "|AF| X"))
        assertDetects(CountryDetection(Region("LATAM"), GROUP_OR_NAME), Case(name = "|LAT| X"))
        assertDetects(CountryDetection(Region("BALTIC"), GROUP_OR_NAME), Case(name = "|BLT| X"))
        assertDetects(CountryDetection(Country("AR"), TVG_COUNTRY), Case(tvgCountry = "AR"))
        assertDetects(CountryDetection(Country("AR"), EPG_ID_SUFFIX), Case(tvgId = "X.ar"))
        assertDetects(CountryDetection(Country("AF"), TVG_COUNTRY), Case(tvgCountry = "AF"))
        assertDetects(CountryDetection(Country("AF"), EPG_ID_SUFFIX), Case(tvgId = "X.af"))
    }

    /** Three letters are a code between delimiters only: bare, they are words. */
    @Test
    fun aDelimitedThreeLetterCodeIsReadAndABareOneIsNot() {
        assertDetects(CountryDetection(Country("MX"), GROUP_OR_NAME), Case(name = "|MEX| X"))
        assertDetects(CountryDetection(Country("AR"), GROUP_OR_NAME), Case(name = "|ARG| X"))
        assertDetects(CountryDetection(Country("CL"), GROUP_OR_NAME), Case(name = "[CHL] X"))
        assertDetects(CountryDetection(Country("CO"), GROUP_OR_NAME), Case(name = "X (COL)"))
        assertDetects(CountryDetection(Country("US"), GROUP_OR_NAME), Case(name = "ESPN (USA)"))
        assertDetects(
            CountryDetection(Undetermined, UNDETERMINED),
            Case(name = "Canal ARG"), Case(name = "TV ARM"), Case(name = "Canal LAT"), Case(name = "GEO"),
        )
    }

    @Test
    fun anUnknownPrefixHandsOverToTheNextHint() {
        assertDetects(CountryDetection(Undetermined, UNDETERMINED), Case(name = "|KRD| X"))
        assertDetects(CountryDetection(Country("TR"), EPG_ID_SUFFIX), Case(name = "|KRD| X", tvgId = "X.tr"))
    }

    @Test
    fun withoutPlaceDropsADelimitedPlaceAtAnEdgeOnly() {
        mapOf(
            "FR| TF1" to "TF1",
            "|BE| RTBF" to "RTBF",
            "[BE] La Une" to "La Une",
            "UK: ITV" to "ITV",
            "ES - La 1" to "La 1",
            "TF1 (FR)" to "TF1",
            "News | UK" to "News",
            "EX-YU| HRT 1" to "HRT 1",
            "Al Jazeera (Arabic)" to "Al Jazeera (Arabic)",
            "RTL - TVI" to "RTL - TVI",
            "TF1" to "TF1",
            "Sport FR" to "Sport FR",
            "TV: 5 Monde" to "TV: 5 Monde",
            "FR|" to "",
            "|MEX| Canal 5" to "Canal 5",
            "ESPN (USA)" to "ESPN",
            "France 24 (AR)" to "France 24 (AR)",
        ).forEach { (label, name) -> assertEquals(name, detector.withoutPlace(label).trim(), label) }
    }
}
