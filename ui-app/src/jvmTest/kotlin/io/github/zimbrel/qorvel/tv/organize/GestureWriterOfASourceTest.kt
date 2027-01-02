package io.github.zimbrel.qorvel.tv.organize

import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlDriver
import io.github.zimbrel.qorvel.core.db.DeviceSettingStore
import io.github.zimbrel.qorvel.core.db.DriverFactory
import io.github.zimbrel.qorvel.core.db.EffectiveListStore
import io.github.zimbrel.qorvel.core.db.EffectiveListUpkeep
import io.github.zimbrel.qorvel.core.db.createDatabase
import io.github.zimbrel.qorvel.core.device.RecentRemovals
import io.github.zimbrel.qorvel.core.model.ListGrouping
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.Country
import io.github.zimbrel.qorvel.core.overlay.DeviceIdentity
import io.github.zimbrel.qorvel.core.overlay.DeviceSettingHlcStore
import io.github.zimbrel.qorvel.core.overlay.HybridLogicalClock
import io.github.zimbrel.qorvel.core.overlay.OverlayEditor
import io.github.zimbrel.qorvel.core.overlay.PersonalGroup
import io.github.zimbrel.qorvel.core.profile.ProfileStore
import io.github.zimbrel.qorvel.core.secret.AesGcmCipher
import io.github.zimbrel.qorvel.core.secret.CipherSecretVault
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.time.Clock
import kotlin.time.Duration.Companion.days
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking

/** The gestures of the screens in the list of source `s`, that of `t` staying as it was. Fictive channels only. */
class GestureWriterOfASourceTest {
    private val folder = Files.createTempDirectory("gestures-of-a-source").toFile()
    private lateinit var driver: SqlDriver
    private lateinit var profile: String
    private lateinit var writer: GestureWriter
    private lateinit var lists: EffectiveListStore
    private lateinit var upkeep: EffectiveListUpkeep

    @BeforeTest
    fun open() {
        driver = DriverFactory(folder.resolve("qorvel.db").path).createDriver()
        val database = createDatabase(driver)
        val io = Dispatchers.IO.limitedParallelism(1)
        val clock = Clock.System
        val settings = DeviceSettingStore(database, clock)
        val vault = CipherSecretVault.memoryOnly(AesGcmCipher.sessionKey(), io)
        profile = ProfileStore(database, clock).run { ensureDefault(); current().id }
        listOf("s" to 1, "t" to 2).forEach { (source, at) ->
            run("INSERT INTO source (id, type, name, created_at, updated_at, last_refreshed_at) VALUES ('$source', 'XTREAM', 'Fictive', $at, $at, $at)")
            listOf("a" to "FR", "b" to "BE", "c" to "DE").forEachIndexed { order, (key, country) ->
                run("INSERT INTO channel (source_id, key, name, number, group_key, provider_stream_id, sort_order, country, theme) VALUES ('$source', '$key', 'Name $key', $order, 'g', '$key', $order, '$country', 'sport')")
            }
        }
        run("DELETE FROM classification_due")
        val hlc = HybridLogicalClock(DeviceIdentity("device"), clock, clock.now() - 1.days, DeviceSettingHlcStore(settings, io))
        lists = EffectiveListStore(database, vault, io, isListPerSource = true)
        upkeep = EffectiveListUpkeep(database, lists, io)
        writer = GestureWriter(OverlayEditor(database, vault, hlc, io).profile(profile), lists, RecentRemovals(settings), keepsSecrets = true, source = "s")
    }

    @AfterTest
    fun close() {
        driver.close()
        folder.deleteRecursively()
    }

    private fun run(sql: String) {
        driver.execute(null, sql, 0)
    }

    private fun texts(sql: String): Set<String> = driver.executeQuery(null, sql, { cursor ->
        QueryResult.Value(buildSet { while (cursor.next().value) add(cursor.getString(0)!!) })
    }, 0).value

    /** What stands, that is to say what another device would make its lists with. */
    private fun standing(): Set<String> =
        texts("SELECT record_id || ' ' || field || '=' || coalesce(value_text, value_integer) FROM overlay_field WHERE coalesce(value_text, value_integer) IS NOT NULL AND record_id NOT LIKE 'channel_meta/%'") +
            texts("SELECT record_id || ' + ' || element FROM overlay_set WHERE removed_at IS NULL")

    private suspend fun groups(source: String, grouping: ListGrouping): List<Pair<String?, List<String>>> {
        upkeep.computeDue()
        return checkNotNull(lists.read(profile, grouping, sourceId = source)).groups.mapNotNull { group ->
            when (val its = group.container) {
                is PersonalGroup -> group.name to group.channels.map { it.key }
                is Country -> its.code to group.channels.map { it.key }
                else -> null
            }
        }
    }

    private suspend fun countries(source: String) = groups(source, ListGrouping.COUNTRY).map { it.first }

    private suspend fun own(source: String) = groups(source, ListGrouping.PROVIDER)

    private suspend fun write(gesture: OrganizeGesture<Channel>) = assertEquals(GestureEnd.Done, writer.write(gesture), "$gesture")

    private suspend fun make(name: String, vararg channels: Channel): String =
        assertIs<GestureEnd.GroupMade>(writer.write(Given(OrganizeGesture.NewGroupOf(channels.toSet()), name))).group

    private val belgium = Country("BE").encode()
    private val france = Country("FR").encode()
    private val germany = Country("DE").encode()

    @Test
    fun aCountryIsHiddenShownAndTakenBackThereAlone() = runBlocking {
        val whole = countries("s")
        assertEquals(setOf<String?>("BE", "DE", "FR"), whole.toSet())
        val before = standing()
        for (hide in listOf(OrganizeGesture.HideGroup(belgium), OrganizeGesture.HideCountry("BE"), OrganizeGesture.HideAll(emptySet<Channel>(), setOf(belgium)))) {
            write(hide)
            assertEquals(whole - "BE" to whole, countries("s") to countries("t"), "$hide")
            write(OrganizeGesture.Undo(hide))
            assertEquals(whole, countries("s"), "$hide")
            assertEquals(before, standing(), "$hide")
        }
        write(OrganizeGesture.HideGroup(belgium))
        write(OrganizeGesture.Show(Country("BE")))
        assertEquals(whole, countries("s"))
        assertEquals(before, standing())
        write(OrganizeGesture.HideAll(setOf(Channel("s", "a")), setOf(belgium)))
        write(OrganizeGesture.ShowAll(setOf(Country("BE"), Channel("s", "a"))))
        assertEquals(before, standing())
    }

    @Test
    fun countriesAreMovedThereAlone() = runBlocking {
        val whole = countries("t")
        val (first, second, last) = whole.map { Country(it).encode() }
        write(OrganizeGesture.MoveGroup(last, after = null, before = first))
        val moved = listOf(whole[2], whole[0], whole[1])
        assertEquals(moved to whole, countries("s") to countries("t"))
        val before = standing()
        val both = OrganizeGesture.MoveGroups(listOf(first, second), after = null, before = last)
        write(both)
        assertEquals(whole to whole, countries("s") to countries("t"))
        write(OrganizeGesture.Undo(both))
        assertEquals(moved to whole, countries("s") to countries("t"))
        assertEquals(before, standing())
        assertEquals(setOf(belgium, france, germany), setOf(first, second, last))
    }

    @Test
    fun aGroupIsRenamedMovedEmptiedAndDeletedThereAlone() = runBlocking {
        val mine = make("Mine", Channel("s", "a"), Channel("t", "a"))
        val other = make("Other", Channel("s", "b"), Channel("t", "b"))
        val there = listOf<Pair<String?, List<String>>>("Mine" to listOf("a"), "Other" to listOf("b"))
        assertEquals(there to there, own("s") to own("t"))

        write(OrganizeGesture.MoveGroup(other, after = null, before = mine))
        assertEquals(there.reversed() to there, own("s") to own("t"))
        val back = OrganizeGesture.MoveGroups(listOf(mine), after = null, before = other)
        write(back)
        assertEquals(there, own("s"))
        write(OrganizeGesture.Undo(back))
        assertEquals(there.reversed(), own("s"))

        write(Given(OrganizeGesture.RenameGroup(mine), "Here"))
        assertEquals(listOf("Other", "Here") to listOf("Mine", "Other"), own("s").map { it.first } to own("t").map { it.first })

        val before = standing()
        val empty = OrganizeGesture.RemoveAllFromGroup(mine, setOf(Channel("s", "a")))
        write(empty)
        assertEquals<Any?>("Here" to emptyList<String>(), own("s").last(), "it stays, empty")
        assertEquals(there, own("t"))
        write(OrganizeGesture.Undo(empty))
        assertEquals("Here" to listOf("a"), own("s").last())

        val delete = OrganizeGesture.DeleteGroup(mine)
        write(delete)
        assertEquals<Any?>(listOf("Other" to listOf("b")) to there, own("s") to own("t"))
        write(OrganizeGesture.Undo(delete))
        assertEquals(listOf("Other", "Here") to there, own("s").map { it.first } to own("t"))
        assertEquals(before.filterNot { it.startsWith("order/") }.toSet(), standing().filterNot { it.startsWith("order/") }.toSet())

        write(OrganizeGesture.RemoveFromGroup(mine, Channel("s", "a")))
        assertEquals<Any?>("Here" to emptyList<String>(), own("s").last())
    }

    @Test
    fun aGroupWithoutAChannelIsMadeThereAlone() = runBlocking {
        val before = standing()
        val made = assertIs<GestureEnd.GroupMade>(writer.write(Given(OrganizeGesture.NewGroup<Channel>(null), "Empty"))).group
        assertEquals<Any?>(listOf("Empty" to emptyList<String>()) to emptyList<Any>(), own("s") to own("t"))
        write(OrganizeGesture.DeleteGroup(made))
        assertEquals(before, standing().filterNot { it.contains("position=") || it.contains("shown_in/") }.toSet(), "for good: it was nowhere else")
        assertEquals(GestureEnd.Failed, writer.write(OrganizeGesture.DeleteGroup(made)))
        assertEquals(GestureEnd.Failed, writer.write(Given(OrganizeGesture.RenameGroup(made), "Again")))
    }
}
