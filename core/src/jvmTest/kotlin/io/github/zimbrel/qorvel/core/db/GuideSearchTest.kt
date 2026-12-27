package io.github.zimbrel.qorvel.core.db

import io.github.zimbrel.qorvel.core.epg.StoredGuideChannel
import io.github.zimbrel.qorvel.core.epg.StoredProgramme
import io.github.zimbrel.qorvel.core.epg.StoredText
import io.github.zimbrel.qorvel.core.model.ListGrouping
import io.github.zimbrel.qorvel.core.model.SourceAddress
import io.github.zimbrel.qorvel.core.model.SourceType
import io.github.zimbrel.qorvel.core.net.Validators
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.Country
import io.github.zimbrel.qorvel.core.overlay.CountryTheme
import io.github.zimbrel.qorvel.core.overlay.Delivered
import io.github.zimbrel.qorvel.core.overlay.DeviceSettingHlcStore
import io.github.zimbrel.qorvel.core.overlay.HybridLogicalClock
import io.github.zimbrel.qorvel.core.overlay.ListItem
import io.github.zimbrel.qorvel.core.overlay.OverlayEditor
import io.github.zimbrel.qorvel.core.overlay.ProviderGroup
import io.github.zimbrel.qorvel.core.overlay.Theme
import io.github.zimbrel.qorvel.core.profile.PinPass
import io.github.zimbrel.qorvel.core.profile.ProfileStore
import io.github.zimbrel.qorvel.core.search.ChannelSearch
import io.github.zimbrel.qorvel.core.search.SearchQuery
import io.github.zimbrel.qorvel.core.secret.AesGcmCipher
import io.github.zimbrel.qorvel.core.secret.CipherSecretVault
import io.github.zimbrel.qorvel.core.sources.Catchup
import io.github.zimbrel.qorvel.core.sources.ReadChannel
import io.github.zimbrel.qorvel.core.sources.StreamRef
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes

/** What a search finds in the guide, for a profile. Fictive values only. */
class GuideSearchTest {

    private val driver = RecordingDriver(inMemoryDriver())
    private val database = createDatabase(driver)
    private val testScope = TestScope()
    private val io = StandardTestDispatcher(testScope.testScheduler)
    private val clock = SettableClock()
    private val vault = CipherSecretVault.memoryOnly(AesGcmCipher.sessionKey(), io)
    private val sources = SourceStore(database, clock)
    private val matches = EpgMatchStore(database, io)
    private val guides = GuideStore(database, vault, matches, clock, io)
    private val channels = ChannelStore(database, vault, io)
    private val content = GuideContentStore(database, io)
    private val lists = EffectiveListStore(database, vault, io)
    private val hlc = HybridLogicalClock("device", clock, FIXED_INSTANT - 1.days, DeviceSettingHlcStore(DeviceSettingStore(database, clock), io))
    private val search = GuideSearch(database, clock, io)

    private lateinit var source: String
    private lateinit var guideId: String
    private lateinit var profile: String

    @AfterTest
    fun closeDriver() = driver.close()

    /** Channels `0` to `3`, each matched to `<key>.fr`, the last one with two days of replay; `0 bis` shows `0.fr` too. */
    private fun test(body: suspend TestScope.() -> Unit) = testScope.runTest {
        profile = ProfileStore(database, clock).also { it.ensureDefault() }.current().id
        source = sources.add(SourceType.XTREAM, "Fictive", SourceAddress("example.invalid"))
        deliver(*(0..3).map { channel("$it") }.toTypedArray(), channel("0 bis", tvgId = "0.fr"))
        guideId = guides.add("http://example.invalid/guide.xml")
        guides.link(source, guideId, GuideOrigin.MANUAL)
        body()
    }

    private fun channel(key: String, tvgId: String = "$key.fr") =
        ReadChannel(key, "Channel $key", tvgId = tvgId, catchup = if (key == "3") Catchup(days = 2) else null, stream = StreamRef.ProviderId(key))

    private suspend fun deliver(vararg list: ReadChannel) {
        channels.replaceCache(source, channels = list.toList())
        assertTrue(lists.compute(profile))
    }

    private fun programme(start: Duration, title: String?, stop: Duration? = start + 1.hours, vararg texts: StoredText) = StoredProgramme(
        start = (FIXED_INSTANT + start).toEpochMilliseconds(),
        stop = stop?.let { (FIXED_INSTANT + it).toEpochMilliseconds() },
        categories = null,
        ratings = null,
        texts = texts.toList().ifEmpty { listOf(StoredText("", title, "Subtitle", "Description")) },
    )

    private suspend fun stage(programmes: Map<String, List<StoredProgramme>>): GuideImport {
        val staged = GuideImport(guideId, database.epgSourceQueries.selectById(guideId).executeAsOne().url_cipher, offsetMinutes = 0)
        content.stageChannels(staged, programmes.keys.map { StoredGuideChannel(it, it) })
        val ids = content.channelIds(staged)
        content.stageProgrammes(staged, programmes.flatMap { (id, list) -> list.map { StagedProgramme(ids.getValue(id), it) } })
        return staged
    }

    private suspend fun import(vararg programmes: Pair<String, List<StoredProgramme>>) {
        val staged = stage(programmes.toMap())
        assertTrue(matches.putInPlace(staged, emptyMap(), anyway = true) { content.swap(staged, clock.now(), Validators.NONE) } is GuideSwap.Done)
    }

    private suspend fun find(text: String, language: String = "fr", count: Int = 50) = search.programmes(profile, SearchQuery.of(text)!!, language, count)

    private suspend fun titles(text: String) = find(text).notOver.map { it.title }

    /** On first, then to come. */
    private val FoundProgrammes.notOver get() = onAir + coming

    @Test
    fun aTitleIsFoundWithoutItsAccentsByTheBeginningOfItsWords() = test {
        import("0.fr" to listOf(programme(0.hours, "Le Grand Débat"), programme(1.hours, "Grande Évasion"), programme(2.hours, "L’Été")))

        assertEquals(listOf("Le Grand Débat"), titles("debat"))
        assertEquals(listOf("Le Grand Débat"), titles("DÉB"))
        assertEquals(listOf("Le Grand Débat", "Grande Évasion"), titles("gran"))
        assertEquals(listOf("Le Grand Débat"), titles("deb gran"))
        assertEquals(listOf("L’Été"), titles("ete"))
        assertEquals(emptyList(), titles("ebat"))
        assertEquals(emptyList(), titles("description"), "titles only")
    }

    /** Whatever is typed is looked for as it is, or not at all. */
    @Test
    fun noInputBreaksTheSearch() = test {
        import("0.fr" to listOf(programme(0.hours, "Stop OR Go: near \"home\"")))

        listOf("stop or", "NEAR/2 home", "\"home", "go*", "titles:stop", "-stop", "(stop", "stop AND go", "NOT go").forEach { typed ->
            val words = SearchQuery.of(typed)!!.words
            val isThere = words.all { word -> listOf("stop", "or", "go", "near", "home").any { it.startsWith(word) } }
            assertEquals(if (isThere) 1 else 0, find(typed).notOver.size, typed)
        }
    }

    /** One programme on several channels is one result, with all of them, its title in the language asked for where there is one. */
    @Test
    fun aProgrammeIsFoundOnceInAnyOfItsLanguages() = test {
        val both = arrayOf(StoredText("fr", "Les Nouvelles", null, null), StoredText("en-GB", "The News", null, null))
        import("0.fr" to listOf(programme(0.hours, null, texts = both)), "1.fr" to listOf(programme(0.hours, null, texts = arrayOf(StoredText("fr", null, null, null)))))

        val found = find("news").onAir.single()
        assertEquals(listOf("0", "0 bis"), found.channels.map { it.key })
        assertEquals(setOf(source), found.channels.map { it.sourceId }.toSet())
        assertEquals("Les Nouvelles", found.title)
        assertEquals(FIXED_INSTANT to FIXED_INSTANT + 1.hours, found.start to found.stop)
        assertEquals("The News", find("nouvelles", language = "en").onAir.single().title)
    }

    /** What is on, then what there is to see again, the last one first, then what comes. */
    @Test
    fun whatIsOverIsFoundOnAChannelWithReplayOnly() = test {
        val starts = listOf((-60).hours, (-20).hours, (-10).hours, (-1).hours, (-30).minutes, 5.hours)
        val all = starts.map { programme(it, "Film") }
        import("2.fr" to all, "3.fr" to starts.map { programme(it + 1.minutes, "Film") })

        val found = find("film")

        assertEquals(listOf((-30).minutes, (-29).minutes), found.onAir.map { it.start - FIXED_INSTANT })
        assertEquals(listOf(5.hours, 5.hours + 1.minutes), found.coming.map { it.start - FIXED_INSTANT })
        assertEquals(listOf((-59).minutes, (-10).hours + 1.minutes, (-20).hours + 1.minutes), found.past.map { it.start - FIXED_INSTANT }, "two days back, and over")
        assertEquals(listOf("3"), found.past.flatMap { it.channels }.map { it.key }.distinct())
    }

    @Test
    fun theFirstOnesOfEachAreKept() = test {
        import("3.fr" to (-9..9).map { programme(it.hours, "Film $it") })

        val found = find("film", count = 3)

        assertEquals(listOf("Film 0"), found.onAir.map { it.title })
        assertEquals(listOf("Film 1", "Film 2", "Film 3"), found.coming.map { it.title })
        assertEquals(listOf("Film -1", "Film -2", "Film -3"), found.past.map { it.title })
    }

    /** One cut short by the next one is over, whatever it says: it takes the place of no other. */
    @Test
    fun whatIsOverBeforeItsEndLeavesRoomForTheOthers() = test {
        import("0.fr" to listOf(programme((-3).hours, "Film long", stop = 2.hours), programme((-2).hours, "Film short", stop = (-1).hours), programme(1.hours, "Film next")))

        assertEquals(listOf("Film next"), find("film", count = 1).coming.map { it.title })
    }

    /** Each programme in one part alone: on, to see again, to come. */
    @Test
    fun whatIsOnWhatIsOverAndWhatComesAreApart() = test {
        import("3.fr" to listOf(programme((-2).hours, "Film before"), programme((-30).minutes, "Film now"), programme(2.hours, "Film after")))

        val found = find("film")

        assertEquals(listOf("Film now"), found.onAir.map { it.title })
        assertEquals(listOf("Film before"), found.past.map { it.title })
        assertEquals(listOf("Film after"), found.coming.map { it.title })
    }

    /** A title on everywhere at once takes nothing from those to come, nor from those to see again. */
    @Test
    fun eachPartKeepsItsOwnFirstOnes() = test {
        import(
            *(0..2).map { "$it.fr" to listOf(programme((-10 * it).minutes, "Film on $it"), programme((it + 1).hours, "Film next $it")) }.toTypedArray(),
            "3.fr" to (1..4).map { programme((-it).hours, "Film past $it") } + programme((-5).minutes, "Film on 3") + programme(4.hours, "Film next 3"),
        )

        val found = find("film", count = 3)

        assertEquals(listOf("Film on 2", "Film on 1", "Film on 3"), found.onAir.map { it.title }, "the first one on first")
        assertEquals(listOf("Film next 0", "Film next 1", "Film next 2"), found.coming.map { it.title })
        assertEquals(listOf("Film past 1", "Film past 2", "Film past 3"), found.past.map { it.title })
    }

    /** Started in the times of the guide, not yet in those shown. */
    @Test
    fun whatIsOnGoesByTheTimesShown() = test {
        sources.setOffset(source, 40)
        driver.execute(null, "UPDATE epg_source SET offset_minutes = 20", 0)
        import("0.fr" to listOf(programme((-30).minutes, "Film late")), "1.fr" to listOf(programme((-90).minutes, "Film on")))

        val found = find("film")

        assertEquals(listOf("Film late" to FIXED_INSTANT + 30.minutes), found.coming.map { it.title to it.start })
        assertEquals(listOf("Film on"), found.onAir.map { it.title })
    }

    @Test
    fun timesAreThoseShown() = test {
        sources.setOffset(source, 90)
        driver.execute(null, "UPDATE epg_source SET offset_minutes = 30", 0)
        import("0.fr" to listOf(programme((-2).hours, "Film")), "3.fr" to listOf(programme((-4).hours, "Film")))

        val found = find("film")

        assertEquals(listOf(FIXED_INSTANT), found.onAir.map { it.start })
        assertEquals(listOf(FIXED_INSTANT - 2.hours), found.past.map { it.start })
    }

    /** A guide may give no end, or programmes that overlap: each stops where the next one starts. */
    @Test
    fun aProgrammeStopsWhereTheNextOneStarts() = test {
        import("3.fr" to listOf(programme((-4).hours, "Film one", stop = null), programme((-2).hours, "Film two", stop = 1.hours), programme((-1).hours, "Film three", stop = null)))

        val found = find("film")

        assertEquals(listOf("Film three" to 5.hours), found.onAir.map { it.title to it.stop - FIXED_INSTANT }, "the last one is supposed to end")
        assertEquals(listOf("Film two" to (-1).hours, "Film one" to (-2).hours), found.past.map { it.title to it.stop - FIXED_INSTANT })
    }

    /** What the profile hid is not found, nor what nothing shows. */
    @Test
    fun onlyTheChannelsOfTheListOfTheProfileAreSearched() = test {
        import(*(0..3).map { "$it.fr" to listOf(programme(it.hours, "Film $it")) }.toTypedArray(), "nobody.fr" to listOf(programme(0.hours, "Film nobody")))
        assertEquals(listOf("Film 0", "Film 1", "Film 2", "Film 3"), titles("film"))

        val overlay = OverlayEditor(database, vault, hlc, io).profile(profile)
        listOf("0", "1").forEach { overlay.hide(Delivered(Channel(source, it), "Channel $it")) }
        assertTrue(lists.compute(profile))
        assertEquals(listOf("Film 0", "Film 2", "Film 3"), titles("film"))
        assertEquals(listOf("0 bis"), find("film 0").onAir.single().channels.map { it.key })

        database.channelQueries.markGone(1L, source)
        assertEquals(emptyList(), titles("film"), "gone from the provider, the list not made again yet")
        assertEquals(FoundProgrammes.NONE, search.programmes("nobody", SearchQuery.of("film")!!, "fr", 50))
    }

    /** Channels `a` of one group, country and theme, and `b` of others; `line` in both groups, in two qualities. */
    private suspend fun deliverGroups() {
        fun of(key: String, name: String, group: String) = ReadChannel(key, name, groupKey = group, tvgId = "$key.fr", stream = StreamRef.ProviderId(key))
        channels.replaceCache(source, channels = listOf(of("a", "Film Alpha", "g1"), of("b", "Film Beta", "g2"), of("fhd", "Film Gamma FHD", "g1"), of("hd", "Film Gamma HD", "g2")))
        driver.execute(null, "UPDATE channel SET country = CASE group_key WHEN 'g1' THEN 'FR' ELSE 'BE' END, theme = CASE group_key WHEN 'g1' THEN 'sport' ELSE 'news' END", 0)
        driver.execute(null, "UPDATE channel SET variant_key = 'gamma', variant_rank = CASE key WHEN 'fhd' THEN 1 ELSE 2 END, tvg_id = NULL WHERE key IN ('fhd', 'hd')", 0)
        database.outdateLists()
        assertTrue(lists.compute(profile))
        import(*listOf("a", "b").map { "$it.fr" to listOf(programme(0.hours, "Film on $it")) }.toTypedArray())
    }

    /** What the global search finds: the channels by their names, and those of the programmes. */
    private suspend fun found(): Pair<List<String>, List<String>> {
        val list = checkNotNull(lists.read(profile, ListGrouping.COUNTRY))
        val names = ChannelSearch(list).find(SearchQuery.of("film")!!, 50).map { it.key }.sorted()
        return names to find("film").onAir.flatMap { it.channels }.map { it.key }.sorted()
    }

    @Test
    fun nothingOfWhatIsHiddenIsFound() = test {
        deliverGroups()
        assertEquals(listOf("a", "b", "fhd") to listOf("a", "b"), found())
        val overlay = OverlayEditor(database, vault, hlc, io).profile(profile)
        val group = ProviderGroup(source, "g1")
        // A line has its other quality left, which another group shows.
        val hidden = mapOf<ListItem, suspend () -> Unit>(
            group to { overlay.hide(Delivered(group, "Group")) },
            Country("FR") to { overlay.hide(Country("FR")) },
            Theme("sport") to { overlay.hide(Theme("sport")) },
            CountryTheme("FR", "sport") to { overlay.hide(CountryTheme("FR", "sport")) },
        )
        for ((item, hide) in hidden) {
            hide()
            assertTrue(lists.compute(profile))
            assertEquals(listOf("b", "hd") to listOf("b"), found(), "$item")
            overlay.show(item)
            assertTrue(lists.compute(profile))
        }
        val channel = Channel(source, "a")
        overlay.addFavourite(Delivered(channel, "Film Alpha"))
        overlay.hide(Delivered(channel, "Film Alpha"))
        assertTrue(lists.compute(profile))
        assertEquals(listOf("b", "fhd") to listOf("b"), found(), "hidden itself, even a favourite")
    }

    /** The user chose it one by one, in a playlist as among the favourites: it shows there, and is found by its name and by its programmes. */
    @Test
    fun aChannelOfAHiddenGroupIsFoundWhereTheUserPutIt() = test {
        deliverGroups()
        val overlay = OverlayEditor(database, vault, hlc, io).profile(profile)
        val channel = Delivered(Channel(source, "a"), "Film Alpha")
        overlay.hide(Country("FR"))
        assertTrue(lists.compute(profile))
        assertEquals(listOf("b", "hd") to listOf("b"), found())

        val id = overlay.playlists.create("Mine", listOf(channel)).id
        assertTrue(lists.compute(profile))
        assertEquals(listOf("a", "b", "hd") to listOf("a", "b"), found())

        overlay.playlists.delete(id)
        assertTrue(lists.compute(profile))
        assertEquals(listOf("b", "hd") to listOf("b"), found(), "in no list any more")

        overlay.addFavourite(channel)
        assertTrue(lists.compute(profile))
        assertEquals(listOf("a", "b", "hd") to listOf("a", "b"), found())
    }

    /** To see again and to come, as on air. */
    @Test
    fun theProgrammesOfAChannelOfAPlaylistAloneAreFoundWhateverTheirTime() = test {
        import("3.fr" to listOf(programme((-2).hours, "Film past"), programme(2.hours, "Film next")))
        driver.execute(null, "UPDATE channel SET country = 'FR' WHERE key = '3'", 0)
        database.outdateLists()
        val overlay = OverlayEditor(database, vault, hlc, io).profile(profile)
        overlay.hide(Country("FR"))
        assertTrue(lists.compute(profile))
        assertEquals(FoundProgrammes.NONE, find("film"))

        overlay.playlists.create("Mine", listOf(Delivered(Channel(source, "3"), "Channel 3")))
        assertTrue(lists.compute(profile))
        assertEquals(listOf("Film past") to listOf("Film next"), find("film").run { past.map { it.title } to coming.map { it.title } })
    }

    /** What the user hid, or what the PIN locks, stays out of the search wherever else it was put. */
    @Test
    fun neitherAChannelHiddenItselfNorALockedOneIsFoundByItsPlaylist() = test {
        deliverGroups()
        val overlay = OverlayEditor(database, vault, hlc, io).profile(profile)
        val channel = Delivered(Channel(source, "a"), "Film Alpha")
        overlay.playlists.create("Mine", listOf(channel))
        overlay.hide(channel)
        assertTrue(lists.compute(profile))
        assertEquals(listOf("b", "fhd") to listOf("b"), found(), "hidden, its group shown")
        overlay.hide(Country("FR"))
        assertTrue(lists.compute(profile))
        assertEquals(listOf("b", "hd") to listOf("b"), found(), "hidden, its group too")

        overlay.show(channel.item)
        driver.execute(null, "UPDATE channel SET adult_found = 1 WHERE key = 'a'", 0)
        database.outdateLists()
        assertTrue(lists.compute(profile))
        assertEquals(listOf("b", "hd") to listOf("b"), found(), "an adult one, locked")
    }

    /** Nor do they take the place of another, among the first ones that are kept. */
    @Test
    fun theAdultChannelsAreSearchedWithThePinOfTheProfileAlone() = test {
        deliver(*(0..3).map { channel("$it") }.toTypedArray(), channel("adult", tvgId = "2.fr"), channel("4", tvgId = "3.fr").copy(name = "XXX", catchup = Catchup(days = 2)))
        import(
            "0.fr" to listOf(programme(2.hours, "Film late")), "1.fr" to (0..8).map { programme((it * 10).minutes, "Film $it", stop = null) },
            "2.fr" to listOf(programme(3.hours, "Film shared")), "3.fr" to listOf(programme((-2).hours, "Film past")),
        )
        listOf("1", "3", "adult").forEach { driver.execute(null, "UPDATE channel SET adult_found = 1 WHERE key = '$it'", 0) }
        suspend fun find(pass: PinPass?, count: Int = 50) = search.programmes(profile, SearchQuery.of("film")!!, "fr", count, pass)

        for (pass in listOf(null, PinPass("other"))) {
            assertEquals(listOf("Film late", "Film shared"), find(pass).coming.map { it.title })
            assertEquals(listOf("Film late"), find(pass, count = 1).coming.map { it.title })
            assertEquals(listOf("2"), find(pass).coming.last().channels.map { it.key })
            assertEquals(emptyList(), find(pass).past)
        }
        val all = find(PinPass(profile))
        assertEquals(11, all.notOver.size)
        assertEquals(listOf("2", "adult"), all.coming.last().channels.map { it.key })
        assertEquals(listOf("3", "4"), all.past.single().channels.map { it.key })

        // By their group too.
        driver.execute(null, "UPDATE channel SET adult_found = 0, group_key = 'g'", 0)
        driver.execute(null, "INSERT INTO provider_group (source_id, key, name, sort_order, adult_found) VALUES ('$source', 'g', 'Adult', 0, 1)", 0)
        assertEquals(FoundProgrammes.NONE, find(null))
        assertEquals(11, find(PinPass(profile)).notOver.size)
    }

    @Test
    fun anImportShowsOnceInPlaceOnly() = test {
        import("0.fr" to listOf(programme(0.hours, "Film before")))
        stage(mapOf("0.fr" to listOf(programme(0.hours, "Film after"))))
        assertEquals(listOf("Film before"), titles("film"))

        import("0.fr" to listOf(programme(0.hours, "Film after")))
        assertEquals(listOf("Film after"), titles("film"))
        content.purgeOrphans()
        assertEquals(listOf("Film after"), titles("film"))
        assertEquals(listOf(listOf("1")), driver.rows("SELECT count(*) FROM programme_fts"))
    }

    /** The words first, then each row by its key: however many channels and programmes there are. */
    @Test
    fun nothingIsReadFromEndToEnd() = test {
        import("3.fr" to listOf(programme((-2).hours, "Film"), programme(0.hours, "Film")))
        driver.statements.clear()

        assertEquals(2, find("film").run { onAir + past + coming }.size)

        val reads = driver.statements.filter { it.trimStart().startsWith("SELECT") }.distinct()
        assertEquals(3, reads.count { "MATCH" in it }, "on, over, to come")
        reads.forEach { sql ->
            val plan = driver.planOf(sql)
            assertEquals(emptyList(), plan.filter { FULL_SCAN in it && it != "SCAN found" }, "$sql\n$plan")
            if ("MATCH" in sql) {
                assertTrue("programme_fts" in plan.first { "SCAN" in it || "SEARCH" in it }, "the words first: $plan")
                // One read for each row found otherwise, seconds for a short word.
                assertTrue(plan.any { "CO-ROUTINE found" in it }, "put in order before the list is read: $plan")
            }
        }
    }
}
