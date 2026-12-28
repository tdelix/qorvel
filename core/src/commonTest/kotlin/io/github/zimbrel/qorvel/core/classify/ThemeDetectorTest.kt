package io.github.zimbrel.qorvel.core.classify

import io.github.zimbrel.qorvel.core.classify.ThemeOrigin.GROUP_OR_NAME
import io.github.zimbrel.qorvel.core.classify.ThemeOrigin.GUIDE_CATEGORY
import io.github.zimbrel.qorvel.core.classify.ThemeOrigin.PROVIDER_SECTION
import io.github.zimbrel.qorvel.core.classify.ThemeOrigin.UNDETERMINED
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ThemeDetectorTest {

    private val detector = ThemeDetector(ClassifyDictionaries.bundled)

    private data class Case(
        val group: String? = null,
        val name: String? = null,
        val categories: List<String> = emptyList(),
    )

    private fun detect(case: Case) = detector.detect(case.group, case.name, case.categories)

    private fun assertDetects(expected: ThemeDetection, vararg cases: Case) =
        cases.forEach { case -> assertEquals(expected, detect(case), "for $case") }

    private fun keyword(theme: String) = ThemeDetection(theme, GROUP_OR_NAME)

    private val none = ThemeDetection(null, UNDETERMINED)

    @Test
    fun knownCasesInTheFiveLanguagesKeepTheirThemeAndOrigin() {
        // The no-regression set: it only grows with reports, an expected value never changes.
        val table = listOf(
            // fr
            "FR| SPORTS" to "sport",
            "FR| Information" to "news",
            "FR| Jeunesse" to "kids",
            "FR| Cinéma" to "movies",
            "FR| Musique" to "music",
            "FR| Documentaires" to "documentary",
            // en
            "UK: News" to "news",
            "UK| Kids" to "kids",
            "US| Movies" to "movies",
            // nl
            "NL| Nieuws" to "news",
            "NL| Tekenfilms" to "kids",
            "NL| Voetbal" to "sport",
            // de
            "DE| Nachrichten" to "news",
            "DE| Fußball" to "sport",
            "DE| Doku" to "documentary",
            "DE| Kino" to "movies",
            // es
            "ES| Deportes" to "sport",
            "ES| Noticias" to "news",
            "ES| Infantil" to "kids",
            "ES| Películas" to "movies",
            "ES| Música" to "music",
        )
        table.forEach { (group, theme) -> assertDetects(keyword(theme), Case(group = group)) }
    }

    @Test
    fun theFiveLaterThemesHaveTheirKeywordsInTheFiveLanguages() {
        listOf(
            "FR| Divertissement" to "entertainment",
            "UK| Comedy" to "entertainment",
            "DE| Unterhaltung" to "entertainment",
            "UK| Series" to "series",
            "DE| Serien" to "series",
            "FR| Séries" to "series",
            "ES| Religión" to "religion",
            "NL| Geloof" to "religion",
            "FR| Téléachat" to "other",
            "ES| Teletienda" to "other",
            "FR| Généralistes" to "general",
            "NL| Algemeen" to "general",
        ).forEach { (group, theme) -> assertDetects(keyword(theme), Case(group = group)) }
        // The leftmost keyword: without the database, this one is told by its name.
        assertDetects(keyword("series"), Case(name = "TF1 Séries Films"))
        // Only the plural: the singular names football leagues.
        assertDetects(keyword("sport"), Case(name = "DAZN Serie A Sport"))
        assertDetects(none, Case(name = "Serie A"))
    }

    @Test
    fun caseAndAccentsDoNotMatter() {
        assertDetects(keyword("news"), Case(group = "FR| ACTUALITES"))
        assertDetects(keyword("kids"), Case(group = "ES| Ninos"), Case(group = "fr| dessins animes"))
        assertDetects(keyword("sport"), Case(group = "DE| Fussball"))
    }

    @Test
    fun aKeywordIsOnlyReadAtTheStartOfAWord() {
        assertDetects(keyword("sport"), Case(group = "DE| Sportschau"))
        assertDetects(none, Case(group = "Transport TV"))
        // "films" (movies) inside "Tekenfilms" is not read: the group stays kids.
        assertDetects(keyword("kids"), Case(group = "NL| Tekenfilms"))
    }

    @Test
    fun theGroupWinsOverTheNameAndTheLeftmostKeywordWinsInALabel() {
        assertDetects(keyword("sport"), Case(group = "FR| SPORTS", name = "Sky News"))
        assertDetects(keyword("sport"), Case(group = "|BE| RTBF", name = "beIN Sports 1"))
        assertDetects(keyword("news"), Case(group = "News & Sport"))
    }

    @Test
    fun theGuideCategoryIsOnlyReadWithoutAKeyword() {
        assertDetects(
            ThemeDetection("movies", GUIDE_CATEGORY),
            Case(group = "FR| Divers", name = "Télé locale", categories = listOf("Movie")),
        )
        assertDetects(keyword("sport"), Case(group = "FR| Sport", categories = listOf("News")))
        assertDetects(
            ThemeDetection("documentary", GUIDE_CATEGORY),
            Case(categories = listOf("Magazine", "Documentary")),
        )
    }

    @Test
    fun withoutAnyHintTheThemeIsUndetermined() {
        assertDetects(
            none,
            Case(),
            Case(group = "", name = "", categories = listOf("")),
            Case(group = "|BE| RTBF", name = "La Une"),
            Case(categories = listOf("Magazine", "Talk")),
        )
    }

    // --- the label of a section of the provider, the words of other languages, the categories of the guides

    private fun section(label: String) = detector.detect(section = label, group = null, name = null, guideCategories = emptyList())

    @Test
    fun theLabelOfASectionGivesItsThemeWithoutItsCountriesNorItsQualities() {
        listOf(
            "ENFANCE" to "kids",
            "SPORT EVENT" to "sport",
            "REGIONALI" to "regional",
            "RÉGIONALES HD" to "regional",
            "OUTRE-MER" to "regional",
            "DOKUS" to "documentary",
            "ÇOCUKLAR" to "kids",
            "КИНОКАНАЛЫ" to "movies",
            "|FR| INFO |FR|" to "news",
            "|AR| AFLAM FHD" to "movies",
            "|EX-YU| FILMSKI HD" to "movies",
            "AUTRES" to "other",
        ).forEach { (label, theme) -> assertEquals(ThemeDetection(theme, PROVIDER_SECTION), section(label), label) }
    }

    @Test
    fun aSectionThatNamesTwoThemesOrACountryOrABouquetGivesNone() {
        listOf("SPORT & CINÉMA", "HUMOR&SERIALE", "FILMES/SERIES", "FRANCE", "|FR| FRANCE FHD |FR|", "SKY ITALIA", "MOLOTOV CH.", "")
            .forEach { assertEquals(none, section(it), it) }
    }

    @Test
    fun theSectionComesBeforeTheGroupAndTheName() {
        assertEquals(ThemeDetection("kids", PROVIDER_SECTION), detector.detect("ENFANCE", "FR| Sport", "Alpha News", emptyList()))
        assertEquals(keyword("sport"), detector.detect("FRANCE", "FR| Sport", "Alpha News", emptyList()))
    }

    @Test
    fun aKeywordInsideALongerOneFoundAtTheSamePlaceIsNotOne() {
        assertDetects(keyword("kids"), Case(group = "JEUNESSE"))
        assertDetects(keyword("documentary"), Case(group = "DÉCOUVERTE"))
        assertDetects(keyword("entertainment"), Case(name = "Jeux et quiz"))
        // A short word is a whole word: not the start of another one.
        assertDetects(none, Case(name = "Doctor Fictive"), Case(name = "Jeudi Live Show"))
        assertDetects(keyword("documentary"), Case(name = "Fictive Docs"))
    }

    @Test
    fun theWordsAddedReadTheirThemeOneLanguageAtATime() {
        val table = listOf(
            // fr: singulars, catch-up and FAST channels, regional ones
            "Fictive Film" to "movies", "Téléfilm Fictive" to "movies", "Dessin animé 24/7" to "kids", "Le Journal Fictif" to "news",
            "Fictive Doc" to "documentary", "Action Max" to "movies", "Thriller 24" to "movies", "Polar Fictif" to "movies",
            "Comédie Plus" to "movies", "Western Fictif" to "movies", "Horreur Fictive" to "movies", "Novelas Fictive" to "series",
            "Crime Fictif" to "series", "Mystère Fictif" to "series", "Enquête Fictive" to "series", "Fictive Life" to "entertainment",
            "Famille Fictive" to "entertainment", "Family Fictive" to "entertainment", "Télé-réalité 24" to "entertainment",
            "Style de vie Fictif" to "entertainment", "Voyages Fictifs" to "documentary", "Gastro Fictif" to "documentary",
            "Nature Fictive" to "documentary", "Histoire Fictive" to "documentary", "Fictive Régionales" to "regional",
            "Outre-mer Fictif" to "regional", "Locales Fictives" to "regional", "Fictive Regional" to "regional",
            "Shopping Fictif" to "other", "Einkaufen Fictive" to "other", "Enfance Fictive" to "kids", "Humour Fictif" to "entertainment",
            // it
            "Calcio Fictive" to "sport", "Bambini Fictive" to "kids", "Notizie Fictive" to "news", "Intrattenimento Fictive" to "entertainment",
            "Cultura Fictive" to "documentary",
            // pt
            "Filmes Fictive" to "movies", "Desporto Fictive" to "sport", "Esporte Fictive" to "sport", "Novela Fictive" to "series",
            "Abertos Fictive" to "general",
            // tr
            "Spor Fictive" to "sport", "Filmler Fictive" to "movies", "Haberler Fictive" to "news", "Haber Fictive" to "news",
            "Çocuklar Fictive" to "kids", "Çocuk Fictive" to "kids", "Belgeseller Fictive" to "documentary", "Müzik Fictive" to "music",
            "Diyanet Fictive" to "religion", "Dizi Fictive" to "series", "Sinema Fictive" to "movies",
            // ru
            "Кино Fictive" to "movies", "Спорт Fictive" to "sport", "Музыка Fictive" to "music", "Познавательный Fictive" to "documentary",
            "Развлекательный Fictive" to "entertainment",
            // balkan
            "Filmski Fictive" to "movies", "Dokumentarni Fictive" to "documentary", "Sportski Fictive" to "sport", "Muzički Fictive" to "music",
            // Arabic, transliterated
            "Aflam Fictive" to "movies", "Musalsalat Fictive" to "series", "Aghani Fictive" to "music", "Akhbar Fictive" to "news",
            "Ekhbariya Fictive" to "news", "Mubasher Fictive" to "news", "Riyadiya Fictive" to "sport", "Atfal Fictive" to "kids",
            "Quran Fictive" to "religion", "Sunnah Fictive" to "religion",
            // Persian
            "Varzesh Fictive" to "sport", "Tamasha Fictive" to "movies", "Namayesh Fictive" to "movies", "Amoozesh Fictive" to "documentary",
            "Mostanad Fictive" to "documentary", "Khabar Fictive" to "news",
            // Albanian, Polish, Swahili
            "Lajme Fictive" to "news", "Fëmijë Fictive" to "kids", "Wiadomości Fictive" to "news", "Dzieci Fictive" to "kids",
            "Habari Fictive" to "news",
            // the names of competitions
            "Liga Fictive" to "sport", "Bundesliga Fictive" to "sport",
        )
        table.forEach { (name, theme) -> assertDetects(keyword(theme), Case(name = name)) }
    }

    @Test
    fun theWordsLeftOutForWhatTheyWouldWronglyReadGiveNothing() {
        // Given names, common nouns, a general channel: never a theme.
        listOf("CTV Fictive", "Noor Fictive", "Huda Fictive", "Safa Fictive", "God Fictive", "Zahra Fictive", "Mode Fictive", "Déco Fictive", "Cult Fictive")
            .forEach { assertDetects(none, Case(name = it)) }
        // The singular of the series stays a word of the guides only: it names football leagues.
        assertDetects(none, Case(name = "Serie A"))
    }

    @Test
    fun aCategoryOfTheGuideIsReadPieceByPiece() {
        listOf(
            "Série - Policier" to "series",
            "Dessin animé" to "kids",
            "Téléfilm" to "movies",
            "Movie / Drama" to "movies",
            "Show / Game show" to "entertainment",
            "Children's / Youth programmes" to "kids",
            "News / Current affairs" to "news",
            "Drama" to "series",
            "Film" to "movies",
        ).forEach { (category, theme) -> assertEquals(theme, detector.ofCategory(category), category) }
        assertNull(detector.ofCategory("Magazine"))
    }

    @Test
    fun theGenreAtTheHeadOfAProgrammeTextIsAKeywordFollowedByASeparator() {
        assertEquals("documentary", detector.genreOfText("Documentaire - Les volcans d'une île fictive"))
        assertEquals("series", detector.genreOfText("Série : épisode 4"))
        assertEquals("documentary", detector.genreOfText("Documentaire. Une rivière"))
        assertEquals("movies", detector.genreOfText("Film, drame fictif"))
        // No separator, a word that is no theme, a long head, a theme further on: nothing.
        listOf("Film de Noël fictif", "Film de Noël. Un conte fictif", "Magazine, les nouvelles", "Le grand film de la soirée - fictif", "Sport", null, "")
            .forEach { assertNull(detector.genreOfText(it), it) }
    }
}
