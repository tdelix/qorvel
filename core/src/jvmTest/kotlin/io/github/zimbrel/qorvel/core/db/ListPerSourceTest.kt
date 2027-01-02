package io.github.zimbrel.qorvel.core.db

import io.github.zimbrel.qorvel.core.device.ShownSource
import io.github.zimbrel.qorvel.core.device.ShownSourceStore
import io.github.zimbrel.qorvel.core.export.ChannelListExport
import io.github.zimbrel.qorvel.core.model.ListGrouping
import io.github.zimbrel.qorvel.core.model.SourceAddress
import io.github.zimbrel.qorvel.core.model.SourceType
import io.github.zimbrel.qorvel.core.overlay.Country
import io.github.zimbrel.qorvel.core.overlay.Delivered
import io.github.zimbrel.qorvel.core.overlay.DetectedGroup
import io.github.zimbrel.qorvel.core.overlay.DeviceSettingHlcStore
import io.github.zimbrel.qorvel.core.overlay.EffectiveList
import io.github.zimbrel.qorvel.core.overlay.GroupCorrection
import io.github.zimbrel.qorvel.core.overlay.HybridLogicalClock
import io.github.zimbrel.qorvel.core.overlay.Hlc
import io.github.zimbrel.qorvel.core.overlay.InSource
import io.github.zimbrel.qorvel.core.overlay.NAME
import io.github.zimbrel.qorvel.core.overlay.OrderContainer
import io.github.zimbrel.qorvel.core.overlay.OverlayEditor
import io.github.zimbrel.qorvel.core.overlay.OverlayField
import io.github.zimbrel.qorvel.core.overlay.OverlayRecord
import io.github.zimbrel.qorvel.core.overlay.OverlayRows
import io.github.zimbrel.qorvel.core.overlay.OverlaySetEntry
import io.github.zimbrel.qorvel.core.overlay.OverlayValue
import io.github.zimbrel.qorvel.core.overlay.PersonalGroup
import io.github.zimbrel.qorvel.core.overlay.SourceField
import io.github.zimbrel.qorvel.core.overlay.issued
import io.github.zimbrel.qorvel.core.secret.AesGcmCipher
import io.github.zimbrel.qorvel.core.secret.CipherSecretVault
import io.github.zimbrel.qorvel.core.sources.ReadCategory
import io.github.zimbrel.qorvel.core.sources.ReadChannel
import io.github.zimbrel.qorvel.core.sources.StreamRef
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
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
import kotlin.test.assertNotNull
import kotlin.test.assertNotSame
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.seconds
import io.github.zimbrel.qorvel.core.overlay.Channel as ChannelItem

/** A list for each source of each profile, as they are once [io.github.zimbrel.qorvel.core.settings.IS_LIST_PER_SOURCE] is true. Fictive values only. */
@OptIn(ExperimentalCoroutinesApi::class)
class ListPerSourceTest {
    private val driver = RecordingDriver(inMemoryDriver())
    private val database = createDatabase(driver)
    private val testScope = TestScope()
    private val io = StandardTestDispatcher(testScope.testScheduler)
    private val clock = SettableClock()
    private val settings = DeviceSettingStore(database, clock)
    private val sources = SourceStore(database, clock)
    private val vault = CipherSecretVault.memoryOnly(AesGcmCipher.sessionKey(), io)
    private val channels = ChannelStore(database, vault, io)
    private val editor = OverlayEditor(database, vault, HybridLogicalClock("device", clock, FIXED_INSTANT - 1.days, DeviceSettingHlcStore(settings, io)), io)
    private val lists = EffectiveListStore(database, vault, io, isListPerSource = true)
    private val upkeep = EffectiveListUpkeep(database, lists, io)
    private val mine = editor.profile(ME)

    init {
        listOf(ME, OTHER).forEach { driver.execute(null, "INSERT INTO profile (id, name, created_at, updated_at) VALUES ('$it', '$it', 1, 1)", 0) }
    }

    @AfterTest
    fun closeDriver() = driver.close()

    private fun test(body: suspend TestScope.() -> Unit) = testScope.runTest { body() }

    private suspend fun addSource(vararg keys: String): String {
        clock.instant += 1.seconds
        return sources.add(SourceType.XTREAM, "Fictive", SourceAddress("example.invalid")).also { import(it, *keys) }
    }

    /** One channel by key, of France, or of Belgium for one that starts with "b". */
    private suspend fun import(source: String, vararg keys: String) {
        clock.instant += 1.seconds
        channels.replaceCache(source, listOf(ReadCategory("g", "Group", 0)), keys.map { ReadChannel(it, "Name $it", groupKey = "g", stream = StreamRef.ProviderId(it)) }, refreshedAt = clock.now())
        database.transaction {
            keys.forEach { database.channelQueries.updateClassification(if (it.startsWith("b")) "BE" else "FR", null, "sport", null, 0L, source, it) }
            // The classifier is not there to say it is done.
            database.classificationDueQueries.deleteBySource(source)
        }
    }

    private fun channel(source: String, key: String) = Delivered(ChannelItem(source, key), "Name $key")

    /** The lists made by [action], once it is done and they all hold: whose, and of which source. */
    private suspend fun madeBy(action: suspend () -> Unit): Set<ListKey> {
        fun requests() = listOf(ME, OTHER).flatMap { database.effectiveListQueries.selectLists(it).executeAsList() }.associate { ListKey(it.profile_id, it.source_id) to it.made_for }
        val before = requests()
        action()
        upkeep.computeDue()
        assertEquals(emptyList(), lists.outdated())
        return requests().filter { (key, madeFor) -> before[key] != madeFor }.keys
    }

    private suspend fun told(source: String, profile: String = ME, grouping: ListGrouping = ListGrouping.COUNTRY): List<String> = told(assertNotNull(lists.read(profile, grouping, sourceId = source)))

    private fun told(list: EffectiveList): List<String> = list.groups.map { group -> "${group.name ?: (group.container as? Country)?.code ?: group.container.encode()}=${group.channels.joinToString("") { it.key }}" }

    private fun hideIn(source: String, group: DetectedGroup, profile: String = ME) =
        OverlayRowsOf(OverlayRecord.Hidden(profile)).add(InSource(source, group).encode())

    /** Writes what no gesture writes yet: what is of one source alone. */
    private inner class OverlayRowsOf(private val record: OverlayRecord) {
        private val at = Hlc(clock.now().toEpochMilliseconds(), 0, "other")

        fun add(element: String) = database.transaction { OverlayRows(database).keepEntries(listOf(OverlaySetEntry(record.encode(), element, at, null)), isOwn = false) }

        fun write(field: String, text: String) = database.transaction { OverlayRows(database).keepFields(listOf(OverlayField(record.encode(), field, OverlayValue.Text(text), at)), isOwn = false) }
    }

    @Test
    fun eachSourceHasItsListInEachProfile() = test {
        val a = addSource("a1", "b1")
        val b = addSource("a2")

        assertEquals(setOf(ListKey(ME, a), ListKey(ME, b), ListKey(OTHER, a), ListKey(OTHER, b)), madeBy {})

        assertEquals(listOf("FR=a1", "BE=b1"), told(a))
        assertEquals(listOf("FR=a2"), told(b, OTHER))
        assertNull(lists.read(ME, ListGrouping.COUNTRY), "none of all of them together")
        assertFailsWith<IllegalArgumentException> { lists.compute(ME) }
        assertEquals(setOf("a1", "b1", "a2"), assertNotNull(lists.lines(ME)).keys.map { it.key }.toSet(), "whoever looks through all of them has every source")
    }

    @Test
    fun aGestureOnOneSourceMakesItsListAlone() = test {
        val a = addSource("a1", "a2", "b1")
        val b = addSource("a3", "b3")
        madeBy {}
        val ofA = setOf(ListKey(ME, a))

        assertEquals(ofA, madeBy { mine.hide(channel(a, "a1")).issued() }, "a channel hidden")
        assertEquals(ofA, madeBy { mine.addFavourite(channel(a, "a2")).issued() }, "a favourite")
        assertEquals(ofA, madeBy { hideIn(a, Country("BE")) }, "a country hidden in it alone")
        assertEquals(ofA, madeBy { OverlayRowsOf(OverlayRecord.Order(ME, OrderContainer.Groups)).write(InSource(a, Country("BE")).encode(), "1") }, "a country placed in it alone")
        assertEquals(setOf(ListKey(ME, a), ListKey(OTHER, a)), madeBy { editor.household.correctChannel(channel(a, "a2"), GroupCorrection.InCountry("DE")).issued() }, "a correction, in every profile")
        assertEquals(setOf(ListKey(ME, a), ListKey(ME, b)), madeBy { mine.hide(Country("FR")).issued() }, "a country hidden in every source")

        assertEquals(listOf("favorites=a2", "DE=a2"), told(a))
        assertEquals(listOf("BE=b3"), told(b))
    }

    /** One without a channel is in the list of every source. */
    @Test
    fun aGroupLeavesTheOtherListsWithItsFirstChannelAndComesBackWithItsLastOne() = test {
        val a = addSource("a1", "a2")
        val b = addSource("a3")
        madeBy {}
        val both = setOf(ListKey(ME, a), ListKey(ME, b))
        lateinit var group: PersonalGroup

        assertEquals(both, madeBy { group = mine.createGroup("Mine", "V").group })
        assertEquals("Mine=", told(b).first())
        assertEquals(both, madeBy { mine.addMembers(group, listOf(channel(a, "a1"))).issued() })
        assertEquals(listOf("Mine=a1", "FR=a1a2") to listOf("FR=a3"), told(a) to told(b))
        assertEquals(setOf(ListKey(ME, a)), madeBy { mine.addMembers(group, listOf(channel(a, "a2"))).issued() }, "the other list never had it")
        assertEquals(setOf(ListKey(ME, a)), madeBy { mine.removeMember(group, ChannelItem(a, "a2")).issued() })
        assertEquals(both, madeBy { mine.removeMember(group, ChannelItem(a, "a1")).issued() })
        assertEquals("Mine=" to "Mine=", told(a).first() to told(b).first())
    }

    @Test
    fun anImportMakesTheListsOfItsSourceAlone() = test {
        val a = addSource("a1")
        val b = addSource("a2")
        madeBy {}

        assertEquals(setOf(ListKey(ME, a), ListKey(OTHER, a)), madeBy { import(a, "a1", "a3") })

        assertEquals(listOf("FR=a1a3") to listOf("FR=a2"), told(a) to told(b))
    }

    /** Reading the channels of a source is what takes long. A screen always follows a list. */
    @Test
    fun whatEachOfTwoSourcesDeliversIsReadOnceForAllTheProfiles() = test {
        val a = addSource("a1")
        val b = addSource("a2")
        var read = 0
        driver.beforeRead = { if ("variant_rank" in it && "FROM channel" in it && "ORDER BY" in it) read++ }
        backgroundScope.launch { lists.follow(ME, sourceId = a).collect {} }
        runCurrent()

        madeBy {}
        assertEquals(2, read)
        madeBy { import(b, "a2", "a3") }
        assertEquals(3, read)
        assertEquals(listOf("FR=a1") to listOf("FR=a2a3"), told(a) to told(b, OTHER))
        madeBy { mine.hide(channel(a, "a1")).issued() }
        assertEquals(3, read, "that of the list followed stays")
        madeBy { import(b, "a2") }
        assertEquals(4, read)
        assertEquals(listOf("FR=a2"), told(b, OTHER), "never as it was")
    }

    /** The followed list and the source read last are what is in memory: of three sources, that in the middle is read again for the other profile. */
    @Test
    fun ofThreeSourcesOneAloneIsReadTwiceForTwoProfiles() = test {
        val a = addSource("a1")
        repeat(2) { addSource("a2") }
        var read = 0
        driver.beforeRead = { if ("variant_rank" in it && "FROM channel" in it && "ORDER BY" in it) read++ }
        backgroundScope.launch { lists.follow(ME, sourceId = a).collect {} }
        runCurrent()

        madeBy {}

        assertEquals(4, read)
    }

    /** Reads the lists whole, by the source of each. */
    private fun listsRead(): MutableList<Unit> = mutableListOf<Unit>().also { read -> driver.beforeRead = { if ("channel.has_catchup" in it && "effective_list.source_id = ?" in it) read += Unit } }

    @Test
    fun theListOfAnotherSourceIsReadAgainForItsOwnNamesAlone() = test {
        val a = addSource("a1", "a2")
        val b = addSource("a3")
        val c = addSource("a4")
        mine.playlists.create("Evening", listOf(channel(a, "a1"), channel(b, "a3")))
        madeBy {}
        val seen = mutableListOf<List<String?>>()
        backgroundScope.launch { lists.follow(ME, sourceId = a).collect { all -> seen += all!!.getValue(ListGrouping.COUNTRY).playlists.single().channels.map { it.name } } }
        runCurrent()
        val read = listsRead()

        madeBy { editor.household.correctChannel(channel(c, "a4"), GroupCorrection.Name("Four")).issued() }
        runCurrent()
        assertEquals(0, read.size, "nothing of the list followed changed")

        madeBy { editor.household.correctChannel(channel(b, "a3"), GroupCorrection.Name("Three")).issued() }
        runCurrent()
        assertEquals(1, read.size, "the other list alone")
        assertEquals(listOf<String?>("Name a1", "Three"), seen.last())
        madeBy { editor.household.correctChannel(channel(a, "a1"), GroupCorrection.Name("One")).issued() }
        runCurrent()
        assertEquals(listOf<String?>("One", "Three"), seen.last())
    }

    /** What the screens see of the lists of all the sources: the one shown, then the channels of each. */
    private fun SourceLists.told() = shown.sourceId to lists.mapValues { (_, list) -> list?.getValue(ListGrouping.COUNTRY)?.channels?.values?.map { it.name.removePrefix("Name ") }?.sorted()?.joinToString("") }

    @Test
    fun theListOfEverySourceStaysInHandAndAnotherOneIsShownWithoutReadingAny() = test {
        val a = addSource("a1")
        val b = addSource("a2")
        madeBy {}
        val store = ShownSourceStore(database, clock, io, isListPerSource = true)
        val seen = mutableListOf<SourceLists>()
        val read = listsRead()
        backgroundScope.launch { lists.followEach(ME, shown = store.follow(ME)).collect { seen += it } }
        runCurrent()
        assertEquals(a to mapOf(a to "a1", b to "a2"), seen.last().told())
        assertEquals(2, read.size)
        val former = seen.last().lists

        store.choose(ME, b)
        runCurrent()
        assertEquals(b to mapOf(a to "a1", b to "a2"), seen.last().told())
        assertEquals(2, read.size, "nothing is read again")
        assertEquals(former, seen.last().lists)
        assertTrue(lists.isAwaited(ListKey(ME, b)), "its gestures are those waited for")

        assertEquals(setOf("a1", "a2"), assertNotNull(lists.lines(ME)).keys.map { it.key }.toSet())
        assertEquals(2, read.size, "nor for whoever looks through all of them")
    }

    /** What is shown is read first, be it another one meanwhile; the others are told of as still to come until they are asked for. */
    @Test
    fun theOtherListsWaitUntilTheyAreAskedFor() = test {
        val a = addSource("a1")
        val b = addSource("a2")
        val c = addSource("a3")
        madeBy {}
        val asked = MutableStateFlow(false)
        val shown = MutableStateFlow(ShownSource(a, listOf(a, b, c)))
        val seen = mutableListOf<SourceLists>()
        val read = listsRead()
        backgroundScope.launch { lists.followEach(ME, shown = shown, areOthersAsked = asked).collect { seen += it } }
        runCurrent()
        assertEquals(a to mapOf<String, String?>(a to "a1"), seen.last().told())
        assertEquals(setOf(b, c), seen.last().awaited)
        shown.value = ShownSource(b, listOf(a, b, c))
        runCurrent()
        assertEquals(b to mapOf<String, String?>(a to "a1", b to "a2"), seen.last().told())
        assertEquals(2, read.size)
        asked.value = true
        runCurrent()
        assertEquals(b to mapOf<String, String?>(a to "a1", b to "a2", c to "a3"), seen.last().told())
        assertEquals(emptySet(), seen.last().awaited)
    }

    /** Nothing shows that they would hold back: what is in them is found at once. */
    @Test
    fun theOtherListsAreReadAtOnceWhereThereIsNoneToShow() = test {
        val a = addSource("a1")
        val b = addSource("a2")
        madeBy {}
        driver.execute(null, "DELETE FROM effective_list WHERE source_id = '$a'", 0)
        val seen = mutableListOf<SourceLists>()
        backgroundScope.launch { lists.followEach(ME, shown = flowOf(ShownSource(a, listOf(a, b))), areOthersAsked = flowOf(false)).collect { seen += it } }
        runCurrent()
        assertEquals(a to mapOf(a to null, b to "a2"), seen.last().told())
    }

    @Test
    fun aGestureReadsTheListOfItsSourceAlone() = test {
        val a = addSource("a1", "a2")
        val b = addSource("a3", "a4")
        madeBy {}
        val seen = mutableListOf<SourceLists>()
        backgroundScope.launch { lists.followEach(ME, shown = flowOf(ShownSource(a, listOf(a, b)))).collect { seen += it } }
        runCurrent()
        val (ofA, ofB) = seen.last().lists.let { it[a] to it[b] }

        madeBy { mine.hide(channel(a, "a1")).issued() }
        runCurrent()
        assertEquals(a to mapOf(a to "a2", b to "a3a4"), seen.last().told())
        assertSame(ofB, seen.last().lists[b])
        madeBy { mine.hide(channel(b, "a3")).issued() }
        runCurrent()
        assertEquals(a to mapOf(a to "a2", b to "a4"), seen.last().told())
        assertNotSame(ofA, seen.last().lists[a])
    }

    /** One that is added comes among them, one that is no choice any more leaves at once, be it told of again meanwhile. */
    @Test
    fun theSourcesFollowedAreTheChoicesOfTheProfile() = test {
        val a = addSource("a1")
        val b = addSource("a2")
        madeBy {}
        val shown = MutableStateFlow(ShownSource(a, listOf(a)))
        val seen = mutableListOf<SourceLists>()
        val following = backgroundScope.launch { lists.followEach(ME, shown = shown).collect { seen += it } }
        runCurrent()
        assertEquals(a to mapOf<String, String?>(a to "a1"), seen.last().told())
        val read = listsRead()
        shown.value = ShownSource(a, listOf(a, b))
        runCurrent()
        assertEquals(a to mapOf<String, String?>(a to "a1", b to "a2"), seen.last().told())
        assertEquals(1, read.size, "the one that was there is not read again")

        val before = seen.size
        shown.value = ShownSource(b, listOf(b))
        mine.hide(channel(a, "a1")).issued()
        runCurrent()
        assertTrue(seen.drop(before).all { it.told().second.keys == setOf(b) }, "$seen")
        shown.value = ShownSource(null, emptyList())
        runCurrent()
        assertEquals(null to emptyMap(), seen.last().told())

        following.cancel()
        runCurrent()
        assertEquals(0, lists.linesKeptBeside)
    }

    /** A list that is to be made for the first time is told as such, and the others do not wait for it. */
    @Test
    fun aListThatIsNotMadeYetIsToldAsSuch() = test {
        val a = addSource("a1")
        madeBy {}
        val b = addSource("a2")
        val seen = mutableListOf<SourceLists>()
        backgroundScope.launch { lists.followEach(ME, shown = flowOf(ShownSource(a, listOf(a, b)))).collect { seen += it } }
        runCurrent()
        assertEquals(a to mapOf(a to "a1", b to null), seen.last().told())
        fun whole() = assertNotNull(seen.last().whole(ListGrouping.COUNTRY)).let { its -> Triple(its.channels.keys.map { it.key }, its.groups.flatMap { it.channels }.map { it.key }, its.isCurrent) }
        assertEquals(setOf(a, b), seen.last().awaited, "the first one is to be made again as well, for what came in")
        assertEquals(Triple(listOf("a1"), listOf("a1"), false), whole(), "what is there is told, as not being all")
        madeBy {}
        runCurrent()
        assertEquals(a to mapOf<String, String?>(a to "a1", b to "a2"), seen.last().told())
        assertEquals(emptySet(), seen.last().awaited)
        assertEquals(Triple(listOf("a1", "a2"), listOf("a1", "a2"), true), whole())
        val (ofA, all) = seen.last().let { it.lists.getValue(a)!!.getValue(ListGrouping.COUNTRY).channels to it.whole(ListGrouping.COUNTRY)!!.channels }
        assertEquals(listOf(1, 2), listOf(ofA.size, all.size))
        assertSame(ofA.getValue(ChannelItem(a, "a1")), all[ChannelItem(a, "a1")])
        assertEquals(listOf(true, true, false, false), listOf(ChannelItem(a, "a1") in all, ChannelItem(b, "a2") in all, ChannelItem(a, "a2") in all, ChannelItem("none", "a1") in all))

        mine.hide(channel(b, "a2")).issued()
        // By who opens then: the list that is there may show what was just hidden.
        val opening = lists.followEach(ME, shown = flowOf(ShownSource(a, listOf(a, b)))).first { its -> its.lists.values.all { it != null } && its.lists.size == 2 }
        assertEquals(setOf(b), opening.awaited)
    }

    /** What may play in place of a channel is not told for all there is while the list of another one that someone said is the same is still to come. */
    @Test
    fun whatMayTakeOverIsToldAsAwaitedUntilTheListOfItsSourceIsThere() = test {
        val a = addSource("a1", "a2")
        madeBy {}
        val b = addSource("a3")
        mine.variants.accept(listOf(channel(a, "a1"), channel(b, "a3"))).issued()
        val found = mutableListOf<FoundStandIns>()
        backgroundScope.launch { VariantStore(database, lists, io).followStandIns(ME).collect { found += it } }
        runCurrent()
        assertEquals(setOf(ChannelItem(a, "a1"), ChannelItem(b, "a3")), found.last().awaited)
        madeBy {}
        runCurrent()
        assertEquals(FoundStandIns(mapOf(ChannelItem(a, "a1") to listOf(ChannelItem(b, "a3")), ChannelItem(b, "a3") to listOf(ChannelItem(a, "a1")))), found.last())
    }

    /** They are looked through at each gesture, whichever list it is made in. */
    @Test
    fun theLinesOfTheOtherSourcesAreReadOnceAsLongAsAScreenFollowsAList() = test {
        val a = addSource("a1", "a2")
        val b = addSource("a3", "a4")
        madeBy {}
        val following = backgroundScope.launch { lists.follow(ME, sourceId = a).collect {} }
        runCurrent()
        suspend fun lines() = assertNotNull(lists.lines(ME)).map { (channel, its) -> channel.key to its.name }.toMap()
        val read = listsRead()

        assertEquals(setOf("a1", "a2", "a3", "a4"), lines().keys)
        assertEquals(1, read.size, "that of the other source")
        madeBy { mine.hide(channel(a, "a1")).issued() }
        runCurrent()
        assertEquals(setOf("a2", "a3", "a4"), lines().keys)
        assertEquals(1, read.size)

        madeBy { mine.hide(channel(b, "a3")).issued() }
        runCurrent()
        assertEquals(setOf("a2", "a4"), lines().keys)
        editor.household.correctChannel(channel(b, "a4"), GroupCorrection.Name("Four")).issued()
        runCurrent()
        assertEquals(mapOf("a2" to "Name a2", "a4" to "Four"), lines())
        madeBy { import(b, "a4", "a5") }
        runCurrent()
        assertEquals(setOf("a2", "a4", "a5"), lines().keys)

        assertEquals(2, lists.linesKeptBeside)
        following.cancel()
        runCurrent()
        assertEquals(0, lists.linesKeptBeside, "nothing stays in memory once no screen follows a list")
    }

    /** Each may be long. */
    @Test
    fun theLinesOfAListAreLetGoBeforeItIsReadAgain() = test {
        val a = addSource("a1")
        val b = addSource("a2", "a3")
        madeBy {}
        backgroundScope.launch { lists.follow(ME, sourceId = a).collect {} }
        runCurrent()
        lists.lines(ME)
        assertEquals(2, lists.linesKeptBeside)
        madeBy { mine.hide(channel(b, "a2")).issued() }
        runCurrent()
        val keptMeanwhile = mutableListOf<Int>()
        driver.beforeRead = { if ("channel.has_catchup" in it && "effective_list.source_id = ?" in it) keptMeanwhile += lists.linesKeptBeside }

        lists.lines(ME)

        assertEquals(listOf(0), keptMeanwhile)
        assertEquals(1, lists.linesKeptBeside)

        mine.hide(channel(b, "a3")).issued()
        lists.lines(ME)
        assertEquals(listOf(0, 0), keptMeanwhile, "nor while it is to be made again")
        assertEquals(0, lists.linesKeptBeside)
    }

    @Test
    fun theLinesOfTheOtherSourcesAreNotKeptBeyondALimit() = test {
        val a = addSource("a1")
        addSource("a2", "a3")
        addSource("a4")
        madeBy {}
        val store = EffectiveListStore(database, vault, io, isListPerSource = true, linesBeside = 2)
        backgroundScope.launch { store.follow(ME, sourceId = a).collect {} }
        runCurrent()
        val read = listsRead()

        repeat(3) { assertEquals(setOf("a1", "a2", "a3", "a4"), assertNotNull(store.lines(ME)).keys.map { it.key }.toSet()) }

        assertEquals(4, read.size, "one of the two others is kept")
    }

    @Test
    fun theListThatIsFollowedDoesNotWaitForAllTheOthersWhenItChangesMeanwhile() = test {
        val (a, _) = addSource("a1") to addSource("a2")
        backgroundScope.launch { lists.follow(ME, sourceId = a).collect {} }
        runCurrent()
        val awaited = ListKey(ME, a)
        val wasDue = mutableListOf<Boolean>()
        var changes = 1
        driver.beforeExecute = {
            if (it.startsWith("UPDATE effective_list SET list_id")) {
                wasDue += awaited in lists.outdated()
                if (awaited !in lists.outdated() && changes-- > 0) database.outdateList(ME, a)
            }
        }

        upkeep.computeDue()

        assertEquals(listOf(true, false, true, false, false), wasDue, "again right after the list during which it changed")
        assertEquals(emptyList(), lists.outdated())
    }

    @Test
    fun theListThatIsFollowedIsMadeAgainAtOnceWhenItChangesAsItIsMade() = test {
        val (a, _) = addSource("a1") to addSource("a2")
        backgroundScope.launch { lists.follow(ME, sourceId = a).collect {} }
        runCurrent()
        val awaited = ListKey(ME, a)
        val wasDue = mutableListOf<Boolean>()
        var changes = 1
        driver.beforeExecute = {
            if (it.startsWith("INSERT INTO effective_group") && awaited in lists.outdated() && changes-- > 0) database.outdateList(ME, a)
            if (it.startsWith("UPDATE effective_list SET list_id")) wasDue += awaited in lists.outdated()
        }

        upkeep.computeDue()

        assertEquals(listOf(true, false, false, false), wasDue, "before any other")
        assertEquals(emptyList(), lists.outdated())
    }

    @Test
    fun aListThatChangesEachTimeItIsMadeLeavesTheOthersTheirs() = test {
        val (a, _) = addSource("a1") to addSource("a2")
        backgroundScope.launch { lists.follow(ME, sourceId = a).collect {} }
        runCurrent()
        driver.beforeExecute = { if (it.startsWith("INSERT INTO effective_group")) database.outdateList(ME, a) }

        upkeep.computeDue()

        assertEquals(listOf(ListKey(ME, a)), lists.outdated())
    }

    @Test
    fun aListThatChangesWithoutEndLeavesTheOthersTheirs() = test {
        val (a, _) = addSource("a1") to addSource("a2")
        backgroundScope.launch { lists.follow(ME, sourceId = a).collect {} }
        runCurrent()
        val awaited = ListKey(ME, a)
        driver.beforeExecute = { if (it.startsWith("UPDATE effective_list SET list_id") && awaited !in lists.outdated()) database.outdateList(ME, a) }

        upkeep.computeDue()

        assertEquals(listOf(awaited), lists.outdated())
    }

    @Test
    fun whatWasReadLastIsLetGoWhenTheMakingIsStopped() = test {
        val a = addSource("a1")
        addSource("a2")
        backgroundScope.launch { lists.follow(ME, sourceId = a).collect {} }
        runCurrent()
        var made = 0
        lateinit var making: Job
        // In the middle of the third one: the second source was read.
        driver.beforeExecute = { if (it.startsWith("UPDATE effective_list SET list_id") && ++made == 3) making.cancel() }
        making = launch { upkeep.computeDue() }
        making.join()

        assertTrue(making.isCancelled)
        assertFalse(lists.keepsLastRead)
    }

    /** The system asks for room. */
    @Test
    fun whatIsKeptBesideTheFollowedListIsGivenBackAndReadAgain() = test {
        val a = addSource("a1")
        addSource("a2")
        backgroundScope.launch { lists.follow(ME, sourceId = a).collect {} }
        runCurrent()
        while (true) lists.outdated().firstOrNull()?.let { assertTrue(lists.compute(it.profileId, it.sourceId)) } ?: break
        runCurrent()
        lists.lines(ME)
        assertEquals(true to 1, lists.keepsLastRead to lists.linesKeptBeside)

        lists.giveMemoryBack()

        assertEquals(false to 0, lists.keepsLastRead to lists.linesKeptBeside)
        assertEquals(setOf("a1", "a2"), assertNotNull(lists.lines(ME)).keys.map { it.key }.toSet())
    }

    @Test
    fun theListsOfADeletedSourceGoWithIt() = test {
        val a = addSource("a1")
        val b = addSource("a2")
        madeBy {}

        madeBy { sources.delete(b) }

        assertEquals(listOf(ME to a, OTHER to a), listOf(ME, OTHER).flatMap { database.effectiveListQueries.selectLists(it).executeAsList() }.map { it.profile_id to it.source_id })
        assertEquals(2, database.effectiveListQueries.selectListIds().executeAsList().size, "their rows too")
        assertEquals(listOf("FR=a1"), told(a))
        assertNull(lists.read(ME, ListGrouping.COUNTRY, sourceId = b))
    }

    /** What is said of the only source and of all of them is one thing: the later of the two holds. */
    @Test
    fun aSourceThatIsNoLongerAloneReadsWhatIsSaidOfItOtherwise() = test {
        val a = addSource("a1", "b1")
        OverlayRowsOf(OverlayRecord.Order(ME, OrderContainer.Groups)).write(InSource(a, Country("BE")).encode(), "1")
        clock.instant += 1.seconds
        OverlayRowsOf(OverlayRecord.Order(ME, OrderContainer.Groups)).write(Country("BE").encode(), "zz")
        madeBy {}
        assertEquals(listOf("FR=a1", "BE=b1"), told(a))

        lateinit var b: String
        madeBy { b = addSource("a2") }
        assertEquals(listOf("BE=b1", "FR=a1"), told(a))

        madeBy { sources.delete(b) }
        assertEquals(listOf("FR=a1", "BE=b1"), told(a))
    }

    @Test
    fun theListThatIsFollowedIsMadeFirstThenThoseOfItsProfile() = test {
        val a = addSource("a1")
        val b = addSource("a2")
        val following = backgroundScope.launch { lists.follow(OTHER, sourceId = b).collect {} }
        runCurrent()

        assertEquals(listOf(ListKey(OTHER, b), ListKey(OTHER, a), ListKey(ME, b), ListKey(ME, a)), lists.outdated())
        following.cancel()
    }

    @Test
    fun aListIsFollowedAlone() = test {
        val a = addSource("a1", "b1")
        val b = addSource("a2")
        madeBy {}
        val seen = mutableListOf<List<String>>()
        backgroundScope.launch { lists.follow(ME, sourceId = a).collect { all -> seen += told(all!!.getValue(ListGrouping.COUNTRY)) } }
        runCurrent()

        madeBy { mine.hide(channel(b, "a2")).issued() }
        runCurrent()
        assertEquals(1, seen.size, "nothing of it changed")

        madeBy { mine.hide(channel(a, "a1")).issued() }
        runCurrent()
        assertEquals(listOf(listOf("FR=a1", "BE=b1"), listOf("BE=b1")), seen)

        // Every list is asked for again at once: what changed in one of them is not taken for what changed in the other.
        madeBy { mine.hide(Country("BE")).issued() }
        runCurrent()
        assertEquals(emptyList(), seen.last())
        madeBy { mine.show(listOf(Country("BE"), ChannelItem(a, "a1"), ChannelItem(b, "a2")))?.issued() }
        runCurrent()
        assertEquals(listOf("FR=a1", "BE=b1"), seen.last())
    }

    /** A profile makes them of the channels of any source, whichever list is on the screen. */
    @Test
    fun theListsAProfileMadeShowTheChannelsOfEverySource() = test {
        val a = addSource("a1")
        val b = addSource("a2", "a3")
        mine.playlists.create("Evening", listOf(channel(b, "a2"), channel(a, "a1"), channel(b, "a3")))
        madeBy {}
        val seen = mutableListOf<List<Pair<String?, Boolean>>>()
        backgroundScope.launch { lists.follow(ME, sourceId = a).collect { all -> seen += all!!.getValue(ListGrouping.COUNTRY).playlists.single().channels.map { it.name to it.isMissing } } }
        runCurrent()
        assertEquals<Any>(listOf(listOf("Name a2" to false, "Name a1" to false, "Name a3" to false)), seen)

        madeBy { mine.hide(channel(b, "a2")).issued() }
        runCurrent()
        assertEquals(listOf("Name a1" to false, "Name a3" to false), seen.last(), "hidden in the list of its source")

        madeBy { import(b, "a2") }
        runCurrent()
        assertEquals(listOf("Name a1" to false, "Name a3" to true), seen.last(), "gone from its source")
    }

    /** What was made for all of the sources together serves no more once there is a list for one. */
    @Test
    fun theListOfAllTheSourcesGoesOnceThereIsOneForEach() = test {
        val a = addSource("a1")
        val b = addSource("a2")
        val together = EffectiveListStore(database, vault, io, isListPerSource = false)
        listOf(ME, OTHER).forEach { assertTrue(together.compute(it)) }
        assertEquals(setOf("a1", "a2"), assertNotNull(lists.lines(ME)).keys.map { it.key }.toSet())

        madeBy {}

        assertNull(together.read(ME, ListGrouping.COUNTRY))
        assertEquals(listOf(a, b), database.effectiveListQueries.selectLists(ME).executeAsList().map { it.source_id }.sortedBy { listOf(a, b).indexOf(it) })
        assertEquals(4, database.effectiveListQueries.selectListIds().executeAsList().size)
        assertEquals(listOf("a1", "a2"), listOf(a, b).flatMap { database.effectiveListQueries.selectListed(ME, it).executeAsList() }.map { it.channel_key }, "once each")
        // And the other way round.
        assertTrue(together.compute(ME))
        assertEquals(listOf(ALL_SOURCES), database.effectiveListQueries.selectLists(ME).executeAsList().map { it.source_id })
    }

    /** Whatever the gesture, a list changed where it is reads as the one made anew. */
    @Test
    fun aListChangedWhereItIsReadsAsOneMadeAnew() = test {
        val a = addSource("a1", "a2", "b1", "b2")
        val b = addSource("a3", "b3")
        madeBy {}
        suspend fun all() = listOf(a, b).flatMap { source -> ListGrouping.entries.map { told(source, grouping = it) } }
        val group = mine.createGroup("Mine", "V", listOf(channel(a, "a1"), channel(b, "a3"))).group
        val gestures: List<Pair<String, suspend () -> Unit>> = listOf(
            "a group" to {},
            "its name in one source" to { OverlayRowsOf(OverlayRecord.PersonalGroupMeta(ME, group)).write(SourceField(NAME, a).encode(), "Mine in A") },
            "a favourite" to { mine.addFavourite(channel(b, "b3")).issued() },
            "a country hidden in one source" to { hideIn(b, Country("BE")) },
            "a channel hidden" to { mine.hide(channel(a, "a1")).issued() },
            "a country placed" to { mine.place(OrderContainer.Groups, Country("BE"), "1").issued() },
        )
        gestures.forEach { (what, gesture) ->
            clock.instant += 1.seconds
            madeBy(gesture)
            val changed = all()
            database.outdateLists()
            val anew = EffectiveListStore(database, vault, io, isListPerSource = true, inPlaceLimit = -1)
            listOf(a, b).forEach { assertTrue(anew.compute(ME, it)) }
            assertEquals(all(), changed, what)
        }
        assertEquals(listOf("Mine in A=", "BE=b1b2", "FR=a2"), told(a))
        assertEquals(listOf("favorites=b3", "Mine=a3", "FR=a3"), told(b))
    }

    @Test
    fun theExportTellsWhatTheListOfEachSourceHides() = test {
        val a = addSource("a1", "b1")
        val b = addSource("a2")
        hideIn(a, Country("BE"))
        madeBy {}

        val out = StringBuilder().also { ChannelListExport(database, io).write(ME, null, it) }.lines().filter { it.isNotEmpty() }

        val hidden = out.first().split(';', ',').indexOf("hidden")
        assertEquals(listOf("no", "yes", "no"), out.drop(1).map { it.split(';', ',')[hidden] })
        assertEquals(listOf("FR=a1") to listOf("FR=a2"), told(a) to told(b))
    }

    private companion object {
        const val ME = "me"
        const val OTHER = "other"
    }
}
