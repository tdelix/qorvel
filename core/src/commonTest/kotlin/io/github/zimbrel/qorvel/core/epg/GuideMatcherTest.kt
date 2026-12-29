package io.github.zimbrel.qorvel.core.epg

import io.github.zimbrel.qorvel.core.epg.GuideMatchMethod.NAME
import io.github.zimbrel.qorvel.core.epg.GuideMatchMethod.TVG_ID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** The channel of a guide a channel of a list gets. A wrong guide is worse than none. */
class GuideMatcherTest {

    private fun guide(vararg channels: Pair<String, String>, id: String = "guide") =
        channels.map { (xmltvId, names) -> GuideChannel(id, xmltvId, names.split('/')) }

    private fun List<GuideChannel>.match(name: String, group: String? = null, tvgId: String? = null) =
        GuideMatcher(this).match(tvgId, name, group)

    private fun List<GuideChannel>.idFor(name: String, group: String? = null, tvgId: String? = null) =
        match(name, group, tvgId)?.xmltvId

    @Test
    fun theTvgIdDecidesWhateverTheNames() {
        val guides = guide("Other.fr" to "TF1", id = "first") + guide("TF1.fr" to "Une", id = "second")

        assertEquals(GuideMatch("second", "TF1.fr", TVG_ID, 100), guides.match("TF1", tvgId = " tf1.FR "))
        assertEquals(GuideMatch("second", "TF1.fr", TVG_ID, 100), guides.match("DE| Anything", tvgId = "TF1.fr"))
    }

    @Test
    fun idsThatDifferByTheirCaseAreToldApartOrLeftToTheName() {
        val guides = guide("One.example" to "One", "ONE.example" to "Two")

        assertEquals("ONE.example", guides.idFor("One", tvgId = "ONE.example"))
        assertEquals(GuideMatch("guide", "One.example", NAME, 95), guides.match("One", tvgId = "one.example"))
        assertNull(guides.match("Three", tvgId = "one.example"))
    }

    @Test
    fun aTvgIdTheGuideDoesNotHaveLeavesTheNameToDecide() {
        val guides = guide("TF1.fr" to "TF1", "" to "Nameless")

        listOf(null, "", " ", "tf1-hd").forEach { tvgId ->
            assertEquals(GuideMatch("guide", "TF1.fr", NAME, 95), guides.match("TF1", tvgId = tvgId), "tvg-id $tvgId")
        }
        assertEquals(GuideMatch("guide", "TF1.fr", NAME, 100), guides.match("FR| TF1"))
    }

    @Test
    fun aNameIsComparedWithoutWhatProvidersAddToIt() {
        listOf(
            "tf1" to "TF1",
            "FR| TF1 FHD" to "TF1",
            "TF1 [SD]" to "TF1",
            "TF1 (FR) HD" to "TF1",
            "TF1 | FR | HD" to "TF1",
            "FR: France 3 4K" to "France 3",
            "CINE+ Emotion" to "Ciné+ Émotion",
            "Canal Plus" to "CANAL+",
            "beIN SPORTS1" to "beIN Sports 1",
            "TV5-Monde" to "TV 5 Monde",
            "L'Equipe" to "L’Équipe",
            "HD1" to "HD1",
            "⭐\uFE0F TF1 ▶\uFE0F" to "TF1",
            "TF1" to "1/Télévision Française 1/TF1 (FR)",
        ).forEach { (name, guideNames) ->
            assertEquals("It.fr", guide("It.fr" to guideNames).idFor(name), "$name and $guideNames")
        }
        assertEquals("ITV.uk", guide("ITV.uk" to "ITV").idFor("UK: ITV HD"))
        assertEquals("Canal.fr", guide("Canal.fr" to "Canal+").idFor("Canal⁺"))
        assertEquals("LaUne.be", guide("LaUne.be" to "La Une").idFor("[BE] La Une HEVC"))
        // A high and a low quality of a stream are marks too.
        assertEquals("Hexa.fr", guide("Hexa.fr" to "Hexa").idFor("|FR| Hexa HQ"))
        assertEquals("Hexa.fr", guide("Hexa.fr" to "Hexa").idFor("|FR| Hexa LQ"))
    }

    @Test
    fun aNameThatLooksLikeAnotherIsRefused() {
        listOf(
            "TF1" to "TF1 Séries Films",
            "TF1 Séries Films" to "TF1",
            "RTL" to "RTL-TVI",
            "RTL-TVI" to "RTL",
            "RTL 9" to "RTL",
            "RTL HD+" to "RTL+",
            "France 2" to "France 3",
            "Canal+" to "Canal",
            "Canal+" to "Canal+ Sport",
            "M6" to "M6 Music",
            "ITV +1" to "ITV",
            "ITV HD+1" to "ITV",
            "TF1⁺¹" to "TF1",
            "TF1 ¹" to "TF1",
            "Canal⁺" to "Canal",
            "RTL HD⁺" to "RTL+",
            "सोनी" to "सोना",
            "beIN Sports 1" to "beIN Sports 2",
            "Sport 1 2" to "Sport 12",
            "MTV Channel" to "ITV Channel",
            "Sky Sport F1" to "Sky Sports F1",
            "Nickelodeon" to "Nickelodeon Junior",
            "HD1" to "1",
        ).forEach { (name, guideName) -> assertNull(guide("other" to guideName).match(name), "$name and $guideName") }
    }

    @Test
    fun aChannelOfAnotherCountryIsRefused() {
        val french = guide("Eurosport1.fr" to "Eurosport 1")

        assertNull(french.match("DE| Eurosport 1"))
        assertNull(french.match("Eurosport 1", group = "DE| SPORT"))
        assertNull(french.match("Eurosport 1", tvgId = "Eurosport1.de"))
        assertNull(french.match("DE| Eurosport 1", group = "FR| SPORTS"), "its own hints disagree")
        assertNull(french.match("FR| Eurosport 1", group = "DE| SPORT"), "its own hints disagree")
        assertNull(french.match("EX-YU| Eurosport 1"), "France is not in the region")
        assertNull(guide("193" to "Eurosport 1 (FR)").match("DE| Eurosport 1"), "the guide says it in the name")
        assertNull(guide("193.fr" to "Eurosport 1 (BE)").match("FR| Eurosport 1"), "the guide contradicts itself")
    }

    /** Each way a channel of a guide can say it: one of its names speaks for the others. */
    @Test
    fun oneNameTellsTheCountryOfAllThoseOfItsChannel() {
        listOf("Eurosport 1 (FR)/Eurosport 1", "Eurosport 1/FR: Eurosport 1").forEach { names ->
            val guides = guide("193" to names)
            assertNull(guides.match("DE| Eurosport 1"), names)
            assertNull(guides.match("Eurosport 1", group = "DE| SPORT"), names)
            assertEquals(GuideMatch("guide", "193", NAME, 100), guides.match("FR| Eurosport 1"), names)
        }
        assertNull(guide("193" to "Eurosport 1/Eurosport 1 (FR)/Eurosport 1 (BE)").match("FR| Eurosport 1"))
    }

    /** `Al Jazeera (Arabic)` is a channel of its own: a region is never taken for the absence of any. */
    @Test
    fun aRegionOnOneSideOnlyIsRefused() {
        assertNull(guide("193" to "France 24 (Arabic)").match("France 24"))
        assertNull(guide("193" to "Al Jazeera").match("Al Jazeera (Arabic)"))
        assertNull(guide("AlJazeera.qa" to "Al Jazeera").match("Al Jazeera (Arabic)"))
        assertNull(guide("AlJazeeraArabic.qa" to "Al Jazeera (Arabic)").match("Al Jazeera", group = "QA| NEWS"))
        assertEquals("193", guide("193" to "Al Jazeera (Arabic)").idFor("ARAB| Al Jazeera Arabic"))
    }

    @Test
    fun aRegionAgreesWithItsCountriesWithoutConfirmingThem() {
        val guides = guide("HRT1.hr" to "HRT 1", "ArenaSport1.rs" to "Arena Sport 1")

        assertEquals(GuideMatch("guide", "HRT1.hr", NAME, 95), guides.match("EX-YU| HRT 1"))
        assertNull(guides.match("EX-YU| Arena Sports 1"))
    }

    /** What providers mean by their prefixes: three letters between delimiters, `AR` for Arabic channels. */
    @Test
    fun thePrefixesOfLabelsTellTheCountryAndLeaveTheName() {
        assertEquals("Canal5.mx", guide("Canal5.mx" to "Canal 5").idFor("|MEX| Canal 5"))
        assertNull(guide("Canal5.es" to "Canal 5").match("|MEX| Canal 5"))
        assertEquals(GuideMatch("guide", "AlJazeera.qa", NAME, 95), guide("AlJazeera.qa" to "Al Jazeera").match("|AR| Al Jazeera"))
        assertNull(guide("AlJazeera.ar" to "Al Jazeera").match("|AR| Al Jazeera"), "Argentina is not in the region")
    }

    /** Assumed: refusing it would refuse every guide whose identifiers say nothing. */
    @Test
    fun aGuideThatDoesNotSayItsCountryIsTrusted() {
        assertEquals(GuideMatch("guide", "193", NAME, 95), guide("193" to "Eurosport 1").match("DE| Eurosport 1"))
    }

    @Test
    fun severalChannelsOfOneNameAreRefusedUnlessTheCountryTellsThem() {
        val countries = guide("Eurosport1.fr" to "Eurosport 1", "Eurosport1.de" to "Eurosport 1", "193" to "Eurosport 1")
        assertNull(countries.match("Eurosport 1"))
        assertEquals("Eurosport1.de", countries.idFor("Eurosport 1", group = "DE| SPORT"))

        assertNull(guide("a.fr" to "France 3", "b.fr" to "France 3").match("FR| France 3"))
        val twoGuides = guide("RTL.fr" to "RTL", id = "first") + guide("RTL.de" to "RTL", id = "second")
        assertNull(twoGuides.match("RTL"))
        assertEquals("RTL.de", twoGuides.idFor("DE| RTL"))
    }

    @Test
    fun theVariantOfTheSameQualityIsTakenThenTheOneWithoutAny() {
        val guides = guide("TF1.fr" to "TF1", "TF1HD.fr" to "TF1 HD")
        assertEquals("TF1HD.fr", guides.idFor("TF1 HD"))
        assertEquals("TF1.fr", guides.idFor("TF1"))
        assertEquals("TF1.fr", guides.idFor("TF1 4K"))
        assertNull(guide("TF1HD.fr" to "TF1 HD", "TF14K.fr" to "TF1 4K").match("TF1"))
        assertNull(guide("RTL.fr" to "RTL", "RTLHD.de" to "RTL HD").match("RTL HD"), "not two qualities of one channel")
    }

    @Test
    fun aPluralApartNeedsTheSameCountry() {
        val guides = guide("beINSPORTS1.fr" to "beIN SPORTS 1")

        assertEquals(GuideMatch("guide", "beINSPORTS1.fr", NAME, 95), guides.match("FR| beIN Sport 1"))
        assertNull(guides.match("beIN Sport 1"))
        assertNull(guide("a.fr" to "Film 1", "b" to "Films 1").match("FR| Films 1"), "95 each: no clear margin")
    }

    @Test
    fun aNameWithoutALetterMatchesNothing() {
        val guides = guide("a" to "12", "b" to "", "c" to "HD", "d" to "FR|", "e" to "x".repeat(5_000))

        listOf("12", "", " ", "HD", "FR|", "---", "FR| 12", "x".repeat(5_000)).forEach { assertNull(guides.match(it), it.take(10)) }
        assertNull(GuideMatcher(emptyList()).match("TF1.fr", "TF1", null))
    }

    @Test
    fun theBestOfSeveralGuidesIsTakenThenTheFirst() {
        val first = guide("a" to "TF1", id = "first")
        val second = guide("TF1.fr" to "TF1", id = "second")

        assertEquals("first", (first + second).match("TF1")?.guideId)
        assertEquals("second", (second + first).match("TF1")?.guideId)
        assertEquals("second", (first + second).match("FR| TF1")?.guideId)
        val twice = guide("TF1.fr" to "x", id = "first") + guide("tf1.fr" to "x", id = "second")
        assertEquals("first", twice.match("TF1", tvgId = "tf1.fr")?.guideId)
    }

    /**
     * The measured set: what a French and Belgian list names its channels, against one guide. No
     * false positive is tolerated; the refusal rate is a fact to compare with, 5 of the 31 channels the
     * guide has (16 %), and moves only with a reason.
     */
    @Test
    fun noFalsePositiveOnTheReferenceSet() {
        val matcher = GuideMatcher(guide(*REFERENCE_GUIDE))
        val results = REFERENCE_LIST.map { (group, name, expected) ->
            Triple("$group / $name", expected, matcher.match(null, name, group)?.xmltvId)
        }

        assertEquals(emptyList(), results.filter { (_, expected, found) -> found != null && found != expected }, "false positives")
        val carried = results.filter { (_, expected, _) -> expected != null }
        assertEquals(31, carried.size)
        assertEquals(
            listOf("FR| TNT / RMC STORY TV", "FR| TNT / BFM", "FR| SPORTS / EUROSPORT 1 FR", "FR| SPORTS / EUROSPORT 2 VIP", "FR| BELGIQUE / Club RTL"),
            carried.filter { (_, _, found) -> found == null }.map { (channel, _, _) -> channel },
            "refused",
        )
    }

    private companion object {
        val REFERENCE_GUIDE = arrayOf(
            "TF1.fr" to "TF1", "TF1SeriesFilms.fr" to "TF1 Séries Films", "France2.fr" to "France 2", "France3.fr" to "France 3",
            "France5.fr" to "France 5", "Canal.fr" to "CANAL+", "CanalSport.fr" to "CANAL+ Sport", "M6.fr" to "M6",
            "M6Music.fr" to "M6 Music", "Arte.fr" to "Arte", "W9.fr" to "W9", "6ter.fr" to "6ter", "RMCStory.fr" to "RMC Story",
            "RMCDecouverte.fr" to "RMC Découverte", "BFMTV.fr" to "BFM TV", "LEquipe.fr" to "L'Équipe", "RTL9.fr" to "RTL 9",
            "beIN1.fr" to "beIN SPORTS 1", "beIN2.fr" to "beIN SPORTS 2", "Eurosport1.fr" to "Eurosport 1",
            "Eurosport2.fr" to "Eurosport 2", "CineEmotion.fr" to "Ciné+ Émotion", "TV5Monde.fr" to "TV5 Monde",
            "LaUne.be" to "La Une", "Tipik.be" to "Tipik", "RTLTVI.be" to "RTL-TVI", "ClubRTL.be" to "Club RTL",
            "LaTrois.be" to "La Trois", "VTM.be" to "VTM", "Een.be" to "Eén",
        )

        /** Group, name, identifier in the guide; null for a channel it does not have. */
        val REFERENCE_LIST = listOf(
            Triple("FR| TNT", "FR| TF1 FHD", "TF1.fr"),
            Triple("FR| TNT", "FR| TF1 SERIES FILMS HD", "TF1SeriesFilms.fr"),
            Triple("FR| TNT", "FR: France 2", "France2.fr"),
            Triple("FR| TNT", "FRANCE 3 HD", "France3.fr"),
            Triple("FR| TNT", "France 5 4K", "France5.fr"),
            Triple("FR| TNT", "Canal + HD", "Canal.fr"),
            Triple("FR| SPORTS", "CANAL+ SPORT FHD", "CanalSport.fr"),
            Triple("FR| TNT", "M6 [HD]", "M6.fr"),
            Triple("FR| MUSIQUE", "M6 MUSIC", "M6Music.fr"),
            Triple("FR| TNT", "ARTE (FR)", "Arte.fr"),
            Triple("FR| TNT", "W9 HEVC", "W9.fr"),
            Triple("FR| TNT", "6TER", "6ter.fr"),
            Triple("FR| TNT", "RMC STORY TV", "RMCStory.fr"),
            Triple("FR| TNT", "RMC Decouverte", "RMCDecouverte.fr"),
            Triple("FR| TNT", "BFM", "BFMTV.fr"),
            Triple("FR| SPORTS", "L’EQUIPE", "LEquipe.fr"),
            Triple("FR| TNT", "RTL9", "RTL9.fr"),
            Triple("FR| SPORTS", "BEIN SPORT 1 FHD", "beIN1.fr"),
            Triple("FR| SPORTS", "BeIN Sports 2", "beIN2.fr"),
            Triple("FR| SPORTS", "EUROSPORT 1 FR", "Eurosport1.fr"),
            Triple("FR| SPORTS", "FR - Eurosport 1 SD", "Eurosport1.fr"),
            Triple("FR| SPORTS", "EUROSPORT 2 VIP", "Eurosport2.fr"),
            Triple("FR| CINEMA", "CINE+ EMOTION", "CineEmotion.fr"),
            Triple("FR| TNT", "TV5MONDE", "TV5Monde.fr"),
            Triple("BE| GENERAL", "BE| La Une HD", "LaUne.be"),
            Triple("BE| GENERAL", "TIPIK", "Tipik.be"),
            Triple("BE| GENERAL", "RTL TVI FHD", "RTLTVI.be"),
            Triple("FR| BELGIQUE", "Club RTL", "ClubRTL.be"),
            Triple("BE| GENERAL", "La Trois", "LaTrois.be"),
            Triple("BE| VLAANDEREN", "VTM HD", "VTM.be"),
            Triple("BE| VLAANDEREN", "EEN", "Een.be"),
            Triple("FR| TNT", "TF1 +1", null),
            Triple("FR| TNT", "France 4", null),
            Triple("FR| CINEMA", "CANAL+ SERIES", null),
            Triple("FR| CINEMA", "CANAL+ CINEMA", null),
            Triple("FR| SPORTS", "BEIN SPORTS MAX 4", null),
            Triple("FR| SPORTS", "EUROSPORT", null),
            Triple("FR| TNT", "RTL", null),
            Triple("DE| SPORT", "DE| Eurosport 1 HD", null),
            Triple("DE| ALLGEMEIN", "ARTE", null),
            Triple("BE| GENERAL", "La Deux", null),
            Triple("BE| GENERAL", "VTM 2", null),
            Triple("CH| GENERAL", "RTS Un", null),
        )
    }
}
