package io.github.zimbrel.qorvel.core.db

import io.github.zimbrel.qorvel.core.classify.AdultDictionary
import io.github.zimbrel.qorvel.core.classify.CasingDictionary
import io.github.zimbrel.qorvel.core.classify.ChannelDatabase
import io.github.zimbrel.qorvel.core.classify.ClassifyDictionaries
import io.github.zimbrel.qorvel.core.classify.CountryOrigin
import io.github.zimbrel.qorvel.core.classify.DictionaryParser
import io.github.zimbrel.qorvel.core.classify.ThemeOrigin
import io.github.zimbrel.qorvel.core.epg.GuideMatchMethod
import io.github.zimbrel.qorvel.core.model.SourceAddress
import io.github.zimbrel.qorvel.core.model.SourceType
import io.github.zimbrel.qorvel.core.net.Validators
import io.github.zimbrel.qorvel.core.refresh.SeparatorLines
import io.github.zimbrel.qorvel.core.secret.AesGcmCipher
import io.github.zimbrel.qorvel.core.secret.CipherSecretVault
import io.github.zimbrel.qorvel.core.sources.ReadCategory
import io.github.zimbrel.qorvel.core.sources.ReadChannel
import io.github.zimbrel.qorvel.core.sources.StreamRef
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/** The country and the theme stored with each channel, and when they are looked for again. Fictive values only. */
class ChannelClassifierTest {

    private val driver = RecordingDriver(inMemoryDriver())
    private val database = createDatabase(driver)
    private val testScope = TestScope()
    private val io = StandardTestDispatcher(testScope.testScheduler)
    private val clock = FixedClock(FIXED_INSTANT)
    private val vault = CipherSecretVault.memoryOnly(AesGcmCipher.sessionKey(), io)
    private val sources = SourceStore(database, clock)
    private val matches = EpgMatchStore(database, io)
    private val guides = GuideStore(database, vault, matches, clock, io)
    private val channels = ChannelStore(database, vault, io)
    private val classifier = classifier()

    /** Without the channel database by default: what these tests look at is told by the other hints. */
    private fun classifier(dictionaries: ClassifyDictionaries = ClassifyDictionaries.bundled, base: ChannelDatabase = NO_BASE) =
        ChannelClassifier(database, DeviceSettingStore(database, clock), io, channelDatabase = { base }) { dictionaries }

    @AfterTest
    fun closeDriver() = driver.close()

    private fun test(body: suspend TestScope.() -> Unit) = testScope.runTest { body() }

    private suspend fun addSource(vararg list: ReadChannel): String {
        val id = sources.add(SourceType.XTREAM, "Fictive", SourceAddress("example.invalid"))
        import(id, *list)
        return id
    }

    private suspend fun import(source: String, vararg list: ReadChannel) {
        channels.replaceCache(source, GROUPS, list.toList())
        matches.rematch(source)
    }

    private fun channel(
        key: String,
        name: String = "Channel $key",
        tvgId: String? = null,
        group: String? = null,
        country: String? = null,
        language: String? = null,
        section: String? = null,
        isRadio: Boolean = false,
    ) = ReadChannel(
        key = key, name = name, tvgId = tvgId, groupKey = group, tvgCountry = country, tvgLanguage = language, stream = StreamRef.ProviderId(key),
        section = section, isRadio = isRadio,
    )

    /** A guide of [source] whose channel [xmltvId] has one programme per item of [programmes]: its categories, one per line. */
    private suspend fun addGuide(source: String, xmltvId: String = "one", programmes: List<String?> = emptyList()): String {
        val guide = guides.add("http://example.invalid/guide.xml")
        putContent(guide, xmltvId, programmes)
        assertTrue(guides.link(source, guide, GuideOrigin.MANUAL))
        return guide
    }

    private fun putContent(owner: String, xmltvId: String, programmes: List<String?>) {
        database.epgChannelQueries.insert(owner, xmltvId, xmltvId.substringBefore('.'))
        val channel = database.epgChannelQueries.selectIds(owner).executeAsList().single { it.xmltv_id == xmltvId }.id
        val first = (database.programmeQueries.selectLastId().executeAsOne().max ?: 0L) + 1
        programmes.forEachIndexed { index, categories ->
            database.programmeQueries.insert(first + index, channel, index.toLong(), null, categories, null)
        }
    }

    /** Puts another content in [guide], as its import does. */
    private suspend fun importGuide(guide: String, xmltvId: String, programmes: List<String?>) {
        val staged = GuideImport(guide, database.epgSourceQueries.selectById(guide).executeAsOne().url_cipher, offsetMinutes = 0)
        putContent(staged.contentId, xmltvId, programmes)
        val swap = matches.putInPlace(staged, emptyMap(), anyway = true) { GuideContentStore(database, io).swap(staged, clock.now(), Validators.NONE) }
        assertTrue(swap is GuideSwap.Done)
    }

    /** Country, its origin, theme, its origin, by channel. */
    private fun stored(source: String): Map<String, List<String?>> =
        driver.rows("SELECT key, country, country_origin, theme, theme_origin FROM channel WHERE source_id = '$source' ORDER BY key")
            .associate { it.first()!! to it.drop(1) }

    private fun theme(source: String, key: String = "1") = stored(source).getValue(key).drop(2)

    private suspend fun stoppedBeforeMatching(change: suspend () -> Unit) {
        driver.beforeRead = { if ("display_names" in it) error("stopped") }
        assertFailsWith<IllegalStateException> { change() }
        driver.beforeRead = null
    }

    private fun due(): List<String?> = driver.rows("SELECT source_id FROM classification_due ORDER BY source_id").map { it.single() }

    private fun written(): Int = driver.statements.count { it.startsWith("UPDATE channel SET country") }

    // --- what is found

    @Test
    fun eachChannelKeepsItsCountryAndItsThemeWithWhatToldThem() = test {
        val source = addSource(
            channel("attribute", country = "be", tvgId = "x.fr", group = "sport"),
            channel("id", tvgId = "x.fr", group = "sport"),
            channel("label", group = "sport"),
            channel("name", name = "UK: News"),
            channel("language", language = "French"),
            channel("region", name = "LATAM - Deportes"),
            channel("nothing", group = "absent"),
        )
        assertEquals(setOf(List<String?>(4) { null }), stored(source).values.toSet(), "not looked for yet")

        classifier.classifyDue()

        assertEquals(
            mapOf(
                "attribute" to listOf("BE", "TVG_COUNTRY", "sport", "GROUP_OR_NAME"),
                "id" to listOf("FR", "EPG_ID_SUFFIX", "sport", "GROUP_OR_NAME"),
                "label" to listOf("DE", "GROUP_OR_NAME", "sport", "GROUP_OR_NAME"),
                "language" to listOf("FR", "TVG_LANGUAGE", null, "UNDETERMINED"),
                "name" to listOf("GB", "GROUP_OR_NAME", "news", "GROUP_OR_NAME"),
                "nothing" to listOf(null, "UNDETERMINED", null, "UNDETERMINED"),
                "region" to listOf("LATAM", "GROUP_OR_NAME", "sport", "GROUP_OR_NAME"),
            ),
            stored(source),
        )
        assertEquals(CountryOrigin.TVG_COUNTRY to ThemeOrigin.GROUP_OR_NAME, database.channelQueries.selectByKey(source, "attribute").executeAsOne().let { it.country_origin to it.theme_origin })
        assertEquals(emptyList(), due())
    }

    @Test
    fun theGuideOfAChannelTellsItsCountryByItsIdentifier() = test {
        val source = addSource(channel("1", name = "Une"))
        val guide = guides.add("http://example.invalid/guide.xml")
        putContent(guide, "Une.be", emptyList())

        guides.link(source, guide, GuideOrigin.MANUAL)
        classifier.classifyDue()

        assertEquals(listOf("BE", "EPG_ID_SUFFIX"), stored(source).getValue("1").take(2))
    }

    /** A general channel has its news and its films: neither is what it shows. */
    @Test
    fun theThemeOfTheGuideIsThatOfMoreThanHalfOfTheProgrammes() = test {
        val cases = listOf(
            listOf("Sport", "Magazine\nSport", "Film") to "sport",
            listOf("Sport", "News") to null,
            listOf("Sport", "Magazine", "Série") to null,
            // One that tells nothing counts: a guide may only tell its films.
            listOf("Movie", null, null) to null,
            // The first one known is that of the programme; the others do not count.
            listOf("Documentary\nSport", "Documentary\nSport") to "documentary",
            // Two ways to say it.
            listOf("Movies", "Cinéma", "Série") to "movies",
            // The later themes are told by the guide too.
            listOf("Series", "Séries", "News") to "series",
            emptyList<String>() to null,
        )
        cases.forEachIndexed { index, (programmes, expected) ->
            val source = addSource(channel("1", tvgId = "one"))
            addGuide(source, programmes = programmes)

            classifier.classifyDue()

            val origin = if (expected == null) "UNDETERMINED" else "GUIDE_CATEGORY"
            assertEquals(listOf(expected, origin), theme(source), "case $index")
        }
    }

    @Test
    fun theGroupAndTheNameComeBeforeTheGuide() = test {
        val source = addSource(channel("1", tvgId = "one", group = "sport"), channel("2", name = "Kids", tvgId = "one"))
        addGuide(source, programmes = listOf("News"))

        classifier.classifyDue()

        assertEquals(listOf("sport", "GROUP_OR_NAME"), theme(source))
        assertEquals(listOf("kids", "GROUP_OR_NAME"), theme(source, "2"))
    }

    // --- when it is looked for again

    @Test
    fun aGuideImportedAgainTellsAnotherThemeToTheSameMatches() = test {
        val source = addSource(channel("1", tvgId = "one"), channel("2", tvgId = "two"), channel("3", group = "sport"))
        val guide = addGuide(source, programmes = listOf("Sport"))
        classifier.classifyDue()
        val matched = matches.matches(source)
        driver.statements.clear()

        importGuide(guide, "one", listOf("News"))
        classifier.classifyDue()

        assertEquals(matched, matches.matches(source))
        assertEquals(listOf("news", "GUIDE_CATEGORY"), theme(source))
        assertEquals(1, written(), "the only channel that changes")
    }

    @Test
    fun nothingIsWrittenWhenNothingChanges() = test {
        val source = addSource(channel("1", tvgId = "one"), channel("2", group = "sport"))
        val guide = addGuide(source, programmes = listOf("Sport"))
        classifier.classifyDue()
        val before = stored(source)
        driver.statements.clear()

        importGuide(guide, "one", listOf("Sport"))
        assertEquals(listOf<String?>(source), due())
        classifier.classifyDue()

        assertEquals(before, stored(source))
        assertEquals(0, written())
        assertEquals(emptyList(), due())
    }

    @Test
    fun aGuideThatServesAnotherSourceLeavesThisOneAlone() = test {
        val source = addSource(channel("1", tvgId = "one"))
        val other = addSource(channel("1", tvgId = "one"))
        val guide = addGuide(source, programmes = listOf("Sport"))
        classifier.classifyDue()

        importGuide(guide, "one", listOf("News"))

        assertEquals(listOf<String?>(source), due())
        classifier.classifyDue()
        assertEquals(listOf(null, "UNDETERMINED"), theme(other))
    }

    /** Asked for where the match goes: the matching that follows may never come. */
    @Test
    fun aGuideTakenAwayTakesItsThemeAlong() = test {
        val source = addSource(channel("1", tvgId = "one"))
        val guide = addGuide(source, programmes = listOf("Sport"))
        classifier.classifyDue()

        stoppedBeforeMatching { guides.unlink(source, guide) }
        assertEquals(listOf<String?>(source), due())
        classifier.classifyDue()
        assertEquals(listOf(null, "UNDETERMINED"), theme(source))

        guides.link(source, guide, GuideOrigin.MANUAL)
        classifier.classifyDue()
        assertEquals(listOf("sport", "GUIDE_CATEGORY"), theme(source))

        stoppedBeforeMatching { guides.delete(guide) }
        assertEquals(listOf<String?>(source), due())
        classifier.classifyDue()
        assertEquals(listOf(null, "UNDETERMINED"), theme(source))
    }

    @Test
    fun anImportOfTheSourceKeepsWhatWasFoundUntilItIsLookedForAgain() = test {
        val source = addSource(channel("1", tvgId = "one"), channel("2", country = "FR"))
        addGuide(source, programmes = listOf("Sport"))
        classifier.classifyDue()
        val before = stored(source)

        channels.replaceCache(source, GROUPS, listOf(channel("1", tvgId = "one"), channel("2", country = "BE"), channel("3")))

        assertEquals(before + ("3" to List(4) { null }), stored(source))
        assertEquals(listOf<String?>(source), due())
        driver.statements.clear()
        classifier.classifyDue()
        assertEquals("BE", stored(source).getValue("2").first())
        assertEquals(before.getValue("1"), stored(source).getValue("1"))
        assertEquals(2, written())
    }

    /** Another provider gives the same numbers to other channels, and what plays may hold the classifier back for hours. */
    @Test
    fun anotherChannelUnderTheSameKeyDoesNotTakeWhatWasFound() = test {
        val source = addSource(channel("1", name = "FR| Sport 1"), channel("2", name = "FR| Sport 2"))
        classifier.classifyDue()
        val before = stored(source)
        assertEquals(listOf("FR", "sport"), before.getValue("1").let { listOf(it[0], it[2]) })

        channels.replaceCache(source, GROUPS, listOf(channel("1", name = "BE| News"), channel("2", name = "FR| Sport 2")))

        assertEquals(mapOf("1" to List(4) { null }, "2" to before.getValue("2")), stored(source))
    }

    @Test
    fun aDeletedSourceIsNotLookedAtAgain() = test {
        val source = addSource(channel("1"))
        assertEquals(listOf<String?>(source), due())

        sources.delete(source)
        assertEquals(emptyList(), due())

        matches.rematch(source)
        assertEquals(emptyList(), due(), "a matching that was running")
    }

    /** Variant key, declared rank and quality label, by channel. */
    private fun variants(source: String): Map<String, List<String?>> =
        driver.rows("SELECT key, variant_key, variant_rank, variant_quality FROM channel WHERE source_id = '$source' ORDER BY key")
            .associate { it.first()!! to it.drop(1) }

    /** The qualities of a channel share a key; what was found is written once, and again for every source when the rules change. */
    @Test
    fun theQualitiesOfAChannelShareAKeyWrittenOnce() = test {
        val source = addSource(channel("1", name = "|FR| Hexa FHD"), channel("2", name = "|FR| Hexa HD"), channel("3", name = "|FR| Hexa SD"), channel("4", name = "|FR| Hexa +1"))
        classifier.classifyDue()
        val found = variants(source)
        assertEquals(1, found.values.take(3).map { it[0] }.toSet().size, "one key for the three qualities")
        assertNotEquals(found.getValue("1")[0], found.getValue("4")[0])
        assertEquals(listOf("2", "4", "8"), found.values.take(3).map { it[1] }, "FHD before HD before SD")
        assertEquals(listOf("FHD", "HD", "SD", null), found.values.map { it[2] })

        driver.statements.clear()
        classifier.classifyDue()
        assertTrue(driver.statements.none { it.startsWith("UPDATE channel SET") }, "nothing written again")

        driver.execute(null, "UPDATE channel SET variant_key = NULL, variant_rank = 6, variant_quality = NULL", 0)
        driver.execute(null, "UPDATE device_setting SET value = 'older rules' WHERE key = 'classification_rules'", 0)
        classifier().classifyDue()
        assertEquals(found, variants(source))
    }

    private fun shownNames(source: String): Map<String, String?> =
        driver.rows("SELECT key, shown_name FROM channel WHERE source_id = '$source' ORDER BY key").associate { it.first()!! to it[1] }

    /**
     * The name the lists show is read with the rest, from the names stored: a list kept from before has its own at the first start of the
     * app that reads them, without any request, and once only.
     */
    @Test
    fun theNameShownIsWrittenWithTheRestAndReadAgainOnceFromTheStoredNames() = test {
        val source = addSource(channel("1", name = "|FR| Hexa FHD"), channel("2", name = "Hepta"), channel("3", name = "|AF| Octa (Senegal) HD"))
        classifier.classifyDue()
        val found = mapOf("1" to "Hexa", "2" to null, "3" to "Octa (Senegal)")
        assertEquals(found, shownNames(source))
        assertEquals(listOf("|FR| Hexa FHD", "Hepta", "|AF| Octa (Senegal) HD"), driver.rows("SELECT name FROM channel ORDER BY key").map { it.single() })

        // As a list stored by the version before: no name shown, other rules.
        driver.execute(null, "UPDATE channel SET shown_name = NULL", 0)
        driver.execute(null, "UPDATE device_setting SET value = 'older rules' WHERE key = 'classification_rules'", 0)
        driver.statements.clear()
        classifier().classifyDue()
        assertEquals(found, shownNames(source))

        driver.statements.clear()
        classifier().classifyDue()
        assertTrue(driver.statements.none { it.startsWith("UPDATE channel") }, "nothing written again")
    }

    /**
     * A name delivered all in capitals is shown as one writes it, its acronyms kept; one in mixed case as it is. A list stored by the version
     * before, which showed it in capitals, is read again once at the first start, without any request.
     */
    @Test
    fun aNameInCapitalsIsShownAsOneWritesItAndReadAgainOnce() = test {
        val source = addSource(channel("1", name = "|FR| HEXA SPORT 2 FHD"), channel("2", name = "HEPTA XTV"), channel("3", name = "Octa NONA"))
        classifier.classifyDue()
        val found = mapOf("1" to "Hexa Sport 2", "2" to "Hepta XTV", "3" to null)
        assertEquals(found, shownNames(source))

        driver.execute(null, "UPDATE channel SET shown_name = 'HEXA SPORT 2' WHERE key = '1'", 0)
        driver.execute(null, "UPDATE channel SET shown_name = NULL WHERE key = '2'", 0)
        driver.execute(null, "UPDATE device_setting SET value = 'older rules' WHERE key = 'classification_rules'", 0)
        classifier().classifyDue()
        assertEquals(found, shownNames(source))

        // A word added to the house list has every source read again.
        val bundled = ClassifyDictionaries.bundled
        val house = ClassifyDictionaries(
            bundled.countries, bundled.regions, bundled.themes, bundled.languages, bundled.adult, bundled.generalists, CasingDictionary(1, listOf("HEXA")),
        )
        classifier(house).classifyDue()
        assertEquals(found + ("1" to "HEXA Sport 2"), shownNames(source))
    }

    /** An update of the app brings other words; a database of a version that had no theme has none noted. */
    @Test
    fun otherDictionariesHaveEverySourceClassifiedAgainOnce() = test {
        val source = addSource(channel("1", name = "Bricolage"))
        classifier.classifyDue()
        assertEquals(listOf(null, "UNDETERMINED"), theme(source))
        val other = addSource(channel("1", name = "Bricolage"), channel("2"))
        val bundled = ClassifyDictionaries.bundled
        val themes = bundled.themes.copy(themes = bundled.themes.themes + ("diy" to mapOf("fr" to listOf("bricolage"))))
        val updated = ClassifyDictionaries(bundled.countries, bundled.regions, themes, bundled.languages, bundled.adult)

        classifier(updated).classifyDue()
        assertEquals(listOf("diy", "GROUP_OR_NAME"), theme(source))
        assertEquals(listOf("diy", "GROUP_OR_NAME"), theme(other))
        assertEquals(emptyList(), due())

        driver.statements.clear()
        classifier(updated).classifyDue()
        assertTrue(driver.statements.none { "epg_match" in it }, "nothing is read again")

        driver.execute(null, "DELETE FROM device_setting", 0)
        driver.execute(null, "UPDATE channel SET theme = NULL, theme_origin = NULL", 0)
        classifier(updated).classifyDue()
        assertEquals(listOf("diy", "GROUP_OR_NAME"), theme(source))
    }

    // --- the channel database

    @Test
    fun aChannelOfTheDatabaseTakesItsCountryAndTheThemeOfItsFirstCategory() = test {
        val source = addSource(
            channel("id", tvgId = "BBCOne.uk@SD"),
            channel("nameless", tvgId = "Rai1.it"),
            channel("first", tvgId = "Night.de"),
            channel("unknown", tvgId = "Newcomer.es"),
            channel("kosovo", tvgId = "Kosova.xk", country = "AL"),
            channel("absent", name = "UK: News"),
        )
        classifier(base = BASE).classifyDue()

        assertEquals(
            mapOf(
                "absent" to listOf("GB", "GROUP_OR_NAME", "news", "GROUP_OR_NAME"),
                "first" to listOf("DE", "IPTV_ORG", "movies", "IPTV_ORG"),
                "id" to listOf("GB", "IPTV_ORG", "general", "IPTV_ORG"),
                // A database without country leaves it to the other hints.
                "kosovo" to listOf("AL", "TVG_COUNTRY", "general", "IPTV_ORG"),
                // Without a category that tells a theme, the following rules do.
                "nameless" to listOf("IT", "IPTV_ORG", null, "UNDETERMINED"),
                // A category of a later database is passed over.
                "unknown" to listOf("ES", "IPTV_ORG", "news", "IPTV_ORG"),
            ),
            stored(source),
        )
    }

    @Test
    fun theDatabaseComesBeforeTheAttributesOfTheList() = test {
        val source = addSource(channel("1", tvgId = "TF1.fr", country = "CH", group = "CH| Sport"))
        classifier(base = BASE).classifyDue()
        assertEquals(listOf("FR", "IPTV_ORG", "general", "QORVEL_LIST"), stored(source).getValue("1"))
    }

    @Test
    fun theOwnListComesBeforeTheDatabaseForTheChannelsItNames() = test {
        val source = addSource(
            channel("tf1", tvgId = "TF1.fr@SD"),
            channel("france2", name = "FR| France 2 HD"),
            channel("moved", tvgId = "AraBel.fr"),
        )
        classifier(base = BASE).classifyDue()

        assertEquals(
            mapOf(
                "france2" to listOf("FR", "IPTV_ORG", "general", "QORVEL_LIST"),
                "moved" to listOf("BE", "QORVEL_LIST", "general", "QORVEL_LIST"),
                "tf1" to listOf("FR", "IPTV_ORG", "general", "QORVEL_LIST"),
            ),
            stored(source),
        )
    }

    /** A provider that reuses the guide of a channel of another country: the database tells what it is, not where. */
    @Test
    fun aPrefixOfTheNameOpposedToTheDatabaseKeepsItsCountryAndTakesTheRest() = test {
        val source = addSource(
            channel("reused", tvgId = "Eagle.fr", name = "|DE| Eagle"),
            channel("region", tvgId = "AlJazeera.qa", name = "|AR| Al Jazeera"),
            channel("named", name = "|AR| Newcomer"),
            channel("listed", tvgId = "TF1.fr", name = "|DE| TF1"),
        )
        classifier(base = BASE).classifyDue()

        assertEquals(listOf("DE", "GROUP_OR_NAME", "movies", "IPTV_ORG"), stored(source).getValue("reused"))
        assertEquals(listOf<String?>("reused"), adults(source))
        // A country of the region of the prefix is the more precise one.
        assertEquals(listOf("QA", "IPTV_ORG", "news", "IPTV_ORG"), stored(source).getValue("region"))
        // Found by its name alone, which a region does not tell apart.
        assertEquals(listOf("ARAB", "GROUP_OR_NAME", "news", "IPTV_ORG"), stored(source).getValue("named"))
        // The country the app's own list corrects gives way too.
        assertEquals(listOf("DE", "GROUP_OR_NAME", "general", "QORVEL_LIST"), stored(source).getValue("listed"))
    }

    @Test
    fun thePrefixesOfLabelsHaveEverySourceClassifiedAgainOnce() = test {
        val source = addSource(channel("1", name = "|MEX| Canal"))
        val bundled = ClassifyDictionaries.bundled
        val before = ClassifyDictionaries(
            bundled.countries.copy(alpha3 = emptyMap()), bundled.regions.copy(labels = emptyMap()), bundled.themes, bundled.languages, bundled.adult, bundled.generalists,
        )
        classifier(before).classifyDue()
        assertEquals(listOf(null, "UNDETERMINED"), stored(source).getValue("1").take(2))

        classifier().classifyDue()
        assertEquals(listOf("MX", "GROUP_OR_NAME"), stored(source).getValue("1").take(2))
        driver.statements.clear()
        classifier().classifyDue()
        assertEquals(0, written())
    }

    @Test
    fun theDatabaseAddsToWhatMakesAChannelAdultAndNeverTakesItAway() = test {
        val source = addSource(
            channel("category", tvgId = "Night.de"),
            channel("flag", tvgId = "Late.de"),
            channel("listed", tvgId = "Nuit.fr"),
            channel("told", tvgId = "BBCOne.uk").copy(adult = true),
            channel("named", tvgId = "BBCOne.uk", name = "XXX 1"),
            channel("plain", tvgId = "BBCOne.uk"),
        )
        classifier(base = BASE).classifyDue()

        assertEquals(listOf<String?>("category", "flag", "listed", "named", "told"), adults(source))
        // is_nsfw without a category: the theme comes from the following rules.
        assertEquals(listOf(null, "UNDETERMINED"), theme(source, "flag"))
    }

    @Test
    fun anotherDatabaseHasEverySourceClassifiedAgainOnce() = test {
        val source = addSource(channel("1", tvgId = "TF1.fr"))
        classifier().classifyDue()
        assertEquals(listOf(null, "UNDETERMINED"), theme(source))

        classifier(base = BASE).classifyDue()
        assertEquals(listOf("general", "QORVEL_LIST"), theme(source))
        assertEquals(emptyList(), due())

        driver.statements.clear()
        classifier(base = BASE).classifyDue()
        assertEquals(0, written(), "nothing is classified again")
        assertTrue(driver.statements.none { "classification_due" in it && it.startsWith("INSERT") })

        // The same channels from another commit of the database.
        classifier(base = base(source = "commit other")).classifyDue()
        assertTrue(driver.statements.any { "classification_due" in it && it.startsWith("INSERT") }, "classified again")
        // Another list of its own too.
        driver.statements.clear()
        classifier(base = base(list = LIST.replace("TF1.fr,FR,general,", "TF1.fr,FR,entertainment,"))).classifyDue()
        assertEquals(listOf("entertainment", "QORVEL_LIST"), theme(source))
    }

    // --- the large general channels

    @Test
    fun theListOfGeneralChannelsComesAfterTheOwnListAndBeforeTheDatabase() = test {
        val source = addSource(
            channel("absent", name = "France 3 Alpes"),
            channel("nameless", tvgId = "SRF1.ch", name = "SRF 1"),
            channel("own", tvgId = "RTLTVI.be", name = "RTL-TVI"),
            channel("categorised", tvgId = "Canale5.it", name = "IT| Canale 5"),
            channel("elsewhere", tvgId = "TV8.md", name = "TV8"),
            channel("keyword", group = "UK| News", name = "BBC One"),
            channel("hinted", country = "JP", name = "STV"),
        )
        classifier(base = BASE).classifyDue()

        val stored = stored(source)
        assertEquals(listOf("regional", "GENERALIST_LIST"), stored.getValue("absent").drop(2))
        assertEquals(listOf("CH", "IPTV_ORG", "general", "GENERALIST_LIST"), stored.getValue("nameless"))
        assertEquals(listOf("BE", "IPTV_ORG", "general", "QORVEL_LIST"), stored.getValue("own"))
        // The database says entertainment: the list names it a general channel, the database keeps telling its country.
        assertEquals(listOf("IT", "IPTV_ORG", "general", "GENERALIST_LIST"), stored.getValue("categorised"))
        // A name of the list that is that of a channel of another country.
        assertEquals(listOf("MD", "IPTV_ORG", "news", "IPTV_ORG"), stored.getValue("elsewhere"))
        assertEquals(listOf("GB", "IPTV_ORG", "general", "GENERALIST_LIST"), stored.getValue("keyword"))
        // Out of the database, the country its hints tell is another one.
        assertEquals("JP", stored.getValue("hinted")[0])
        assertNotEquals("GENERALIST_LIST", stored.getValue("hinted")[3])
    }

    @Test
    fun theListOfGeneralChannelsComesBeforeTheGuide() = test {
        val source = addSource(channel("1", tvgId = "one", name = "ZDF"))
        addGuide(source, programmes = List(60) { "Sport" } + List(40) { "Magazine" })
        classifier().classifyDue()
        assertEquals(listOf("general", "GENERALIST_LIST"), theme(source))
    }

    /** A general channel shows a bit of everything, none of it most. */
    @Test
    fun aGuideOfProgrammesOfAllKindsMakesAGeneralChannel() = test {
        fun guide(vararg counts: Pair<String, Int>) = counts.flatMap { (category, count) -> List(count) { category } }
        val cases = listOf(
            guide("News" to 15, "Kids" to 10, "Movie" to 8, "Magazine" to 67) to listOf("general", "GUIDE_MIX"),
            guide("Sport" to 60, "Magazine" to 40) to listOf("sport", "GUIDE_CATEGORY"),
            guide("Sport" to 40, "News" to 5, "Magazine" to 55) to listOf(null, "UNDETERMINED"),
            // Too little of the guide tells its kind.
            guide("News" to 5, "Movie" to 3, "Magazine" to 92) to listOf(null, "UNDETERMINED"),
            guide("News" to 4, "Movie" to 4) to listOf(null, "UNDETERMINED"),
            // Enough programmes tell their kind, too small a part of the guide.
            guide("News" to 6, "Movie" to 6, "Magazine" to 88) to listOf(null, "UNDETERMINED"),
        )
        cases.forEachIndexed { index, (programmes, expected) ->
            val source = addSource(channel("1", tvgId = "one"))
            addGuide(source, programmes = programmes)
            classifier.classifyDue()
            assertEquals(expected, theme(source), "case $index")
        }
    }

    @Test
    fun theListOfGeneralChannelsHasEverySourceClassifiedAgainOnce() = test {
        val source = addSource(channel("1", name = "BBC One Fictive"))
        val bundled = ClassifyDictionaries.bundled
        classifier(ClassifyDictionaries(bundled.countries, bundled.regions, bundled.themes, bundled.languages, bundled.adult)).classifyDue()
        assertEquals(listOf(null, "UNDETERMINED"), theme(source))

        classifier().classifyDue()
        assertEquals(listOf("general", "GENERALIST_LIST"), theme(source))
        driver.statements.clear()
        classifier().classifyDue()
        assertEquals(0, written())
    }

    /** The channels and the groups that are adult ones by what they say. */
    private fun adults(source: String): List<String?> =
        driver.rows("SELECT key FROM channel WHERE source_id = '$source' AND adult_found = 1 ORDER BY key").map { it.single() }

    private fun adultGroups(source: String): List<String?> =
        driver.rows("SELECT key FROM provider_group WHERE source_id = '$source' AND adult_found = 1 ORDER BY key").map { it.single() }

    /** Told with the import itself: what plays may hold the classifier back for hours. */
    @Test
    fun anAdultChannelOrGroupIsKnownAsSoonAsItIsImported() = test {
        val source = addSource()
        val groups = listOf(ReadCategory("1", "News", 0), ReadCategory("2", "DE| Erwachsene", 1), ReadCategory("3", "Neutral", 2, adult = true))
        val told = channel("told").copy(adult = true)
        val list = listOf(told, channel("named", name = "XXX 1"), channel("grouped", group = "2"), channel("swim", name = "Adult Swim"))

        channels.replaceCache(source, groups, list)

        assertEquals(listOf<String?>("named", "told"), adults(source))
        assertEquals(listOf<String?>("2", "3"), adultGroups(source))
        assertEquals(groups, channels.groups(source))

        driver.statements.clear()
        classifier.classifyDue()
        assertEquals(listOf<String?>("named", "told"), adults(source), "what the provider says stays")
        assertEquals(listOf<String?>("2", "3"), adultGroups(source))
        assertTrue(driver.statements.none { it.startsWith("UPDATE provider_group") })

        // The channels of the groups are the same, and are not written again.
        val renamed = listOf(groups[0].copy(name = "Adult"), groups[1].copy(name = "DE| Kino"), groups[2])
        channels.replaceCache(source, renamed, list)
        assertEquals(listOf<String?>("1", "3"), adultGroups(source))
        assertEquals(listOf<String?>("named", "told"), adults(source))
        // Nor is a group that only lost the mark of the provider mistaken for the same.
        channels.replaceCache(source, renamed.dropLast(1) + renamed.last().copy(adult = false), list)
        assertEquals(listOf<String?>("1"), adultGroups(source))

        channels.replaceCache(source, groups, listOf(told.copy(adult = false), channel("named", name = "Alpha"), channel("grouped", name = "18+"), channel("swim")))
        assertEquals(listOf<String?>("grouped", "told"), adults(source), "the provider no longer says it, the classification may still")
        classifier.classifyDue()
        assertEquals(listOf<String?>("grouped"), adults(source))
    }

    /** The guide tells what the import does not look at: another logo is no reason to show the channel until it is classified again. */
    @Test
    fun anAdultChannelImportedAgainStaysOneUntilItIsClassified() = test {
        val store = ChannelStore(database, vault, io, channelDatabase = { BASE })
        val list = listOf(channel("1", name = "Some"), channel("2", name = "Other"))
        val source = addSource(*list.toTypedArray())
        val guide = addGuide(source, "Night.de")
        listOf("1", "2").forEach { database.epgMatchQueries.insert(source, it, guide, "Night.de", GuideMatchMethod.NAME, 90) }
        classifier(base = BASE).classifyDue()
        assertEquals(listOf<String?>("1", "2"), adults(source))

        store.replaceCache(source, GROUPS, listOf(list[0].copy(logoUrl = "http://logo.invalid/1.png"), list[1].copy(name = "Another")))
        assertEquals(listOf<String?>("1"), adults(source), "under another name it is another channel")

        database.epgMatchQueries.deleteBySource(source)
        classifier(base = BASE).classifyDue()
        assertEquals(emptyList(), adults(source), "nothing says it any more")
    }

    @Test
    fun aChannelThatComesBackIsStillAnAdultOne() = test {
        val source = addSource(channel("1", name = "XXX 1"), channel("2"))
        import(source, channel("2"))
        import(source, channel("1", name = "XXX 1"), channel("2"))

        assertEquals(listOf<String?>("1"), adults(source))
    }

    /** As after an update of the app; that of a version that did not look has none of it. */
    @Test
    fun otherAdultWordsAreLookedForInTheStoredNames() = test {
        val source = addSource(channel("1", name = "Bricolage"), channel("2", name = "XXX 1"), channel("3").copy(adult = true))
        channels.replaceCache(source, listOf(ReadCategory("g", "Bricolage", 0), ReadCategory("x", "XXX", 1), ReadCategory("y", "Neutral", 2, adult = true)), listOf(channel("1", name = "Bricolage"), channel("2", name = "XXX 1"), channel("3").copy(adult = true)))
        classifier.classifyDue()
        val bundled = ClassifyDictionaries.bundled
        val adult = AdultDictionary(version = 2, words = listOf("bricolage"), stems = listOf("stem"))

        classifier(ClassifyDictionaries(bundled.countries, bundled.regions, bundled.themes, bundled.languages, adult)).classifyDue()

        assertEquals(listOf<String?>("1", "3"), adults(source))
        assertEquals(listOf<String?>("g", "y"), adultGroups(source))
    }

    /** The lists leave out the channels of an adult group. */
    @Test
    fun aGroupThatTurnsOutToBeAdultOutdatesTheLists() = test {
        val source = addSource(channel("1", group = "g"))
        channels.replaceCache(source, listOf(ReadCategory("g", "Bricolage", 0)), listOf(channel("1", group = "g")))
        classifier.classifyDue()
        driver.execute(null, "INSERT INTO profile (id, name, created_at, updated_at) VALUES ('p', 'p', 1, 1)", 0)
        driver.execute(null, "INSERT INTO effective_list (profile_id, request, list_id, made_for) VALUES ('p', 'r', 1, 'r')", 0)
        val bundled = ClassifyDictionaries.bundled

        classifier(ClassifyDictionaries(bundled.countries, bundled.regions, bundled.themes, bundled.languages, AdultDictionary(version = 2, words = listOf("bricolage"), stems = emptyList()))).classifyDue()

        assertEquals(listOf<String?>("g"), adultGroups(source))
        assertEquals(listOf("p"), database.effectiveListQueries.selectOutdated().executeAsList())
    }

    // --- stopped, or overtaken

    @Test
    fun aRunThatWasStoppedGoesOnWhereItWas() = test {
        val source = addSource(*Array(LONG) { channel(it.toString().padStart(5, '0'), group = "sport") })
        // The second page never reads its channels.
        var pages = 0
        driver.beforeRead = { if ("channel.key >" in it && ++pages == 2) error("stopped") }
        assertFailsWith<IllegalStateException> { classifier.classifyDue() }
        driver.beforeRead = null
        val done = written()
        assertTrue(done in 1 until LONG)
        assertEquals(listOf<String?>(source), due())

        classifier().classifyDue()

        assertEquals(LONG, written(), "none is done twice")
        assertEquals(setOf<String?>("sport"), stored(source).values.map { it[2] }.toSet())
        assertEquals(emptyList(), due())
    }

    /** The caller may leave the processor to what plays between two pages, never before the first one nor once all is done. */
    @Test
    fun theCallerIsGivenAPauseBetweenTwoPages() = test {
        val source = addSource(*Array(LONG) { channel(it.toString().padStart(5, '0'), group = "sport") })
        val writtenAtPauses = mutableListOf<Int>()

        classifier.classifyDue(betweenPages = { writtenAtPauses += written() })

        assertEquals(listOf(500, 1_000), writtenAtPauses)
        assertEquals(setOf<String?>("sport"), stored(source).values.map { it[2] }.toSet())
        assertEquals(emptyList(), due())
    }

    /** What plays does not wait for the programmes of hundreds of channels. */
    @Test
    fun aCancelIsHeardBetweenTwoChannels() = test {
        val source = addSource(*Array(20) { channel("$it", tvgId = "c$it") })
        val guide = guides.add("http://example.invalid/guide.xml")
        repeat(20) { putContent(guide, "c$it", listOf("Sport")) }
        guides.link(source, guide, GuideOrigin.MANUAL)

        var read = 0
        lateinit var run: Job
        driver.beforeRead = {
            if ("GROUP BY categories" in it) {
                read++
                run.cancel()
            }
        }
        run = launch { classifier.classifyDue() }
        run.join()

        assertEquals(1, read)
        assertEquals(listOf<String?>(source), due())
    }

    @Test
    fun whatWasReadBeforeAnotherImportIsNotWritten() = test {
        val source = addSource(channel("1", tvgId = "one"))
        val guide = addGuide(source, programmes = listOf("Sport"))
        // The guide is replaced once the page is read, before it is written.
        var overtaken = false
        driver.beforeRead = {
            if ("GROUP BY categories" in it && !overtaken) {
                overtaken = true
                driver.beforeTransaction = {
                    driver.beforeTransaction = null
                    driver.execute(null, "UPDATE programme SET categories = 'News'", 0)
                    database.transaction { database.classificationDueQueries.ask("another", source) }
                }
            }
        }

        classifier.classifyDue()

        assertTrue(overtaken)
        assertEquals(1, written(), "what was read first is dropped")
        assertEquals(listOf("news", "GUIDE_CATEGORY"), theme(source))
        assertEquals(emptyList(), due())
        assertEquals(guide, matches.matches(source).getValue("1").guideId)
    }

    /** The channels done before the request are done again too. */
    @Test
    fun aRequestDuringALongRunStartsItOver() = test {
        val keys = List(LONG) { it.toString().padStart(5, '0') }
        val source = addSource(*Array(LONG) { channel(keys[it], group = "sport") })
        var pages = 0
        driver.beforeRead = {
            if ("channel.key >" in it && ++pages == 2) {
                driver.beforeTransaction = {
                    driver.beforeTransaction = null
                    database.transaction {
                        driver.execute(null, "UPDATE provider_group SET name = 'FR| News'", 0)
                        database.askClassification(source)
                    }
                }
            }
        }

        classifier.classifyDue()

        assertEquals(mapOf(listOf<String?>("FR", "GROUP_OR_NAME", "news", "GROUP_OR_NAME") to LONG), stored(source).values.groupingBy { it }.eachCount())
        assertEquals(emptyList(), due())
    }

    /** The programmes are by far the longest to read, and most guides have channels that tell no theme. */
    @Test
    fun theProgrammesOfAGuideAreReadOnceForAllItsChannels() = test {
        val source = addSource(*Array(3) { channel("$it", tvgId = "one") })
        addGuide(source, programmes = listOf("Magazine"))
        driver.statements.clear()

        classifier.classifyDue()

        assertEquals(1, driver.statements.count { "GROUP BY categories" in it })
    }

    @Test
    fun theChannelsAreReadThroughTheKeys() = test {
        val source = addSource(channel("1", tvgId = "one"))
        addGuide(source, programmes = listOf("Sport"))
        driver.statements.clear()

        classifier.classifyDue()

        val reads = driver.statements.filter { it.startsWith("SELECT") && "classification_due" !in it }.distinct()
        assertTrue(reads.any { "channel.key >" in it } && reads.any { "GROUP BY categories" in it })
        reads.forEach { sql -> assertEquals(emptyList(), driver.planOf(sql).filter { FULL_SCAN in it }, sql) }
        val page = driver.planOf(reads.single { "channel.key >" in it })
        assertTrue(page.none { "ORDER BY" in it }, "in the order of the index: $page")
    }

    // --- the order of the hints of the theme, a case for each rank

    /** A source of [list] whose groups are [groups], classified against the fictive [NEAR_BASE]. */
    private suspend fun classifiedWith(groups: List<ReadCategory>, vararg list: ReadChannel): String {
        val id = sources.add(SourceType.XTREAM, "Fictive", SourceAddress("example.invalid"))
        channels.replaceCache(id, groups, list.toList())
        matches.rematch(id)
        classifier(base = NEAR_BASE).classifyDue()
        return id
    }

    private suspend fun classified(vararg list: ReadChannel) = classifiedWith(GROUPS, *list)

    @Test
    fun aRadioIsARadioWhateverElseTellsItsTheme() = test {
        val source = classified(
            channel("flag", tvgId = "Alpha.fr", isRadio = true),
            channel("name", name = "|FR| Radio Alpha", tvgId = "Alpha.fr"),
            channel("fm", name = "Fictive FM 98.5"),
            channel("listed", name = "Rádio Fictiva", group = "sport"),
        )
        listOf("flag", "name", "fm", "listed").forEach { assertEquals(listOf("radio", "RADIO"), stored(source).getValue(it).drop(2), it) }
    }

    @Test
    fun aNameThatAlsoSaysTelevisionIsNoRadio() = test {
        val source = classified(channel("tv", name = "Radio Télé Fictive"), channel("tv2", name = "Fictive Radio TV"), channel("canada", name = "Fictive Radio Canada"))
        listOf("tv", "tv2", "canada").forEach { assertEquals(listOf(null, "UNDETERMINED"), stored(source).getValue(it).drop(2), it) }
    }

    @Test
    fun everyChannelOfASectionWithoutGroupWhoseNamesAreRadiosEnoughIsOne() = test {
        val radios = "\nRADIOS"
        val mixed = "\nMIXED"
        val groups = listOf(ReadCategory(radios, "RADIOS", 0), ReadCategory(mixed, "MIXED", 1))
        val list = (1..7).map { channel("r$it", name = "Fictive $it", group = radios, section = "RADIOS") } +
            channel("r8", name = "Radio Fictive", group = radios, section = "RADIOS") +
            (1..9).map { channel("m$it", name = "Other $it", group = mixed, section = "MIXED") } +
            channel("m10", name = "Fictive FM", group = mixed, section = "MIXED")
        val source = classifiedWith(groups, *list.toTypedArray())
        // One in eight is 12.5 %... and one more makes two in nine, past 15 %.
        assertEquals(listOf(null, "UNDETERMINED"), stored(source).getValue("r1").drop(2))
        val more = classifiedWith(groups, *(list + channel("r9", name = "Radio Two", group = radios, section = "RADIOS")).toTypedArray())
        assertEquals(listOf("radio", "RADIO"), stored(more).getValue("r1").drop(2))
        assertEquals(listOf(null, "UNDETERMINED"), stored(more).getValue("m1").drop(2), "one in ten")
        assertEquals(listOf("radio", "RADIO"), stored(more).getValue("m10").drop(2))
    }

    @Test
    fun theDatabaseFoundExactlyThenNearComesBeforeTheSectionOfTheProvider() = test {
        val source = classified(
            channel("exact", tvgId = "Alpha.fr", section = "SPORT"),
            channel("near", tvgId = "AlphaFHD.fr", section = "SPORT"),
            channel("stem", tvgId = "KiddoJunior.fr", section = "SPORT"),
            channel("alone", tvgId = "KiddoJunior.fr"),
            channel("section", name = "|FR| Fictive", section = "ENFANCE", group = "sport"),
        )
        assertEquals(listOf("kids", "IPTV_ORG"), stored(source).getValue("exact").drop(2))
        assertEquals(listOf("kids", "IPTV_ORG_NEAR"), stored(source).getValue("near").drop(2))
        assertEquals(listOf("sport", "PROVIDER_SECTION"), stored(source).getValue("stem").drop(2), "the same stem in another country is often another channel")
        assertEquals(listOf("kids", "IPTV_ORG_OTHER_COUNTRY"), stored(source).getValue("alone").drop(2))
        assertEquals(listOf("kids", "PROVIDER_SECTION"), stored(source).getValue("section").drop(2))
    }

    @Test
    fun theNameComesBeforeTheDatabaseInOtherCountriesWhichComesBeforeTheNetwork() = test {
        val source = classified(
            channel("name", name = "|FR| Sport Kiddo"),
            channel("other", name = "|FR| Kiddo Junior FHD"),
            channel("network", name = "|BR| Fictnet Recife"),
        )
        assertEquals(listOf("sport", "GROUP_OR_NAME"), stored(source).getValue("name").drop(2))
        assertEquals(listOf("kids", "IPTV_ORG_OTHER_COUNTRY"), stored(source).getValue("other").drop(2))
        assertEquals(listOf("general", "IPTV_ORG_NETWORK"), stored(source).getValue("network").drop(2))
        assertEquals("FR", stored(source).getValue("other").first(), "never the country of the database")
    }

    @Test
    fun aGeneralChannelOfTheListUnderThePrefixOfAnotherCountryIsGeneralStill() = test {
        val bundled = ClassifyDictionaries.bundled
        val words = ClassifyDictionaries(
            bundled.countries, bundled.regions, bundled.themes, bundled.languages, bundled.adult,
            DictionaryParser.generalists("""{"version": 1, "countries": {"CH": {"names": ["Fictive Un"]}}}""", bundled.countries),
        )
        val id = sources.add(SourceType.XTREAM, "Fictive", SourceAddress("example.invalid"))
        channels.replaceCache(id, GROUPS, listOf(channel("1", name = "|FR| Fictive Un"), channel("2", name = "|CH| Fictive Un")))
        classifier(words, NEAR_BASE).classifyDue()
        assertEquals(listOf("FR", "GROUP_OR_NAME", "general", "GENERALIST_LIST"), stored(id).getValue("1"))
        assertEquals(listOf("general", "GENERALIST_LIST"), stored(id).getValue("2").drop(2))
    }

    @Test
    fun aChannelWithoutThemeTakesThatOfItsFamilyThenOfItsOtherQualities() = test {
        val source = classified(
            channel("o1", name = "|FR| Omega 1", tvgId = "Omega.fr"),
            channel("o2", name = "|FR| Omega 2"),
            channel("o3", name = "|FR| Omega (only events)"),
            channel("k1", name = "|FR| Kappa FHD"),
            channel("k2", name = "|FR| Kappa HD", tvgId = "Kappa.fr"),
            channel("k3", name = "|FR| Kappa SD", tvgId = "Kappa.fr"),
        )
        assertEquals(listOf("sport", "IPTV_ORG"), stored(source).getValue("o1").drop(2))
        assertEquals(listOf("sport", "FAMILY"), stored(source).getValue("o2").drop(2))
        assertEquals(listOf("sport", "FAMILY"), stored(source).getValue("o3").drop(2))
        assertEquals(listOf("kids", "VARIANT"), stored(source).getValue("k1").drop(2))

        // Looked at again, nothing moves.
        driver.statements.clear()
        database.classificationDueQueries.askAll(newRecordId())
        classifier(base = NEAR_BASE).classifyDue()
        assertEquals(0, written())
    }

    @Test
    fun anEventSlotIsSportAndAChannelOfACatchUpBundleIsEntertainmentWhenTheGuideSaysNothing() = test {
        val source = classified(
            channel("ppv", name = "|FR| Fictive PPV 3"),
            channel("onair", name = "|FR| Fictive 12", tvgId = "fictive_onair12"),
            channel("catchup", name = "|FR| [X+] Fictive story"),
            channel("fast", name = "|FR| Fictive show", tvgId = "otherplus_fictive"),
            channel("guided", name = "|FR| [X+] Other story", tvgId = "one"),
        )
        listOf("ppv", "onair").forEach { assertEquals(listOf("sport", "EVENT_SLOT"), stored(source).getValue(it).drop(2), it) }
        listOf("catchup", "fast").forEach { assertEquals(listOf("entertainment", "CATCH_UP_BUNDLE"), stored(source).getValue(it).drop(2), it) }
        addGuide(source, programmes = List(4) { "News" })
        classifier(base = NEAR_BASE).classifyDue()
        assertEquals(listOf("news", "GUIDE_CATEGORY"), stored(source).getValue("guided").drop(2), "the guide comes before")
    }

    // --- the regional channels, the video on demand and the platforms

    private fun themes(source: String) = stored(source).mapValues { (_, row) -> row.drop(2) }

    @Test
    fun theOtherQualitiesOfAChannelComeBeforeTheSameNameInOtherCountriesAndStay() = test {
        val source = classified(
            channel("fhd", name = "|FR| Kiddo Junior FHD"),
            channel("hd", name = "|FR| Kiddo Junior HD", section = "SPORT"),
            channel("net1", name = "|BR| Fictnet Recife FHD"),
            channel("net2", name = "|BR| Fictnet Recife HD", section = "INFO"),
        )
        assertEquals(listOf("sport", "VARIANT"), themes(source).getValue("fhd"))
        assertEquals(listOf("news", "VARIANT"), themes(source).getValue("net1"))
        val before = stored(source)
        driver.statements.clear()
        database.classificationDueQueries.askAll(newRecordId())
        classifier(base = NEAR_BASE).classifyDue()
        assertEquals(0, written())
        assertEquals(before, stored(source))

        // The one that told is gone: the name in other countries tells again.
        import(source, channel("fhd", name = "|FR| Kiddo Junior FHD"))
        classifier(base = NEAR_BASE).classifyDue()
        assertEquals(listOf("kids", "IPTV_ORG_OTHER_COUNTRY"), themes(source).getValue("fhd"))
    }

    @Test
    fun aQualityWithoutThemeStillTakesThatOfOneFoundInOtherCountriesOnly() = test {
        val source = classified(
            channel("1", name = "|FR| Kappa FHD", tvgId = "KiddoJunior.xx"),
            channel("2", name = "|FR| Kappa HD"),
        )
        assertEquals(listOf("kids", "IPTV_ORG_OTHER_COUNTRY"), themes(source).getValue("1"))
        assertEquals(listOf("kids", "VARIANT"), themes(source).getValue("2"))
    }

    @Test
    fun theQualitiesLeftByTheOneThatToldThemAreToldAtOnceByWhatOneOfThemHas() = test {
        val left = arrayOf(channel("1", name = "|FR| Kappa FHD", tvgId = "KiddoJunior.xx"), channel("2", name = "|FR| Kappa HD"))
        val source = classified(*left, channel("3", name = "|FR| Kappa SD", section = "SPORT"))
        assertEquals(listOf(listOf("sport", "VARIANT"), listOf("sport", "VARIANT")), listOf("1", "2").map(themes(source)::getValue))

        import(source, *left)
        classifier(base = NEAR_BASE).classifyDue()
        assertEquals(mapOf("1" to listOf("kids", "IPTV_ORG_OTHER_COUNTRY"), "2" to listOf("kids", "VARIANT")), themes(source) - "3")
        driver.statements.clear()
        database.classificationDueQueries.askAll(newRecordId())
        classifier(base = NEAR_BASE).classifyDue()
        assertTrue(driver.statements.none { it.startsWith("UPDATE channel") }, "nothing written again")
    }

    @Test
    fun aFamilyIsToldTheFirstTimeByWhatItsMembersEndUpWith() = test {
        val source = classified(
            channel("1", name = "|FR| Kiddo 1 FHD", tvgId = "KiddoJunior.xx"), channel("2", name = "|FR| Kiddo 1 HD", section = "SPORT"), channel("3", name = "|FR| Kiddo 2"),
        )
        assertEquals(mapOf("1" to listOf("sport", "VARIANT"), "2" to listOf("sport", "PROVIDER_SECTION"), "3" to listOf("sport", "FAMILY")), themes(source))
        driver.statements.clear()
        database.classificationDueQueries.askAll(newRecordId())
        classifier(base = NEAR_BASE).classifyDue()
        assertEquals(0, written())
    }

    @Test
    fun theOtherQualitiesOfAChannelOfAPlatformAreOfItTooWhenNothingElseTellsThem() = test {
        val source = classified(
            channel("1", name = "|FR| Fictive FHD", tvgId = "pluto_fictive"), channel("2", name = "|FR| Fictive HD"),
            channel("3", name = "|FR| Fictive two FHD", tvgId = "pluto_two"), channel("4", name = "|FR| Fictive two HD", section = "SPORT"),
        )
        assertEquals(listOf("pluto_tv", "VARIANT"), themes(source).getValue("2"))
        assertEquals(listOf("sport", "PROVIDER_SECTION"), themes(source).getValue("4"))
    }

    @Test
    fun aRegionalSectionOrGroupMakesARegionalChannelUnlessTheOwnListOrTheDatabaseTellsAnotherGenre() = test {
        val id = sources.add(SourceType.XTREAM, "Fictive", SourceAddress("example.invalid"))
        channels.replaceCache(
            id, listOf(ReadCategory("r", "FR| Régionales", 0), ReadCategory("two", "FR| Généralistes & régionales", 1)),
            listOf(
                channel("section", tvgId = "Delta.fr", section = "OUTRE-MER"), channel("group", name = "|FR| Fictive", group = "r"),
                channel("genre", tvgId = "Alpha.fr", section = "OUTRE-MER"),
                channel("listed", tvgId = "Beta.fr", section = "OUTRE-MER"), channel("local", tvgId = "Gamma.fr"),
                channel("two", tvgId = "Alpha.fr", group = "two"),
                channel("f3", name = "|FR| France 3 Fictive HD", tvgId = "France3.fr"), channel("national", name = "|FR| France 3 HD", tvgId = "France3.fr"),
            ),
        )
        classifier(base = OWN_BASE).classifyDue()
        assertEquals(
            mapOf(
                "section" to listOf("regional", "PROVIDER_SECTION"), "group" to listOf("regional", "GROUP_OR_NAME"), "genre" to listOf("kids", "IPTV_ORG"),
                "listed" to listOf("music", "QORVEL_LIST"), "local" to listOf("regional", "QORVEL_LIST"), "two" to listOf("kids", "IPTV_ORG"),
                "f3" to listOf("regional", "GENERALIST_LIST"), "national" to listOf("general", "QORVEL_LIST"),
            ),
            themes(id),
        )
    }

    @Test
    fun videoOnDemandIsForChildrenOrNotByItsMarkOrByItsGroup() = test {
        val source = classifiedWith(
            listOf(ReadCategory("vod", "FR| Fictive VOD", 0), ReadCategory("loop", "EN| 24/7", 1), ReadCategory("no", "FR| Vodka", 2)),
            channel("mark", name = "|FR| Fictive show [VOD]"), channel("film", name = "|FR| Fictive Film [VOD]"), channel("kids", name = "|FR| Alpha [VOD]"),
            channel("group", name = "|FR| Fictive two", group = "vod"), channel("loop", name = "Cartoon Fictive", group = "loop"),
            channel("section", name = "|FR| Fictive three", section = "VOD ENFANTS"), channel("no", name = "|FR| Fictive four", group = "no"),
        )
        assertEquals(
            mapOf(
                "mark" to listOf("vod_entertainment", "VOD"), "film" to listOf("vod_entertainment", "VOD"), "kids" to listOf("vod_kids", "VOD"),
                "group" to listOf("vod_entertainment", "VOD"), "loop" to listOf("vod_kids", "VOD"), "section" to listOf("vod_kids", "VOD"),
                "no" to listOf(null, "UNDETERMINED"),
            ),
            themes(source),
        )
    }

    @Test
    fun aChannelOfTheOwnListInAVideoOnDemandGroupStaysWhatItIsWithoutTheMark() = test {
        val id = sources.add(SourceType.XTREAM, "Fictive", SourceAddress("example.invalid"))
        channels.replaceCache(
            id, listOf(ReadCategory("vod", "FR| Cinéma & VOD", 0)),
            listOf(channel("known", tvgId = "Beta.fr", group = "vod"), channel("marked", name = "Beta [VOD]", tvgId = "Beta.fr", group = "vod")),
        )
        classifier(base = OWN_BASE).classifyDue()
        assertEquals(mapOf("known" to listOf("music", "QORVEL_LIST"), "marked" to listOf("vod_entertainment", "VOD")), themes(id))
    }

    @Test
    fun aPlatformIsToldByItsMarkItsNameOrItsGuideBeforeAnythingElse() = test {
        val platforms = mapOf(
            "pluto_tv" to listOf(channel("p1", name = "|FR| Fictive [P.TV]", tvgId = "Alpha.fr"), channel("p2", name = "|FR| Pluto TV Fictive HD"), channel("p3", name = "|FR| Fictive", tvgId = "pluto_fictive")),
            "samsung_tv_plus" to listOf(channel("s1", name = "|FR| Fictive [S.TV]"), channel("s2", name = "Samsung TV Plus: Fictive"), channel("s3", name = "|FR| Fictive", tvgId = "samsungtv_fictive")),
            "rakuten_tv" to listOf(channel("r1", name = "|FR| Fictive [R.TV]"), channel("r2", name = "Rakuten TV Fictive"), channel("r3", name = "|FR| Fictive", tvgId = "rakuten_fictive")),
            "tf1_plus" to listOf(channel("t1", name = "|FR| Fictive [TF1+]"), channel("t2", name = "|FR| TF1+ Fictive")),
            "molotov" to listOf(channel("m1", name = "|FR| Fictive [M.TV]"), channel("m2", name = "|FR| Molotov Fictive")),
            "m6_plus" to listOf(channel("x1", name = "|FR| Fictive [M6+]"), channel("x2", name = "|FR| M6+ Fictive"), channel("x3", name = "|FR| Fictive five", section = "M6+")),
        )
        val source = classified(*platforms.values.flatten().toTypedArray(), channel("radio", name = "|FR| Fictive [M.TV]", isRadio = true))
        val found = themes(source)
        platforms.forEach { (theme, list) -> list.forEach { assertEquals(listOf(theme, "PLATFORM"), found.getValue(it.key), it.key) } }
        assertEquals(listOf("radio", "RADIO"), found.getValue("radio"))
    }

    @Test
    fun aRealChannelIsOfNoPlatformForItsGuideItsTimeShiftOrItsGroup() = test {
        val id = sources.add(SourceType.XTREAM, "Fictive", SourceAddress("example.invalid"))
        channels.replaceCache(
            id, listOf(ReadCategory("m", "FR| Molotov", 0), ReadCategory("both", "FR| TF1+ & M6+", 1)),
            listOf(
                channel("guide", name = "|FR| Alpha", tvgId = "molotov_alpha"), channel("shift", name = "|FR| TF1+1"), channel("shift2", name = "|FR| M6 +1"),
                channel("alone", name = "|FR| Pluto TV"), channel("alone2", name = "|FR| Molotov TV"), channel("known", tvgId = "Beta.fr", group = "m"), channel("unknown", name = "|FR| Fictive", group = "m"),
                channel("both", name = "|FR| Fictive two", group = "both"),
            ),
        )
        classifier(base = OWN_BASE).classifyDue()
        val found = themes(id)
        assertEquals(listOf("kids", "IPTV_ORG"), found.getValue("guide"))
        assertEquals(listOf("music", "QORVEL_LIST"), found.getValue("known"))
        assertEquals(listOf("molotov", "PLATFORM"), found.getValue("unknown"))
        listOf("shift", "shift2", "alone", "alone2", "both").forEach { assertEquals(false, found.getValue(it).last() == "PLATFORM", it) }
    }

    // --- the guide, repaired

    @Test
    fun theThemeOfTheGuideIsAlsoThatOfMoreThanHalfOfItsProgrammesThatHaveACategory() = test {
        val cases = listOf(
            // 12 of 30 tell their kind, at least 10 and 20 %: those that say nothing no longer count against.
            (List(12) { "Série" } + List(18) { null }) to listOf("series", "GUIDE_CATEGORY"),
            (List(9) { "Série" } + List(21) { null }) to listOf(null, "UNDETERMINED"),
            (List(10) { "Movie / Drama" } + List(40) { null }) to listOf("movies", "GUIDE_CATEGORY"),
            (List(10) { "Show / Game show" } + List(2) { "Dessin animé" }) to listOf("entertainment", "GUIDE_CATEGORY"),
            (List(6) { "Téléfilm" } + List(6) { "Sport" } + List(18) { null }) to listOf("general", "GUIDE_MIX"),
            (List(6) { "Téléfilm" } + List(5) { "Magazine" } + List(19) { null }) to listOf("movies", "GUIDE_CATEGORY"),
        )
        cases.forEachIndexed { index, (programmes, expected) ->
            val source = addSource(channel("1", tvgId = "one"))
            addGuide(source, programmes = programmes)
            classifier.classifyDue()
            assertEquals(expected, theme(source), "case $index")
        }
    }

    @Test
    fun withoutAnyCategoryTheGenreAtTheHeadOfTheTextsTells() = test {
        val source = addSource(channel("1", tvgId = "one"), channel("2", tvgId = "two"))
        val guide = addGuide(source, programmes = List(20) { null })
        putTexts(guide, "one", List(15) { "Documentaire - Fictif $it" } + List(5) { "Un résumé" })
        putContent(guide, "two", List(20) { null })
        putTexts(guide, "two", List(20) { "Film de Noël fictif" })
        matches.rematch(source)
        classifier.classifyDue()
        assertEquals(listOf("documentary", "GUIDE_TEXT"), theme(source))
        assertEquals(listOf(null, "UNDETERMINED"), theme(source, "2"))
    }

    @Test
    fun aMatchedChannelWithoutAnyProgrammeHasNoThemeOfTheGuide() = test {
        val source = addSource(channel("1", tvgId = "one"))
        addGuide(source, programmes = emptyList())
        classifier.classifyDue()
        assertEquals(listOf(null, "UNDETERMINED"), theme(source))
    }

    /** The descriptions of the programmes of [xmltvId] in [owner], in French, one per programme in their order. */
    private fun putTexts(owner: String, xmltvId: String, descriptions: List<String>) {
        val channel = database.epgChannelQueries.selectIds(owner).executeAsList().single { it.xmltv_id == xmltvId }.id
        val ids = driver.rows("SELECT id FROM programme WHERE epg_channel_id = $channel ORDER BY start").map { it.single()!!.toLong() }
        ids.zip(descriptions).forEach { (id, text) -> database.programmeQueries.insertText(id, "fr", "Title", null, text) }
    }

    /**
     * A list of the shape of a real export, fictive: sections interleaved in a group, a catch-up bundle, guide identifiers the base
     * lacks, a numbered family, radios without group under a section of their own. One channel alone is left among the others.
     */
    @Test
    fun aListOfTheShapeOfAnExportLeavesOneChannelOfTwelveAmongTheOthers() = test {
        val fhd = "fhd"
        val radios = SeparatorLines.SECTION + "RADIOS"
        val source = classifiedWith(
            listOf(ReadCategory(fhd, "FR| Fictive FHD", 0), ReadCategory(radios, "RADIOS", 1)),
            channel("01", name = "|FR| Alfa FHD", tvgId = "AlphaFHD.fr", group = fhd),
            channel("02", name = "|FR| Omega 1", tvgId = "Omega.fr", group = fhd),
            channel("03", name = "|FR| Omega 2", group = fhd),
            channel("04", name = "|FR| Zorg", group = fhd, section = "ENFANCE"),
            channel("05", name = "|FR| [M.TV] Fictive story", group = fhd, section = "MOLOTOV CH."),
            channel("06", name = "|FR| Quux", tvgId = "quux.fr", group = fhd),
            channel("07", name = "|FR| Kiddo Junior FHD", group = fhd),
            channel("08", name = "|FR| Fictive PPV 1", group = fhd),
            channel("09", name = "Radio Uno", group = radios, section = "RADIOS"),
            channel("10", name = "Wave Deux", group = radios, section = "RADIOS"),
            channel("11", name = "Wave Trois", group = radios, section = "RADIOS"),
            channel("12", name = "Wave Quatre", group = radios, section = "RADIOS"),
        )
        val themes = stored(source).mapValues { (_, row) -> row.drop(2) }
        assertEquals(listOf("06"), themes.filterValues { it.first() == null }.keys.toList())
        assertEquals(
            mapOf(
                "01" to listOf("kids", "IPTV_ORG_NEAR"), "02" to listOf("sport", "IPTV_ORG"), "03" to listOf("sport", "FAMILY"),
                "04" to listOf("kids", "PROVIDER_SECTION"), "05" to listOf("molotov", "PLATFORM"),
                "06" to listOf(null, "UNDETERMINED"), "07" to listOf("kids", "IPTV_ORG_OTHER_COUNTRY"), "08" to listOf("sport", "EVENT_SLOT"),
            ) + listOf("09", "10", "11", "12").associateWith { listOf("radio", "RADIO") },
            themes,
        )
    }

    private companion object {
        val GROUPS = listOf(ReadCategory("sport", "DE| Sport", 0))

        /** More than one page. */
        const val LONG = 1_100

        val NO_BASE = ChannelDatabase.empty()

        /** Channels as the iptv-org database writes them; a few made up. */
        const val CHANNELS = """id,name,alt_names,country,categories,is_nsfw
AraBel.fr,Arabel,,FR,general,
AlJazeera.qa,Al Jazeera,,QA,news,
BBCOne.uk,BBC One,BBC1,GB,general,
Canale5.it,Canale 5,,IT,entertainment,
Eagle.fr,Eagle,,FR,movies,1
France2.fr,France 2,,FR,general,
Kosova.xk,Kosova,,,general,
Late.de,Late,,DE,,1
Newcomer.es,Newcomer,,ES,newcat;news,
Night.de,Night,,DE,xxx;movies,
Nuit.fr,Nuit,,FR,movies,
Rai1.it,Rai 1,,IT,,
RTLTVI.be,RTL-TVI,,BE,,
SRF1.ch,SRF 1,,CH,,
TF1.fr,TF1,,FR,entertainment,
TV8.md,TV8,,MD,news;documentary,
"""

        /** The app's own list for some of them. */
        const val LIST = """id,country,theme,adult
AraBel.fr,BE,general,
France2.fr,FR,general,
Nuit.fr,FR,movies,1
RTLTVI.be,BE,general,
TF1.fr,FR,general,
"""

        fun base(list: String = LIST, source: String = "commit one") =
            ChannelDatabase.read(CHANNELS, list, source, ClassifyDictionaries.bundled)

        val BASE = base()

        /** An own list that names a regional channel, one a provider puts among them, and one the database lacks. */
        val OWN_BASE = ChannelDatabase.read(
            "id,name,alt_names,country,categories,is_nsfw\nAlpha.fr,Alpha,,FR,kids,\nGamma.fr,Gamma,,FR,general,\nDelta.fr,Delta,,FR,general,\nFrance3.fr,France 3,,FR,general,\n",
            "id,country,theme,adult,names\nBeta.fr,FR,music,,Beta\nGamma.fr,FR,regional,,\nFrance3.fr,FR,general,,\n",
            "own",
            ClassifyDictionaries.bundled,
        )

        /** Fictive channels, shaped as those the wider search finds. */
        val NEAR_BASE = ChannelDatabase.read(
            """id,name,alt_names,country,categories,is_nsfw
Alpha.fr,Alpha,,FR,kids,
KiddoJunior.es,Kiddo Junior,,ES,kids,
KiddoJunior.pl,Kiddo Junior,,PL,kids,
SportKiddo.es,Sport Kiddo,,ES,kids,
Network.br,Fictnet,,BR,general,
Network2.br,Fictnet,,BR,general,
Omega.fr,Omega 1,,FR,sports,
Kappa.fr,Kappa Prime,,FR,kids,
""",
            "id,country,theme,adult\n",
            "fictive",
            ClassifyDictionaries.bundled,
        )
    }
}
