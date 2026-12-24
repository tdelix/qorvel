package io.github.zimbrel.qorvel.core.db

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import io.github.zimbrel.qorvel.core.classify.ClassifyDictionaries
import io.github.zimbrel.qorvel.core.classify.CountryDetector
import io.github.zimbrel.qorvel.core.classify.ShownNames
import io.github.zimbrel.qorvel.core.device.RenderLevel
import io.github.zimbrel.qorvel.core.epg.GuideMatchMethod
import io.github.zimbrel.qorvel.core.epg.VariantNames
import io.github.zimbrel.qorvel.core.model.ListGrouping
import io.github.zimbrel.qorvel.core.model.SourceAddress
import io.github.zimbrel.qorvel.core.model.SourceType
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.Country
import io.github.zimbrel.qorvel.core.overlay.CountryTheme
import io.github.zimbrel.qorvel.core.overlay.Delivered
import io.github.zimbrel.qorvel.core.overlay.DeliveredChannel
import io.github.zimbrel.qorvel.core.overlay.DeliveredSource
import io.github.zimbrel.qorvel.core.overlay.DetectedGroup
import io.github.zimbrel.qorvel.core.overlay.DeviceSettingHlcStore
import io.github.zimbrel.qorvel.core.overlay.EffectiveChannel
import io.github.zimbrel.qorvel.core.overlay.EffectiveGroup
import io.github.zimbrel.qorvel.core.overlay.EffectiveList
import io.github.zimbrel.qorvel.core.overlay.FractionalIndex
import io.github.zimbrel.qorvel.core.overlay.GroupCorrection
import io.github.zimbrel.qorvel.core.overlay.Hlc
import io.github.zimbrel.qorvel.core.overlay.HybridLogicalClock
import io.github.zimbrel.qorvel.core.overlay.ListArrangement
import io.github.zimbrel.qorvel.core.overlay.ListItem
import io.github.zimbrel.qorvel.core.overlay.OrderContainer
import io.github.zimbrel.qorvel.core.overlay.OverlayEditor
import io.github.zimbrel.qorvel.core.overlay.OverlaySetEntry
import io.github.zimbrel.qorvel.core.overlay.OverlayState
import io.github.zimbrel.qorvel.core.overlay.PersonalGroup
import io.github.zimbrel.qorvel.core.overlay.ProviderGroup
import io.github.zimbrel.qorvel.core.overlay.Theme
import io.github.zimbrel.qorvel.core.overlay.toField
import io.github.zimbrel.qorvel.core.profile.PinPass
import io.github.zimbrel.qorvel.core.secret.AesGcmCipher
import io.github.zimbrel.qorvel.core.secret.CipherSecretVault
import io.github.zimbrel.qorvel.core.sources.ReadCategory
import io.github.zimbrel.qorvel.core.sources.ReadChannel
import io.github.zimbrel.qorvel.core.sources.StreamRef
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import java.nio.file.Files
import java.util.Properties
import kotlin.io.path.deleteRecursively
import kotlin.io.path.ExperimentalPathApi
import kotlin.random.Random
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/**
 * A list made from what the last one left in memory, and read where it changed alone, is the one made and read from nothing: whatever
 * the user does, and whatever comes in between. Fictive values only.
 */
@OptIn(ExperimentalCoroutinesApi::class, ExperimentalPathApi::class)
class ListKeptInMemoryTest {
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
    private val variants = VariantNames(ClassifyDictionaries.bundled)
    private val places = CountryDetector(ClassifyDictionaries.bundled)
    private val copies = Files.createTempDirectory("lists")

    init {
        listOf(ME, OTHER).forEach { driver.execute(null, "INSERT INTO profile (id, name, created_at, updated_at) VALUES ('$it', '$it', 1, 1)", 0) }
        driver.execute(null, "INSERT INTO epg_source (id, url_cipher, refresh_interval_ms, created_at, updated_at) VALUES ('guide', X'00', 1, 1, 1)", 0)
    }

    @AfterTest
    fun close() {
        driver.close()
        copies.deleteRecursively()
    }

    /** One delivered channel, as the classifier would tell it. */
    private data class Row(val key: String, val group: String?, val name: String, val tvgId: String?, val country: String?, val theme: String?, val isAdult: Boolean)

    private val delivered = LinkedHashMap<String, List<Row>>()

    private fun Random.row(key: String): Row {
        val country = COUNTRIES.random(this)
        val prefix = if (nextInt(3) == 0 && country != null) "|$country| " else ""
        return Row(
            key, GROUPS.random(this), prefix + NAMES.random(this) + QUALITIES.random(this), listOf(null, null, "one", "two").random(this),
            country, THEMES.random(this), isAdult = nextInt(15) == 0,
        )
    }

    private suspend fun import(source: String, rows: List<Row>, random: Random? = null) {
        delivered[source] = rows
        channels.replaceCache(
            source,
            GROUPS.filterNotNull().filter { it != "unknown" }.let { if (random == null) it else it.shuffled(random) }
                .mapIndexed { order, key -> ReadCategory(key, "Group $key ${random?.nextInt(2)}", order) },
            rows.map { ReadChannel(it.key, it.name, number = random?.nextInt(90)?.takeIf { number -> number > 20 }, groupKey = it.group, tvgId = it.tvgId, stream = StreamRef.ProviderId(it.key)) },
            refreshedAt = clock.now(),
        )
        classify(source, rows)
    }

    private fun classify(source: String, rows: List<Row>) = database.transaction {
        rows.forEach { row ->
            database.channelQueries.updateClassification(row.country, null, row.theme, null, if (row.isAdult) 1L else 0L, source, row.key)
            val found = variants.of(row.name, row.country)
            val shown = ShownNames.of(row.name, places.namePrefix(row.name)).takeIf { it != row.name }
            database.channelQueries.updateNameFacts(found.key, found.rank.toLong(), found.quality, shown, source, row.key)
        }
        database.outdateLists()
    }

    private fun addSource(): String {
        clock.instant += 1.seconds
        return sources.add(SourceType.XTREAM, "Fictive", SourceAddress("example.invalid"))
    }

    private fun Map<ListGrouping, EffectiveList>.told(): Map<ListGrouping, Pair<List<EffectiveGroup>, Map<Channel, EffectiveChannel>>> = mapValues { (_, list) -> list.groups to list.channels }

    /** What a process that never made a list makes and reads of a copy of the database, whose lists are deleted. */
    private suspend fun madeFromNothing(pass: PinPass?): Map<ListGrouping, EffectiveList> {
        val copy = copies.resolve("${Random.nextLong()}.db")
        driver.execute(null, "VACUUM INTO '$copy'", 0)
        JdbcSqliteDriver("jdbc:sqlite:$copy", Properties()).use { driver ->
            listOf("effective_group", "effective_channel", "effective_member", "effective_variant", "effective_list").forEach { driver.execute(null, "DELETE FROM $it", 0) }
            val lists = EffectiveListStore(createDatabase(driver), vault, io)
            assertTrue(lists.compute(ME))
            return ListGrouping.entries.associateWith { assertNotNull(lists.read(ME, it, pass)) }
        }
    }

    /** The groups and their channels as whoever holds the rows of the overlay in memory makes them, the web for one, from what the sources deliver. */
    private fun madeOfTheState(isLight: Boolean): Map<ListGrouping, List<Pair<OrderContainer, List<Channel>>>> {
        val fields = database.overlayFieldQueries.selectBetween("", "\uFFFF").executeAsList().map { it.toField() }
        val entries = database.overlaySetQueries.selectMentioning("").executeAsList().flatMap { (recordId, element) ->
            // The tombstones are of no use to a list.
            database.overlaySetQueries.selectAdditions(recordId).executeAsList().filter { it.element == element }
                .map { OverlaySetEntry(recordId, element, assertNotNull(Hlc.decode(it.tag)), null) }
        }
        val overlay = OverlayState().mergedWith(fields, entries).listOverlay(ME, isLight)
        val sources = database.sourceQueries.selectAll().executeAsList().map { source ->
            DeliveredSource(
                source.id, source.created_at,
                database.providerGroupQueries.selectBySource(source.id).executeAsList().associate { it.key to it.sort_order },
                database.channelQueries.selectToList(source.id) { key, group, order, country, theme, tvgId, variantKey, variantRank ->
                    DeliveredChannel(key, group, order, country, theme, tvgId, variantKey, variantRank.toInt())
                }.executeAsList(),
            )
        }
        val shown = ListArrangement(sources, overlay).arrange(overlay).groups.filter { it.channels.isNotEmpty() || it.container is PersonalGroup }
        return ListGrouping.entries.associateWith { grouping ->
            shown.filter { it.grouping == null || it.grouping == grouping }.map { group -> group.container to group.channels.map { it.channel } }
        }
    }

    /** What may happen between two lists; each is given what tells it apart in a failure. */
    private inner class Gestures(private val random: Random) {
        private val mine = editor.profile(ME)
        private val groups = ArrayList<PersonalGroup>()

        private fun channel(): Delivered<Channel> {
            val (source, rows) = delivered.entries.random(random)
            return rows.random(random).let { Delivered(Channel(source, it.key), it.name) }
        }

        private fun provider(): ProviderGroup = ProviderGroup(delivered.keys.random(random), GROUPS.random(random).orEmpty())

        private fun detected(): DetectedGroup = when (random.nextInt(3)) {
            0 -> Country(COUNTRIES.random(random))
            1 -> Theme(THEMES.random(random))
            else -> CountryTheme(COUNTRIES.random(random), THEMES.random(random))
        }

        private fun container(): OrderContainer = when (random.nextInt(4)) {
            0 -> OrderContainer.Favourites
            1 -> provider()
            else -> detected()
        }

        private fun position() = FractionalIndex.between(null, null).let { middle -> if (random.nextBoolean()) FractionalIndex.between(null, middle) else FractionalIndex.between(middle, null) }

        suspend fun next(): String {
            clock.instant += 1.seconds
            when (val kind = random.nextInt(26)) {
                0, 1, 2 -> return "favourite ${channel().also { mine.addFavourite(it) }.item}"
                3 -> return "favourite removed ${mine.favourites().randomOrNull(random)?.also { mine.removeFavourite(it) }}"
                4, 5, 6 -> return "hidden ${channel().also { mine.hide(it) }.item}"
                7, 8 -> return "shown ${mine.hidden().randomOrNull(random)?.also { mine.show(it, PinPass(ME)) }}"
                9 -> return "hidden group ${provider().also { mine.hide(Delivered(it, "Group")) }}"
                10 -> return "hidden ${detected().also { mine.hide(it) }}"
                11, 12, 13 -> {
                    val container = container()
                    val item = channel().item
                    mine.place(container, item, position())
                    return "placed $item in $container"
                }
                14 -> {
                    val item: ListItem = if (random.nextBoolean()) provider() else detected()
                    mine.place(OrderContainer.Groups, item, position())
                    return "placed $item"
                }
                15 -> {
                    val container = container()
                    val item = mine.positions(container).keys.randomOrNull(random) ?: return "nothing"
                    mine.place(container, item, null)
                    return "back in its place $item in $container"
                }
                16 -> return "personal group ${mine.createGroup("Mine ${groups.size}", position(), List(3) { channel() }.distinctBy { it.item }).group.also(groups::add)}"
                17 -> {
                    val group = groups.randomOrNull(random) ?: return "nothing"
                    when (random.nextInt(4)) {
                        0 -> mine.setGroupHidden(group, random.nextBoolean(), PinPass(ME))
                        1 -> mine.addMembers(group, listOf(channel()))
                        2 -> mine.members(group).randomOrNull(random)?.let { mine.removeMember(group, it) }
                        else -> mine.renameGroup(group, "Other ${random.nextInt(9)}")
                    }
                    return "of $group"
                }
                18 -> return "alone ${channel().also { mine.setAlone(it, random.nextBoolean(), PinPass(ME)) }.item}"
                19 -> {
                    val channel = channel()
                    val correction = when (random.nextInt(3)) {
                        0 -> GroupCorrection.InCountry(COUNTRIES.filterNotNull().random(random))
                        1 -> GroupCorrection.WithTheme(THEMES.filterNotNull().random(random))
                        else -> GroupCorrection.Name(NAMES.random(random))
                    }
                    editor.household.correctChannel(channel, correction)
                    return "corrected ${channel.item}, $correction"
                }
                20 -> return "corrected group ${provider().also { editor.household.correctGroup(Delivered(it, "Group"), GroupCorrection.InCountry("BE")) }}"
                21 -> {
                    if (random.nextInt(3) > 0) mine.place(OrderContainer.PreferredCountries, Country(COUNTRIES.random(random)), position()) else mine.setVariantsGrouped(random.nextBoolean())
                    return "a setting of the profile"
                }
                22 -> {
                    mine.setNamesSimplified(random.nextInt(3) > 0)
                    return "names as delivered or not"
                }
                23 -> {
                    val (source, rows) = delivered.entries.random(random)
                    // Some leave, some move, some are others, some come.
                    import(source, rows.filter { random.nextInt(8) > 0 }.map { if (random.nextInt(8) == 0) random.row(it.key) else it }.shuffledSome() + random.row("new${random.nextInt(99)}"), random)
                    return "import"
                }
                24 -> {
                    val (source, rows) = delivered.entries.random(random)
                    val found = rows.map { if (random.nextInt(6) == 0) it.copy(country = COUNTRIES.random(random), theme = THEMES.random(random), isAdult = random.nextInt(9) == 0) else it }
                    delivered[source] = found
                    classify(source, found)
                    return "classified again"
                }
                else -> {
                    check(kind == 25)
                    // No list is made again for a guide: the next one is to tell it nevertheless.
                    channel().item.let { database.epgMatchQueries.replaceChosen(it.sourceId, it.key, "guide", "x", GuideMatchMethod.MANUAL, null, null, null, null) }
                    return "guide, then favourite ${channel().also { mine.addFavourite(it) }.item}"
                }
            }
        }

        private fun List<Row>.shuffledSome(): List<Row> = distinctBy { it.key }.let { if (random.nextInt(3) == 0) it.shuffled(random) else it }
    }

    private fun compared(seed: Int, inPlaceLimit: Int, gestures: Int) = testScope.runTest(timeout = 5.minutes) {
        val random = Random(seed)
        repeat(2) { import(addSource(), List(40) { key -> random.row("k$key") }) }
        var lists = EffectiveListStore(database, vault, io, inPlaceLimit = inPlaceLimit)
        val upkeep = Gestures(random)
        val seen = HashMap<PinPass?, Map<ListGrouping, EffectiveList>?>()
        fun follow() = listOf(null, PinPass(ME)).map { pass -> backgroundScope.launch { lists.follow(ME, pass).collect { seen[pass] = it } } }
        assertTrue(lists.compute(ME))
        var following = follow()
        val done = ArrayList<String>()
        var isLight = false
        repeat(gestures) { step ->
            repeat(random.nextInt(1, 3)) { done += upkeep.next() }
            when (random.nextInt(12)) {
                // The process is another one.
                0 -> {
                    following.forEach { it.cancel() }
                    lists = EffectiveListStore(database, vault, io, inPlaceLimit = inPlaceLimit)
                    following = follow()
                    done += "restart"
                }
                1 -> assertTrue(lists.compute(OTHER))
                2 -> lists.usePlayOrder(if (random.nextBoolean().also { isLight = it }) RenderLevel.LIGHT else RenderLevel.RICH).also { done += "play order" }
                3 -> {
                    // The run that comes next is overtaken by another gesture as it is about to write.
                    var writes = 0
                    driver.beforeTransaction = {
                        if (writes++ == 0) {
                            driver.beforeTransaction = null
                            database.outdateList(ME)
                        }
                    }
                    lists.compute(ME)
                    driver.beforeTransaction = null
                    done += "overtaken"
                }
                4 -> {
                    driver.beforeExecute = { if ("effective_list SET list_id" in it) error("full") }
                    runCatching { lists.compute(ME) }
                    driver.beforeExecute = null
                    done += "failed"
                }
            }
            assertTrue(lists.compute(ME))
            runCurrent()
            if (random.nextInt(4) == 0) lists.purgeReplaced()
            val last = "seed $seed, step $step: ${done.takeLast(6)}"
            listOf(null, PinPass(ME)).forEach { pass ->
                val expected = madeFromNothing(pass).told()
                val told = assertNotNull(seen[pass]).told()
                ListGrouping.entries.forEach { grouping ->
                    val (groups, itsChannels) = expected.getValue(grouping)
                    assertEquals(groups, told.getValue(grouping).first, "$last, $grouping, $pass")
                    assertEquals(itsChannels, told.getValue(grouping).second, "$last, $grouping, $pass")
                }
                assertEquals(expected, ListGrouping.entries.associateWith { assertNotNull(lists.read(ME, it, pass)) }.told(), "$last, as it is in the database")
                if (pass != null) {
                    assertEquals(expected.mapValues { (_, list) -> list.first.map { it.container to it.channels } }, madeOfTheState(isLight), "$last, from the state in memory")
                }
            }
        }
    }

    @Test
    fun aListMadeFromTheLastOneIsTheOneMadeFromNothing() = compared(seed = 1, inPlaceLimit = 1_000, gestures = 120)

    @Test
    fun soItIsAfterOtherGestures() = compared(seed = 2, inPlaceLimit = 1_000, gestures = 120)

    @Test
    fun soItIsAfterOthersStill() = compared(seed = 3, inPlaceLimit = 1_000, gestures = 120)

    /** Some written over the list in place, others beside it. */
    @Test
    fun soItIsWhereverEachIsWritten() = compared(seed = 4, inPlaceLimit = 12, gestures = 120)

    // --- what is spared

    private suspend fun TestScope.statementsOf(lists: EffectiveListStore, gesture: suspend () -> Unit): List<String> {
        gesture()
        driver.statements.clear()
        assertTrue(lists.compute(ME))
        runCurrent()
        return driver.statements.toList()
    }

    private fun List<String>.readChannels() = any { "variant_rank FROM channel" in it }

    /** Neither the channels delivered, nor the rows of the list, nor how they read: only what the gesture touches. */
    @Test
    fun aGestureReadsNoListWholeAndAChangeOfWhatIsDeliveredDoes() = testScope.runTest {
        val random = Random(5)
        val source = addSource()
        import(source, List(30) { random.row("k$it") })
        val lists = EffectiveListStore(database, vault, io)
        assertTrue(lists.compute(ME))
        backgroundScope.launch { lists.follow(ME).collect {} }
        runCurrent()
        val mine = editor.profile(ME)
        fun delivered(index: Int) = delivered.getValue(source)[index].let { Delivered(Channel(source, it.key), it.name) }

        val gestures: List<Pair<String, suspend () -> Unit>> = listOf(
            "a favourite" to { mine.addFavourite(delivered(0)) },
            "a hidden channel" to { mine.hide(delivered(1)) },
            "a channel shown again" to { mine.show(delivered(1).item) },
            "a hidden country" to { mine.hide(Country("FR")) },
        )
        gestures.forEach { (what, gesture) ->
            val statements = statementsOf(lists, gesture)
            assertFalse(statements.readChannels(), what)
            assertFalse(statements.any { it.startsWith("SELECT source_id, channel_key, provider_group") }, what)
            assertFalse(statements.any { "FROM effective_list" in it && "JOIN effective_channel" in it && " IN " !in it }, what)
        }
        assertFalse(statementsOf(lists) { editor.household.correctChannel(delivered(2), GroupCorrection.InCountry("BE")) }.readChannels(), "a correction")
        assertTrue(statementsOf(lists) { import(source, List(31) { random.row("k$it") }) }.readChannels(), "an import")
        assertTrue(statementsOf(lists) { classify(source, delivered.getValue(source)) }.readChannels(), "a classification")
        assertTrue(statementsOf(lists) { sources.delete(source) }.isNotEmpty())
        assertEquals(0, assertNotNull(lists.read(ME, ListGrouping.PROVIDER)).channels.size)
    }

    private companion object {
        const val ME = "me"
        const val OTHER = "other"
        val GROUPS = listOf("g1", "g2", "g3", "unknown", null)
        val COUNTRIES = listOf("FR", "BE", "DE", null)
        val THEMES = listOf("sport", "news", "other", null)
        val NAMES = listOf("Alpha", "alpha", "Beta", "Gamma", "Delta")
        val QUALITIES = listOf("", " HD", " FHD", " 4K", " SD")
    }
}
