package io.github.zimbrel.qorvel.core.classify

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** How a channel of a list is found in the iptv-org database. Fictive channels, but for a few well-known names. */
class ChannelDatabaseFindTest {

    private val database = ChannelDatabase.read(
        channels = """
            id,name,alt_names,country,categories,is_nsfw
            TF1.fr,TF1,,FR,entertainment,
            TF1SeriesFilms.fr,TF1 Séries Films,,FR,movies,
            Lumiere.fr,Lumière,Lumière Télé,FR,general,
            Twin.fr,Twin,,FR,news,
            Twin.be,Twin,,BE,news,
            Echo.fr,Echo,,FR,music,
            Echo4K.fr,Echo 4K,,FR,music,
            One.be,One,TV One,BE,general,
            TVOne.it,TV One,,IT,general,
            Same.ir,Same,,IR,general,
            SAME.ir,Same Too,,IR,general,
            Night.de,Night,,DE,xxx;entertainment,1
        """.trimIndent(),
        list = "id,country,theme,adult\n",
        source = "",
        dictionaries = ClassifyDictionaries.bundled,
    )

    private fun find(tvgId: String? = null, guideId: String? = null, name: String? = null, country: String? = null) =
        database.find(tvgId, guideId, name, country)?.id

    @Test
    fun theIdIsReadWithoutCaseNorStreamSuffix() {
        assertEquals("TF1.fr", find(tvgId = "TF1.fr"))
        assertEquals("TF1.fr", find(tvgId = "tf1.fr"))
        assertEquals("TF1.fr", find(tvgId = "TF1.fr@SD"))
    }

    @Test
    fun theEntryFoundSaysItsCountryItsCategoriesInTheirOrderAndWhetherItIsAdult() {
        assertEquals(
            DatabaseChannel("Night.de", "DE", listOf("xxx", "entertainment"), isAdult = true),
            database.find(null, null, "Night", "DE"),
        )
    }

    @Test
    fun theIdOfTheGuideIsReadWhenTheTvgIdIsMissingOrUnknown() {
        assertEquals("TF1.fr", find(guideId = "TF1.fr"))
        assertEquals("TF1.fr", find(tvgId = "Unknown.fr", guideId = "tf1.fr"))
        // By id, the database wins over the country of the hints.
        assertEquals("TF1.fr", find(tvgId = "TF1.fr", country = "CH"))
    }

    @Test
    fun twoIdsThatOnlyDifferByCaseAreToldApartByTheExactCaseOnly() {
        assertEquals("SAME.ir", find(tvgId = "SAME.ir"))
        assertNull(find(tvgId = "same.ir"))
    }

    @Test
    fun theNameIsReadAsTheGuideMatchReadsIt() {
        assertEquals("TF1.fr", find(name = "FR| TF1 HD"))
        assertEquals("TF1SeriesFilms.fr", find(name = "TF1 Séries Films"))
        assertEquals("Lumiere.fr", find(name = "Lumiere Tele"))
        assertEquals("TF1.fr", find(tvgId = "", name = "TF1"))
    }

    @Test
    fun theCountryTellsApartAKeySeveralChannelsShare() {
        assertEquals("Twin.be", find(name = "Twin", country = "BE"))
        assertNull(find(name = "Twin"))
        assertNull(find(name = "Twin", country = "DE"))
        // Two channels of the detected country: never the first one found.
        assertNull(find(name = "Echo HD", country = "FR"))
    }

    @Test
    fun aChannelOfAnotherCountryThanTheDetectedOneIsNotFoundByName() {
        assertNull(find(name = "TF1", country = "BE"))
    }

    @Test
    fun theNameOfAChannelComesBeforeTheOtherNameOfAnother() {
        assertEquals("TVOne.it", find(name = "TV One"))
        assertEquals("One.be", find(name = "TV One", country = "BE"))
    }

    @Test
    fun nothingIsFoundForAnUnknownNameOrANameWithoutLetter() {
        assertNull(find(name = "Nowhere"))
        assertNull(find(name = "12"))
        assertNull(find())
    }

    // --- the channels the app's own list adds, or names otherwise

    @Test
    fun theOwnListAddsTheChannelsTheDatabaseLacksAndOtherNamesToThoseItHas() {
        val database = ChannelDatabase.read(
            channels = "id,name,alt_names,country,categories,is_nsfw\nBeta.ch,Beta,,CH,,\nGamma.de,Gamma,,DE,news,\n",
            list = "id,country,theme,adult,names\nBeta.ch,CH,regional,,Beta Eins;Bêta Un\nGamma.fr,FR,kids,,Gamma;Gamma Junior\n",
            source = "",
            dictionaries = ClassifyDictionaries.bundled,
        )
        fun find(tvgId: String?, name: String?, country: String?) = database.find(tvgId, null, name, country)?.id
        assertEquals("Beta.ch", find(null, "Beta Un HD", "CH"))
        assertEquals("Gamma.fr", find(null, "|FR| GAMMA FHD", "FR"))
        assertEquals("Gamma.fr", find("other_id", "Gamma Junior", "FR"))
        assertEquals("Gamma.fr", find("gamma.fr", null, null))
        assertEquals("Gamma.de", find(null, "Gamma", "DE"))
        assertEquals("kids", database.listed("Gamma.fr")?.theme)
        assertEquals(3, database.size)
        // Without any country, the name is still that of the channel of the database.
        assertEquals("Gamma.de", find(null, "Gamma", null))
        assertEquals("Gamma.fr", find(null, "Gamma Junior", null))
        val themeOf = { channel: DatabaseChannel -> database.listed(channel.id)?.theme ?: channel.categories.firstOrNull() }
        assertEquals(NearTheme("news", Nearness.OTHER_COUNTRY), database.near("Gamma.xx", "Gamma", DetectedPlace.Country("IT"), themeOf))
        assertEquals(NearTheme("news", Nearness.NETWORK), database.near(null, "Gamma Fictive", DetectedPlace.Undetermined, themeOf))
        assertEquals(NearTheme("kids", Nearness.NETWORK), database.near(null, "Gamma Fictive", DetectedPlace.Country("FR"), themeOf))
    }

    // --- the wider search, for the theme only, when the exact one finds nothing: fictive channels shaped as those of a provider, marks of
    // quality in the identifier, stream tags and language marks in the name.

    private val nearBase = ChannelDatabase.read(
        channels = """
            id,name,alt_names,country,categories,is_nsfw
            Alpha.fr,Alpha,,FR,general,
            KiddoJunior.es,Kiddo Junior,,ES,kids,
            KiddoJunior.pl,Kiddo Junior,,PL,kids,
            KiddoJunior.fr,Kiddo Junior Old,,,,
            GW.us,Geo Wild,,US,documentary,
            GWX.uk,Wild Geo,Geo Wild,GB,documentary,
            Mixed.it,Mixed,,IT,news,
            Mixed.de,Mixed,,DE,sports,
            Gamma.fr,Gamma Ciné,,FR,movies,
            GammaCine.be,Gamma Ciné,,BE,series,
            Delta.eg,Delta Drama,,EG,series,
            Network.br,Fictnet,,BR,general,
            Network2.br,Fictnet,,BR,general,
            Quiet.fr,Quiet,,FR,,
            Homonym.no,Homonym,,NO,religious,
            Zebra.fr,Zebra TV,,FR,kids,
            Zebra.dk,Zebra,,DK,news,
        """.trimIndent(),
        list = "id,country,theme,adult\n",
        source = "",
        dictionaries = ClassifyDictionaries.bundled,
    )
    private val categories = ClassifyDictionaries.bundled.themes.categories
    private val themeOf = { channel: DatabaseChannel -> channel.categories.firstNotNullOfOrNull { categories[it] } }

    private fun near(tvgId: String? = null, name: String? = null, place: DetectedPlace = DetectedPlace.Undetermined) =
        nearBase.near(tvgId, name, place, themeOf)

    private fun fr() = DetectedPlace.Country("FR")

    @Test
    fun anIdentifierWithAQualityMarkInItsStemIsTheChannelWithout() {
        assertEquals(NearTheme("general", Nearness.SAME_COUNTRY), near(tvgId = "AlphaFHD.fr", place = fr()))
        assertEquals(NearTheme("general", Nearness.SAME_COUNTRY), near(tvgId = "alphahd.fr@SD"))
    }

    @Test
    fun theSameStemInOtherCountriesGivesTheThemeTheyAllShareAsAnotherChannelMayHaveIt() {
        assertEquals(NearTheme("kids", Nearness.OTHER_COUNTRY), near(tvgId = "KiddoJunior.be", place = fr()))
        assertEquals(NearTheme("religion", Nearness.OTHER_COUNTRY), near(tvgId = "Homonym", name = "Homonym", place = fr()))
        assertEquals(NearTheme("religion", Nearness.OTHER_COUNTRY), near(tvgId = "HomonymHD.no", place = fr()))
        assertEquals(NearTheme("kids", Nearness.SAME_COUNTRY), near(tvgId = "KiddoJunior", place = DetectedPlace.Country("ES")))
        // Its quality mark apart, that of its country first.
        assertEquals(NearTheme("kids", Nearness.SAME_COUNTRY), near(tvgId = "ZebraHD.dk", place = fr()))
        // Those without a theme say nothing; two themes say nothing at all.
        assertNull(near(tvgId = "Mixed.fr"))
    }

    @Test
    fun theNameInItsCountryComesBeforeTheSameStemInAnother() {
        assertEquals(NearTheme("kids", Nearness.SAME_COUNTRY), near(tvgId = "Zebra.xx", name = "|FR| Zebra TV [VOD]", place = fr()))
    }

    @Test
    fun theStemReadAsANameFindsTheNamesOfTheDatabase() {
        assertEquals(NearTheme("documentary", Nearness.OTHER_COUNTRY), near(tvgId = "GEOWILD.ch"))
        assertEquals(NearTheme("documentary", Nearness.SAME_COUNTRY), near(tvgId = "GEOWILD.ch", place = DetectedPlace.Country("GB")))
    }

    @Test
    fun theNameWithoutItsStreamTagsIsLookedForInTheDetectedCountryFirst() {
        listOf("|FR| [M.TV] Gamma Ciné (DD+ 5.1)", "FR| Gamma Ciné HDR 50FPS", "|FR| |TNT| Gamma Ciné [VOD]").forEach { name ->
            assertEquals(NearTheme("movies", Nearness.SAME_COUNTRY), near(name = name, place = fr()), name)
        }
    }

    @Test
    fun aNameFoundInOtherCountriesOnlyIsLessSureAndNeedsThemAllToAgree() {
        assertEquals(NearTheme("kids", Nearness.OTHER_COUNTRY), near(name = "Kiddo Junior FHD", place = fr()))
        assertNull(near(name = "[VOD] Gamma Ciné", place = DetectedPlace.Country("DE")), "two themes in two countries")
        assertNull(near(name = "Mixed (French)"), "a name two themes share gives none")
    }

    @Test
    fun languageMarksAndAnUndelimitedCodeOfACountryOfTheRegionAreLeftOut() {
        val arab = DetectedPlace.Region("ARAB")
        assertEquals(NearTheme("series", Nearness.SAME_COUNTRY), near(name = "AR| Delta Drama EGY", place = arab))
        assertEquals(NearTheme("series", Nearness.SAME_COUNTRY), near(name = "Delta Drama (AR)", place = arab))
        assertEquals(NearTheme("movies", Nearness.SAME_COUNTRY), near(name = "Gamma Ciné (French)", place = fr()))
    }

    @Test
    fun aNetworkOfTheDatabaseFollowedByATownOrANumberGivesTheThemeOfAllItsChannels() {
        assertEquals(NearTheme("general", Nearness.NETWORK), near(name = "Fictnet Recife", place = DetectedPlace.Country("BR")))
        assertEquals(NearTheme("general", Nearness.NETWORK), near(name = "LATAM| Fictnet 2 HD", place = DetectedPlace.Region("LATAM")))
        assertNull(near(name = "Fictnet Recife", place = fr()), "a network of another country")
    }

    @Test
    fun aPlusOneIsAnotherChannelAndNothingWithoutAThemeIsFound() {
        // Not the same channel: only the network it belongs to tells its theme.
        assertEquals(NearTheme("general", Nearness.NETWORK), near(name = "Alpha +1", place = fr()))
        assertNull(near(tvgId = "Quiet.be", name = "Quiet", place = fr()))
        assertNull(near())
    }
}
