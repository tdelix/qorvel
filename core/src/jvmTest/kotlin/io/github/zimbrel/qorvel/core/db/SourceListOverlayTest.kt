package io.github.zimbrel.qorvel.core.db

import io.github.zimbrel.qorvel.core.model.ChannelRanking
import io.github.zimbrel.qorvel.core.model.GroupMode
import io.github.zimbrel.qorvel.core.model.ListGrouping
import io.github.zimbrel.qorvel.core.model.SourceAddress
import io.github.zimbrel.qorvel.core.model.SourceType
import io.github.zimbrel.qorvel.core.overlay.Country
import io.github.zimbrel.qorvel.core.overlay.CountryTheme
import io.github.zimbrel.qorvel.core.overlay.Delivered
import io.github.zimbrel.qorvel.core.overlay.DeviceSettingHlcStore
import io.github.zimbrel.qorvel.core.overlay.GROUP_MODE
import io.github.zimbrel.qorvel.core.overlay.HybridLogicalClock
import io.github.zimbrel.qorvel.core.overlay.InSource
import io.github.zimbrel.qorvel.core.overlay.OrderContainer
import io.github.zimbrel.qorvel.core.overlay.OverlayEditor
import io.github.zimbrel.qorvel.core.overlay.PersonalGroup
import io.github.zimbrel.qorvel.core.overlay.RANKING
import io.github.zimbrel.qorvel.core.overlay.SourceWrite
import io.github.zimbrel.qorvel.core.overlay.Theme
import io.github.zimbrel.qorvel.core.overlay.issued
import io.github.zimbrel.qorvel.core.profile.PinPass
import io.github.zimbrel.qorvel.core.secret.AesGcmCipher
import io.github.zimbrel.qorvel.core.secret.CipherSecretVault
import io.github.zimbrel.qorvel.core.settings.OwnSettings
import io.github.zimbrel.qorvel.core.sources.ReadCategory
import io.github.zimbrel.qorvel.core.sources.ReadChannel
import io.github.zimbrel.qorvel.core.sources.StreamRef
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.seconds
import io.github.zimbrel.qorvel.core.overlay.Channel as ChannelItem

/** What the app writes as a profile arranges the list of one source: `me` is an adult, `kid` a child. Fictive values only. */
class SourceListOverlayTest {
    private val testScope = TestScope()
    private val io = StandardTestDispatcher(testScope.testScheduler)

    private inner class Device : AutoCloseable {
        val driver = RecordingDriver(inMemoryDriver())
        val database = createDatabase(driver)
        val clock = SettableClock()
        private val vault = CipherSecretVault.memoryOnly(AesGcmCipher.sessionKey(), io)
        private val settings = DeviceSettingStore(database, clock)
        private val channels = ChannelStore(database, vault, io)
        private var groups = 0
        val editor = OverlayEditor(database, vault, HybridLogicalClock("device", clock, FIXED_INSTANT - 1.days, DeviceSettingHlcStore(settings, io)), io, newId = { "id${groups++}" })
        val lists = EffectiveListStore(database, vault, io, isListPerSource = true)
        val own = OwnSettings(database, clock)
        val me = editor.profile(ME)

        init {
            driver.execute(null, "INSERT INTO profile (id, name, created_at, updated_at) VALUES ('$ME', 'Me', 1, 1)", 0)
            database.profileQueries.insertChild(KID, KID, ByteArray(32), ByteArray(16), 1L, 1L)
        }

        /** One channel by key, of Belgium when it starts with "b", of France otherwise; [id] names them too. */
        suspend fun add(id: String, vararg keys: String) {
            later()
            database.sourceQueries.insert(id, SourceType.XTREAM, "Fictive", SourceAddress("example.invalid").host, "http", "", null, 0, clock.now().toEpochMilliseconds())
            channels.replaceCache(id, listOf(ReadCategory("g", "Group", 0)), keys.map { ReadChannel(it, "Name $it", groupKey = "g", stream = StreamRef.ProviderId(it)) }, refreshedAt = clock.now())
            database.transaction {
                keys.forEach { database.channelQueries.updateClassification(if (it.startsWith("b")) "BE" else "FR", null, "sport", null, 0L, id, it) }
                database.classificationDueQueries.deleteBySource(id)
            }
            make()
        }

        fun later() {
            clock.instant += 1.seconds
        }

        suspend fun make() {
            EffectiveListUpkeep(database, lists, io).computeDue()
            assertEquals(emptyList(), lists.outdated())
        }

        fun texts(sql: String): List<String> = driver.executeQuery(null, sql, { cursor ->
            app.cash.sqldelight.db.QueryResult.Value(buildList { while (cursor.next().value) add(cursor.getString(0)!!) })
        }, 0).value

        /** All that would be told to other devices, but for what was cleared or removed. */
        fun shared(): Set<String> =
            (texts("SELECT record_id || ' ' || field || '=' || coalesce(value_text, value_integer) FROM overlay_field WHERE coalesce(value_text, value_integer) IS NOT NULL AND record_id NOT LIKE 'channel_meta/%'") +
                texts("SELECT record_id || ' + ' || element FROM overlay_set WHERE removed_at IS NULL")).toSet()

        /** Every write, what was cleared and removed too: a word more is one that others would read. */
        fun written() = texts("SELECT record_id || ' ' || field || ' ' || hlc_time || ' ' || hlc_counter FROM overlay_field") + texts("SELECT record_id || ' ' || element || ' ' || tag || ' ' || coalesce(removed_at, '-') FROM overlay_set")

        suspend fun countries(source: String, profile: String = ME): List<String?> {
            make()
            return assertNotNull(lists.read(profile, ListGrouping.COUNTRY, sourceId = source)).groups.mapNotNull { (it.container as? Country)?.code }
        }

        suspend fun names(source: String): List<String?> {
            make()
            return assertNotNull(lists.read(ME, ListGrouping.PROVIDER, sourceId = source)).groups.filter { it.container is PersonalGroup }.map { it.name }
        }

        override fun close() = driver.close()
    }

    private fun test(body: suspend Device.() -> Unit) = testScope.runTest { Device().use { it.body() } }

    private fun channel(source: String, key: String) = Delivered(ChannelItem(source, key), "Name $key")

    private suspend fun SourceWrite?.done(): SourceWrite = assertNotNull(this).also { it.result.issued() }

    /** [make] with and without a list for each source, on two devices that have one alone: the same is written, taken back too. */
    @Test
    fun withOneSourceTheSameIsWrittenAsForTheListOfThemAll() = testScope.runTest {
        val (alone, together) = List(2) { Device() }
        listOf(alone, together).forEach { it.add("s", "a1", "b1") }
        fun same(what: String) = assertEquals(together.shared(), alone.shared(), what)
        val here = alone.me.inListOf("s")
        val belgium = Country("BE")

        val hidden = here.hide(listOf(channel("s", "a1")), listOf(belgium, Theme("sport"))).done()
        together.me.hide(listOf(channel("s", "a1")), listOf(belgium, Theme("sport"))).issued()
        same("hidden")
        assertTrue("hidden/$ME + country/BE" in alone.shared())
        hidden.undo()!!.issued()
        assertEquals(emptySet(), alone.shared().filter { "hidden/" in it }.toSet())
        here.hide(emptyList(), listOf(belgium)).done()
        here.show(listOf(belgium)).done()
        assertEquals(emptySet(), alone.shared().filter { "hidden/" in it }.toSet())

        here.setRanking(ChannelRanking.THEME).done()
        together.me.setRanking(ChannelRanking.THEME).issued()
        here.createGroup("Mine", emptyList()).result.issued()
        together.me.createGroup("Mine", position = null).result.issued()
        same("a ranking and an empty group", without = "hidden/", alone, together)
        listOf(alone, together).forEach { it.close() }
    }

    private fun same(what: String, without: String, one: Device, other: Device) = assertEquals(other.shared().filterNot { without in it }.toSet(), one.shared().filterNot { without in it }.toSet(), what)

    @Test
    fun aCountryIsHiddenAndPlacedInOneListAlone() = test {
        add("s", "a1", "b1")
        add("t", "a2", "b2")
        val here = me.inListOf("s")
        val (belgium, france) = listOf(Country("BE"), Country("FR"))
        assertEquals(listOf<String?>("FR", "BE"), countries("s"))
        val places = assertNotNull(lists.placesBetween(ME, OrderContainer.Groups, listOf(belgium), after = null, before = france, sourceId = "s"))
        val placed = here.place(places).done()
        assertEquals(listOf<String?>("BE", "FR") to listOf<String?>("FR", "BE"), countries("s") to countries("t"))
        assertNotNull(lists.positionOf(ME, OrderContainer.Groups, belgium, "s")).let { assertEquals(places[belgium], it) }
        placed.undo()!!.issued()
        assertEquals(listOf<String?>("FR", "BE"), countries("s"))

        val hidden = here.hide(emptyList(), listOf(belgium)).done()
        assertEquals(listOf<String?>("FR") to listOf<String?>("FR", "BE"), countries("s") to countries("t"))
        val shown = here.show(listOf(belgium)).done()
        assertEquals(listOf<String?>("FR", "BE"), countries("s"))
        shown.undo()!!.issued()
        assertEquals(listOf<String?>("FR"), countries("s"))
        hidden.undo()!!.issued()
        assertEquals(emptySet(), shared().filter { "hidden/" in it || "order/" in it }.toSet())
    }

    /** `u` has nothing of Belgium, `v` hides it already: neither is an exception. */
    @Test
    fun whatIsHiddenFromAChildIsSoEverywhereButWhereItShows() = test {
        add("s", "a1", "b1")
        add("t", "a2", "b2")
        add("u", "a3")
        add("v", "a4", "b4")
        listOf("s", "t", "u", "v").forEach { source -> driver.execute(null, "INSERT INTO overlay_field (record_id, field, value_integer, hlc_time, hlc_counter, device_id) VALUES ('child_sources/$KID', 'allowed/$source', 1, 1, 0, 'device')", 0) }
        driver.execute(null, "UPDATE effective_list SET request = request || '+'", 0)
        val belgium = Country("BE")
        make()
        assertEquals(listOf<String?>("FR", "BE"), countries("t", KID))
        val kid = editor.profile(KID)
        // Before there is a page for each source, one alone may say so.
        driver.execute(null, "INSERT INTO overlay_set (record_id, element, tag, removed_at) VALUES ('hidden/$KID', '${InSource("v", belgium).encode()}', '000000000000001:0000000000:a', NULL)", 0)

        val hidden = kid.inListOf("s").hide(emptyList(), listOf(belgium)).done()
        assertEquals(
            setOf(InSource("v", belgium), InSource("s", belgium), belgium, InSource("t", belgium, isShown = true)).mapTo(HashSet()) { "hidden/$KID + ${it.encode()}" },
            shared().filter { "hidden/" in it }.toSet(),
        )
        assertEquals(listOf<String?>("FR") to listOf<String?>("FR", "BE"), countries("s", KID) to countries("t", KID))
        assertNull(hidden.undo(), "it would show something again")
        assertNull(kid.inListOf("s").show(listOf(belgium)))
        assertNotNull(kid.inListOf("s").show(listOf(belgium), PinPass(KID)))
        assertEquals(listOf<String?>("FR", "BE"), countries("s", KID))
    }

    @Test
    fun aGroupIsRenamedMovedEmptiedAndDeletedInOneListAlone() = test {
        add("s", "a1", "b1")
        add("t", "a2", "b2")
        val here = me.inListOf("s")
        val mine = here.createGroup("Mine", listOf(channel("s", "a1"), channel("t", "a2"))).also { it.result.issued() }.group
        val other = here.createGroup("Other", listOf(channel("s", "b1"), channel("t", "b2"))).also { it.result.issued() }.group
        val before = shared()

        val renamed = here.renameGroup(mine, "Here").done()
        val moved = here.moveGroups(listOf(other), after = null, before = mine).done()
        assertEquals(listOf<String?>("Other", "Here") to listOf<String?>("Mine", "Other"), names("s") to names("t"))
        moved.undo()!!.issued()
        renamed.undo()!!.issued()
        assertEquals(before, shared())

        val emptied = here.removeMembers(mine, listOf(ChannelItem("s", "a1"))).done()
        assertEquals(listOf<String?>("Mine", "Other"), names("s"), "it stays, empty")
        emptied.undo()!!.issued()
        assertEquals(before, shared())

        val deleted = here.deleteGroup(mine, emptyMap()).done()
        assertEquals(listOf<String?>("Other") to listOf<String?>("Mine", "Other"), names("s") to names("t"))
        deleted.undo()!!.issued()
        assertEquals(before, shared())
        me.inListOf("t").deleteGroup(mine, emptyMap()).done()
        here.deleteGroup(mine, emptyMap()).done()
        assertFalse(shared().any { it.startsWith("personal_group/$ME/${mine.id} name") }, "for good, from the last one")
        assertNull(here.renameGroup(mine, "Again"), "it is gone")
        assertNull(here.deleteGroup(mine, emptyMap()))
    }

    /** Named otherwise in one list alone, it is of who named it, as one that is renamed in all of them. */
    @Test
    fun aGroupThatWasRenamedInAnotherListIsNotTakenBack() = test {
        add("s", "a1")
        add("t", "a2")
        val made = me.inListOf("s").createGroup("Mine", listOf(channel("s", "a1"), channel("t", "a2"))).also { it.result.issued() }
        val renamed = me.inListOf("t").renameGroup(made.group, "There").done()
        val told = written()
        assertNull(me.undoGroup(made))
        assertEquals(told, written())
        assertEquals(listOf<String?>("Mine") to listOf<String?>("There"), names("s") to names("t"))
        renamed.undo()!!.issued()
        assertFalse(assertNotNull(me.undoGroup(made)).isKept)
        assertEquals(emptyList<String?>() to emptyList<String?>(), names("s") to names("t"))
    }

    // --- the ranking

    @Test
    fun theRankingAndTheGroupsAreChosenForOneListAlone() = test {
        add("s", "a1")
        add("t", "a2")
        me.setRanking(ChannelRanking.COUNTRY).issued()
        val chosen = me.inListOf("s").setRanking(ChannelRanking.THEME).done()
        me.inListOf("s").setGroupMode(GroupMode.PROVIDER).done()
        assertFalse(chosen.isOfTheDevice)
        assertEquals(listOf(ChannelRanking.THEME, ChannelRanking.COUNTRY), listOf("s", "t").map { me.inListOf(it).layout().ranking })
        assertTrue("layout/$ME ranking/s=theme" in shared())
        chosen.undo()!!.issued()
        assertEquals(ChannelRanking.COUNTRY, me.inListOf("s").layout().ranking)
        assertEquals(GroupMode.PROVIDER, me.inListOf("s").layout().groupMode)
    }

    /** One value for all its sources, of which the others hear nothing; those of the vault are there again once it follows it. */
    @Test
    fun aDeviceThatKeepsItsOwnRankingTellsNothingOfWhatIsChosenThere() = test {
        add("s", "a1")
        add("t", "a2")
        me.inListOf("s").setRanking(ChannelRanking.THEME).done()
        me.inListOf("s").setGroupMode(GroupMode.GLOBAL).done()
        own.setOwn(ME, listOf(RANKING, GROUP_MODE), isOwn = true)
        val told = written()
        val waiting = texts("SELECT record_id || item FROM outbox WHERE record_id IS NOT NULL")
        suspend fun here() = listOf("s", "t").map { source -> me.inListOf(source).layout().let { it.ranking to it.groupMode } }
        val before = here()
        assertEquals(1, before.distinct().size, "one for them all")

        val ranking = me.inListOf("s").setRanking(ChannelRanking.COUNTRY_THEME).done()
        val mode = me.inListOf("t").setGroupMode(GroupMode.PROVIDER).done()
        assertTrue(ranking.isOfTheDevice && mode.isOfTheDevice)
        assertEquals(List(2) { ChannelRanking.COUNTRY_THEME to GroupMode.PROVIDER }, here())
        mode.undo()!!.issued()
        ranking.undo()!!.issued()
        assertEquals(before, here())
        me.inListOf("s").setRanking(ChannelRanking.COUNTRY_THEME).done()
        assertEquals(told, written())
        assertEquals(waiting, texts("SELECT record_id || item FROM outbox WHERE record_id IS NOT NULL"))

        own.setOwn(ME, listOf(RANKING, GROUP_MODE), isOwn = false)
        assertEquals(ChannelRanking.THEME to GroupMode.GLOBAL, here().first())
        assertEquals(before.last().first, here().last().first)
        // Taken back once it follows the vault again, it gives nothing back.
        ranking.undo()!!.issued()
        assertEquals(told, written())
        assertEquals(ChannelRanking.THEME, here().first().first)
    }

    private companion object {
        const val ME = "me"
        const val KID = "kid"
    }
}
