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
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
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
        assertEquals(6, told?.size, "the list in place still shows them")
        assertEquals(2, searches())
    }

    @Test
    fun measured() = testScope.runTest(timeout = 600.seconds) {
        val of = 85_000
        val first = addSource(*Array(of) { "a$it|Alpha${it / 3} ${listOf("FHD", "HD", "SD")[it % 3]}|FR" })
        val second = addSource(*Array(of) { "b$it|Alpha${it / 3 + 14_000} ${listOf("FHD", "HD", "SD")[it % 3]}|FR" })
        var at = kotlin.time.TimeSource.Monotonic.markNow()
        fun lap(name: String) { println("MEASURE $name ${at.elapsedNow()}"); at = kotlin.time.TimeSource.Monotonic.markNow() }
        lap("deliver")
        val lines = shown()
        lap("list of ${lines.size}")
        mine.hide(Delivered(Channel(second, "b3"), "x")).issued()
        accept(Channel(first, "a42000"), Channel(second, "b0"))
        shown()
        val byProvider = lists.read(ME, ListGrouping.PROVIDER, null)!!.channels
        for (grouping in ListGrouping.entries) {
            val other = lists.read(ME, grouping, null)!!.channels
            println("MEASURE grouping $grouping lines ${other.size}, same proposals ${variants.proposals(ME, null, other) == variants.proposals(ME)}")
        }
        repeat(5) { at = kotlin.time.TimeSource.Monotonic.markNow(); variants.proposals(ME); lap("WHOLE reading $it") }
        repeat(5) { at = kotlin.time.TimeSource.Monotonic.markNow(); variants.proposals(ME, null, byProvider); lap("WHOLE in hand $it") }
        val index = StandIns(variants.follow().first(), byProvider)
        println("MEASURE index knows ${byProvider.keys.count { index.of(it).isNotEmpty() }} of ${byProvider.size} lines")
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

        /** What a search reads of each source. */
        const val SOURCE_READ = "SELECT key, group_key, sort_order, country, theme, tvg_id, variant_key, variant_rank FROM channel"
    }
}
