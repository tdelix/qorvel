package io.github.zimbrel.qorvel.core.db

import io.github.zimbrel.qorvel.core.classify.ClassifyDictionaries
import io.github.zimbrel.qorvel.core.classify.CountryDetector
import io.github.zimbrel.qorvel.core.classify.CountryOrigin
import io.github.zimbrel.qorvel.core.classify.ShownNames
import io.github.zimbrel.qorvel.core.classify.ThemeOrigin
import io.github.zimbrel.qorvel.core.device.RenderLevel
import io.github.zimbrel.qorvel.core.epg.GuideMatchMethod
import io.github.zimbrel.qorvel.core.epg.VariantNames
import io.github.zimbrel.qorvel.core.epg.receivedNames
import io.github.zimbrel.qorvel.core.model.ChannelRanking
import io.github.zimbrel.qorvel.core.model.GroupMode
import io.github.zimbrel.qorvel.core.model.ListGrouping
import io.github.zimbrel.qorvel.core.model.SourceAddress
import io.github.zimbrel.qorvel.core.model.SourceType
import io.github.zimbrel.qorvel.core.model.grouping
import io.github.zimbrel.qorvel.core.overlay.CategoryArrangement
import io.github.zimbrel.qorvel.core.overlay.ChannelCorrection
import io.github.zimbrel.qorvel.core.overlay.Country
import io.github.zimbrel.qorvel.core.overlay.CountryTheme
import io.github.zimbrel.qorvel.core.overlay.Delivered
import io.github.zimbrel.qorvel.core.overlay.DeviceSettingHlcStore
import io.github.zimbrel.qorvel.core.overlay.EffectiveList
import io.github.zimbrel.qorvel.core.overlay.FractionalIndex
import io.github.zimbrel.qorvel.core.overlay.GroupCorrection
import io.github.zimbrel.qorvel.core.overlay.HlcResult
import io.github.zimbrel.qorvel.core.overlay.HybridLogicalClock
import io.github.zimbrel.qorvel.core.overlay.InSource
import io.github.zimbrel.qorvel.core.overlay.ListItem
import io.github.zimbrel.qorvel.core.overlay.OrderContainer
import io.github.zimbrel.qorvel.core.overlay.OverlayEditor
import io.github.zimbrel.qorvel.core.overlay.OverlayRecord
import io.github.zimbrel.qorvel.core.overlay.PersonalGroup
import io.github.zimbrel.qorvel.core.overlay.ProviderGroup
import io.github.zimbrel.qorvel.core.overlay.RecentChannels
import io.github.zimbrel.qorvel.core.overlay.Theme
import io.github.zimbrel.qorvel.core.overlay.issued
import io.github.zimbrel.qorvel.core.search.ChannelSearch
import io.github.zimbrel.qorvel.core.search.SearchQuery
import io.github.zimbrel.qorvel.core.secret.AesGcmCipher
import io.github.zimbrel.qorvel.core.secret.CipherSecretVault
import io.github.zimbrel.qorvel.core.profile.PinPass
import io.github.zimbrel.qorvel.core.sources.ReadCategory
import io.github.zimbrel.qorvel.core.sources.ReadChannel
import io.github.zimbrel.qorvel.core.sources.StreamRef
import io.github.zimbrel.qorvel.core.secret.SecretVault
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.seconds
import io.github.zimbrel.qorvel.core.overlay.Channel as ChannelItem
import io.github.zimbrel.qorvel.core.overlay.OrderPosition
import io.github.zimbrel.qorvel.core.overlay.Title
import io.github.zimbrel.qorvel.core.overlay.TitleCategory
import io.github.zimbrel.qorvel.core.overlay.TitleKind

/** The list of each profile, made from a real database and kept in it. Fictive values only. */
@OptIn(ExperimentalCoroutinesApi::class)
class EffectiveListStoreTest {

    private val driver = RecordingDriver(inMemoryDriver())
    private val database = createDatabase(driver)
    private val testScope = TestScope()
    private val io = StandardTestDispatcher(testScope.testScheduler)
    private val clock = SettableClock()
    private val settings = DeviceSettingStore(database, clock)
    private val sources = SourceStore(database, clock)
    private val vault = CipherSecretVault.memoryOnly(AesGcmCipher.sessionKey(), io)
    private val channels = ChannelStore(database, vault, io)
    private val editor = OverlayEditor(
        database, vault, HybridLogicalClock("device", clock, FIXED_INSTANT - 1.days, DeviceSettingHlcStore(settings, io)), io,
    )
    private val lists = EffectiveListStore(database, vault, io)
    private val mine = editor.profile(ME)

    init {
        listOf(ME, OTHER).forEach { driver.execute(null, "INSERT INTO profile (id, name, created_at, updated_at) VALUES ('$it', '$it', 1, 1)", 0) }
    }

    @AfterTest
    fun closeDriver() = driver.close()

    private fun test(body: suspend TestScope.() -> Unit) = testScope.runTest { body() }

    /** One channel: its key, its group, its country and its theme, "-" for none. */
    private suspend fun addSource(groups: List<String>, vararg rows: String): String {
        clock.instant += 1.seconds
        val id = sources.add(SourceType.XTREAM, "Fictive", SourceAddress("example.invalid"))
        import(id, groups, *rows)
        return id
    }

    private suspend fun import(source: String, groups: List<String>, vararg rows: String) {
        val read = rows.map { row -> row.split(' ').map { part -> part.takeIf { it != "-" } } }
        channels.replaceCache(
            source,
            groups.mapIndexed { order, key -> ReadCategory(key, "Group $key", order) },
            read.map { (key, group) ->
                // Numbers against the order: they must not count.
                val logo = "http://logo.invalid/$SECRET/$key.png"
                ReadChannel(key!!, "Name $key", number = 900 - key.last().code, groupKey = group, logoUrl = logo, stream = StreamRef.ProviderId(key))
            },
            refreshedAt = clock.now(),
        )
        database.transaction {
            read.forEach { (key, _, country, theme) -> database.channelQueries.updateClassification(country, null, theme, null, 0L, source, key!!) }
        }
    }

    private suspend fun addUsual() = addSource(
        listOf("g1", "g2"), "a g2 FR sport", "b g1 BE news", "c g1 FR news", "d g2 - sport", "e g1 BE -",
    )

    private suspend fun made(grouping: ListGrouping = ListGrouping.PROVIDER, profile: String = ME): EffectiveList {
        assertTrue(lists.compute(profile))
        return assertNotNull(lists.read(profile, grouping)).also { assertTrue(it.isCurrent) }
    }

    /** The groups with the keys of their channels; a source is named by its rank. */
    private fun EffectiveList.told(): List<String> {
        val ids = sources.all().map { it.id }
        return groups.map { group ->
            val container = when (val it = group.container) {
                is ProviderGroup -> "${ids.indexOf(it.sourceId)}:${it.key}"
                is PersonalGroup -> "my ${group.name}"
                else -> it.encode().replace("country_theme/", "").replace("country/", "").replace("theme/", "")
            }
            "$container=${group.channels.joinToString("") { it.key }}"
        }
    }

    private suspend fun everywhere(profile: String = ME): List<List<String>> = ListGrouping.entries.map { made(it, profile).told() }

    private fun item(source: String, key: String) = ChannelItem(source, key)

    private fun channel(source: String, key: String) = Delivered(item(source, key), "Name $key", "http://logo.invalid/$SECRET/$key.png")

    private fun group(source: String, key: String) = Delivered(ProviderGroup(source, key), "Group $key")

    private fun HlcResult?.later() = issued().also { clock.instant += 1.seconds }

    // --- the groupings

    @Test
    fun theChannelsAreGroupedInTheOrderOfTheProvider() = test {
        addUsual()

        assertEquals(
            listOf(
                listOf("0:g1=bce", "0:g2=ad"),
                listOf("FR=ac", "BE=be", "=d"),
                listOf("sport=ad", "news=bc", "other=e"),
                listOf("FR/sport=a", "FR/news=c", "BE/news=b", "BE/other=e", "/sport=d"),
            ),
            everywhere(),
        )
    }

    /** However early it is delivered, as long as the user does not give it a place. */
    @Test
    fun whatIsNotKnownOfAChannelComesLast() = test {
        addSource(listOf("g"), "a g - -", "b g FR -", "c g - sport", "d g FR news", "e g BE -", "f g BE sport")

        val (_, countries, themes, both) = everywhere()
        assertEquals(listOf("FR=bd", "BE=ef", "=ac"), countries)
        assertEquals(listOf("sport=cf", "news=d", "other=abe"), themes)
        assertEquals(listOf("FR/news=d", "FR/other=b", "BE/sport=f", "BE/other=e", "/sport=c", "/other=a"), both)
    }

    @Test
    fun theSourcesFollowEachOtherInTheOrderTheyWereAdded() = test {
        addSource(listOf("g"), "z g BE sport", "y g FR sport")
        addSource(listOf("g"), "b g FR sport", "a g DE news")

        assertEquals(listOf("0:g=zy", "1:g=ba"), made().told())
        assertEquals(listOf("BE=z", "FR=yb", "DE=a"), made(ListGrouping.COUNTRY).told())
    }

    /** Some providers deliver their groups apart: a channel may name one that never came, or none. */
    @Test
    fun noChannelIsLostForWantOfAGroup() = test {
        val source = addSource(listOf("g"), "a - FR sport", "b gone FR sport", "c g FR sport", "d gone FR sport")

        val list = made()

        assertEquals(listOf("0:g=c", "0:gone=bd", "0:=a"), list.told())
        assertEquals(listOf("Group g", null, null), list.groups.map { it.name })
        assertEquals(ProviderGroup(source, "gone"), list.groups[1].container)
    }

    @Test
    fun aGroupIsFoundAgainByItsKey() = test {
        val source = addUsual()
        mine.addFavourite(channel(source, "a")).issued()
        mine.createGroup("Evening", "V", listOf(channel(source, "b")))

        ListGrouping.entries.forEach { grouping ->
            made(grouping).groups.forEach { assertEquals(it.container, OrderContainer.decode(it.key)) }
        }
        assertEquals(ChannelRanking.entries.map { it.name }, ChannelRanking.entries.map { it.grouping.name })
    }

    @Test
    fun aChannelSaysWhatItsProviderAndTheUserSayOfIt() = test {
        val source = addUsual()
        database.channelQueries.transaction { driver.execute(null, "UPDATE channel SET has_catchup = 1, catchup_days = 7 WHERE key = 'a'", 0) }
        editor.household.correctChannel(channel(source, "a"), GroupCorrection.Name("Mine")).issued()
        editor.household.correctGroup(group(source, "g2"), GroupCorrection.Name("My group")).issued()
        mine.hide(channel(source, "c")).issued()
        // What a gesture keeps of the name delivered then corrects nothing.
        mine.addFavourite(Delivered(item(source, "d"), "Old name")).issued()
        mine.hide(Delivered(ProviderGroup(source, "g1"), "Old group")).later()
        mine.show(ProviderGroup(source, "g1")).later()

        val list = made()

        val a = list.channels.getValue(item(source, "a"))
        assertEquals(listOf<Any?>("Mine", 900 - 'a'.code, CountryTheme("FR", "sport"), true, 7), listOf(a.name, a.number, a.place, a.hasReplay, a.replayDays))
        val d = list.channels.getValue(item(source, "d"))
        assertEquals(listOf<Any?>("Name d", CountryTheme(null, "sport"), false), listOf(d.name, d.place, d.hasReplay))
        assertEquals(listOf(null, "Group g1", "My group"), list.groups.map { it.name })
        assertEquals(setOf("a", "b", "d", "e"), list.channels.keys.map { it.key }.toSet())
    }

    /** What the user does with a channel never renumbers it; a number its provider gave is told from a rank. */
    @Test
    fun aChannelKeepsItsNumberWhateverTheUserDoesWithIt() = test {
        val source = addUsual()
        clock.instant += 1.seconds
        val ranked = sources.add(SourceType.XTREAM, "Fictive", SourceAddress("example.invalid"))
        channels.replaceCache(
            ranked, listOf(ReadCategory("g1", "Group g1", 0)), listOf(ReadChannel("z", "Name z", groupKey = "g1", stream = StreamRef.ProviderId("z"))),
            refreshedAt = clock.now(),
        )
        fun EffectiveList.numbers() = listOf(item(source, "a"), item(source, "d"), item(ranked, "z")).map { channels.getValue(it).let { shown -> shown.number to shown.isProviderNumber } }
        val before = made().numbers()
        assertEquals(listOf(900 - 'a'.code to true, 900 - 'd'.code to true, 1 to false), before)

        mine.addFavourite(channel(source, "d")).later()
        editor.household.correctChannel(channel(source, "a"), GroupCorrection.Name("Mine")).later()
        val g2 = ProviderGroup(source, "g2")
        mine.place(g2, item(source, "d"), FractionalIndex.between(null, assertNotNull(lists.positionOf(ME, g2, item(source, "a"))))).later()
        mine.addFavourite(channel(ranked, "z")).later()

        val after = made()
        assertEquals(listOf("favorites=dz", "0:g1=bce", "0:g2=da", "1:g1=z"), after.told(), "moved, renamed, in the favourites")
        assertEquals(before, after.numbers())
    }

    // --- favourites and personal groups

    @Test
    fun theFavouritesThenThePersonalGroupsComeFirstInEveryGrouping() = test {
        val source = addUsual()
        listOf("d", "a").forEach { mine.addFavourite(channel(source, it)).later() }
        mine.createGroup("Second", "k", listOf(channel(source, "a")))
        mine.createGroup("First", "V")
        val deleted = mine.createGroup("Deleted", "1", listOf(channel(source, "a"))).group
        mine.deleteGroup(deleted).issued()
        val hidden = mine.createGroup("Hidden", "1", listOf(channel(source, "a"))).group
        mine.setGroupHidden(hidden, true).issued()

        everywhere().forEach { assertEquals(listOf("favorites=da", "my First=", "my Second=a"), it.take(3)) }
        assertEquals(listOf("0:g1=bce", "0:g2=ad"), made().told().drop(3), "they stay in their group")

        mine.renameGroup(deleted, "Back").issued()
        assertEquals("my Back=a", made().told()[1])
    }

    @Test
    fun whatIsAddedComesLast() = test {
        val source = addUsual()
        listOf("c", "a", "b").forEach { mine.addFavourite(channel(source, it)).later() }
        // Added once more while it is there: it does not move. Removed, then added: it does.
        mine.addFavourite(channel(source, "c")).later()
        mine.removeFavourite(item(source, "a")).later()
        mine.addFavourite(channel(source, "a")).later()
        assertEquals("favorites=cba", made().told().first())

        // Those of one gesture keep the order of their provider.
        mine.createGroup("Evening", "V", listOf("e", "b").map { channel(source, it) })
        assertEquals("my Evening=be", made().told()[1])
    }

    @Test
    fun aFavouriteThatIsGoneComesBackWithItsChannel() = test {
        val source = addUsual()
        mine.addFavourite(channel(source, "a")).later()
        import(source, listOf("g1"), "b g1 BE news")
        assertEquals(listOf("0:g1=b"), made().told())

        import(source, listOf("g1"), "b g1 BE news", "a g1 FR news")
        assertEquals(listOf("favorites=a", "0:g1=ba"), made().told())
    }

    /** What the user did with it waits with it, out of sight. */
    @Test
    fun aChannelThatComesBackHasItsNameItsPlaceAndItsMasksAgain() = test {
        val source = addSource(listOf("g1"), "a g1 FR sport", "b g1 BE news", "c g1 FR news", "d g1 FR news")
        val group = ProviderGroup(source, "g1")
        editor.household.correctChannel(channel(source, "c"), GroupCorrection.Name("Mine")).later()
        mine.place(group, item(source, "c"), FractionalIndex.between(null, lists.positionOf(ME, group, item(source, "a")))).later()
        mine.hide(channel(source, "d")).later()
        val before = made().told()
        assertEquals(listOf("0:g1=cab"), before)

        import(source, listOf("g1"), "a g1 FR sport", "b g1 BE news")
        assertEquals(listOf("0:g1=ab"), made().told())
        assertNull(lists.positionOf(ME, group, item(source, "d")), "it is nowhere")
        assertNull(lists.logoUrl(item(source, "c")))

        import(source, listOf("g1"), "a g1 FR sport", "b g1 BE news", "c g1 FR news", "d g1 FR news")
        assertEquals(before, made().told())
        assertEquals("Mine", made().channels.getValue(item(source, "c")).name)
        assertEquals(listOf<ListItem>(item(source, "d")), lists.hidden(ME))
    }

    /** The overlay is no cache: should the provider give the channel again after all, all that was done with it is there. */
    @Test
    fun aChannelDeletedAfterItsTimeLeavesWhatTheUserDidWithIt() = test {
        val source = addSource(listOf("g1"), "a g1 FR sport", "b g1 BE news", "c g1 FR news", "d g1 FR news")
        val group = ProviderGroup(source, "g1")
        editor.household.correctChannel(channel(source, "c"), GroupCorrection.Name("Mine")).later()
        mine.place(group, item(source, "c"), FractionalIndex.between(null, lists.positionOf(ME, group, item(source, "a")))).later()
        mine.addFavourite(channel(source, "c")).later()
        mine.hide(channel(source, "d")).later()
        val before = made().told()
        val overlay = { listOf("overlay_field", "overlay_set").map { driver.rows("SELECT * FROM $it") } }
        val kept = overlay()

        import(source, listOf("g1"), "a g1 FR sport", "b g1 BE news")
        clock.instant += 91.days
        import(source, listOf("g1"), "a g1 FR sport", "b g1 BE news")

        assertEquals(listOf<String?>("a", "b"), driver.rows("SELECT key FROM channel ORDER BY key").map { it.single() })
        assertEquals(kept, overlay())
        import(source, listOf("g1"), "a g1 FR sport", "b g1 BE news", "c g1 FR news", "d g1 FR news")
        assertEquals(before, made().told())
        assertEquals("Mine", made().channels.getValue(item(source, "c")).name)
    }

    // --- what is hidden

    @Test
    fun whatIsHiddenLeavesEveryGroupingAndAHiddenGroupLeavesWhatTheUserPicked() = test {
        val source = addUsual()
        listOf("a", "b", "c", "d", "e").forEach { mine.addFavourite(channel(source, it)).later() }
        mine.createGroup("Evening", "V", listOf("a", "b", "c", "d", "e").map { channel(source, it) })
        val cases: List<Pair<ListItem, String>> = listOf(
            item(source, "a") to "bcde",
            ProviderGroup(source, "g2") to "bce",
            Country("FR") to "bde",
            Country(null) to "abce",
            Theme("news") to "ade",
            Theme(null) to "abcd",
            CountryTheme("BE", "news") to "acde",
        )
        cases.forEach { (hidden, left) ->
            when (hidden) {
                is ChannelItem -> mine.hide(Delivered(hidden, "Name")).later()
                is ProviderGroup -> mine.hide(Delivered(hidden, "Group")).later()
                is io.github.zimbrel.qorvel.core.overlay.DetectedGroup -> mine.hide(hidden).later()
                is TitleCategory, is Title, is InSource -> error("not of the channels")
            }
            // The user picked each of them: hiding what they come in takes none of them away.
            val picked = if (hidden is ChannelItem) left else "abcde"
            everywhere().forEach { told ->
                assertEquals(listOf("favorites=$picked", "my Evening=$picked"), told.take(2), "$hidden")
                assertEquals(left.toSet(), told.drop(2).flatMap { it.substringAfter('=').toList() }.toSet(), "$hidden")
            }
            mine.show(hidden).later()
        }
        everywhere().forEach { assertEquals("favorites=abcde", it.first()) }
    }

    @Test
    fun aFavouriteOfAHiddenGroupIsStillAllThatItIs() = test {
        val source = addUsual()
        mine.addFavourite(channel(source, "c")).later()
        val before = made().channels.getValue(item(source, "c"))
        mine.hide(Country("FR")).later()

        val list = made()
        assertEquals(before, list.channels.getValue(item(source, "c")), "its country is still known")
        assertEquals(setOf("b", "c", "d", "e"), list.channels.keys.map { it.key }.toSet(), "no other channel of it")
        assertNull(lists.positionOf(ME, OrderContainer.Groups, Country("FR")), "a group that does not show has no place")

        mine.hide(channel(source, "c")).later()
        everywhere().forEach { told -> assertFalse(told.any { it.startsWith("favorites") }) }
    }

    @Test
    fun theHiddenItemsAreListedByKindThenAsTheyWereHidden() = test {
        val source = addUsual()
        mine.hide(Theme("news")).later()
        mine.hide(Country("FR")).later()
        mine.hide(CountryTheme("BE", "news")).later()
        mine.hide(channel(source, "b")).later()
        mine.hide(group(source, "g1")).later()
        mine.hide(channel(source, "a")).later()
        mine.hide(Country("BE")).later()

        assertEquals(
            listOf(
                item(source, "b"), item(source, "a"), CountryTheme("BE", "news"), ProviderGroup(source, "g1"),
                Country("FR"), Country("BE"), Theme("news"),
            ),
            lists.hidden(ME),
        )
        assertEquals(emptyList(), lists.hidden(OTHER))
    }

    // --- the categories of the movies and of the series

    private suspend fun store(source: String, vararg names: String) = MovieStore(database, vault, clock, io)
        .write(source, names.mapIndexed { order, name -> ReadCategory(name.lowercase(), name, order) }, emptyFlow())

    private fun category(source: String, key: String, kind: TitleKind = TitleKind.MOVIES) = TitleCategory(kind, source, key)

    private suspend fun arranged(source: String, profile: String = ME, kind: TitleKind = TitleKind.MOVIES) = CategoryArrangementStore(database, io).read(profile, kind, source)

    /** They are of another list than that of the channels, which takes long to make. */
    @Test
    fun theCategoriesAreArrangedWithoutTheListOfTheChannelsBeingMadeAgain() = test {
        val source = addUsual()
        store(source, "Action", "Drama")
        made()
        suspend fun isCurrent() = assertNotNull(lists.read(ME, ListGrouping.PROVIDER)).isCurrent

        mine.hide(mapOf(category(source, "drama") to "Drama")).later()
        assertTrue(isCurrent())
        mine.show(category(source, "drama")).later()
        assertTrue(isCurrent())
        mine.place(OrderContainer.TitleCategories(TitleKind.MOVIES), category(source, "drama"), "A").later()
        assertTrue(isCurrent())
        // As it is for a group.
        mine.hide(group(source, "g1")).later()
        assertFalse(isCurrent())
    }

    @Test
    fun theCategoriesOfOneSourceAndOfOneCatalogueAreReadForTheProfileAlone() = test {
        val (first, second) = addUsual() to addUsual()
        mine.hide(mapOf(category(first, "x") to "X")).later()
        mine.hide(mapOf(category(second, "y") to "Y")).later()
        mine.hide(mapOf(category(first, "z", TitleKind.SERIES) to "Z")).later()
        mine.place(OrderContainer.TitleCategories(TitleKind.MOVIES), category(first, "w"), "A").later()

        assertEquals(CategoryArrangement(setOf("x"), mapOf("w" to OrderPosition("A", "device"))), arranged(first))
        assertEquals(CategoryArrangement(setOf("y")), arranged(second))
        assertEquals(CategoryArrangement(setOf("z")), arranged(first, kind = TitleKind.SERIES))
        assertEquals(CategoryArrangement(), arranged(first, profile = OTHER))

        mine.show(category(first, "x")).later()
        assertEquals(emptySet(), arranged(first).hidden)
        sources.delete(second)
        assertEquals(CategoryArrangement(), arranged(second))
    }

    /** Those of another source, or what changes nothing of them, tell nothing. */
    @Test
    fun theCategoriesOfASourceAreFollowedAsTheyAreArranged() = test {
        val (first, second) = addUsual() to addUsual()
        val told = mutableListOf<CategoryArrangement>()
        backgroundScope.launch { CategoryArrangementStore(database, io).follow(ME, TitleKind.MOVIES, first).collect(told::add) }
        runCurrent()
        assertEquals(listOf(CategoryArrangement()), told)
        mine.hide(mapOf(category(first, "x") to "X")).later()
        runCurrent()
        assertEquals(listOf(setOf(), setOf("x")), told.map { it.hidden })
        mine.hide(mapOf(category(second, "y") to "Y")).later()
        mine.hide(mapOf(category(first, "z", TitleKind.SERIES) to "Z")).later()
        runCurrent()
        assertEquals(2, told.size)
        mine.place(OrderContainer.TitleCategories(TitleKind.MOVIES), category(first, "v"), "A").later()
        runCurrent()
        assertEquals(setOf("v"), told.last().places.keys)
        mine.show(category(first, "x")).later()
        runCurrent()
        assertEquals(4, told.size)
        assertEquals(emptySet(), told.last().hidden)
    }

    @Test
    fun theHiddenCategoriesAreListedAfterTheOthersByTheirNames() = test {
        val source = addUsual()
        store(source, "Action", "XXX")
        mine.hide(mapOf(category(source, "s", TitleKind.SERIES) to "Sagas")).later()
        mine.hide(mapOf(category(source, "xxx") to "XXX")).later()
        mine.hide(mapOf(category(source, "action") to "Former name")).later()
        mine.hide(mapOf(category(source, "gone") to "Gone")).later()
        mine.hide(mapOf(category(source, "adult") to "Adult")).later()
        mine.hide(group(source, "g1")).later()
        val shown = listOf(
            HiddenItem(ProviderGroup(source, "g1"), "Group g1"), HiddenItem(category(source, "action"), "Action"), HiddenItem(category(source, "gone"), "Gone"),
            HiddenItem(category(source, "s", TitleKind.SERIES), "Sagas"),
        )

        assertEquals(shown, lists.followHidden(ME).first())
        assertEquals(setOf("XXX", "Adult"), lists.followHidden(ME, PinPass(ME)).first().filter { it !in shown }.map { it.name }.toSet())
        assertEquals(emptyList(), lists.followHidden(OTHER).first())
        assertEquals(listOf<ListItem>(category(source, "gone")), lists.hiddenWith(ME, category(source, "gone")))
    }

    @Test
    fun aCategoryHiddenIsToldAtOnceAndAChildShowsItAgainWithItsPinAlone() = test {
        database.profileQueries.insertChild("small", "Small", ByteArray(32), ByteArray(16), 1L, 1L)
        val source = addUsual()
        val item = category(source, "x")
        val child = editor.profile("small")
        val seen = mutableListOf<List<ListItem>>()
        backgroundScope.launch { lists.followHidden(ME).collect { hidden -> seen += hidden.map { it.item } } }
        runCurrent()
        mine.hide(mapOf(item to "X")).later()
        runCurrent()
        mine.show(item).later()
        runCurrent()
        assertEquals(listOf(emptyList(), listOf<ListItem>(item), emptyList()), seen)
        child.hide(mapOf(item to "X")).later()
        assertNull(child.show(item))
        assertNotNull(child.show(item, PinPass("small")))
    }

    /** As the movies and the series themselves: their categories are nothing to a child, nor to a profile with an age cap, from the time it has one. */
    @Test
    fun theHiddenCategoriesAreNotListedToAProfileThatIsShownNoMovie() = test {
        database.profileQueries.insertChild("small", "Small", ByteArray(32), ByteArray(16), 1L, 1L)
        val source = addUsual()
        val group = group(source, "g1")
        val categories = TitleKind.entries.map { category(source, "x", it) }
        listOf(mine, editor.profile("small")).forEach { profile ->
            categories.forEach { profile.hide(mapOf(it to "X")).later() }
            profile.hide(group).later()
        }
        val all = listOf<ListItem>(ProviderGroup(source, "g1")) + categories
        val seen = mutableListOf<List<ListItem>>()
        backgroundScope.launch { lists.followHidden(ME).collect { hidden -> seen += hidden.map { it.item } } }
        runCurrent()
        database.profileQueries.setRatingCap(12, 2L, ME)
        runCurrent()
        assertEquals(all.take(1), lists.hidden(ME))
        database.profileQueries.setRatingCap(null, 3L, ME)
        runCurrent()
        assertEquals(listOf(all, all.take(1), all), seen)
        assertEquals(all.take(1), lists.hidden("small"))
        assertEquals(all.take(1), lists.followHidden("small", PinPass("small")).first().map { it.item })
    }

    @Test
    fun theHiddenItemsAreFollowedWithoutWaitingForTheList() = test {
        val source = addUsual()
        val seen = mutableListOf<List<ListItem>>()
        backgroundScope.launch { lists.followHidden(ME).collect { hidden -> seen += hidden.map { it.item } } }
        runCurrent()
        mine.hide(Country("FR")).later()
        runCurrent()
        mine.hide(channel(source, "a")).later()
        runCurrent()
        // Nothing this profile hid.
        mine.addFavourite(channel(source, "b")).later()
        editor.profile(OTHER).hide(Country("BE")).later()
        runCurrent()
        mine.show(Country("FR")).later()
        runCurrent()

        assertEquals(
            listOf(emptyList(), listOf(Country("FR")), listOf(item(source, "a"), Country("FR")), listOf(item(source, "a"))),
            seen,
        )
    }

    // --- corrections

    @Test
    fun aCorrectionComesBeforeWhatWasDetected() = test {
        val source = addUsual()
        editor.household.correctGroup(group(source, "g2"), GroupCorrection.InCountry("DE"), GroupCorrection.WithTheme("kids")).issued()
        editor.household.correctChannel(channel(source, "a"), GroupCorrection.InCountry("ES")).issued()

        assertEquals(listOf("ES=a", "BE=be", "FR=c", "DE=d"), made(ListGrouping.COUNTRY).told())
        assertEquals(listOf("kids=ad", "news=bc", "other=e"), made(ListGrouping.THEME).told())

        editor.household.correctChannel(channel(source, "a"), GroupCorrection.InCountry(null)).issued()
        // Nothing is called by an empty code: it corrects nothing.
        editor.household.correctGroup(group(source, "g2"), GroupCorrection.InCountry("")).issued()
        assertEquals(listOf("FR=ac", "BE=be", "=d"), made(ListGrouping.COUNTRY).told())
    }

    // --- what nothing tells the theme of: « Others », the radios just before

    @Test
    fun aChannelWithoutThemeIsAmongTheOthersLastOfItsCountryAndTheRadiosJustBefore() = test {
        addSource(listOf("g"), "a g FR -", "b g FR other", "c g FR radio", "d g FR sport", "e g BE -", "f g BE news", "g g - -")

        val (_, _, themes, both) = everywhere()
        assertEquals(listOf("sport=d", "news=f", "radio=c", "other=abeg"), themes)
        assertEquals(listOf("FR/sport=d", "FR/radio=c", "FR/other=ab", "BE/news=f", "BE/other=e", "/other=g"), both)
        assertEquals(listOf(null, "other", "radio", "sport", null, "news", null), driver.rows("SELECT theme FROM channel ORDER BY sort_order").map { it.single() }, "what is stored stays")
    }

    /** The regional channels, the videos on demand and the platforms are themes like the others: a correction leads there or away. */
    @Test
    fun theRegionalTheVodAndThePlatformsComeAfterTheGenresAndAreCorrectedAsThem() = test {
        val source = addSource(listOf("g"), "a g FR pluto_tv", "b g FR vod_kids", "c g FR regional", "d g FR radio", "e g FR sport", "f g FR -")
        assertEquals(listOf("FR/sport=e", "FR/regional=c", "FR/vod_kids=b", "FR/pluto_tv=a", "FR/radio=d", "FR/other=f"), everywhere()[3])

        editor.household.correctChannel(channel(source, "a"), GroupCorrection.WithTheme("sport")).issued()
        editor.household.correctChannel(channel(source, "f"), GroupCorrection.WithTheme("regional")).issued()
        assertEquals(listOf("FR/sport=ae", "FR/regional=cf", "FR/vod_kids=b", "FR/radio=d"), everywhere()[3])
    }

    @Test
    fun whatWasHiddenOrPlacedOnTheFormerGroupWithoutThemeIsReadOnTheOthers() = test {
        val source = addSource(listOf("g"), "a g FR -", "b g FR other", "c g FR sport", "d g BE -", "e g BE news")
        made()
        mine.hide(CountryTheme("FR", null)).later()
        assertEquals(listOf("BE/news=e", "BE/other=d", "FR/sport=c"), made(ListGrouping.COUNTRY_THEME).told().sorted())
        mine.show(CountryTheme("FR", null)).later()
        mine.hide(Theme(null)).later()
        assertEquals(listOf("sport=c", "news=e"), made(ListGrouping.THEME).told())
        mine.show(Theme(null)).later()

        suspend fun place(group: ListItem) = lists.positionOf(ME, OrderContainer.Groups, group)
        mine.place(OrderContainer.Groups, CountryTheme("BE", null), FractionalIndex.between(null, place(CountryTheme("BE", "news")))).later()
        assertEquals(listOf("FR/sport=c", "FR/other=ab", "BE/other=d", "BE/news=e"), made(ListGrouping.COUNTRY_THEME).told())
        assertEquals(source, sources.all().single().id)
    }

    @Test
    fun aLineOfQualitiesWithoutThemeTakesThatOfItsFirstQualityThatHasOne() = test {
        val source = addNamed(listOf("g"), "a|g|Kiddo FHD|-|FR", "b|g|Kiddo HD|-|FR", "c|g|Kiddo SD|-|FR")
        database.transaction {
            listOf("b" to "kids", "c" to "kids").forEach { (key, theme) -> database.channelQueries.updateClassification("FR", null, theme, null, 0L, source, key) }
        }
        val list = made(ListGrouping.COUNTRY_THEME)
        assertEquals(listOf("FR/kids=a"), list.told())
        assertEquals(listOf("a", "b", "c"), list.qualitiesOf("a"))
    }

    // --- order

    @Test
    fun aChannelGoesBetweenTwoThatWereNeverPlacedInOneWrite() = test {
        val source = addSource(listOf("g"), "a g FR sport", "b g FR sport", "c g FR sport", "d g FR sport")
        listOf("d", "c", "b", "a").forEach { mine.addFavourite(channel(source, it)).later() }
        made()
        val containers = listOf(
            ProviderGroup(source, "g") to listOf("a", "b", "c", "d"), Country("FR") to listOf("a", "b", "c", "d"),
            OrderContainer.Favourites to listOf("d", "c", "b", "a"),
        )
        containers.forEach { (container, keys) ->
            val (first, second, _, last) = keys.map { item(source, it) }
            val places = keys.map { assertNotNull(lists.positionOf(ME, container, item(source, it))) }
            assertEquals(places.sorted(), places, "$container")

            mine.place(container, last, FractionalIndex.between(places[0], places[1])).later()

            assertEquals(listOf(first, last, second), madeGroup(container).take(3), "$container")
            assertEquals(FractionalIndex.between(places[0], places[1]), lists.positionOf(ME, container, last))
        }
        // Each group has its own order.
        assertEquals(listOf("sport=abcd"), made(ListGrouping.THEME).told().drop(1))
    }

    private suspend fun madeGroup(container: OrderContainer): List<ChannelItem> =
        ListGrouping.entries.flatMap { made(it).groups }.first { it.container == container }.channels

    @Test
    fun aPlaceIsTheSameHiddenOrNot() = test {
        val source = addUsual()
        mine.place(Country("FR"), item(source, "c"), "1").later()
        made()
        val before = placesOf(source)
        mine.hide(channel(source, "a")).later()
        made()
        assertEquals(before.filterKeys { it != item(source, "a").encode() && it != CountryTheme("FR", "sport").encode() }, placesOf(source).filterKeys { it != item(source, "a").encode() })
        mine.place(Country("FR"), item(source, "c"), null).later()
        assertEquals(listOf("FR=c", "BE=be", "=d"), made(ListGrouping.COUNTRY).told())
        assertNull(lists.positionOf(ME, Country("FR"), item(source, "unknown")))
        assertNull(lists.positionOf(ME, OrderContainer.Favourites, item(source, "a")), "no favourite")
    }

    private suspend fun placesOf(source: String): Map<String, String?> = buildMap {
        listOf("a", "b", "c", "d").forEach { put(item(source, it).encode(), lists.positionOf(ME, Country("FR"), item(source, it))) }
        val groups: List<ListItem> = listOf(
            ProviderGroup(source, "g1"), ProviderGroup(source, "g2"), Country("FR"), Country("BE"), Country(null), Theme("news"),
            CountryTheme("FR", "sport"), CountryTheme("BE", "news"),
        )
        groups.forEach { group -> lists.positionOf(ME, OrderContainer.Groups, group)?.let { put(group.encode(), it) } }
    }

    @Test
    fun aGroupGoesWhereItIsPutAmongThoseNeverPlaced() = test {
        val source = addUsual()
        made()
        suspend fun place(group: ListItem) = lists.positionOf(ME, OrderContainer.Groups, group)

        // The one of the channels without a country moves as another.
        mine.place(OrderContainer.Groups, Country(null), FractionalIndex.between(place(Country("FR")), place(Country("BE")))).later()
        mine.place(OrderContainer.Groups, ProviderGroup(source, "g1"), FractionalIndex.between(place(ProviderGroup(source, "g2")), null)).later()
        mine.place(OrderContainer.Groups, CountryTheme("BE", "news"), FractionalIndex.between(place(CountryTheme("BE", "other")), null)).later()

        assertEquals(listOf("0:g2=ad", "0:g1=bce"), made().told())
        assertEquals(listOf("FR=ac", "=d", "BE=be"), made(ListGrouping.COUNTRY).told())
        assertEquals(listOf("FR/sport=a", "FR/news=c", "BE/other=e", "BE/news=b", "/sport=d"), made(ListGrouping.COUNTRY_THEME).told())
    }

    /** The themes of a country are under it: one first or last of them is not under another country for that. */
    @Test
    fun aThemeMovesWithinItsCountryWhateverBecomesOfTheOrderOfTheCountries() = test {
        val source = addSource(emptyList(), "a - FR sport", "b - BE sport", "c - BE news", "d - BE kids", "e - DE sport")
        made()
        suspend fun move(theme: String, after: String?, before: String?) {
            val (item, low, high) = listOf(theme, after, before).map { it?.let { CountryTheme("BE", it) } }
            val places = assertNotNull(lists.placesBetween(ME, OrderContainer.Groups, assertNotNull(item), low, high))
            assertEquals(1, places.size)
            mine.place(OrderContainer.Groups, places).later()
        }
        move("news", after = null, before = "sport")
        assertEquals(listOf("FR/sport=a", "BE/news=c", "BE/sport=b", "BE/kids=d", "DE/sport=e"), made(ListGrouping.COUNTRY_THEME).told())
        move("news", after = "kids", before = null)
        val last = listOf("BE/sport=b", "BE/kids=d", "BE/news=c")
        assertEquals(listOf("FR/sport=a") + last + "DE/sport=e", made(ListGrouping.COUNTRY_THEME).told())

        mine.place(OrderContainer.PreferredCountries, Country("DE"), "V").later()
        assertEquals(listOf("DE/sport=e", "FR/sport=a") + last, made(ListGrouping.COUNTRY_THEME).told())
        import(source, emptyList(), "b - BE sport", "c - BE news", "d - BE kids", "a - FR sport", "e - DE sport")
        assertEquals(listOf("DE/sport=e") + last + "FR/sport=a", made(ListGrouping.COUNTRY_THEME).told())
    }

    /** One device is enough: what is hidden between two of them keeps its place, which another may take meanwhile. */
    @Test
    fun oneGoesBetweenTwoThatShareAPosition() = test {
        val source = addSource(listOf("g"), "a g FR sport", "b g FR sport", "c g FR sport", "d g FR sport", "e g FR sport")
        val container = ProviderGroup(source, "g")
        made()
        suspend fun move(key: String, after: String?, before: String?): Int {
            val places = assertNotNull(lists.placesBetween(ME, container, item(source, key), after?.let { item(source, it) }, before?.let { item(source, it) }))
            mine.place(container, places).later()
            return places.size
        }
        assertEquals(1, move("d", after = "a", before = "b"))
        mine.hide(channel(source, "d")).later()
        made()
        assertEquals(1, move("e", after = "a", before = "b"))
        assertEquals(lists.positionOf(ME, container, item(source, "d")), lists.positionOf(ME, container, item(source, "e")))
        mine.show(item(source, "d")).later()
        assertEquals(listOf("0:g=adebc"), made().told())

        assertEquals(2, move("c", after = "d", before = "e"))
        assertEquals(listOf("0:g=adceb"), made().told())
        assertEquals(1, move("b", after = "c", before = "e"))
        assertEquals(listOf("0:g=adcbe"), made().told())
    }

    /** Ticked here and there, they come together between the two, in the order they show. */
    @Test
    fun aRunOfChannelsGoesBetweenTwoInItsOrder() = test {
        val source = addSource(listOf("g"), "a g FR sport", "b g FR sport", "c g FR sport", "d g FR sport", "e g FR sport", "f g FR sport")
        val container = ProviderGroup(source, "g")
        made()
        val moved = listOf("b", "e", "f").map { item(source, it) }
        mine.place(container, assertNotNull(lists.placesBetween(ME, container, moved, item(source, "c"), item(source, "d")))).later()
        assertEquals(listOf("0:g=acbefd"), made().told())
        mine.place(container, assertNotNull(lists.placesBetween(ME, container, listOf(item(source, "d"), item(source, "a")), after = null, before = item(source, "c")))).later()
        assertEquals(listOf("0:g=dacbef"), made().told())
        assertNull(lists.placesBetween(ME, container, moved, item(source, "unknown"), item(source, "d")))
    }

    @Test
    fun groupsThatShareAPositionMakeRoomToo() = test {
        addSource(emptyList(), "a - FR sport", "b - BE sport", "c - DE sport", "d - ES sport")
        made()
        listOf("FR", "BE", "DE").forEach { mine.place(OrderContainer.Groups, Country(it), "1").later() }
        assertEquals(listOf("FR=a", "BE=b", "DE=c", "ES=d"), made(ListGrouping.COUNTRY).told())
        mine.place(OrderContainer.Groups, assertNotNull(lists.placesBetween(ME, OrderContainer.Groups, Country("ES"), Country("FR"), Country("BE")))).later()
        assertEquals(listOf("FR=a", "ES=d", "BE=b", "DE=c"), made(ListGrouping.COUNTRY).told())
    }

    @Test
    fun nothingGoesNextToWhatIsGone() = test {
        val source = addUsual()
        made()
        val (a, gone) = listOf(item(source, "a"), item(source, "unknown"))
        assertNull(lists.placesBetween(ME, Country("FR"), item(source, "c"), gone, a))
        assertNull(lists.placesBetween(ME, Country("FR"), item(source, "c"), a, gone))
    }

    /** Its position is kept, and here there is no room before it: the one that would have to move is nowhere in the list. */
    @Test
    fun nothingGoesBeforeOneThatLeftThePlaceItShares() = test {
        val source = addSource(listOf("g"), "a g FR sport", "b g FR sport", "c g FR sport")
        val container = ProviderGroup(source, "g")
        listOf("a", "b").forEach { mine.place(container, item(source, it), "V").later() }
        mine.hide(channel(source, "b")).later()
        made()
        assertNull(lists.placesBetween(ME, container, item(source, "c"), item(source, "a"), item(source, "b")))
    }

    /** Asked for over an order that is not the one that is kept, after a move that failed for one. */
    @Test
    fun nothingGoesBetweenTwoThatAreTheOtherWayRound() = test {
        val source = addUsual()
        val group = made(ListGrouping.COUNTRY).groups.first { it.channels.size > 1 }
        val (first, next) = group.channels
        assertNull(lists.placesBetween(ME, group.container, item(source, "unknown"), after = next, before = first))
    }

    @Test
    fun thePositionOfAGroupThatMovedIsKnownBeforeTheNextList() = test {
        val source = addSource(listOf("g1", "g2", "g3"), "a g1 - -", "b g2 - -", "c g3 - -")
        made()
        suspend fun place(key: String) = lists.positionOf(ME, OrderContainer.Groups, ProviderGroup(source, key))
        val first = place("g1")

        mine.place(OrderContainer.Groups, ProviderGroup(source, "g1"), FractionalIndex.between(place("g2"), place("g3"))).later()
        mine.place(OrderContainer.Groups, ProviderGroup(source, "g2"), FractionalIndex.between(place("g1"), place("g3"))).later()
        assertEquals(listOf("0:g1=a", "0:g2=b", "0:g3=c"), made().told())
        assertTrue(place("g1") != first)

        mine.place(OrderContainer.Groups, ProviderGroup(source, "g1"), null).later()
        assertEquals(first, place("g1"))
    }

    @Test
    fun thePreferredCountriesComeFirstUnlessTheirGroupWasMoved() = test {
        addSource(emptyList(), "a - FR sport", "b - BE sport", "c - DE sport", "d - ES sport")
        mine.place(OrderContainer.PreferredCountries, Country("ES"), "k").later()
        mine.place(OrderContainer.PreferredCountries, Country("DE"), "V").later()

        assertEquals(listOf("DE=c", "ES=d", "FR=a", "BE=b"), made(ListGrouping.COUNTRY).told())
        assertEquals(listOf("DE/sport=c", "ES/sport=d", "FR/sport=a", "BE/sport=b"), made(ListGrouping.COUNTRY_THEME).told())

        mine.place(OrderContainer.Groups, Country("FR"), FractionalIndex.between(null, lists.positionOf(ME, OrderContainer.Groups, Country("DE")))).later()
        assertEquals(listOf("FR=a", "DE=c", "ES=d", "BE=b"), made(ListGrouping.COUNTRY).told())
    }

    // --- whose list, and whether it holds

    private suspend fun isCurrent(profile: String = ME) = lists.read(profile, ListGrouping.PROVIDER)?.isCurrent

    @Test
    fun twoProfilesHaveTheirOwnLists() = test {
        val source = addUsual()
        assertNull(lists.read(ME, ListGrouping.PROVIDER))
        made()
        made(profile = OTHER)

        // What every profile shares is written along with these: the name and the logo of the channel.
        mine.addFavourite(channel(source, "a")).later()
        mine.hide(channel(source, "b")).later()
        mine.hide(Country(null)).later()
        val group = mine.createGroup("Evening", "V", listOf(channel(source, "c"))).group
        val first = lists.positionOf(ME, OrderContainer.Groups, ProviderGroup(source, "g1"))
        mine.place(OrderContainer.Groups, ProviderGroup(source, "g2"), FractionalIndex.between(null, first)).later()

        assertEquals(listOf<Boolean?>(false, true), listOf(isCurrent(), isCurrent(OTHER)))
        assertEquals(listOf("favorites=a", "my Evening=c", "0:g2=a", "0:g1=ce"), made().told())
        assertEquals(listOf("0:g1=bce", "0:g2=ad"), made(profile = OTHER).told())
        assertNull(lists.positionOf(OTHER, OrderContainer.Favourites, item(source, "a")))

        editor.profile(OTHER).addFavourite(channel(source, "e")).later()
        mine.removeMember(group, item(source, "c")).later()
        assertEquals(listOf("favorites=a", "my Evening=", "0:g2=a", "0:g1=ce"), made().told())
    }

    @Test
    fun whateverChangesTheListOutdatesIt() = test {
        val source = addUsual()
        val group = mine.createGroup("Evening", "V", listOf(channel(source, "c"))).group
        val classifier = ChannelClassifier(database, settings, io) { ClassifyDictionaries.bundled }
        val changes: List<Pair<String, suspend () -> Unit>> = listOf(
            "an import" to { import(source, listOf("g1"), "a g1 FR sport", "b g1 FR sport", "c g1 FR sport") },
            "a classification" to { classifier.classifyDue() },
            "a member" to { mine.addMembers(group, listOf(channel(source, "b"))).later() },
            "a member less" to { mine.removeMember(group, item(source, "b")).later() },
            "a hidden group" to { mine.setGroupHidden(group, true).later() },
            "a group shown again" to { mine.setGroupHidden(group, false).later() },
            "a deleted group" to { mine.deleteGroup(group).later() },
            "a group back" to { mine.renameGroup(group, "Evening").later() },
            "a correction" to { editor.household.correctChannel(channel(source, "a"), GroupCorrection.WithTheme("kids")).later() },
            "a correction of a group" to { editor.household.correctGroup(group(source, "g1"), GroupCorrection.InCountry("BE")).later() },
            "a deleted source" to { sources.delete(source) },
        )
        // What the household shares outdates the list of everyone.
        val shared = setOf("an import", "a classification", "a correction", "a correction of a group", "a deleted source")
        assertTrue(changes.map { it.first }.containsAll(shared))
        changes.forEach { (what, change) ->
            made()
            made(profile = OTHER)
            change()
            assertEquals(listOf<Boolean?>(false, what !in shared), listOf(isCurrent(), isCurrent(OTHER)), what)
        }
        assertEquals(listOf("my Evening="), made().told())
    }

    @Test
    fun whatIsReadAsItIsDoesNotOutdateTheList() = test {
        val source = addUsual()
        val group = mine.createGroup("Evening", "V", listOf(channel(source, "c"))).group
        made()
        mine.setRanking(ChannelRanking.THEME).later()
        mine.setGroupMode(GroupMode.GLOBAL).later()
        mine.show(Country("FR")).later()
        editor.household.correctChannel(channel(source, "a"), GroupCorrection.Name("Mine"), ChannelCorrection.Logo("http://logo.invalid/mine.png")).later()
        editor.household.correctGroup(group(source, "g1"), GroupCorrection.Name("My group")).later()
        mine.renameGroup(group, "Night").later()

        val list = assertNotNull(lists.read(ME, ListGrouping.PROVIDER))

        assertTrue(list.isCurrent)
        assertEquals(listOf("Night", "My group", "Group g2"), list.groups.map { it.name })
        assertEquals("Mine", list.channels.getValue(item(source, "a")).name)
        driver.statements.clear()
        assertTrue(lists.compute(ME))
        assertTrue(driver.statements.none { it.startsWith("INSERT INTO") || "FROM channel" in it }, "nothing is made again")
    }

    /** What went since is not shown, even by a list that is not made again yet. */
    @Test
    fun anOutdatedListShowsNoChannelThatIsGone() = test {
        val source = addUsual()
        made()
        import(source, listOf("g1"), "b g1 BE news", "new g1 BE news")
        driver.execute(null, "UPDATE channel SET removed_at = 1 WHERE key = 'new'", 0)

        val list = assertNotNull(lists.read(ME, ListGrouping.PROVIDER))

        assertFalse(list.isCurrent)
        assertEquals(listOf("0:g1=b"), list.told())
        assertEquals(listOf("0:g1=b"), made().told(), "nor does one made since show a channel marked as removed")
    }

    @Test
    fun aHiddenItemKeepsItsNameWhateverBecomesOfIt() = test {
        val source = addSource(listOf("g1", "g2"), "a g1 FR sport", "b g2 BE news", "c g1 FR news")
        listOf("a", "b", "c").forEach { mine.hide(channel(source, it)).later() }
        listOf("g1", "g2").forEach { mine.hide(group(source, it)).later() }
        mine.hide(Country("FR")).later()
        editor.household.correctChannel(channel(source, "c"), GroupCorrection.Name("Mine")).later()
        // With the PIN: without it, one that left with its group may be an adult one.
        suspend fun told() = lists.followHidden(ME, PinPass(ME)).first().associate { it.item to it.name }
        val before = mapOf(
            item(source, "a") to "Name a", item(source, "b") to "Name b", item(source, "c") to "Mine",
            ProviderGroup(source, "g1") to "Group g1", ProviderGroup(source, "g2") to "Group g2", Country("FR") to null,
        )
        assertEquals(before, told())

        import(source, listOf("g1"), "a g1 FR sport")
        assertEquals(before, told(), "gone, but a short while ago")
        clock.instant += 91.days
        import(source, listOf("g1"), "a g1 FR sport")
        assertEquals(before, told(), "nothing else is left of them")

        sources.delete(source)
        assertEquals(mapOf<ListItem, String?>(Country("FR") to null), told(), "what is hidden goes with its source only")
    }

    /** Listed for the user to delete, never deleted by itself. */
    @Test
    fun onlyAHiddenChannelGoneForLongIsSaidToBe() = test {
        val source = addSource(listOf("g1"), "a g1 FR sport", "b g1 BE news")
        listOf("a", "b").forEach { mine.hide(channel(source, it)).later() }
        mine.hide(group(source, "g1")).later()
        mine.hide(Theme("news")).later()
        val seen = mutableListOf<List<ListItem>>()
        backgroundScope.launch { lists.followHidden(ME).collect { hidden -> seen += hidden.filter { it.isGone }.map { it.item } } }
        runCurrent()

        import(source, listOf("g2"), "a g2 FR sport")
        clock.instant += 89.days
        import(source, listOf("g2"), "a g2 FR sport")
        runCurrent()
        assertEquals(setOf(emptyList()), seen.toSet(), "for less than its time")
        clock.instant += 2.days
        import(source, listOf("g2"), "a g2 FR sport")
        runCurrent()
        assertEquals(listOf<ListItem>(item(source, "b")), seen.last())

        mine.show(item(source, "b")).later()
        runCurrent()
        assertEquals(emptyList(), seen.last())
        assertEquals(3, lists.hidden(ME).size)
    }

    /** Its list was dropped, to be read again: nothing says that a channel is gone. */
    @Test
    fun nothingIsSaidToBeGoneFromASourceWithoutAList() = test {
        val source = addSource(listOf("g1"), "a g1 FR sport")
        mine.hide(channel(source, "a")).later()
        database.channelQueries.deleteBySource(source)
        assertEquals(listOf(HiddenItem(item(source, "a"), "Name a")), lists.followHidden(ME, PinPass(ME)).first())
        assertEquals(listOf(HiddenItem(item(source, "a"))), lists.followHidden(ME).first(), "nor that it was no adult one")
    }

    // --- the channels watched last

    /** Of the profile alone, child or not, and only what its list shows now: hidden, or adult once locked again, it leaves. */
    @Test
    fun theChannelsWatchedLastAreThoseOfTheProfileThatItsListShows() = test {
        database.profileQueries.insertChild("small", "Small", ByteArray(32), ByteArray(16), 1L, 1L)
        val source = addUsual()
        markAdult(source, channels = listOf("e"))
        val history = WatchHistoryStore(database, clock, io)
        listOf("a", "b", "e").forEach {
            history.add(ME, item(source, it), 10.seconds)
            clock.instant += 1.seconds
        }
        history.add("small", item(source, "c"), 10.seconds)
        mine.hide(channel(source, "b")).later()

        suspend fun recent(profile: String, pass: PinPass?): List<String>? {
            assertTrue(lists.compute(profile))
            val list = assertNotNull(lists.read(profile, ListGrouping.PROVIDER, pass))
            return RecentChannels.group(history.latest(profile).first(), list.channels)?.channels?.map { it.key }
        }
        assertEquals(listOf("e", "a"), recent(ME, PinPass(ME)))
        assertEquals(listOf("a"), recent(ME, null), "locked again")
        assertEquals(listOf("c"), recent("small", PinPass("small")))
        assertNull(recent(OTHER, null))
    }

    // --- what is adult

    private fun markAdult(source: String, channels: List<String> = emptyList(), groups: List<String> = emptyList()) {
        channels.forEach { driver.execute(null, "UPDATE channel SET adult_found = 1 WHERE source_id = '$source' AND key = '$it'", 0) }
        groups.forEach { driver.execute(null, "UPDATE provider_group SET adult_found = 1 WHERE source_id = '$source' AND key = '$it'", 0) }
    }

    /** By what they say or by what their group says, whatever the user did with them. */
    @Test
    fun theAdultChannelsShowWithThePinOfTheProfileAlone() = test {
        val source = addUsual()
        mine.addFavourite(channel(source, "a")).later()
        mine.addFavourite(channel(source, "d")).later()
        mine.createGroup("Mine", "V", listOf(channel(source, "b")))
        val whole = everywhere()
        markAdult(source, channels = listOf("a"), groups = listOf("g1"))

        suspend fun read(pass: PinPass?, profile: String = ME) = ListGrouping.entries.map { assertNotNull(lists.read(profile, it, pass)) }
        for (pass in listOf(null, PinPass(OTHER))) {
            val locked = read(pass)
            assertEquals(listOf("favorites=d", "my Mine=", "0:g2=d"), locked.first().told())
            locked.forEach { list ->
                assertEquals(setOf(item(source, "d")), list.channels.keys)
                assertEquals(setOf("d"), list.groups.flatMap { it.channels }.map { it.key }.toSet())
            }
            assertEquals(locked.map { it.told() }, assertNotNull(lists.follow(ME, pass).first()).values.map { it.told() })
        }
        assertEquals(whole, read(PinPass(ME)).map { it.told() })
        assertEquals(whole, assertNotNull(lists.follow(ME, PinPass(ME)).first()).values.map { it.told() })
    }

    @Test
    fun thePinOfAChildShowsNoAdultChannel() = test {
        database.profileQueries.insertChild("small", "Small", ByteArray(32), ByteArray(16), 1L, 1L)
        val source = addUsual()
        markAdult(source, groups = listOf("g1"))
        assertTrue(lists.compute("small"))
        assertEquals(setOf("a", "d"), assertNotNull(lists.read("small", ListGrouping.PROVIDER, PinPass("small"))).channels.keys.map { it.key }.toSet())
    }

    @Test
    fun theAdultItemsThatAreHiddenAreNotNamedWithoutThePin() = test {
        val source = addSource(listOf("g1", "g2", "g3"), "a g1 FR sport", "b g2 BE news", "c g1 FR news", "d g3 FR news")
        listOf("a", "b", "c", "d").forEach { mine.hide(channel(source, it)).later() }
        listOf("g1", "g2").forEach { mine.hide(group(source, it)).later() }
        mine.hide(Theme("news")).later()
        markAdult(source, channels = listOf("c"), groups = listOf("g2"))
        suspend fun told(pass: PinPass?) = lists.followHidden(ME, pass).first().map { it.item }
        val (a, b, c, d) = listOf("a", "b", "c", "d").map { item(source, it) }
        val (g1, g2) = listOf("g1", "g2").map { ProviderGroup(source, it) }
        val all = listOf(a, b, c, d, g1, g2, Theme("news"))

        for (pass in listOf(null, PinPass(OTHER))) assertEquals(listOf(a, d, g1, Theme("news")), told(pass))
        assertEquals(all, told(PinPass(ME)))

        // Gone with their groups: nothing says that d was no adult one. Of g2 itself, only the name is left.
        import(source, listOf("g1"), "a g1 FR sport")
        assertEquals(listOf(a, g1, g2, Theme("news")), told(null))
        assertEquals(all, told(PinPass(ME)))
    }

    /** Nothing is left of them but the name they were hidden with; that of a channel, which its group may have told, is not to be read. */
    @Test
    fun whatLeftForLongIsNotNamedInDoubt() = test {
        val source = addSource(listOf("g1"), "a g1 FR sport")
        mine.hide(Delivered(item(source, "x"), "XXX 1")).later()
        mine.hide(Delivered(item(source, "y"), "Yankee")).later()
        mine.hide(Delivered(ProviderGroup(source, "z"), "Adult")).later()
        mine.hide(Delivered(ProviderGroup(source, "w"), "News")).later()

        assertEquals(listOf(item(source, "y") to null, ProviderGroup(source, "w") to "News"), lists.followHidden(ME).first().map { it.item to it.name })
        assertEquals(listOf("XXX 1", "Yankee", "Adult", "News").toSet(), lists.followHidden(ME, PinPass(ME)).first().map { it.name }.toSet())
    }

    /** What does not show keeps its place among those that do. */
    @Test
    fun aMoveMakesRoomForTheAdultChannelsToo() = test {
        val source = addSource(listOf("g"), "a g FR sport", "b g FR sport", "c g FR sport", "d g FR sport", "e g FR sport")
        val container = ProviderGroup(source, "g")
        listOf("a", "b", "c", "d").forEach { mine.place(container, item(source, it), "1").later() }
        made()
        markAdult(source, channels = listOf("c"))

        mine.place(container, assertNotNull(lists.placesBetween(ME, container, item(source, "e"), item(source, "a"), item(source, "b")))).later()

        assertEquals(listOf("0:g=aebd"), made().told())
        assertEquals(listOf("0:g=aebcd"), assertNotNull(lists.read(ME, ListGrouping.PROVIDER, PinPass(ME))).told())
    }

    // --- the lists the user makes

    /** Each with its number, then `-` when it is missing; [EffectiveList.channels] tells every other one. */
    private fun EffectiveList.playlist(): String = playlists.single().channels.joinToString(" ") {
        assertEquals(it.isMissing, it.channel !in channels)
        "${it.number}${it.channel.key}${if (it.isMissing) "-" else ""}"
    }

    private suspend fun EffectiveListStore.readMine(pass: PinPass? = null, profile: String = ME) = assertNotNull(read(profile, ListGrouping.PROVIDER, pass))

    @Test
    fun aPlaylistMixesTheSourcesWithNumbersOfItsOwn() = test {
        val one = addUsual()
        val two = addSource(listOf("g"), "z g FR sport", "y g BE news")
        val groups = made().told()
        editor.household.correctChannel(channel(two, "y"), GroupCorrection.Name("Mine")).later()
        val id = mine.playlists.create("Evening", listOf(channel(two, "y"), channel(one, "c"), channel(two, "z")), firstNumber = 10).also { it.result.later() }.id

        val list = made()
        assertEquals("10y 11c 12z", list.playlist())
        assertEquals(listOf<String?>("Mine", "Name c", "Name z"), list.playlists.single().channels.map { it.name })
        assertEquals("Evening" to id, list.playlists.single().run { name to this.id })
        assertEquals(item(one, "c"), list.playlists.single().channelAt(11)?.channel)
        assertNull(list.playlists.single().channelAt(13))
        assertEquals(groups, list.told(), "no group changes")
        assertEquals(emptyList(), made(profile = OTHER).playlists)

        mine.playlists.moveChannels(id, listOf(item(two, "z")), after = null, before = item(two, "y")).later()
        mine.playlists.setFirstNumber(id, 1).later()
        assertEquals("1z 2y 3c", made().playlist())
        assertEquals("1z 2y 3c", assertNotNull(lists.follow(ME).first()).values.map { it.playlist() }.distinct().single())
        mine.playlists.delete(id).later()
        assertEquals(emptyList(), made().playlists)
    }

    /** It keeps its number, for the others not to change theirs, and is there again once it is delivered. */
    @Test
    fun aChannelThatIsGoneIsKeptAndToldInThePlaylist() = test {
        val source = addUsual()
        mine.playlists.create("Evening", listOf("a", "b", "c").map { channel(source, it) } + Delivered(item(source, "never"), "Never")).result.later()
        assertEquals("1a 2b 3c 4never-", made().playlist())

        import(source, listOf("g1", "g2"), "a g2 FR sport", "c g1 FR news")
        val list = made()
        assertEquals("1a 2b- 3c 4never-", list.playlist())
        suspend fun names(pass: PinPass?) = lists.readMine(pass).playlists.single().channels.map { it.name }
        assertEquals(listOf("Name a", "Name b", "Name c", null), names(null), "nothing tells that the last one is not an adult one")
        assertEquals(listOf<String?>("Name a", "Name b", "Name c", "Never"), names(PinPass(ME)))
        assertNull(list.playlists.single().channelAt(2), "it cannot be played")
        database.channelQueries.deleteGone(source, Long.MAX_VALUE)
        assertEquals("1a 2b- 3c 4never-", made().playlist())
        assertEquals(listOf("Name a", null, "Name c", null), names(null))
        assertEquals(listOf<String?>("Name a", "Name b", "Name c", "Never"), names(PinPass(ME)))

        import(source, listOf("g1", "g2"), "a g2 FR sport", "b g1 BE news", "c g1 FR news")
        assertEquals("1a 2b 3c 4never-", made().playlist())
    }

    @Test
    fun aDeletedSourceTakesItsChannelsOutOfThePlaylist() = test {
        val one = addUsual()
        val two = addSource(listOf("g"), "z g FR sport")
        mine.playlists.create("Evening", listOf(channel(one, "a"), channel(two, "z"))).result.later()
        made()
        sources.delete(one)
        assertEquals("1z", made().playlist())
    }

    /** What the user put there one by one stays when its group is hidden, as in the favourites; not one that is hidden itself. */
    @Test
    fun whatIsHiddenLeavesThePlaylistAndAHiddenGroupDoesNot() = test {
        val source = addUsual()
        mine.playlists.create("Evening", listOf("b", "a", "c").map { channel(source, it) }).result.later()
        mine.hide(group(source, "g1")).later()
        val list = made()
        assertEquals("1b 2a 3c", list.playlist())
        assertEquals(CountryTheme("BE", "news"), list.channels.getValue(item(source, "b")).place)

        mine.hide(channel(source, "a")).later()
        assertEquals("1b 3c", made().playlist())
        import(source, listOf("g1", "g2"), "b g1 BE news")
        assertEquals("1b 3c-", made().playlist(), "a hidden one is not told when it is gone either")
        mine.show(item(source, "a")).later()
        assertEquals("1b 2a- 3c-", made().playlist())
    }

    @Test
    fun thePlaylistShowsNoAdultChannelWithoutThePinAndNeverToAChild() = test {
        val source = addUsual()
        database.profileQueries.insertChild("small", "Small", ByteArray(32), ByteArray(16), 1L, 1L)
        val given = listOf("a", "b", "c", "d").map { channel(source, it) } + Delivered(item(source, "x"), "XXX 1")
        listOf(mine, editor.profile("small")).forEach { it.playlists.create("Evening", given).result.later() }
        markAdult(source, channels = listOf("a"), groups = listOf("g1"))
        assertTrue(lists.compute(ME) && lists.compute("small"))

        for (pass in listOf(null, PinPass(OTHER), PinPass("small"))) assertEquals("4d", lists.readMine(pass).playlist())
        assertEquals("1a 2b 3c 4d 5x-", lists.readMine(PinPass(ME)).playlist(), "the numbers are the same")
        for (pass in listOf(null, PinPass(ME), PinPass("small"))) assertEquals("4d", lists.readMine(pass, "small").playlist())

        // Gone, it is not named either.
        import(source, listOf("g1", "g2"), "c g1 FR news", "d g2 - sport")
        markAdult(source, channels = listOf("a"), groups = listOf("g1"))
        assertTrue(lists.compute(ME))
        assertEquals("4d", lists.readMine().playlist())
        assertEquals("1a- 2b- 3c 4d 5x-", lists.readMine(PinPass(ME)).playlist())
    }

    /** Its group told that it was one, and nothing is left of either: neither its own name nor the one the user gave it is to be read. */
    @Test
    fun aChannelErasedForLongIsNotNamedWithoutThePin() = test {
        database.profileQueries.insertChild("small", "Small", ByteArray(32), ByteArray(16), 1L, 1L)
        val source = addUsual()
        val given = listOf("b", "c", "d").map { channel(source, it) }
        listOf(mine, editor.profile("small")).forEach { it.playlists.create("Evening", given).result.later() }
        editor.household.correctChannel(channel(source, "c"), GroupCorrection.Name("Mine")).later()
        markAdult(source, groups = listOf("g1"))
        import(source, listOf("g2"), "d g2 - sport")
        database.channelQueries.deleteGone(source, Long.MAX_VALUE)
        assertTrue(lists.compute(ME) && lists.compute("small"))

        fun EffectiveList.names() = playlists.single().channels.map { it.number to it.name }
        for (pass in listOf(null, PinPass(OTHER))) assertEquals(listOf(1 to null, 2 to null, 3 to "Name d"), lists.readMine(pass).names())
        assertEquals(listOf(1 to "Name b", 2 to "Mine", 3 to "Name d"), lists.readMine(PinPass(ME)).names())
        assertEquals(listOf(1 to null, 2 to null, 3 to "Name d"), lists.readMine(PinPass("small"), "small").names())
    }

    /** Whichever of them is in it, as in the groups; as many numbers whether they are locked or not. */
    @Test
    fun theQualitiesOfAChannelAreOneLineOfThePlaylist() = test {
        val source = addNamed(listOf("g"), "h|g|Alpha HD|-|FR", "f|g|Alpha FHD|-|FR", "b|g|Beta|-|FR", "s|g|Gamma SD|-|FR", "t|g|Gamma HD|-|FR")
        val given = listOf("s" to "Gamma SD", "h" to "Alpha HD", "t" to "Gamma HD", "b" to "Beta").map { (key, name) -> named(source, key, name) }
        val id = mine.playlists.create("Evening", given).also { it.result.later() }.id

        val list = made()
        assertEquals("1t 2f 3b", list.playlist())
        assertEquals(listOf(listOf("s", "t"), listOf("h"), listOf("b")), list.playlists.single().channels.map { line -> line.members.map { it.key } })
        markAdult(source, channels = listOf("s"))
        assertEquals("2f 3b", lists.readMine().playlist())

        mine.playlists.moveChannels(id, list.playlists.single().channels[0].members, after = item(source, "b"), before = null).later()
        assertTrue(lists.compute(ME))
        assertEquals("1f 2b 3t", lists.readMine(PinPass(ME)).playlist())
    }

    /** The one that led it goes, or comes back under another key: any of the others is the same channel, at the same place, for as long as it is delivered. */
    @Test
    fun aLineStaysInThePlaylistByTheQualitiesLeft() = test {
        val source = addNamed(listOf("g"), "u|g|Alpha 4K|-|FR", "f|g|Alpha FHD|-|FR", "b|g|Beta|-|FR", "x|g|Gamma|-|FR")
        val given = listOf("x" to "Gamma", "u" to "Alpha 4K", "b" to "Beta").map { (key, name) -> named(source, key, name) }
        val id = mine.playlists.create("Evening", given).also { it.result.later() }.id
        assertEquals("1x 2u 3b", made().playlist())

        deliver(source, "f|g|Alpha FHD|-|FR", "h|g|Alpha HD|-|FR", "b|g|Beta HD|-|FR", "n|g|Gamma|-|FR")
        assertEquals("1n 2f 3b", made().playlist())
        assertEquals(listOf(listOf("x"), listOf("u"), listOf("b")), made().playlists.single().channels.map { line -> line.members.map { it.key } })
        assertEquals(listOf(item(source, "u")), lists.membersOf(ME, id, item(source, "f")), "it is moved and removed by the one that is there")
        assertEquals(emptyList(), lists.membersOf(ME, id, item(source, "absent")))
        assertEquals(setOf(item(source, "f"), item(source, "b")), lists.linesIn(ME, id, listOf("f", "absent", "b").map { item(source, it) }), "several are told at once")
        assertEquals(emptySet(), lists.linesIn(ME, "none", listOf(item(source, "f"))))

        // Long after, what its source said of it is erased.
        database.channelQueries.deleteGone(source, Long.MAX_VALUE)
        assertEquals("1n 2f 3b", made().playlist())

        deliver(source, "u|g|Alpha 4K|-|FR", "f|g|Alpha FHD|-|FR", "b|g|Beta|-|FR", "x|g|Gamma|-|FR")
        assertEquals("1x 2u 3b", made().playlist())
    }

    /** All the channels of the source are gone through for them: once, however often the list is read, until the source delivers something else. */
    @Test
    fun theQualitiesLeftAreLookedForOnceForWhatTheSourceDelivers() = test {
        val source = addNamed(listOf("g"), "u|g|Alpha 4K|-|FR", "f|g|Alpha FHD|-|FR", "z|g|Zeta|-|FR", "b|g|Beta|-|FR")
        val given = listOf("u" to "Alpha 4K", "z" to "Zeta", "b" to "Beta").map { (key, name) -> named(source, key, name) }
        val id = mine.playlists.create("Evening", given).also { it.result.later() }.id
        fun looks() = driver.statements.count { "substr(variant_key" in it }.also { driver.statements.clear() }
        assertEquals("1u 2z 3b", made().playlist())
        assertEquals(0, looks(), "nothing is gone")

        deliver(source, "f|g|Alpha FHD|-|FR", "b|g|Beta|-|FR")
        database.outdateLists()
        assertEquals("1f 2z- 3b", made().playlist())
        assertEquals(1, looks())
        assertEquals("1f 2z- 3b", lists.readMine().playlist())
        assertEquals(listOf(item(source, "u")), lists.membersOf(ME, id, item(source, "f")))
        mine.setAlone(named(source, "f", "Alpha FHD"), isAlone = true).later()
        assertEquals("1u- 2z- 3b", made().playlist(), "what the user does is seen")
        mine.setAlone(named(source, "f", "Alpha FHD"), isAlone = false).later()
        assertEquals("1f 2z- 3b", made().playlist())
        assertEquals(0, looks())

        deliver(source, "h|g|Alpha HD|-|FR", "y|g|Zeta HD|-|FR", "b|g|Beta|-|FR")
        database.outdateLists()
        assertEquals("1h 2y 3b", made().playlist())
        assertEquals(1, looks())
    }

    /** One more that is gone, the source as it was, asks for its own name alone. */
    @Test
    fun aChannelGoneThatIsPutInThePlaylistIsLookedForToo() = test {
        val source = addNamed(listOf("g"), "u|g|Alpha 4K|-|FR", "z|g|Zeta|-|FR")
        val id = mine.playlists.create("Evening", listOf(named(source, "u", "Alpha 4K"))).also { it.result.later() }.id
        deliver(source, "f|g|Alpha FHD|-|FR", "y|g|Zeta HD|-|FR")
        database.outdateLists()
        assertEquals("1f", made().playlist())
        mine.playlists.add(id, listOf(named(source, "z", "Zeta"))).later()
        assertEquals("1f 2y", made().playlist())
    }

    /** Two of them given apart are one line, before and after one leaves: the numbers after it do not move. */
    @Test
    fun theNumbersStayWhenOneOfTwoQualitiesLeaves() = test {
        val source = addNamed(listOf("g"), "u|g|Alpha 4K|-|FR", "f|g|Alpha FHD|-|FR", "b|g|Beta|-|FR")
        mine.playlists.create("Evening", listOf("u" to "Alpha 4K", "f" to "Alpha FHD", "b" to "Beta").map { (key, name) -> named(source, key, name) }).result.later()
        assertEquals("1u 2b", made().playlist())
        deliver(source, "f|g|Alpha FHD|-|FR", "b|g|Beta|-|FR")
        assertEquals("1f 2b", made().playlist())
    }

    /** What the list does not make one line of is another channel: it does not take the place of one that is gone. */
    @Test
    fun anotherChannelTakesNoPlaceInThePlaylist() = test {
        val source = addNamed(listOf("g"), "u|g|Alpha 4K|-|FR", "a|g|Alpha HD|-|BE", "r|g|Region 4K|lille.fr|FR", "s|g|Region HD|metz.fr|FR")
        val other = addNamed(listOf("g"), "o|g|Alpha HD|-|FR")
        mine.playlists.create("Evening", listOf("u" to "Alpha 4K", "r" to "Region 4K").map { (key, name) -> named(source, key, name) }).result.later()
        deliver(source, "a|g|Alpha HD|-|BE", "c|g|Alpha HD|-|CH", "s|g|Region HD|metz.fr|FR", "t|g|Region SD|nancy.fr|FR")
        assertEquals("1u- 2r-", made().playlist(), "of another country, of another region, or of $other")
        database.channelQueries.deleteGone(source, Long.MAX_VALUE)
        assertEquals("1u- 2r-", made().playlist(), "nor when its country is no longer known, and two have its name")

        mine.setVariantsGrouped(false).later()
        deliver(source, "f|g|Alpha HD|-|FR")
        assertEquals("1u- 2r-", made().playlist(), "for a profile that wants each quality on a line of its own")
        mine.setVariantsGrouped(true).later()
        assertEquals("1f 2r-", made().playlist())
        mine.setAlone(named(source, "f", "Alpha HD"), isAlone = true).later()
        assertEquals("1u- 2r-", made().playlist(), "nor one put apart")
    }

    @Test
    fun theQualitiesLeftAreShownToWhomTheyMayBe() = test {
        val source = addNamed(listOf("g"), "u|g|Alpha 4K|-|FR", "f|g|Alpha FHD|-|FR", "b|g|Beta|-|FR")
        mine.playlists.create("Evening", listOf("u" to "Alpha 4K", "b" to "Beta").map { (key, name) -> named(source, key, name) }).result.later()
        deliver(source, "f|g|Alpha FHD|-|FR", "b|g|Beta|-|FR")
        markAdult(source, channels = listOf("f"))
        assertTrue(lists.compute(ME))
        assertEquals("2b", lists.readMine().playlist())
        assertEquals("1f 2b", lists.readMine(PinPass(ME)).playlist())
    }

    @Test
    fun theFollowedListTellsWhatBecomesOfThePlaylists() = test {
        val source = addUsual()
        made()
        val seen = mutableListOf<String>()
        val job = launch { lists.follow(ME).collect { all -> seen += all!!.getValue(ListGrouping.PROVIDER).playlists.joinToString { list -> list.name + list.channels.joinToString("") { it.channel.key } } } }
        runCurrent()
        val id = mine.playlists.create("One", listOf(channel(source, "b"))).also { it.result.later() }.id
        made()
        runCurrent()
        mine.playlists.rename(id, "Two").later()
        made()
        runCurrent()
        mine.playlists.add(id, listOf(channel(source, "a"))).later()
        made()
        runCurrent()
        job.cancel()
        assertEquals(listOf("", "Oneb", "Twob", "Twoba"), seen)
    }

    // --- followed by a screen

    @Test
    fun theListIsFollowedInEveryGrouping() = test {
        val seen = mutableListOf<Map<ListGrouping, EffectiveList>?>()
        backgroundScope.launch { lists.follow(ME).collect { seen += it } }
        runCurrent()
        assertEquals(1, seen.size)
        assertNull(seen.single())

        val source = addUsual()
        mine.addFavourite(channel(source, "a")).later()
        made()
        runCurrent()

        assertEquals(2, seen.size)
        val followed = assertNotNull(seen.last())
        ListGrouping.entries.forEach { grouping ->
            val read = assertNotNull(lists.read(ME, grouping))
            assertEquals(read.told(), followed.getValue(grouping).told())
            assertEquals(read.channels, followed.getValue(grouping).channels)
            // The names of the groups too: those of the provider, read for its grouping only.
            assertEquals(read.groups, followed.getValue(grouping).groups)
        }
    }

    @Test
    fun theListIsFollowedWhenWhatItShowsChanges() = test {
        val source = addUsual()
        val group = mine.createGroup("Evening", "V", listOf(channel(source, "c"))).group
        made()
        made(profile = OTHER)
        var last: Map<ListGrouping, EffectiveList>? = null
        var count = 0
        backgroundScope.launch { lists.follow(ME).collect { last = it; count++ } }
        suspend fun emissionsOf(write: suspend () -> Unit): Int {
            runCurrent()
            val before = count
            write()
            runCurrent()
            return count - before
        }
        fun name(key: String) = last!!.getValue(ListGrouping.PROVIDER).channels.getValue(item(source, key)).name

        assertEquals(1, emissionsOf { editor.household.correctChannel(channel(source, "a"), GroupCorrection.Name("Mine")).later() })
        assertEquals("Mine", name("a"))
        assertEquals(1, emissionsOf { editor.household.correctChannel(channel(source, "a"), ChannelCorrection.Logo("http://logo.invalid/$SECRET/2.png")).later() })
        assertEquals(0, emissionsOf { editor.household.correctChannel(channel(source, "a"), ChannelCorrection.Logo("http://logo.invalid/$SECRET/2.png")).later() }, "the same one")
        assertEquals(1, emissionsOf { editor.household.correctGroup(group(source, "g1"), GroupCorrection.Name("My group")).later() })
        assertEquals(1, emissionsOf { mine.renameGroup(group, "Night").later() })
        assertEquals(listOf("Night", "My group", "Group g2"), last!!.getValue(ListGrouping.PROVIDER).groups.map { it.name })

        assertEquals(0, emissionsOf { mine.setRanking(ChannelRanking.THEME).later() })
        assertEquals(0, emissionsOf { mine.setGroupMode(GroupMode.GLOBAL).later() })
        assertEquals(0, emissionsOf { editor.profile(OTHER).addFavourite(channel(source, "a")).later() })
        assertEquals(0, emissionsOf { lists.compute(OTHER) })

        // What waits for the next list is not read again for nothing.
        assertEquals(0, emissionsOf { mine.hide(channel(source, "b")).later() })
        assertEquals(1, emissionsOf { lists.compute(ME) })
        assertFalse(item(source, "b") in last!!.getValue(ListGrouping.PROVIDER).channels)
    }

    @Test
    fun aChannelWithoutANumberHasItsRankInTheDelivery() = test {
        val source = sources.add(SourceType.XTREAM, "Fictive", SourceAddress("example.invalid"))
        val read = listOf("a" to null, "b" to 40, "c" to null)
        channels.replaceCache(source, channels = read.map { (key, number) -> ReadChannel(key, key, number = number, stream = StreamRef.ProviderId(key)) })

        val list = made()

        assertEquals(listOf(1, 40, 3), read.map { (key, _) -> list.channels.getValue(item(source, key)).number })
    }

    // --- stopped, or overtaken

    /** Once those of the lists that were replaced went. */
    private suspend fun rowsLeft(): Map<String, Int> = lists.purgeReplaced().let { listOf("effective_group", "effective_channel", "effective_member", "effective_variant") }
        .associateWith { table -> driver.rows("SELECT 1 FROM $table WHERE list_id NOT IN (SELECT list_id FROM effective_list WHERE list_id IS NOT NULL)").size }
        .filterValues { it > 0 }

    private fun long(count: Int = LONG) = Array(count) { "${it.toString().padStart(5, '0')} g FR sport" }

    /** Wherever the process is killed, the next one finds the former list whole, and leaves nothing of the one begun. */
    @Test
    fun aRunStoppedAnywhereLeavesTheFormerListWhole() = test {
        // Written beside, in many transactions.
        val lists = EffectiveListStore(database, vault, io, inPlaceLimit = -1)
        val source = addSource(listOf("g"), *long())
        mine.addFavourite(channel(source, "00000")).later()
        made()
        mine.hide(channel(source, "00001")).later()
        var stops = 0
        while (true) {
            var transactions = 0
            driver.beforeTransaction = { if (transactions++ == stops) error("stopped") }
            val stopped = runCatching { lists.compute(ME) }.isFailure
            driver.beforeTransaction = null
            if (!stopped) break
            stops++
            val list = assertNotNull(lists.read(ME, ListGrouping.PROVIDER))
            if (!list.isCurrent) assertEquals(listOf(1, LONG), list.groups.map { it.channels.size }, "stopped $stops")
            else assertEquals(listOf(1, LONG - 1), list.groups.map { it.channels.size }, "stopped $stops")
            if (list.isCurrent) break
        }

        assertTrue(stops >= 4, "stopped $stops times")
        assertTrue(EffectiveListStore(database, vault, io).compute(ME))
        assertEquals(listOf(1, LONG - 1), assertNotNull(lists.read(ME, ListGrouping.PROVIDER)).groups.map { it.channels.size })
        assertEquals(emptyMap(), rowsLeft())
    }

    /** Of a list written beside the one in place; one changed where it is: [aChangeComingMeanwhileIsNotWrittenWhereTheListIs]. */
    @Test
    fun aListMadeOfWhatChangedMeanwhileIsNotPutInPlace() = test {
        val lists = EffectiveListStore(database, vault, io, inPlaceLimit = -1)
        suspend fun made(): EffectiveList {
            assertTrue(lists.compute(ME))
            return assertNotNull(lists.read(ME, ListGrouping.PROVIDER)).also { assertTrue(it.isCurrent) }
        }
        val source = addSource(listOf("g"), *long())
        val other = addSource(listOf("g"), "z g BE news")
        made()
        val changes: List<Pair<String, () -> Unit>> = listOf(
            "a deleted source" to { sources.delete(other) },
            "another list" to { driver.execute(null, "UPDATE channel SET sort_order = sort_order + 1", 0).also { database.outdateLists() } },
        )
        changes.forEach { (what, change) ->
            // Once the sources are read, as the rows are written, and once they all are.
            for ((at, times) in listOf("FROM overlay_set" to 1, "INSERT INTO effective_channel" to 1, "INSERT INTO effective_channel" to -1)) {
                database.outdateLists()
                val before = made().told()
                val count = if (times > 0) times else database.effectiveListQueries.selectChannels(ME, ALL_SOURCES, shows_adults = 1L).executeAsList().size
                database.outdateLists()
                val inserted = driver.statements.size
                var changed = false
                // At the transaction that follows the statement, as a write of another thread would come.
                driver.beforeTransaction = {
                    if (!changed && driver.statements.drop(inserted).count { at in it } >= count) {
                        changed = true
                        driver.beforeTransaction = null
                        change()
                    }
                }
                assertFalse(lists.compute(ME), "$what at $at, $count")
                driver.beforeTransaction = null
                assertTrue(changed, "$what at $at, $count")
                val left = assertNotNull(lists.read(ME, ListGrouping.PROVIDER))
                assertFalse(left.isCurrent)
                assertEquals(before.first(), left.told().first())
                assertEquals(emptyMap(), rowsLeft())
            }
        }
        assertEquals(listOf("0:g"), made().told().map { it.substringBefore('=') })
        assertNull(database.channelQueries.selectByKey(other, "z").executeAsOneOrNull())
        assertNotNull(database.channelQueries.selectByKey(source, "00000").executeAsOneOrNull())
    }

    @Test
    fun aCancelIsHeardBetweenTwoBatches() = test {
        addSource(listOf("g"), *long())
        lateinit var run: Job
        var batches = 0
        driver.beforeTransaction = {
            if (driver.statements.any { "INSERT INTO effective_channel" in it } && batches++ == 0) run.cancel()
        }
        run = launch { lists.compute(ME) }
        run.join()
        driver.beforeTransaction = null

        assertTrue(run.isCancelled)
        assertEquals(1, batches)
        assertNull(lists.read(ME, ListGrouping.PROVIDER))
        assertEquals(listOf(LONG), made().groups.map { it.channels.size })
        assertEquals(emptyMap(), rowsLeft())
    }

    /** A deleted profile asks for nothing, and what was made for it goes with the next list. */
    @Test
    fun aProfileThatIsGoneHasNoList() = test {
        addUsual()
        made(profile = OTHER)
        driver.execute(null, "DELETE FROM profile WHERE id = '$OTHER'", 0)
        driver.execute(null, "DELETE FROM effective_list WHERE profile_id = '$OTHER'", 0)

        assertTrue(lists.compute(OTHER))
        assertNull(lists.read(OTHER, ListGrouping.PROVIDER))
        assertEquals(emptyMap(), rowsLeft())
    }

    // --- changed where it is

    private fun listIdOf(profile: String = ME): String? = driver.rows("SELECT list_id FROM effective_list WHERE profile_id = '$profile'").single().single()

    /** From now on, the key of each row written to the tables of the lists, inserted or deleted, by table. */
    private fun noteWrites(): () -> Map<String, Set<String>> {
        driver.execute(null, "CREATE TEMP TABLE written (tbl TEXT NOT NULL, what TEXT NOT NULL)", 0)
        listOf("effective_group" to "key", "effective_channel" to "channel_key", "effective_member" to "channel_key", "effective_variant" to "member_key")
            .forEach { (table, column) ->
                listOf("INSERT" to "NEW", "DELETE" to "OLD").forEach { (event, row) ->
                    driver.execute(null, "CREATE TEMP TRIGGER ${table}_$event AFTER $event ON $table BEGIN INSERT INTO written VALUES ('$table', $row.$column); END", 0)
                }
            }
        return { driver.rows("SELECT tbl, what FROM written").groupBy({ it[0]!! }, { it[1]!! }).mapValues { (_, keys) -> keys.toSet() } }
    }

    @Test
    fun aChannelMovedInItsGroupIsWrittenAlone() = test {
        val source = addSource(listOf("g1", "g2"), "a g1 FR sport", "b g1 FR sport", "c g1 FR sport", "d g2 BE news", "e g2 BE news")
        made()
        val inPlace = listIdOf()
        val written = noteWrites()

        val container = ProviderGroup(source, "g1")
        mine.place(container, assertNotNull(lists.placesBetween(ME, container, item(source, "c"), after = null, before = item(source, "a")))).later()

        assertEquals(listOf("0:g1=cab", "0:g2=de"), made().told())
        assertEquals(inPlace, listIdOf())
        assertEquals(mapOf("effective_channel" to setOf("c")), written())
    }

    /** Neither the other groups, though the favourites come first, nor any channel. */
    @Test
    fun aFavouriteAddedRewritesTheFavouritesAndNoChannel() = test {
        val source = addUsual()
        made()
        val inPlace = listIdOf()
        val written = noteWrites()

        mine.addFavourite(channel(source, "c")).later()

        assertEquals("favorites=c", made().told().first())
        assertEquals(inPlace, listIdOf())
        assertEquals(mapOf("effective_group" to setOf("favorites"), "effective_member" to setOf("c")), written())
    }

    /** Whatever the gesture, the list changed where it is reads as the one made anew from the same overlay, in every grouping. */
    @Test
    fun aListChangedWhereItIsReadsAsOneMadeAnew() = test {
        val source = addNamed(
            listOf("fhd", "hd", "x"),
            "a|fhd|TF1 FHD|-|FR", "b|hd|TF1 HD|-|FR", "c|hd|France 2 HD|-|FR", "d|x|Arte|-|BE", "e|x|RTL|-|BE", "f|x|La Une|-|BE", "g|x|TF1 HD|-|BE",
        )
        val beside = EffectiveListStore(database, vault, io, inPlaceLimit = -1)
        suspend fun readAll() = ListGrouping.entries.associateWith { grouping -> assertNotNull(lists.read(ME, grouping, PinPass(ME))).let { it.groups to it.channels } }
        made()
        val gestures: List<Pair<String, suspend () -> Unit>> = listOf(
            "a favourite" to { mine.addFavourite(named(source, "c", "France 2 HD")).later() },
            "a hidden channel" to { mine.hide(named(source, "e", "RTL")).later() },
            "a group of the user" to { mine.createGroup("Evening", "V", listOf(named(source, "d", "Arte"))) },
            "a quality on its own" to { mine.setAlone(named(source, "b", "TF1 HD"), isAlone = true).later() },
            "a channel moved" to {
                val container = ProviderGroup(source, "x")
                mine.place(container, assertNotNull(lists.placesBetween(ME, container, item(source, "f"), after = null, before = item(source, "d")))).later()
            },
            "a hidden group" to { mine.hide(group(source, "fhd")).later() },
            "a country corrected" to { editor.household.correctChannel(named(source, "f", "La Une"), GroupCorrection.InCountry("FR")).issued() },
            "a group moved" to {
                val places = lists.placesBetween(ME, OrderContainer.Groups, ProviderGroup(source, "x"), after = null, before = ProviderGroup(source, "hd"))
                mine.place(OrderContainer.Groups, assertNotNull(places)).later()
            },
            "a favourite removed" to { mine.removeFavourite(item(source, "c")).later() },
        )
        gestures.forEach { (what, gesture) ->
            gesture()
            val inPlace = listIdOf()
            assertTrue(lists.compute(ME), what)
            assertEquals(inPlace, listIdOf(), what)
            val changed = readAll()
            database.outdateLists()
            assertTrue(beside.compute(ME), what)
            assertNotEquals(inPlace, listIdOf(), what)
            assertEquals(readAll(), changed, what)
        }
    }

    /** The first of thousands: those after it keep the ranks they have. */
    @Test
    fun aHiddenChannelIsWrittenAloneWhereverItIs() = test {
        val source = addSource(listOf("g"), *long())
        made()
        val inPlace = listIdOf()
        val written = noteWrites()

        mine.hide(channel(source, "00000")).later()

        assertEquals(listOf(LONG - 1), made().groups.map { it.channels.size })
        assertEquals(inPlace, listIdOf())
        assertEquals(mapOf("effective_channel" to setOf("00000")), written())
    }

    @Test
    fun aChangeOfManyRowsIsWrittenBeside() = test {
        val source = addSource(listOf("g"), *long())
        made()
        val inPlace = listIdOf()

        editor.household.correctGroup(group(source, "g"), GroupCorrection.InCountry("BE")).later()

        assertEquals(listOf("BE" to LONG), made(ListGrouping.COUNTRY).groups.map { (it.container as Country).code to it.channels.size })
        assertNotEquals(inPlace, listIdOf())
        assertEquals(emptyMap(), rowsLeft())
    }

    /** What a list replaces is not waited for, and goes a part at a time, for the writes that come. */
    @Test
    fun whatAListReplacesGoesAfterItAPartAtATime() = test {
        addSource(listOf("g"), *long())
        made()
        val replaced = listIdOf()
        val beside = EffectiveListStore(database, vault, io, inPlaceLimit = -1)
        database.outdateLists()
        driver.statements.clear()

        assertTrue(beside.compute(ME))
        assertTrue(driver.statements.none { it.startsWith("DELETE") }, "${driver.statements}")
        fun left() = driver.rows("SELECT 1 FROM effective_channel WHERE list_id = $replaced").size
        assertEquals(LONG, left())

        var parts = 0
        beside.purgeReplaced(goesOn = { parts++ == 0 })
        assertEquals(LONG - 1_000, left(), "stopped by a change")
        beside.purgeReplaced()
        assertEquals(0, left())
        assertEquals(emptyMap(), rowsLeft())
        assertEquals(listOf(LONG), assertNotNull(lists.read(ME, ListGrouping.PROVIDER)).groups.map { it.channels.size })
    }

    @Test
    fun aListChangedWhereItIsIsFollowed() = test {
        val source = addUsual()
        made()
        val seen = mutableListOf<Map<ListGrouping, EffectiveList>?>()
        backgroundScope.launch { lists.follow(ME).collect { seen += it } }
        runCurrent()
        val inPlace = listIdOf()

        mine.hide(channel(source, "a")).later()
        made()
        runCurrent()

        assertEquals(inPlace, listIdOf())
        assertEquals(2, seen.size)
        assertFalse(item(source, "a") in assertNotNull(seen.last()).getValue(ListGrouping.PROVIDER).channels)
    }

    @Test
    fun aChangeComingMeanwhileIsNotWrittenWhereTheListIs() = test {
        val source = addUsual()
        val before = made().told()
        val inPlace = listIdOf()
        mine.addFavourite(channel(source, "a")).later()
        // Of a new process, which reads them.
        val lists = EffectiveListStore(database, vault, io)
        driver.statements.clear()
        var changed = false
        // As the change is about to be written, once the rows in place are read: another write of another thread.
        driver.beforeTransaction = {
            if (!changed && driver.statements.any { it.startsWith("SELECT source_id, channel_key, member_key FROM effective_variant") }) {
                changed = true
                database.outdateLists()
            }
        }

        assertFalse(lists.compute(ME))
        driver.beforeTransaction = null

        assertTrue(changed)
        val left = assertNotNull(lists.read(ME, ListGrouping.PROVIDER))
        assertFalse(left.isCurrent)
        assertEquals(before, left.told())
        assertEquals(inPlace, listIdOf())
        assertEquals("favorites=a", made().told().first())
    }

    // --- how it is read

    @Test
    fun theAddressOfALogoIsReadWhereItIsAndWrittenNowhereElse() = test {
        val source = addUsual()
        val list = made()

        assertEquals("http://logo.invalid/$SECRET/a.png", lists.logoUrl(item(source, "a")))
        assertFalse(SECRET in "${list.groups} ${list.channels}")
        val mine = "http://logo.invalid/$SECRET/mine.png"
        editor.household.correctChannel(channel(source, "a"), ChannelCorrection.Logo(mine)).later()
        assertEquals(mine, lists.logoUrl(item(source, "a")))
        assertNull(lists.logoUrl(item(source, "unknown")))

        val tables = driver.rows("SELECT name FROM sqlite_master WHERE type = 'table'").map { it.single()!! }
        assertTrue("overlay_field" in tables && "channel" in tables)
        tables.forEach { table -> assertFalse(table.holds("logo.invalid"), table) }
    }

    /** Whether a row of the table has [text] in any of its columns, the encrypted ones read as they are. */
    private fun String.holds(text: String): Boolean {
        val columns = driver.rows("SELECT name FROM pragma_table_info('$this')").joinToString(" OR ") { "instr(CAST(\"${it.single()}\" AS BLOB), CAST('$text' AS BLOB)) > 0" }
        return driver.rows("SELECT 1 FROM $this WHERE $columns").isNotEmpty()
    }

    /** Hundreds ticked at once are read a few hundred at a time, not one by one. */
    @Test
    fun manyChannelsAreToldAsTheyAreDeliveredInAFewReads() = test {
        val keys = (1..1_200).map { "k$it" }
        val source = addSource(listOf("g"), *keys.map { "$it g FR sport" }.toTypedArray())
        var reads = 0
        driver.beforeRead = { if ("FROM channel" in it) reads++ }
        val told = lists.delivered(keys.map { item(source, it) } + item(source, "unknown"))
        driver.beforeRead = null
        assertEquals(keys.associate { item(source, it) to channel(source, it) }, told)
        assertEquals(3, reads)
    }

    /** What a gesture keeps of a channel is what the provider says of it, whatever the user corrected. */
    @Test
    fun aChannelIsToldAsItIsDelivered() = test {
        val source = addUsual()
        editor.household.correctChannel(channel(source, "a"), GroupCorrection.Name("Mine"), ChannelCorrection.Logo("http://logo.invalid/mine.png")).later()
        assertEquals(channel(source, "a"), lists.delivered(item(source, "a")))
        for (profile in listOf(ME, OTHER)) assertEquals("Mine", made(profile = profile).channels.getValue(item(source, "a")).name, profile)
        assertNull(lists.delivered(item(source, "unknown")))
    }

    @Test
    fun aGroupIsRenamedForTheHouseholdAndToldAsItIsDelivered() = test {
        val source = addUsual()
        val delivered = assertNotNull(lists.delivered(ProviderGroup(source, "g1")))
        assertEquals(group(source, "g1"), delivered)
        suspend fun names() = made().groups.map { it.name }

        editor.household.correctGroup(delivered, GroupCorrection.Name("Mine")).later()
        assertEquals(listOf("Mine", "Group g2"), names())
        assertEquals("Mine", made(profile = OTHER).groups.first().name)
        assertEquals(delivered, lists.delivered(ProviderGroup(source, "g1")))
        editor.household.correctGroup(delivered, GroupCorrection.Name(null)).later()
        assertEquals(listOf("Group g1", "Group g2"), names())
        assertNull(lists.delivered(ProviderGroup(source, "unknown")))
    }

    @Test
    fun aLogoUnderAFormerKeyLeavesTheOneAGestureKept() = test {
        val source = addUsual()
        mine.addFavourite(channel(source, "a")).later()
        val later = EffectiveListStore(database, CipherSecretVault.memoryOnly(AesGcmCipher.sessionKey(), io), io)
        mine.addFavourite(assertNotNull(later.delivered(item(source, "a")))).later()
        assertEquals("http://logo.invalid/$SECRET/a.png", editor.household.channel(item(source, "a")).deliveredLogoUrl)
    }

    @Test
    fun aLogoUnderAFormerKeyGivesWayToThatOfTheProviderThenToNone() = test {
        val source = addUsual()
        editor.household.correctChannel(channel(source, "a"), ChannelCorrection.Logo("http://logo.invalid/mine.png")).later()
        val vault = CipherSecretVault.memoryOnly(AesGcmCipher.sessionKey(), io)
        val later = EffectiveListStore(database, vault, io)
        assertNull(later.logoUrl(item(source, "a")))

        ChannelStore(database, vault, io).replaceCache(
            source, channels = listOf(ReadChannel("a", "Name a", logoUrl = "http://logo.invalid/new.png", stream = StreamRef.ProviderId("a"))),
        )
        assertEquals("http://logo.invalid/new.png", later.logoUrl(item(source, "a")))
        assertEquals("http://logo.invalid/mine.png", lists.logoUrl(item(source, "a")), "it waits for its key")
    }

    /** Lists are read at each change: a logo is decrypted for the row that shows it only. */
    @Test
    fun readingAListDecryptsNothing() = test {
        val source = addUsual()
        editor.household.correctChannel(channel(source, "a"), ChannelCorrection.Logo("http://logo.invalid/mine.png")).later()
        var decrypted = 0
        val counting = object : SecretVault by vault {
            override suspend fun decrypt(cipher: ByteArray): String = vault.decrypt(cipher).also { decrypted++ }
        }
        val lists = EffectiveListStore(database, counting, io)
        assertTrue(lists.compute(ME))
        assertNotNull(lists.follow(ME).first())
        assertNotNull(lists.read(ME, ListGrouping.COUNTRY))
        assertEquals(0, decrypted)
        assertEquals("http://logo.invalid/mine.png", lists.logoUrl(item(source, "a")))
        assertEquals(1, decrypted)
    }

    @Test
    fun noStatementScansAGrowingTable() = test {
        val source = addUsual()
        mine.addFavourite(channel(source, "a")).later()
        mine.createGroup("Evening", "V", listOf(channel(source, "b")))
        mine.playlists.create("Night", listOf(channel(source, "b"), channel(source, "gone"))).result.later()
        driver.statements.clear()

        made()
        mine.hide(channel(source, "c")).later()
        made()
        lists.hidden(ME)
        lists.follow(ME).first()
        lists.logoUrl(item(source, "a"))
        lists.positionOf(ME, OrderContainer.Favourites, item(source, "a"))
        lists.positionOf(ME, OrderContainer.Groups, Country("FR"))

        val read = driver.statements.filter { it.startsWith("SELECT") || it.startsWith("DELETE") || it.startsWith("UPDATE") }.distinct()
        assertTrue(read.any { "effective_channel" in it })
        // The groups of the lists are few, and every list has some.
        (read - "SELECT DISTINCT list_id FROM effective_group").forEach { sql ->
            assertEquals(emptyList(), driver.planOf(sql).filter { FULL_SCAN in it }, sql)
        }
    }

    // --- where the country and the theme come from

    @Test
    fun eachChannelTellsWhereItsCountryAndItsThemeComeFrom() = test {
        val source = addUsual()
        database.channelQueries.updateClassification("FR", CountryOrigin.TVG_COUNTRY, "sport", ThemeOrigin.GUIDE_CATEGORY, 0L, source, "a")
        database.channelQueries.updateClassification("BE", CountryOrigin.EPG_ID_SUFFIX, "news", ThemeOrigin.GROUP_OR_NAME, 0L, source, "b")
        database.channelQueries.updateClassification("FR", CountryOrigin.TVG_LANGUAGE, null, ThemeOrigin.UNDETERMINED, 0L, source, "c")
        database.channelQueries.updateClassification(null, CountryOrigin.UNDETERMINED, "sport", ThemeOrigin.GROUP_OR_NAME, 0L, source, "d")

        // The choice for the channel, then that for its group, then what was found: as the list has them.
        mine.correctChannel(channel(source, "a"), GroupCorrection.InCountry("BE")).later()
        mine.correctGroup(group(source, "g1"), GroupCorrection.WithTheme("music")).later()
        mine.correctChannel(channel(source, "c"), GroupCorrection.WithTheme("kids")).later()
        mine.correctChannel(channel(source, "b"), GroupCorrection.Name("Other")).later()

        assertEquals(
            mapOf(
                "a" to ChannelOrigins(PlaceOrigin.CHOSEN, PlaceOrigin.GUIDE_CATEGORY),
                "b" to ChannelOrigins(PlaceOrigin.GUIDE_ID, PlaceOrigin.CHOSEN_FOR_GROUP),
                "c" to ChannelOrigins(PlaceOrigin.TVG_LANGUAGE, PlaceOrigin.CHOSEN),
                "d" to ChannelOrigins(PlaceOrigin.UNDETERMINED, PlaceOrigin.GROUP_OR_NAME),
                "e" to ChannelOrigins(PlaceOrigin.NOT_LOOKED_FOR, PlaceOrigin.CHOSEN_FOR_GROUP),
            ),
            lists.origins(ME).mapKeys { it.key.key },
        )

        mine.correctGroup(group(source, "g1"), GroupCorrection.WithTheme(null)).later()
        import(source, listOf("g1"), "b g1 BE news")
        assertEquals(listOf(item(source, "b")), lists.origins(ME).keys.toList())
        assertEquals(PlaceOrigin.NOT_LOOKED_FOR, lists.origins(ME).values.single().theme)
    }

    @Test
    fun whatTheChannelDatabaseTellsComesAfterTheCorrections() = test {
        val source = addUsual()
        database.channelQueries.updateClassification("FR", CountryOrigin.IPTV_ORG, "general", ThemeOrigin.QORVEL_LIST, 0L, source, "a")
        database.channelQueries.updateClassification("BE", CountryOrigin.QORVEL_LIST, "general", ThemeOrigin.IPTV_ORG, 0L, source, "b")
        database.channelQueries.updateClassification("FR", CountryOrigin.IPTV_ORG, "general", ThemeOrigin.IPTV_ORG, 0L, source, "d")
        database.channelQueries.updateClassification("BE", CountryOrigin.TVG_COUNTRY, "general", ThemeOrigin.GUIDE_MIX, 0L, source, "e")
        database.channelQueries.updateClassification("FR", CountryOrigin.GROUP_OR_NAME, "general", ThemeOrigin.GENERALIST_LIST, 0L, source, "c")
        mine.correctChannel(channel(source, "a"), GroupCorrection.WithTheme("news")).later()
        mine.correctGroup(group(source, "g1"), GroupCorrection.WithTheme("sport")).later()

        val origins = lists.origins(ME).mapKeys { it.key.key }
        assertEquals(ChannelOrigins(PlaceOrigin.IPTV_ORG, PlaceOrigin.CHOSEN), origins["a"])
        assertEquals(ChannelOrigins(PlaceOrigin.QORVEL_LIST, PlaceOrigin.CHOSEN_FOR_GROUP), origins["b"])
        assertEquals(ChannelOrigins(PlaceOrigin.IPTV_ORG, PlaceOrigin.IPTV_ORG), origins["d"])
        // A general channel by its name or its guide, in a group chosen for sport.
        assertEquals(ChannelOrigins(PlaceOrigin.GROUP_OR_NAME, PlaceOrigin.CHOSEN_FOR_GROUP), origins["c"])
        assertEquals(ChannelOrigins(PlaceOrigin.TVG_COUNTRY, PlaceOrigin.CHOSEN_FOR_GROUP), origins["e"])
        assertEquals(listOf("news=a", "sport=bce", "general=d"), made(ListGrouping.THEME).told())
    }

    /** They are read whole, which takes long with long lists: nothing that is written meanwhile is to wait for it. */
    @Test
    fun theOriginsReadTheChannelsWithoutHoldingTheDatabase() = test {
        addSource(listOf("g1"), "a g1 FR news", "b g1 BE news")
        val held = mutableListOf<String>()
        driver.beforeRead = { if (driver.currentTransaction() != null && "FROM channel" in it) held += it }
        assertEquals(setOf("a", "b"), lists.origins(ME).keys.map { it.key }.toSet())
        driver.beforeRead = null
        assertEquals(emptyList<String>(), held)
    }

    // --- the qualities of a channel

    private val variants = VariantNames(ClassifyDictionaries.bundled)
    private val places = CountryDetector(ClassifyDictionaries.bundled)

    /** One channel: "key|group|name|tvg-id|country", "-" for none, `¦` for a bar of a name. Its qualities are read from its name, as the classifier does. */
    private suspend fun addNamed(groups: List<String>, vararg rows: String): String {
        clock.instant += 1.seconds
        val id = sources.add(SourceType.XTREAM, "Fictive", SourceAddress("example.invalid"))
        deliver(id, *rows, groups = groups)
        return id
    }

    /** The list of source [id] as it is now, its channels written as [addNamed] takes them. */
    private suspend fun deliver(id: String, vararg rows: String, groups: List<String> = listOf("g")) {
        val read = rows.map { row -> row.split('|').map { part -> part.takeIf { it != "-" }?.replace('¦', '|') } }
        channels.replaceCache(
            id,
            groups.mapIndexed { order, key -> ReadCategory(key, "Group $key", order) },
            read.map { (key, group, name, tvgId) -> ReadChannel(key!!, name!!, groupKey = group, tvgId = tvgId, stream = StreamRef.ProviderId(key)) },
            refreshedAt = clock.now(),
        )
        database.transaction {
            read.forEach { (key, _, name, _, country) ->
                database.channelQueries.updateClassification(country, null, null, null, 0L, id, key!!)
                val found = variants.of(name!!, country)
                val shown = ShownNames.of(name, places.namePrefix(name)).takeIf { it != name }
                database.channelQueries.updateNameFacts(found.key, found.rank.toLong(), found.quality, shown, id, key)
            }
        }
    }

    private fun named(source: String, key: String, name: String) = Delivered(item(source, key), name)

    private fun EffectiveList.qualitiesOf(key: String) = channels.entries.single { it.key.key == key }.value.variants.map { it.channel.key }

    // --- the names shown

    private fun EffectiveList.nameOf(source: String, key: String) = channels.getValue(item(source, key)).name

    /** Without the country prefix nor the quality marks, unless the profile wants them as delivered; the name the user gives wins. */
    @Test
    fun theListShowsTheNameWithoutPrefixNorQualityUnlessTheProfileWantsItAsDelivered() = test {
        val source = addNamed(listOf("g"), "a|g|¦FR¦ Hexa FHD|-|FR", "b|g|¦FR¦ Hepta|-|FR", "c|g|Octa|-|FR")
        val list = made()
        assertEquals(listOf("Hexa", "Hepta", "Octa"), listOf("a", "b", "c").map { list.nameOf(source, it) })
        assertEquals("|FR| Hexa FHD", list.channels.getValue(item(source, "a")).deliveredName)
        assertNull(list.channels.getValue(item(source, "c")).deliveredName)
        // The search reads the name shown alone.
        fun found(text: String) = ChannelSearch(list).find(assertNotNull(SearchQuery.of(text)), 10).map { it.key }
        assertEquals(listOf("a"), found("hexa"))
        assertEquals(emptyList(), found("FHD"))
        assertEquals(emptyList(), found("FR"))

        editor.household.correctChannel(named(source, "b", "|FR| Hepta"), GroupCorrection.Name("Mine")).later()
        assertEquals("Mine", made().nameOf(source, "b"))

        mine.setNamesSimplified(false).later()
        val delivered = made()
        assertEquals(listOf("|FR| Hexa FHD", "Mine", "Octa"), listOf("a", "b", "c").map { delivered.nameOf(source, it) })
        assertNull(delivered.channels.getValue(item(source, "a")).deliveredName)
        assertEquals("Hexa", made(profile = OTHER).nameOf(source, "a"), "for this profile only")
    }

    /** Each quality of a line has its name shown too: one without a mark keeps what tells it, without the prefix. */
    @Test
    fun theQualitiesOfALineHaveTheirNamesShown() = test {
        val source = addNamed(listOf("g"), "a|g|¦FR¦ Hexa FHD|-|FR", "b|g|¦FR¦ Hexa HD|-|FR", "c|g|¦FR¦ Hexa (backup)|-|FR")
        val line = made().channels.getValue(item(source, "a")).variants
        assertEquals(listOf("Hexa", "Hexa", "Hexa (backup)"), line.map { it.name })
        assertEquals(listOf("FHD", "HD", null), line.map { it.quality })
        assertEquals(listOf("|FR| Hexa FHD", "|FR| Hexa HD", "|FR| Hexa (backup)"), receivedNames(line))
    }

    /** Turning it off or on reads the list again: nothing is made again nor classified. */
    @Test
    fun theSettingChangesNoList() = test {
        val source = addNamed(listOf("g"), "a|g|¦FR¦ Hexa FHD|-|FR")
        made()
        var last: Map<ListGrouping, EffectiveList>? = null
        backgroundScope.launch { lists.follow(ME).collect { last = it } }
        runCurrent()
        driver.statements.clear()
        mine.setNamesSimplified(false).later()
        runCurrent()
        assertEquals("|FR| Hexa FHD", last!!.getValue(ListGrouping.PROVIDER).nameOf(source, "a"))
        assertTrue(driver.statements.none { it.startsWith("INSERT INTO effective") || it.startsWith("UPDATE channel") || "classification_due" in it }, "no list made")
    }

    /** The lists tell it at once, each channel with its number still, the one typed finding it; no list is made again. */
    @Test
    fun theListsTellWhetherTheNumbersAreShown() = test {
        val source = addNamed(listOf("g"), "a|g|¦FR¦ Hexa FHD|-|FR")
        val shown = made()
        assertFalse(shown.showsNumbers)
        var last: Map<ListGrouping, EffectiveList>? = null
        backgroundScope.launch { lists.follow(ME).collect { last = it } }
        runCurrent()
        driver.statements.clear()
        mine.setNumbersShown(true).later()
        runCurrent()
        assertEquals(ListGrouping.entries.associateWith { true }, last!!.mapValues { it.value.showsNumbers })
        assertEquals(shown.channels.getValue(item(source, "a")).number, last!!.getValue(ListGrouping.PROVIDER).channels.getValue(item(source, "a")).number)
        assertTrue(driver.statements.none { it.startsWith("INSERT INTO effective") || it.startsWith("UPDATE channel") }, "no list made")
        assertFalse(made(profile = OTHER).showsNumbers, "for this profile only")

        mine.setNumbersShown(false).later()
        runCurrent()
        assertFalse(last!!.getValue(ListGrouping.PROVIDER).showsNumbers)
    }

    /** Lines of one group of the provider shown by the same name get back what tells them apart; lines alike in all keep their number. */
    @Test
    fun linesOfTheSameNameInAGroupGetBackWhatTellsThemApart() = test {
        val source = addNamed(
            listOf("g", "latam", "other"),
            "a|g|¦FR¦ Alpha FHD|Alpha.fr|FR", "b|g|¦FR¦ Alpha HD|AlphaHD.fr|FR",
            "c|latam|¦ARG¦ Beta|-|AR", "d|latam|¦PER¦ Beta|-|PE",
            "e|g|¦FR¦ Gamma|Gamma.fr|FR", "f|g|¦FR¦ Gamma|Gamma2.fr|FR",
            "h|other|¦FR¦ Delta|Delta.fr|FR", "i|g|¦FR¦ Delta|Delta2.fr|FR",
            "j|other|¦FR¦ Epsilon FHD|Epsilon.fr|FR", "k|g|¦FR¦ Epsilon HD|Epsilon2.fr|FR",
        )
        val list = made()
        fun shown(key: String) = list.channels.getValue(item(source, key)).let { it.name to it.mark }

        assertEquals(listOf("Alpha" to "FHD", "Alpha" to "HD"), listOf("a", "b").map(::shown))
        assertEquals(listOf("Beta · ARG" to null, "Beta · PER" to null), listOf("c", "d").map(::shown))
        assertEquals(listOf("Gamma" to null, "Gamma" to null), listOf("e", "f").map(::shown))
        assertEquals(listOf("Delta" to null, "Delta" to null), listOf("h", "i").map(::shown), "delivered alike")
        // Side by side in their country, though not in their provider groups.
        assertEquals(listOf("Epsilon" to "FHD", "Epsilon" to "HD"), listOf("j", "k").map(::shown))
        // The name is the channel's, the same in every grouping: in a country group too, where its code says it again.
        assertEquals("Beta · ARG", made(ListGrouping.COUNTRY).nameOf(source, "c"))

        mine.setNamesSimplified(false).later()
        assertEquals(listOf("|FR| Alpha FHD" to null, "|FR| Alpha HD" to null), listOf("a", "b").map { key -> made().channels.getValue(item(source, key)).let { it.name to it.mark } })
    }

    /** Two names that differ by their case only are one name to the eye: the lines get back their mark. */
    @Test
    fun linesOfNamesThatDifferByTheirCaseOnlyGetBackWhatTellsThemApart() = test {
        val source = addNamed(listOf("g"), "a|g|¦FR¦ ZetA FHD|ZetA.fr|FR", "b|g|¦FR¦ ZETA HD|Zeta2.fr|FR")
        val list = made()
        assertEquals(listOf("ZetA" to "FHD", "ZETA" to "HD"), listOf("a", "b").map { key -> list.channels.getValue(item(source, key)).let { it.name to it.mark } })
    }

    @Test
    fun aHiddenChannelIsListedByTheNameShown() = test {
        val source = addNamed(listOf("g"), "a|g|¦FR¦ Hexa FHD|-|FR", "b|g|Hepta|-|FR")
        made()
        mine.hide(named(source, "a", "|FR| Hexa FHD")).later()
        assertEquals(listOf("Hexa"), lists.followHidden(ME).first().map { it.name })
        mine.setNamesSimplified(false).later()
        assertEquals(listOf("|FR| Hexa FHD"), lists.followHidden(ME).first().map { it.name })
    }

    @Test
    fun theLinesOfManyChannelsAreReadAtOnce() = test {
        val source = addNamed(listOf("g"), "a|g|TF1 HD|TF1.fr|FR", "b|g|TF1 FHD|-|FR", "c|g|TF1 SD|TF1.fr|FR", "e|g|France 2|-|FR", "i|g|TF1 +1|-|FR")
        made()
        assertEquals(
            mapOf(item(source, "b") to listOf("b", "a", "c").map { item(source, it) }),
            lists.variantsOf(ME, listOf("b", "e", "i", "unknown").map { item(source, it) }),
        )
    }

    @Test
    fun theLineOfAChannelIsFollowedWhicheverOfItsQualitiesItIs() = test {
        val source = addNamed(listOf("g"), "a|g|TF1 HD|TF1.fr|FR", "b|g|TF1 FHD|-|FR", "c|g|TF1 SD|TF1.fr|FR", "e|g|France 2|-|FR")
        made()
        suspend fun line(key: String) = lists.followLine(ME, item(source, key)).first().map { it.key }
        for (key in listOf("a", "b", "c")) assertEquals(listOf("b", "a", "c"), line(key))
        assertEquals(emptyList(), line("e"))
        assertEquals(emptyList(), line("unknown"))

        mine.setAlone(named(source, "c", "TF1 SD"), isAlone = true).later()
        made()
        assertEquals(listOf("b", "a"), line("a"))
        assertEquals(emptyList(), line("c"))
    }

    @Test
    fun theQualitiesOfAChannelAreOneLineInEveryGrouping() = test {
        addNamed(
            listOf("g"),
            "a|g|TF1 HD|TF1.fr|FR", "b|g|TF1 FHD|-|FR", "c|g|TF1 SD|TF1.fr|FR", "d|g|France 2 (secours)|-|FR", "e|g|France 2|-|FR",
            "f|g|Canal+ HEVC|-|FR", "g|g|Canal+ 4K|-|FR", "h|g|Canal+|-|FR", "i|g|TF1 +1|-|FR",
        )

        val list = made()
        assertEquals(listOf("0:g=begi"), list.told())
        assertEquals(listOf("b", "a", "c"), list.qualitiesOf("b"))
        assertEquals(listOf("e", "d"), list.qualitiesOf("e"))
        assertEquals(listOf("g", "h", "f"), list.qualitiesOf("g"))
        assertEquals(emptyList(), list.qualitiesOf("i"))
        assertEquals("FHD", list.channels.getValue(item(list.channels.keys.first().sourceId, "b")).quality)
        assertEquals(listOf("FR=begi"), made(ListGrouping.COUNTRY).told())
    }

    @Test
    fun otherChannelsOrOtherSourcesAreNeverOneLine() = test {
        addNamed(
            listOf("g"),
            "a|g|TF1|TF1.fr|FR", "b|g|TF1 HD|TF1.be|FR", "c|g|France 3 Alpes|France3.fr|FR", "d|g|France 3 Paris|France3.fr|FR",
            "e|g|Sport X|-|DE", "f|g|Sport X HD|-|FR",
        )
        addNamed(listOf("g"), "a|g|TF1 HD|TF1.fr|FR")

        assertEquals(listOf("0:g=abcdef", "1:g=a"), made().told())
    }

    /** The provider ranks its channels by quality: a group whose channels are all in the lines of better ones goes, as an empty one does. */
    @Test
    fun aGroupOfTheProviderTheLinesEmptyGoesUntilOneOfItsChannelsIsAloneAgain() = test {
        val source = addNamed(listOf("fhd", "hd"), "a|fhd|TF1 FHD|-|FR", "b|fhd|France 2 FHD|-|FR", "c|hd|TF1 HD|-|FR", "d|hd|France 2 HD|-|FR")

        assertEquals(listOf("0:fhd=ab"), made().told())
        assertEquals(emptyList(), lists.hidden(ME))

        mine.setAlone(named(source, "c", "TF1 HD"), isAlone = true).later()
        assertEquals(listOf("0:fhd=ab", "0:hd=c"), made().told())
        assertEquals(emptyList(), made().qualitiesOf("a"))
        assertTrue(made().channels.getValue(item(source, "c")).isAlone)

        mine.setAlone(named(source, "c", "TF1 HD"), isAlone = false).later()
        assertEquals(listOf("0:fhd=ab"), made().told())
    }

    @Test
    fun aProfileMayShowEachQualityOnItsOwn() = test {
        addNamed(listOf("g"), "a|g|TF1 FHD|-|FR", "b|g|TF1 HD|-|FR")

        mine.setVariantsGrouped(false).later()
        assertEquals(listOf("0:g=ab"), made().told())
        assertEquals(listOf("0:g=a"), made(profile = OTHER).told())
    }

    /** A quality hidden by itself, or with its group, is out of its line: the line stays as long as one shows. */
    @Test
    fun aHiddenQualityLeavesItsLine() = test {
        val source = addNamed(listOf("fhd", "hd"), "a|fhd|TF1 FHD|-|FR", "b|hd|TF1 HD|-|FR", "c|hd|TF1 SD|-|FR")

        mine.hide(named(source, "a", "TF1 FHD")).later()
        assertEquals(listOf("0:hd=b"), made().told())
        assertEquals(listOf("b", "c"), made().qualitiesOf("b"))

        mine.show(item(source, "a")).later()
        mine.hide(group(source, "fhd")).later()
        assertEquals(listOf("0:hd=b"), made().told())
    }

    @Test
    fun aLineIsAFavouriteAndInAGroupWhenOneOfItsQualitiesIs() = test {
        val source = addNamed(listOf("g"), "x|g|Arte|-|FR", "a|g|TF1 FHD|-|FR", "b|g|TF1 HD|-|FR")
        mine.addFavourite(named(source, "b", "TF1 HD")).later()
        mine.createGroup("Evening", "V", listOf(named(source, "b", "TF1 HD"))).result.later()
        assertEquals(listOf("favorites=a", "my Evening=a", "0:g=xa"), made().told())

        mine.addFavourite(named(source, "a", "TF1 FHD")).later()
        assertEquals(listOf("favorites=a", "my Evening=a", "0:g=xa"), made().told(), "once, with both qualities favourites")
    }

    /** One whose own channel has no place of its own goes where the user put another of its qualities. */
    @Test
    fun aLineIsWhereOneOfItsQualitiesWasPut() = test {
        val source = addNamed(listOf("g"), "x|g|Arte|-|FR", "a|g|TF1 FHD|-|FR", "b|g|TF1 HD|-|FR")
        val group = ProviderGroup(source, "g")
        val first = assertNotNull(lists.positionOf(ME, group, item(source, "x")))
        mine.place(group, item(source, "b"), FractionalIndex.between(null, first)).later()

        assertEquals(listOf("0:g=ax"), made().told())
    }

    /** A better quality delivered since leads the line of a favourite: what moves, or comes, next to it still finds its place. */
    @Test
    fun aLineIsANeighbourByAnyOfItsQualitiesTheUserPutThere() = test {
        val source = addNamed(listOf("g"), "x|g|Arte|-|FR", "a|g|TF1 FHD|-|FR", "b|g|TF1 HD|-|FR", "y|g|M6|-|FR", "z|g|W9|-|FR")
        val its = listOf(named(source, "x", "Arte"), named(source, "b", "TF1 HD"), named(source, "y", "M6"))
        its.forEach { mine.addFavourite(it).later() }
        val evening = mine.createGroup("Evening", "V", its).group
        clock.instant += 1.seconds

        assertEquals(listOf("favorites=xay", "my Evening=xay"), made().told().take(2))
        for (container in listOf(OrderContainer.Favourites, evening)) {
            mine.place(container, assertNotNull(lists.placesBetween(ME, container, item(source, "x"), item(source, "a"), item(source, "y")), "$container")).later()
        }
        assertEquals(listOf("favorites=axy", "my Evening=axy"), made().told().take(2))

        mine.place(OrderContainer.Favourites, assertNotNull(lists.placesBetween(ME, OrderContainer.Favourites, item(source, "a"), item(source, "y"), null))).later()
        assertEquals("favorites=xya", made().told().first())
        val added = listOf(item(source, "z"))
        mine.addFavourites(listOf(named(source, "z", "W9")), assertNotNull(lists.placesBetween(ME, OrderContainer.Favourites, added, item(source, "a"), null))).later()
        assertEquals("favorites=xyaz", made().told().first())
    }

    /** Both added, the line is where the first one is, whichever leads it. */
    @Test
    fun aLineAddedByTwoOfItsQualitiesIsANeighbourWhereItShows() = test {
        val source = addNamed(listOf("g"), "a|g|TF1 FHD|-|FR", "b|g|TF1 HD|-|FR", "x|g|Arte|-|FR", "y|g|M6|-|FR")
        listOf(named(source, "b", "TF1 HD"), named(source, "x", "Arte"), named(source, "a", "TF1 FHD"), named(source, "y", "M6")).forEach { mine.addFavourite(it).later() }
        assertEquals("favorites=axy", made().told().first())

        mine.place(OrderContainer.Favourites, assertNotNull(lists.placesBetween(ME, OrderContainer.Favourites, item(source, "y"), item(source, "a"), item(source, "x")))).later()
        assertEquals("favorites=ayx", made().told().first())
    }

    /** The place given to another quality than the one that leads is where the line shows, in the groups of the lists too. */
    @Test
    fun aLinePutByAnotherOfItsQualitiesIsANeighbourWhereItShows() = test {
        val source = addNamed(listOf("g"), "x|g|Arte|-|FR", "a|g|TF1 FHD|-|FR", "b|g|TF1 HD|-|FR", "y|g|M6|-|FR")
        val containers = listOf(ProviderGroup(source, "g"), Country("FR"))
        containers.forEach { container ->
            mine.place(container, item(source, "b"), FractionalIndex.between(null, assertNotNull(lists.positionOf(ME, container, item(source, "x"))))).later()
        }
        assertEquals(listOf("0:g=axy"), made().told())

        containers.forEach { container ->
            val keys = listOf("x", "a", "y").map { item(source, it) }
            val together = lists.positionsOf(ME, container, keys)
            assertEquals(keys.map { lists.positionOf(ME, container, it) }, keys.map { together[it] })
            mine.place(container, assertNotNull(lists.placesBetween(ME, container, item(source, "y"), item(source, "a"), item(source, "x")))).later()
        }
        assertEquals(listOf("0:g=ayx"), made().told())
        assertEquals(listOf("FR=ayx"), made(ListGrouping.COUNTRY).told())
    }

    /** A child's profile, or one without its PIN, sees no adult quality: the line goes with it. */
    @Test
    fun aLineIsAnAdultOneWhenOneOfItsQualitiesIs() = test {
        val source = addNamed(listOf("g"), "x|g|Arte|-|FR", "a|g|Show FHD|-|FR", "b|g|Show HD|-|FR")
        driver.execute(null, "UPDATE channel SET adult_found = 1 WHERE source_id = '$source' AND key = 'b'", 0)

        assertEquals(listOf("0:g=x"), made().told())
        assertEquals(listOf("0:g=xa"), assertNotNull(lists.read(ME, ListGrouping.PROVIDER, PinPass(ME))).told())
    }

    /** A cap goes by the line, whichever of its qualities it plays or takes its programmes from. */
    @Test
    fun aCapTakesALineForAnAdultOneAsTheListDoes() = test {
        val source = addNamed(listOf("g"), "x|g|Arte|-|FR", "a|g|Show FHD|-|FR", "b|g|Show HD|-|FR")
        val guide = ChannelGuide(database, clock, io)
        suspend fun adultOnes() = listOf("x", "a").filter { guide.isAdultLine(ME, item(source, it)).first() }
        made()
        assertEquals(emptyList(), adultOnes())

        driver.execute(null, "UPDATE channel SET adult_found = 1 WHERE source_id = '$source' AND key = 'b'", 0)
        made()
        assertEquals(listOf("a"), adultOnes())
        assertTrue(guide.ratedLine(ME, item(source, "a"), guideFrom = item(source, "a"), start = null).first().isAbove(18))
        assertFalse(guide.rated(source, "a").first().isAbove(18), "its own")

        mine.setAlone(named(source, "b", "Show HD"), isAlone = true).later()
        made()
        assertEquals(emptyList(), adultOnes(), "out of the line")
    }

    /** What plays keeps its own quality while the list is made again: its line is then known by another one. */
    @Test
    fun aCapTakesEachQualityForTheLineItIsInWhicheverLeadsIt() = test {
        val source = addNamed(listOf("g"), "x|g|Arte|-|FR", "a|g|Show 4K|-|FR", "b|g|Show HD|-|FR", "c|g|Show SD|-|FR")
        val guide = ChannelGuide(database, clock, io)
        suspend fun adultOnes() = listOf("x", "a", "b", "c").filter { guide.isAdultLine(ME, item(source, it)).first() }
        driver.execute(null, "UPDATE channel SET adult_found = 1 WHERE source_id = '$source' AND key = 'c'", 0)
        made()
        assertEquals(listOf("a", "b", "c"), adultOnes())

        lists.usePlayOrder(RenderLevel.LIGHT)
        made()
        assertEquals(listOf("b", "c", "a"), lists.variantsOf(ME, item(source, "b")).map { it.key })
        driver.statements.clear()
        assertEquals(listOf("a", "b", "c"), adultOnes())
        val sql = driver.statements.filter { "effective_variant" in it }.distinct().single()
        val steps = driver.planOf(sql)
        assertEquals(emptyList(), steps.filter { FULL_SCAN in it && it != "SCAN CONSTANT ROW" }, sql)
        // The line is found first: every other one would be read with its channels otherwise.
        assertTrue(steps.any { "effective_variant" in it && "channel_key=?" in it }, "$steps")

        mine.setAlone(named(source, "c", "Show SD"), isAlone = true).later()
        made()
        assertEquals(listOf("c"), adultOnes(), "out of the line")
    }

    @Test
    fun theLightLevelPlaysAHeavyQualityAfterTheOthers() = test {
        addNamed(listOf("g"), "a|g|Canal+ 4K|-|FR", "b|g|Canal+ HD|-|FR")
        assertEquals(listOf("0:g=a"), made().told())

        lists.usePlayOrder(RenderLevel.LIGHT)
        assertEquals(listOf("0:g=b"), made().told())
        assertEquals(listOf("b", "a"), made().qualitiesOf("b"))

        lists.usePlayOrder(RenderLevel.RICH)
        assertEquals(listOf("0:g=a"), made().told())
    }

    @Test
    fun theOtherQualitiesKeepTheirNumbersAndTheirGuide() = test {
        val source = addNamed(listOf("g"), "a|g|TF1 FHD|-|FR", "b|g|TF1 HD|-|FR")
        val list = made()
        assertEquals(listOf(1, 2), list.channels.getValue(item(source, "a")).variants.map { it.number })
        // Shown by one name, told apart by their marks.
        assertEquals(listOf("TF1" to "FHD", "TF1" to "HD"), list.channels.getValue(item(source, "a")).variants.map { it.name to it.quality })
        assertNull(list.channels.getValue(item(source, "a")).guideFrom)

        driver.execute(null, "INSERT INTO epg_source (id, url_cipher, refresh_interval_ms, created_at, updated_at) VALUES ('guide', X'00', 1, 1, 1)", 0)
        driver.execute(null, "INSERT INTO epg_match (source_id, channel_key, epg_source_id, xmltv_id, method, score) VALUES ('$source', 'b', 'guide', 'one', 'NAME', 90)", 0)
        assertEquals(item(source, "b"), assertNotNull(lists.read(ME, ListGrouping.PROVIDER)).channels.getValue(item(source, "a")).guideFrom)
    }

    /** Matching a guide makes no list again, and says nothing unless a line takes its programmes elsewhere. */
    @Test
    fun aGuideMatchedToAnotherQualityIsFollowed() = test {
        val source = addNamed(listOf("g"), "x|g|Arte|-|FR", "a|g|TF1 FHD|-|FR", "b|g|TF1 HD|-|FR")
        driver.execute(null, "INSERT INTO epg_source (id, url_cipher, refresh_interval_ms, created_at, updated_at) VALUES ('guide', X'00', 1, 1, 1)", 0)
        made()
        val seen = mutableListOf<ChannelItem?>()
        backgroundScope.launch { lists.follow(ME).collect { seen += it!!.getValue(ListGrouping.PROVIDER).channels.getValue(item(source, "a")).guideFrom } }
        runCurrent()
        assertEquals(listOf<ChannelItem?>(null), seen)

        val matches = database.epgMatchQueries
        matches.insert(source, "b", "guide", "one", GuideMatchMethod.NAME, 90)
        runCurrent()
        assertEquals(listOf(null, item(source, "b")), seen)

        // Another channel, then the same guide found again.
        matches.insert(source, "x", "guide", "two", GuideMatchMethod.NAME, 90)
        runCurrent()
        database.transaction {
            matches.deleteBySource(source)
            matches.insert(source, "b", "guide", "one", GuideMatchMethod.NAME, 90)
        }
        runCurrent()
        assertEquals(2, seen.size)

        matches.insert(source, "a", "guide", "one", GuideMatchMethod.NAME, 90)
        runCurrent()
        assertEquals(listOf(null, item(source, "b"), null), seen)
    }

    @Test
    fun manyHiddenChannelsAreReadAtOnce() = test {
        val source = addNamed(listOf("g"), *Array(40) { "k$it|g|Channel ${it / 2} ${if (it % 2 == 0) "FHD" else "HD"}|-|FR" })
        suspend fun hide(keys: IntRange) = mine.hide(keys.map { named(source, "k$it", "Channel ${it / 2}") }).later()
        suspend fun readsToList(): Pair<Int, List<HiddenItem>> {
            driver.statements.clear()
            val listed = lists.followHidden(ME).first()
            return driver.statements.count { it.startsWith("SELECT") } to listed
        }
        hide(0..3)
        val (reads, few) = readsToList()
        assertEquals(2, few.size)

        hide(4..39)
        val (readsOfMany, many) = readsToList()

        assertEquals((0..<20).map { "Channel $it" to 2 }.toSet(), many.map { it.name to it.qualities }.toSet())
        assertEquals(reads, readsOfMany)
    }

    /** Hidden with its line, a quality is listed once among the hidden items, and shown again with the others. */
    @Test
    fun theHiddenQualitiesOfAChannelAreListedOnce() = test {
        val source = addNamed(listOf("g"), "x|g|Arte|-|FR", "a|g|TF1 FHD|-|FR", "b|g|TF1 HD|-|FR", "c|g|TF1 SD|-|FR")
        mine.hide(listOf(named(source, "c", "TF1 SD"), named(source, "a", "TF1 FHD"), named(source, "b", "TF1 HD"))).later()

        assertEquals(listOf<ListItem>(item(source, "a")), lists.hidden(ME))
        assertEquals(listOf<ListItem>(item(source, "a"), item(source, "b"), item(source, "c")), lists.hiddenWith(ME, item(source, "a")))
        assertEquals(listOf(3), lists.followHidden(ME).first().map { it.qualities })

        mine.setVariantsGrouped(false).later()
        assertEquals(3, lists.hidden(ME).size)
        mine.setVariantsGrouped(true).later()

        mine.show(lists.hiddenWith(ME, item(source, "a"))).later()
        assertEquals(listOf("0:g=xa"), made().told())
    }

    /** Shaped as a long real list: one channel in six or so has other qualities, mostly two, in other groups of the provider. */
    @Test
    fun tenThousandChannelsMakeTheirLinesAtOnce() = test {
        val rows = buildList {
            var key = 0
            fun add(group: String, name: String) = add("k${key++}|$group|$name|-|FR")
            repeat(1_164) { add("fhd", "Channel $it FHD"); add("hd", "Channel $it HD") }
            repeat(153) { add("fhd", "Other $it FHD"); add("hd", "Other $it HD"); add("sd", "Other $it SD") }
            repeat(4) { add("fhd", "More $it 4K"); add("fhd", "More $it FHD"); add("hd", "More $it HD"); add("sd", "More $it SD") }
            while (size < 10_000) add("hd", "Single $key")
        }
        addNamed(listOf("fhd", "hd", "sd"), *rows.toTypedArray())

        editor.profile(OTHER).setVariantsGrouped(false).later()
        // Warmed once, then each way in turn: what the grouping adds is the difference.
        assertTrue(lists.compute(OTHER))
        suspend fun timed(profile: String): kotlin.time.Duration {
            database.outdateList(profile)
            val started = kotlin.time.TimeSource.Monotonic.markNow()
            assertTrue(lists.compute(profile))
            return started.elapsedNow()
        }
        val times = (1..3).map { timed(OTHER) to timed(ME) }
        val list = assertNotNull(lists.read(ME, ListGrouping.PROVIDER))
        println("10 000 channels, list made without and with the qualities as one line: $times")

        assertEquals(10_000 - 1_164 - 153 * 2 - 4 * 3, list.groups.sumOf { it.channels.size })
        assertEquals(1_164 + 153 + 4, list.channels.values.count { it.variants.isNotEmpty() })
    }

    private companion object {
        const val ME = "me"
        const val OTHER = "other"
        const val SECRET = "fictive-password"

        /** More than one batch. */
        const val LONG = 2_500
    }
}
