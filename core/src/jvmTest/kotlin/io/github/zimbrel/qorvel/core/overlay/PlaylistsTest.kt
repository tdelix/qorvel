package io.github.zimbrel.qorvel.core.overlay

import io.github.zimbrel.qorvel.core.profile.PinPass
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.time.Duration.Companion.milliseconds

/** The lists a profile makes of channels of several sources, as they are written. Fictive names only. */
class PlaylistsTest {

    private val testScope = TestScope()
    private val io = StandardTestDispatcher(testScope.testScheduler)
    private val device = OverlayTestDevice("device-a", io)
    private val mine = device.editor.profile("profile").playlists

    @AfterTest
    fun closeDriver() = device.close()

    private fun test(body: suspend TestScope.() -> Unit) = testScope.runTest { body() }

    /** Of source `1` or `2`, by its first character. */
    private fun item(name: String) = Channel("source-${name.first()}", name)

    private fun channels(names: String) = names.split(' ').map { Delivered(item(it), "Name $it") }

    private suspend fun make(name: String, channels: String): String = mine.create(name, channels(channels)).also { it.result.issued() }.id

    private suspend fun ProfilePlaylists.told(id: String) = members(id).joinToString(" ") { it.key }

    @Test
    fun aListIsMadeOfChannelsOfSeveralSourcesInTheirOrder() = test {
        val made = mine.create("Evening", channels("1b 2a 1a 2a"), firstNumber = 100)
        made.result.issued()

        assertEquals("1b 2a 1a", mine.told(made.id))
        assertEquals(listOf("Evening" to 100), mine.all().values.map { it.name to it.firstNumber })
        assertEquals("Name 2a", device.editor.household.channel(item("2a")).deliveredName, "kept for the day it is gone")
        // The names the other devices are to find.
        val written = device.allFields().filter { it.recordId == "playlist/profile/${made.id}" }.map { it.field }.toSet()
        assertEquals(setOf("name", "first_number", "position", "channel/source-1/1b", "channel/source-2/2a", "channel/source-1/1a"), written)
        assertEquals(3, device.allEntries().count { it.recordId == "playlist/profile/${made.id}" })
    }

    @Test
    fun aListIsOfItsProfileAlone() = test {
        make("Evening", "1a")
        val other = device.editor.profile("other").playlists
        assertEquals(emptyMap(), other.all())
        other.create("Theirs").result.issued()
        assertEquals(listOf("Evening"), mine.all().values.map { it.name })
    }

    @Test
    fun whatIsAddedComesLastAndWhatIsThereStays() = test {
        val id = make("Evening", "1a 1b")
        mine.add(id, channels("2a 1a 2b")).issued()
        assertEquals("1a 1b 2a 2b", mine.told(id))
        mine.remove(id, listOf(item("2b"), item("1a"))).issued()
        assertEquals("1b 2a", mine.told(id))
        mine.add(id, channels("2c 1a")).issued()
        assertEquals("1b 2a 2c 1a", mine.told(id))
        assertNull(mine.add("none", channels("1a")))
        assertEquals(emptyList(), mine.members("none"))
    }

    @Test
    fun aRemovalIsUndoneWhereItWas() = test {
        val id = make("Evening", "1a 1b 1c 1d")
        mine.remove(id, listOf(item("1b"), item("1d"))).issued()
        mine.add(id, channels("2a")).issued()
        mine.putBack(id, listOf(item("1b"), item("1d"))).issued()
        assertEquals("1a 1b 1c 1d 2a", mine.told(id))
    }

    @Test
    fun channelsAreMovedTogetherAnywhere() = test {
        val id = make("Evening", "1a 1b 1c 1d")
        suspend fun move(moved: String, after: String?, before: String?): String? =
            mine.moveChannels(id, moved.split(' ').map(::item), after?.let(::item), before?.let(::item))?.let { it.issued(); mine.told(id) }

        assertEquals("1d 1a 1b 1c", move("1d", null, "1a"))
        assertEquals("1d 1c 1a 1b", move("1c 1a", "1d", "1b"))
        assertEquals("1c 1a 1b 1d", move("1d", "1b", null))
        assertEquals("1a 1b 1d 1c", move("1c", null, null))

        val before = device.allFields()
        assertNull(move("1a", "1d", "1b"), "the other way round")
        assertNull(move("1a", "2z", null))
        assertNull(move("2z", null, null))
        assertNull(move("1a", "1a", null))
        assertEquals(before, device.allFields())
    }

    /** Two devices may put two channels at one place, and a later version may write what is no place. */
    @Test
    fun aMoveMakesRoomWhateverThePlacesAre() = test {
        val id = make("Evening", "1a 1b 1c 1d")
        val record = "playlist/profile/$id"
        device.fields.write(record, listOf("1a", "1b", "1c").associate { item(it).encode() to OverlayValue.Text("V") }).issued()
        mine.moveChannels(id, listOf(item("1d")), item("1a"), item("1b")).issued()
        assertEquals("1a 1d 1b 1c", mine.told(id))

        device.fields.write(record, mapOf(item("1a").encode() to OverlayValue.Cleared)).issued()
        assertEquals("1d 1b 1c 1a", mine.told(id), "without a place, last")
        mine.add(id, channels("2a")).issued()
        assertEquals("1d 1b 1c 1a 2a", mine.told(id))
        mine.moveChannels(id, listOf(item("2a")), null, item("1d")).issued()
        assertEquals("2a 1d 1b 1c 1a", mine.told(id))
    }

    @Test
    fun theListsHaveTheirOrderAndADeletionIsUndone() = test {
        val ids = listOf("A", "B", "C").associateWith { make(it, "1a") }
        suspend fun names() = mine.all().values.joinToString("") { it.name }
        assertEquals("ABC", names())
        mine.move(ids.getValue("C"), null, ids.getValue("A")).issued()
        assertEquals("CAB", names())
        assertNull(mine.move("none", null, null))

        val a = ids.getValue("A")
        mine.delete(a).issued()
        assertEquals("CB", names())
        assertEquals(emptyList(), mine.members(a))
        assertNull(mine.move(a, null, null))
        mine.rename(a, "Again").issued()
        assertEquals("CAgainB", names())
        assertEquals("1a", mine.told(a))
        mine.setFirstNumber(a, 500).issued()
        assertEquals(500, mine.all().getValue(a).firstNumber)
    }

    @Test
    fun whatIsNoNameNorNumberIsRefused() = test {
        val id = make("Evening", "1a")
        assertFailsWith<IllegalArgumentException> { mine.create(" ") }
        assertFailsWith<IllegalArgumentException> { mine.rename(id, "") }
        listOf(0, -1, 1_000_000).forEach { assertFailsWith<IllegalArgumentException> { mine.setFirstNumber(id, it) } }
        device.fields.write("playlist/profile/$id", mapOf(FIRST_NUMBER to OverlayValue.Integer(-4))).issued()
        assertEquals(1, mine.all().getValue(id).firstNumber)
    }

    /** As its favourites: its channels go with it, those of the others stay. */
    @Test
    fun aDeletedSourceLeavesTheListAndTakesItsChannels() = test {
        val id = make("Evening", "1a 2a 1b 2b")
        device.sources.delete("source-1")
        assertEquals("2a 2b", mine.told(id))
        assertEquals(setOf(item("2a"), item("2b")), mine.all().getValue(id).order.keys)
        assertEquals(emptyList(), device.allEntries().filter { "source-1" in it.element && it.recordId != "deleted_sources" })
    }

    /** Written on two devices, exchanged in any order: the rows are those the journal already merges. */
    @Test
    fun twoDevicesEndWithTheSameList() = test {
        val other = OverlayTestDevice("device-b", io)
        try {
            val id = make("Evening", "1a 1b")
            other.receive(device.allFields(), device.allEntries())
            val theirs = other.editor.profile("profile").playlists
            listOf(device, other).forEach { it.now += 1.milliseconds }
            mine.add(id, channels("2a")).issued()
            mine.rename(id, "Mine").issued()
            theirs.remove(id, listOf(item("1a"))).issued()
            theirs.add(id, channels("2b")).issued()

            val sent = device.allFields() to device.allEntries()
            device.receive(other.allFields(), other.allEntries())
            other.receive(sent.first, sent.second)

            assertEquals("1b 2a 2b", mine.told(id))
            assertEquals(mine.told(id), theirs.told(id))
            assertEquals(mine.all(), theirs.all())
        } finally {
            other.close()
        }
    }

    /** To play what is in them is free; the group of what plays from one leads back to it. */
    @Test
    fun aChildGivesItsPinToChangeItsLists() = test {
        device.insertChild("small")
        val theirs = device.editor.profile("small").playlists
        assertEquals(true, theirs.isLocked(pass = null))
        assertEquals(true, theirs.isLocked(PinPass("profile")), "the PIN of another profile")
        assertEquals(false, theirs.isLocked(PinPass("small")))
        assertEquals(false, mine.isLocked(pass = null))
    }

    @Test
    fun aListIsFoundAgainByItsKey() {
        for (id in listOf("evening", "a/b%2F")) assertEquals(id, EffectivePlaylist.idOf(EffectivePlaylist(id, "Evening", emptyList()).key))
        for (key in listOf("favourites", Country("BE").encode(), PersonalGroup("evening").encode(), "playlist", "playlist/a/b")) assertNull(EffectivePlaylist.idOf(key), key)
    }
}
