package io.github.zimbrel.qorvel.core.db

import io.github.zimbrel.qorvel.core.classify.ClassifyDictionaries
import io.github.zimbrel.qorvel.core.epg.VariantNames
import io.github.zimbrel.qorvel.core.epg.VariantProposal
import io.github.zimbrel.qorvel.core.model.ListGrouping
import io.github.zimbrel.qorvel.core.model.SourceAddress
import io.github.zimbrel.qorvel.core.model.SourceType
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.ChannelVariant
import io.github.zimbrel.qorvel.core.overlay.CountryTheme
import io.github.zimbrel.qorvel.core.overlay.Delivered
import io.github.zimbrel.qorvel.core.overlay.DeviceSettingHlcStore
import io.github.zimbrel.qorvel.core.overlay.EffectiveChannel
import io.github.zimbrel.qorvel.core.overlay.GroupCorrection
import io.github.zimbrel.qorvel.core.overlay.HybridLogicalClock
import io.github.zimbrel.qorvel.core.overlay.OverlayEditor
import io.github.zimbrel.qorvel.core.overlay.Variant
import io.github.zimbrel.qorvel.core.overlay.issued
import io.github.zimbrel.qorvel.core.profile.PinPass
import io.github.zimbrel.qorvel.core.secret.AesGcmCipher
import io.github.zimbrel.qorvel.core.secret.CipherSecretVault
import io.github.zimbrel.qorvel.core.sources.ReadCategory
import io.github.zimbrel.qorvel.core.sources.ReadChannel
import io.github.zimbrel.qorvel.core.sources.StreamRef
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.seconds

/** What is proposed from the lists of the profiles, and what may play in place of a line, over a real database. Fictive values only. */
class VariantStoreTest {

    private val driver = RecordingDriver(inMemoryDriver())
    private val database = createDatabase(driver)
    private val testScope = TestScope()
    private val io = StandardTestDispatcher(testScope.testScheduler)
    private val clock = SettableClock()
    private val sources = SourceStore(database, clock)
    private val vault = CipherSecretVault.memoryOnly(AesGcmCipher.sessionKey(), io)
    private val channels = ChannelStore(database, vault, io)
    private val editor = OverlayEditor(
        database, vault, HybridLogicalClock("device", clock, FIXED_INSTANT - 1.days, DeviceSettingHlcStore(DeviceSettingStore(database, clock), io)), io,
    )
    private val lists = EffectiveListStore(database, vault, io)
    private val variants = VariantStore(database, lists, io)
    private val mine = editor.profile(ME)
    private val names = VariantNames(ClassifyDictionaries.bundled)

    init {
        listOf(ME, OTHER).forEach { driver.execute(null, "INSERT INTO profile (id, name, created_at, updated_at) VALUES ('$it', '$it', 1, 1)", 0) }
        database.profileQueries.insertChild(CHILD, CHILD, ByteArray(32), ByteArray(16), 1L, 1L)
    }

    @AfterTest
    fun closeDriver() = driver.close()

    private fun test(body: suspend TestScope.() -> Unit) = testScope.runTest { body() }

    private suspend fun addSource(vararg rows: String): String {
        clock.instant += 1.seconds
        return sources.add(SourceType.XTREAM, "Fictive", SourceAddress("example.invalid")).also { deliver(it, *rows) }
    }

    /** One channel: "key|name|country|tvg-id", "-" for none; one whose key starts with `x` is an adult one. */
    private suspend fun deliver(id: String, vararg rows: String) {
        val read = rows.map { row -> (row.split('|') + "-").map { part -> part.takeIf { it != "-" } } }
        channels.replaceCache(
            id, listOf(ReadCategory("g", "Group", 0)),
            read.map { (key, name, _, tvgId) -> ReadChannel(key!!, name!!, groupKey = "g", tvgId = tvgId, stream = StreamRef.ProviderId(key)) },
            refreshedAt = clock.now(),
        )
        database.transaction {
            read.forEach { (key, name, country) ->
                database.channelQueries.updateClassification(country, null, null, null, if (key!!.startsWith("x")) 1L else 0L, id, key)
                val found = names.of(name!!, country)
                database.channelQueries.updateNameFacts(found.key, found.rank.toLong(), found.quality, null, id, key)
            }
        }
    }

    private suspend fun shown(profile: String = ME, pass: PinPass? = null): Map<Channel, EffectiveChannel> {
        assertTrue(lists.compute(profile))
        return assertNotNull(lists.read(profile, ListGrouping.PROVIDER, pass)).channels
    }

    private suspend fun proposed(profile: String = ME, pass: PinPass? = null): List<String> {
        shown(profile, pass)
        return variants.proposals(profile, pass).map { it.told() }
    }

    private fun VariantProposal.told() = channels.joinToString(" ") { it.key }

    private fun TestScope.pass(time: Duration) {
        advanceTimeBy(time)
        runCurrent()
    }

    private suspend fun accept(vararg channels: Channel) = mine.variants.accept(channels.map { Delivered(it, it.key) }).issued()

    private suspend fun standIns(line: Channel, profile: String = ME, pass: PinPass? = null) = StandIns(variants.follow().first(), shown(profile, pass)).of(line).map { it.key }

    @Test
    fun theLinesOfTwoSourcesAreProposedByTheirBestQuality() = test {
        addSource("a1|Alpha HD|FR", "a2|Alpha FHD|FR", "b1|Beta|FR")
        addSource("a3|Alpha SD|FR", "a4|Alpha|FR", "c1|Gamma|FR")
        assertEquals(listOf("a2 a4"), proposed())

        mine.setVariantsGrouped(false).issued()
        assertEquals(listOf("a2 a4"), proposed(), "however the profile shows them")
    }

    @Test
    fun nothingIsProposedForASingleSourceNorMadeByItself() = test {
        addSource("a1|Alpha HD|FR", "a2|Alpha FHD|FR")
        assertEquals(emptyList(), proposed())
        val second = addSource("a3|Alpha|FR")
        assertEquals(listOf("a2 a3"), proposed())
        assertEquals(emptyList(), variants.follow().first())
        assertEquals(emptyList(), standIns(Channel(second, "a3")))
    }

    @Test
    fun whatTheProfileDoesNotSeeIsNotProposed() = test {
        val first = addSource("a1|Alpha|FR", "b1|Beta|FR", "x1|Xeta|FR")
        addSource("a2|Alpha|FR", "b2|Beta|FR", "x2|Xeta|FR")
        assertEquals(listOf("a1 a2", "b1 b2"), proposed())
        assertEquals(listOf("a1 a2", "b1 b2", "x1 x2"), proposed(pass = PinPass(ME)))
        assertEquals(listOf("a1 a2", "b1 b2"), proposed(CHILD, PinPass(CHILD)))

        mine.hide(Delivered(Channel(first, "a1"), "Alpha")).issued()
        assertEquals(listOf("b1 b2"), proposed())
        assertEquals(listOf("a1 a2", "b1 b2"), proposed(OTHER))
        mine.setAlone(Delivered(Channel(first, "b1"), "Beta"), isAlone = true).issued()
        assertEquals(emptyList(), proposed(), "taken apart by hand")
    }

    /** Of each quality too, and nothing of what the profile does not see. */
    @Test
    fun whatMayTakeOverIsFollowedAsEachProfileIsShownIt() = test {
        val first = addSource("a1|Alpha|FR", "x1|Xeta|FR")
        val second = addSource("a2|Alpha FHD|FR", "a3|Alpha HD|FR", "x2|Xeta|FR")
        listOf(ME, CHILD).forEach { shown(it) }
        val told = mutableMapOf<String, Map<String, List<String>>>()
        mapOf("me" to variants.followStandIns(ME), "opened" to variants.followStandIns(ME, PinPass(ME)), "child" to variants.followStandIns(CHILD, PinPass(CHILD))).forEach { (who, its) ->
            backgroundScope.launch { its.collect { all -> told[who] = all.byChannel.entries.associate { (channel, others) -> channel.key to others.map { it.key } } } }
        }
        pass(1.seconds)
        assertEquals(setOf(emptyMap()), told.values.toSet())
        accept(Channel(first, "a1"), Channel(second, "a2"))
        accept(Channel(first, "x1"), Channel(second, "x2"))
        pass(1.seconds)
        val ordinary = mapOf("a1" to listOf("a2", "a3"), "a2" to listOf("a1"), "a3" to listOf("a1"))
        assertEquals(ordinary, told["me"])
        assertEquals(ordinary, told["child"])
        assertEquals(ordinary + mapOf("x1" to listOf("x2"), "x2" to listOf("x1")), told["opened"])

        mine.hide(Delivered(Channel(second, "a2"), "Alpha")).issued()
        shown()
        pass(1.seconds)
        assertEquals(emptyMap(), told["me"].orEmpty().filterKeys { it == "a1" })
        assertEquals(ordinary, told["child"], "it hid nothing")
    }

    @Test
    fun whatIsProposedIsFollowed() = test {
        val first = addSource("a1|Alpha|FR", "b1|Beta|FR")
        val second = addSource("a2|Alpha|FR", "b2|Beta|FR")
        shown()
        val told = mutableListOf<List<String>>()
        backgroundScope.launch { variants.followProposals(ME).collect { its -> told += its.map { it.told() } } }
        pass(1.seconds)
        accept(Channel(first, "a1"), Channel(second, "a2"))
        runCurrent()
        assertEquals(listOf(listOf("a1 a2", "b1 b2"), listOf("b1 b2")), told, "at once, before anything is looked for again")
        mine.variants.refuse(listOf(Channel(first, "b1"), Channel(second, "b2"))).issued()
        runCurrent()
        assertEquals(emptyList(), told.last())
        assertEquals(3, told.size)
    }

    /** It goes through the whole list: once for what changes in a row, and not at all for a screen opened again on the same. */
    @Test
    fun theWholeListIsLookedThroughOnlyOnceItIsStill() = test {
        addSource(*Array(6) { "a$it|Alpha $it|FR" })
        val second = addSource(*Array(6) { "b$it|Alpha $it|FR" })
        shown()
        // Each search reads the two sources.
        fun searches() = driver.statements.count { it.startsWith(SOURCE_READ) } / 2
        driver.statements.clear()
        val menu = backgroundScope.launch { variants.followProposals(ME).collect {} }
        pass(1.seconds)
        assertEquals(1, searches())
        repeat(5) {
            mine.hide(Delivered(Channel(second, "b$it"), "Alpha $it")).issued()
            val before = driver.statements.size
            shown()
            // What makes the list anew reads them for itself.
            driver.statements.subList(before, driver.statements.size).clear()
            pass(300.milliseconds)
        }
        assertEquals(1, searches())
        pass(5.seconds)
        assertEquals(2, searches())
        menu.cancel()
        runCurrent()

        var told: List<VariantProposal>? = null
        backgroundScope.launch { variants.followProposals(ME).collect { told = it } }
        pass(5.seconds)
        assertEquals(1, told?.size)
        assertEquals(2, searches())
    }

    /** What is proposed is read in the list in place: another one may have more to say. */
    @Test
    fun whatANewListShowsIsProposed() = test {
        addSource("a1|Alpha|FR")
        val second = addSource("b2|Beta|FR")
        shown()
        var told: List<String>? = null
        backgroundScope.launch { variants.followProposals(ME).collect { its -> told = its.map { it.told() } } }
        pass(1.seconds)
        assertEquals(emptyList(), told)
        deliver(second, "a2|Alpha|FR", "b2|Beta|FR")
        pass(5.seconds)
        assertEquals(emptyList(), told)
        shown()
        pass(5.seconds)
        assertEquals(listOf("a1 a2"), told)
    }

    /** The lists are followed by a screen, as [ME] unless told otherwise, until what it gives is cancelled. */
    private suspend fun TestScope.screen(profile: String = ME, pass: PinPass? = null): Job {
        assertTrue(lists.compute(profile))
        return backgroundScope.launch { lists.follow(profile, pass).collect {} }.also { runCurrent() }
    }

    /** What is proposed, which is what a device that holds no list would, and whether the list was read for it. */
    private suspend fun looked(profile: String = ME, pass: PinPass? = null): Pair<List<String>, Boolean> {
        driver.statements.clear()
        val told = variants.proposals(profile, pass).map { it.told() }
        val isRead = driver.statements.any { it.startsWith(LIST_READ) }
        val anew = VariantStore(database, EffectiveListStore(database, vault, io), io).proposals(profile, pass).map { it.told() }
        assertEquals(anew, told, "$profile $pass")
        return told to isRead
    }

    @Test
    fun theListAScreenFollowsIsNotReadAnew() = test {
        val first = addSource("a1|Alpha HD|FR", "a9|Alpha FHD|FR", "b1|Beta|FR")
        addSource("a2|Alpha|FR", "b2|Beta|FR")
        assertTrue(lists.compute(ME))
        assertEquals(listOf("a9 a2", "b1 b2") to true, looked(), "none is followed")
        val screen = screen()
        assertEquals(listOf("a9 a2", "b1 b2") to false, looked())

        mine.hide(Delivered(Channel(first, "b1"), "Beta")).issued()
        assertEquals(true, looked().second, "the list is to be made again")
        assertTrue(lists.compute(ME))
        assertEquals(listOf("a9 a2") to true, looked(), "the screen has not read it yet")
        runCurrent()
        assertEquals(listOf("a9 a2") to false, looked())
        mine.correctChannel(Delivered(Channel(first, "a9"), "Alpha FHD"), GroupCorrection.Name("Mine")).issued()
        assertTrue(looked().second, "a name was given")
        runCurrent()

        screen.cancel()
        runCurrent()
        assertTrue(looked().second, "nothing is held for a screen that is gone")
    }

    /** What one was let see is not in hand for the other, whichever came first. */
    @Test
    fun anAdultChannelIsProposedOnlyWhileTheyAreUnlocked() = test {
        addSource("a1|Alpha|FR", "x1|Xeta|FR")
        addSource("a2|Alpha|FR", "x2|Xeta|FR")
        var screen = screen()
        assertEquals(listOf("a1 a2") to false, looked())
        assertEquals(listOf("a1 a2", "x1 x2") to true, looked(pass = PinPass(ME)))
        screen.cancel()
        screen = screen(pass = PinPass(ME))
        assertEquals(listOf("a1 a2", "x1 x2") to false, looked(pass = PinPass(ME)))
        assertEquals(listOf("a1 a2") to true, looked(), "locked again, the screen still there")
        assertEquals(listOf("a1 a2") to true, looked(pass = PinPass(OTHER)), "the PIN of another profile")
        screen.cancel()
        screen()
        assertEquals(listOf("a1 a2") to false, looked())
    }

    @Test
    fun aChildIsProposedNothingOfWhatAnotherProfileSees() = test {
        val first = addSource("a1|Alpha|FR", "b1|Beta|FR", "x1|Xeta|FR")
        addSource("a2|Alpha|FR", "b2|Beta|FR", "x2|Xeta|FR")
        editor.profile(CHILD).hide(Delivered(Channel(first, "b1"), "Beta")).issued()
        assertTrue(lists.compute(CHILD))
        val screen = screen(pass = PinPass(ME))
        assertEquals(listOf("a1 a2") to true, looked(CHILD))
        assertEquals(listOf("a1 a2") to true, looked(CHILD, PinPass(CHILD)), "its own PIN shows it no adult channel")
        assertEquals(listOf("a1 a2") to true, looked(CHILD, PinPass(ME)))
        screen.cancel()
        screen(CHILD, PinPass(CHILD))
        assertEquals(listOf("a1 a2") to false, looked(CHILD))
        assertEquals(listOf("a1 a2", "b1 b2") to true, looked())
    }

    @Test
    fun anotherAgeCapHasTheListReadAgain() = test {
        addSource("a1|Alpha|FR", "x1|Xeta|FR")
        addSource("a2|Alpha|FR", "x2|Xeta|FR")
        listOf(ME, CHILD).forEach { profile ->
            val screen = screen(profile)
            assertEquals(listOf("a1 a2") to false, looked(profile))
            listOf(12L, 16L, null).forEach { cap ->
                database.profileQueries.setRatingCap(cap, 2L, profile)
                assertEquals(listOf("a1 a2") to true, looked(profile), "$cap")
                screen.cancel()
                val again = screen(profile)
                assertEquals(listOf("a1 a2") to false, looked(profile), "$cap")
                again.cancel()
            }
        }
    }

    /** Runs [change] once, as the search reads the channels of the first source, the lines it looks through being known. */
    private fun amidTheSearch(change: suspend () -> Unit) {
        driver.beforeRead = { sql ->
            if (sql.startsWith(SOURCE_READ)) {
                driver.beforeRead = null
                runBlocking { withTimeout(10.seconds) { change() } }
            }
        }
    }

    @Test
    fun anotherProfileThatComesDuringTheSearchIsToldItsOwn() = test {
        val first = addSource("a1|Alpha|FR", "b1|Beta|FR", "x1|Xeta|FR")
        addSource("a2|Alpha|FR", "b2|Beta|FR", "x2|Xeta|FR")
        editor.profile(CHILD).hide(Delivered(Channel(first, "b1"), "Beta")).issued()
        assertTrue(lists.compute(CHILD))
        val profile = MutableStateFlow(ME)
        val told = mutableListOf<Pair<String, List<String>>>()
        var screen = screen(pass = PinPass(ME))
        backgroundScope.launch {
            profile.collectLatest { its -> variants.followProposals(its, PinPass(ME)).collect { proposals -> told += its to proposals.map { it.told() } } }
        }
        amidTheSearch { profile.value = CHILD }
        pass(1.seconds)
        screen.cancel()
        screen = screen(CHILD)
        pass(5.seconds)
        assertEquals(setOf("a1 a2"), told.filter { it.first == CHILD }.flatMap { it.second }.toSet())
        assertEquals(CHILD to listOf("a1 a2"), told.last())
        screen.cancel()
    }

    /** Neither a channel that is gone, nor one that became an adult one, or was hidden, while they were looked for. */
    @Test
    fun aListReplacedDuringTheSearchIsTheOneLookedThrough() = test {
        addSource("a1|Alpha|FR", "b1|Beta|FR", "c1|Gamma|FR", "d1|Delta|FR")
        val second = addSource("a2|Alpha|FR", "b2|Beta|FR", "c2|Gamma|FR", "d2|Delta|FR")
        screen()
        // The clock of the test stands still meanwhile: nothing of theirs may wait for it.
        val open = CipherSecretVault.memoryOnly(AesGcmCipher.sessionKey(), Dispatchers.Unconfined)
        val beside = EffectiveListStore(database, open, Dispatchers.Unconfined)
        val importing = ChannelStore(database, open, Dispatchers.Unconfined)
        val told = mutableListOf<List<String>>()
        amidTheSearch {
            importing.replaceCache(
                second, listOf(ReadCategory("g", "Group", 0)),
                listOf("a2" to "Alpha", "b2" to "Beta", "e2" to "Epsilon").map { (key, name) -> ReadChannel(key, name, groupKey = "g", stream = StreamRef.ProviderId(key)) },
                refreshedAt = clock.now(),
            )
            listOf("a2" to "Alpha", "b2" to "Beta", "e2" to "Epsilon").forEach { (key, name) ->
                database.channelQueries.updateClassification("FR", null, null, null, if (key == "b2") 1L else 0L, second, key)
                names.of(name, "FR").let { database.channelQueries.updateNameFacts(it.key, it.rank.toLong(), it.quality, null, second, key) }
            }
            assertTrue(beside.compute(ME))
        }
        val menu = backgroundScope.launch { variants.followProposals(ME).collect { its -> told += its.map { it.told() } } }
        pass(5.seconds)
        assertEquals(listOf(listOf("a1 a2")), told, "never what the list before had")
        assertEquals(listOf("a1 a2") to false, looked())

        menu.cancel()
        runCurrent()
        val hiding = OverlayEditor(
            database, open, HybridLogicalClock("device", clock, FIXED_INSTANT - 1.days, DeviceSettingHlcStore(DeviceSettingStore(database, clock), Dispatchers.Unconfined)), Dispatchers.Unconfined,
        )
        val again = VariantStore(database, lists, io)
        told.clear()
        amidTheSearch {
            hiding.profile(ME).hide(Delivered(Channel(second, "a2"), "Alpha")).issued()
            assertTrue(beside.compute(ME))
        }
        backgroundScope.launch { again.followProposals(ME).collect { its -> told += its.map { it.told() } } }
        pass(5.seconds)
        assertEquals(listOf(emptyList()), told)
    }

    /** With as many lines as a provider has, a screen asks for them at each key and each picture of its own. */
    @Test
    fun whatStandsInIsFoundWithoutGoingThroughTheList() {
        val line = Channel("s", "1")
        val gone = Channel("t", "gone")
        val quality = Channel("u", "2-HD")
        var passes = 0
        val place = CountryTheme("FR", null)
        val lines = mapOf(
            line to EffectiveChannel("Un", 1, place, false, null),
            Channel("u", "2") to EffectiveChannel("Un", 2, place, false, null, variants = listOf(Variant(Channel("u", "2"), "Un", 2, true, null), Variant(quality, "Un HD", 3, true, "HD"))),
        )
        val shown = object : Map<Channel, EffectiveChannel> by lines {
            override val entries get() = lines.entries.also { passes++ }
            override val keys get() = lines.keys.also { passes++ }
            override val values get() = lines.values.also { passes++ }
        }
        val standIns = StandIns(listOf(ChannelVariant("v", listOf(line, gone, quality))), shown)
        assertTrue(passes <= 1, "$passes")
        val made = passes
        repeat(3) {
            assertEquals(listOf(Channel("u", "2")), standIns.of(line))
            assertEquals(listOf(line), standIns.of(Channel("u", "2")))
            assertEquals(emptyList(), standIns.of(Channel("s", "9")))
        }
        assertEquals(made, passes)
    }

    /** What plays keeps the channel it was asked for by, which a new list may make a quality of its line, or the other way round. */
    @Test
    fun whatStandsInIsFoundByEveryQualityOfALine() {
        val place = CountryTheme("FR", null)
        fun qualities(source: String) = listOf("1", "1-HD", "1-SD").map { Variant(Channel(source, it), it, 1, true, null) }
        fun line(source: String) = Channel(source, "1") to EffectiveChannel("Un", 1, place, false, null, variants = qualities(source))
        val shown = mapOf(line("s"), line("t"))
        for (accepted in listOf("1", "1-HD")) {
            val standIns = StandIns(listOf(ChannelVariant("v", listOf(Channel("s", accepted), Channel("t", "1")))), shown)
            for (of in listOf("1", "1-HD", "1-SD")) {
                assertEquals(listOf(Channel("t", "1")), standIns.of(Channel("s", of)), "$accepted $of")
                assertEquals(listOf(Channel("s", "1")), standIns.of(Channel("t", of)), "$accepted $of")
            }
        }
    }

    @Test
    fun aCorrectedCountryCounts() = test {
        val first = addSource("a1|Alpha|FR")
        addSource("a2|Alpha|BE")
        assertEquals(emptyList(), proposed())
        mine.correctChannel(Delivered(Channel(first, "a1"), "Alpha"), GroupCorrection.InCountry("BE")).issued()
        assertEquals(listOf("a1 a2"), proposed())
    }

    @Test
    fun whatWasSaidHoldsWhenABetterQualityComes() = test {
        val first = addSource("a1|Alpha|FR", "b1|Beta|FR")
        val second = addSource("a2|Alpha|FR", "b2|Beta|FR")
        accept(Channel(first, "a1"), Channel(second, "a2"))
        mine.variants.refuse(listOf(Channel(first, "b1"), Channel(second, "b2"))).issued()
        assertEquals(emptyList(), proposed())

        deliver(first, "a1|Alpha|FR", "a9|Alpha FHD|FR", "b1|Beta|FR", "b9|Beta FHD|FR")
        assertEquals(emptyList(), proposed())
        assertEquals(listOf("a9"), standIns(Channel(second, "a2")), "by the line it is in")
        assertEquals(listOf("a2"), standIns(Channel(first, "a9")))
    }

    @Test
    fun aThirdSourceIsProposedToTheVariantThereIs() = test {
        val first = addSource("a1|Alpha|FR")
        val second = addSource("a2|Alpha|FR")
        accept(Channel(second, "a2"), Channel(first, "a1"))
        val third = addSource("a3|Alpha FHD|FR")
        assertEquals(listOf("a2 a1 a3"), proposed())
        assertEquals(listOf(Channel(second, "a2"), Channel(first, "a1")), variants.proposals(ME).single().accepted)
        accept(Channel(first, "a1"), Channel(third, "a3"))
        assertEquals(listOf("a2", "a3"), standIns(Channel(first, "a1")))
    }

    /** It would take the place of the one that was accepted. */
    @Test
    fun aSourceWhoseChannelIsHiddenIsNotProposedAnother() = test {
        val first = addSource("a1|Alpha TV|FR|x", "a9|Alpha|FR")
        val second = addSource("a2|Alpha|FR|y")
        accept(Channel(first, "a1"), Channel(second, "a2"))
        mine.hide(Delivered(Channel(first, "a1"), "Alpha TV")).issued()
        // Two are left for the finder to see them as a variant.
        val third = addSource("a3|Alpha|FR")
        accept(Channel(second, "a2"), Channel(third, "a3"))
        assertEquals(emptyList(), proposed())
    }

    /** The list of the profile is the whole rule. */
    @Test
    fun whatIsHiddenLockedOrKeptFromAChildNeverStandsIn() = test {
        val first = addSource("a1|Alpha|FR", "b1|Beta|FR")
        val second = addSource("a2|Alpha|FR", "x2|Beta|FR")
        accept(Channel(first, "a1"), Channel(second, "a2"))
        accept(Channel(first, "b1"), Channel(second, "x2"))
        assertEquals(listOf("a2"), standIns(Channel(first, "a1")))
        assertEquals(emptyList(), standIns(Channel(first, "b1")), "for adults, locked")
        assertEquals(listOf("x2"), standIns(Channel(first, "b1"), pass = PinPass(ME)))
        assertEquals(emptyList(), standIns(Channel(first, "b1"), CHILD, PinPass(CHILD)))

        mine.hide(Delivered(Channel(second, "a2"), "Alpha")).issued()
        assertEquals(emptyList(), standIns(Channel(first, "a1")))
        assertEquals(listOf("a2"), standIns(Channel(first, "a1"), OTHER))
        editor.profile(CHILD).hide(Delivered(Channel(second, "a2"), "Alpha")).issued()
        assertEquals(emptyList(), standIns(Channel(first, "a1"), CHILD))
    }

    @Test
    fun aDeletedSourceStandsForNothing() = test {
        val first = addSource("a1|Alpha|FR")
        val second = addSource("a2|Alpha|FR")
        accept(Channel(first, "a1"), Channel(second, "a2"))
        sources.delete(second)
        assertEquals(emptyList(), standIns(Channel(first, "a1")))
        assertEquals(emptyList(), variants.follow().first())
    }

    private companion object {
        const val ME = "me"
        const val OTHER = "other"
        const val CHILD = "small"

        /** The lines of a list, all of them. */
        const val LIST_READ = "SELECT effective_channel.source_id, effective_channel.channel_key,"

        /** What a search reads of each source. */
        const val SOURCE_READ = "SELECT key, group_key, sort_order, country, theme, tvg_id, variant_key, variant_rank FROM channel"
    }
}
