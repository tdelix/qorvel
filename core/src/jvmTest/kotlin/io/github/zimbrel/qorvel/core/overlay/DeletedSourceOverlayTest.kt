package io.github.zimbrel.qorvel.core.overlay

import io.github.zimbrel.qorvel.core.model.SourceType
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertFailsWith
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Instant

/** What becomes of the user's changes of a source once it is deleted, here and on the other devices. */
class DeletedSourceOverlayTest {

    private val testScope = TestScope()
    private val io = StandardTestDispatcher(testScope.testScheduler)
    private val a = OverlayTestDevice("device-a", io)
    private val b = OverlayTestDevice("device-b", io)

    @AfterTest
    fun closeDrivers() = listOf(a, b).forEach { it.close() }

    private fun test(body: suspend TestScope.() -> Unit) = testScope.runTest { body() }

    /** A gesture of every type on source [id], from two profiles, some taken back. */
    private suspend fun OverlayTestDevice.organise(id: String) {
        val channel = Delivered(Channel(id, "c"), "Channel", "http://logo.invalid/c.png")
        val removed = Delivered(Channel(id, "r"), "Removed")
        val group = Delivered(ProviderGroup(id, "g"), "Group")
        editor.household.correctChannel(channel, GroupCorrection.Name("Mine")).issued()
        editor.household.correctGroup(group, GroupCorrection.Name("Mine")).issued()
        listOf("one", "two").map(editor::profile).forEach { profile ->
            profile.hide(channel).issued()
            profile.hide(group).issued()
            listOf(channel, removed).forEach { profile.addFavourite(it).issued() }
            profile.removeFavourite(removed.item).issued()
            profile.place(OrderContainer.Favourites, channel.item, "V").issued()
            profile.place(OrderContainer.Groups, group.item, "V").issued()
            profile.place(group.item, channel.item, "V").issued()
            profile.addMembers(GROUP, listOf(channel)).issued()
        }
    }

    /** What no source owns: it outlives them all. */
    private suspend fun OverlayTestDevice.organiseTheRest() = listOf("one", "two").map(editor::profile).forEach { profile ->
        profile.hide(Country("BE")).issued()
        profile.place(OrderContainer.Groups, Country("BE"), "V").issued()
        profile.renameGroup(GROUP, "Mine").issued()
    }

    private suspend fun OverlayTestDevice.rows(): Set<Any> = allFields() + allEntries()

    private fun OverlayTestDevice.marks() = allEntries().filter { it.recordId == MARKS }

    @Test
    fun theChangesOfADeletedSourceGoInBothTablesAndEveryProfileAndNoOtherDoes() = test {
        // Near names: one holds the other, or has it as a key.
        val others = listOf("source-10", "a/source-1", "source-1/a", "SOURCE-1", "source")
        a.organiseTheRest()
        others.forEach { a.organise(it) }
        a.editor.household.correctChannel(Delivered(Channel("source", "source-1"), "Near"), GroupCorrection.Name("Mine")).issued()
        a.editor.profile("source-1").hide(Delivered(Channel("source", "source-1"), "Near")).issued()
        val kept = a.rows()
        a.organise("source-1")
        assertEquals(23, (a.rows() - kept).size, "every type of row is there to delete")

        a.sources.delete("source-1")

        assertEquals(kept, a.rows() - a.marks().toSet())
        assertEquals(listOf("source-1"), a.marks().map { it.element })
    }

    @Test
    fun aSourceWhoseIdentifierHoldsSeparatorsGoesAlone() = test {
        listOf("x", "channel/x/y", "x%2F").forEach { a.organise(it) }

        a.sources.delete("x")
        assertEquals(setOf("channel/x/y", "x%2F"), a.rows().sources())

        a.sources.delete("channel/x/y")
        assertEquals(setOf("x%2F"), a.rows().sources())
        assertEquals(2, a.marks().size, "a mark is not a row of its source")
    }

    private fun Set<Any>.sources(): Set<String> = flatMap { row ->
        when (row) {
            is OverlayField -> sourcesOf(row.recordId, row.field)
            is OverlaySetEntry -> sourcesOf(row.recordId, row.element)
            else -> emptyList()
        }
    }.toSet()

    @Test
    fun theSourceItsChangesAndItsMarkGoTogetherOrNotAtAll() = test {
        val id = a.sources.add(SourceType.STALKER, "Source", null)
        a.organise(id)
        val before = a.rows()
        listOf("INSERT" to "overlay_set", "DELETE" to "overlay_set", "DELETE" to "overlay_field", "DELETE" to "source").forEach { (event, table) ->
            a.failOn(event, table)

            assertFails("$event on $table") { a.sources.delete(id) }

            a.driver.execute(null, "DROP TRIGGER fail_here", 0)
            assertEquals(before, a.rows(), "$event on $table")
            assertNotNull(a.sources.get(id))
        }

        a.sources.delete(id)
        assertNull(a.sources.get(id))
        assertEquals(a.marks().toSet<Any>(), a.rows())
    }

    @Test
    fun aDeviceWhoseTimeIsWrongDeletesAndMarksTheSameWay() = test {
        a.organise("source")
        a.now = OverlayTestDevice.BUILD - 1.milliseconds
        a.sources.delete("source")
        b.now = Instant.fromEpochMilliseconds(Hlc.MAX_PHYSICAL_MILLIS) + 1.days
        b.sources.delete("source")
        b.sources.delete("source")

        assertEquals(1, a.rows().size)
        assertEquals(a.rows(), b.rows(), "one row, whichever device and however often")
    }

    @Test
    fun aDeviceThatHasNotSeenTheDeletionCannotUndoIt() = test {
        a.organise("source")
        a.organiseTheRest()
        b.receive(a.allFields(), a.allEntries())
        a.sources.delete("source")
        val after = a.rows()
        b.now += 30.days
        b.organise("source")

        a.receive(b.allFields(), b.allEntries())

        assertEquals(emptySet(), a.rows().sources())
        assertEquals(after.size, a.rows().size)
        assertEquals(1, a.marks().size)
    }

    @Test
    fun theMarkTakesTheRowsAwayOnTheOtherDeviceWhereverItComes() = test {
        a.organise("source")
        val fields = a.allFields()
        val entries = a.allEntries()
        a.sources.delete("source")
        val mark = a.marks()
        val orders = listOf<suspend (OverlayTestDevice) -> Unit>(
            { it.receive(fields, entries); it.receive(emptyList(), mark) },
            { it.receive(emptyList(), mark); it.receive(fields, entries) },
            { it.receive(fields, entries + mark) },
            { it.receive(fields, mark + entries) },
        )

        orders.forEachIndexed { index, deliver ->
            OverlayTestDevice("device-$index", io).use { device ->
                deliver(device)
                assertEquals(mark.toSet<Any>(), device.rows(), "order $index")
            }
        }
    }

    /** Nothing writes one; if it came all the same, every deletion would be undone by it, the tag being always the same. */
    @Test
    fun aRemovalOfTheMarkChangesNothing() = test {
        a.organise("source")
        b.sources.delete("source")
        val mark = b.marks().single()

        a.receive(emptyList(), listOf(mark.copy(removedAtMillis = 1)))
        assertEquals(setOf<Any>(mark), a.rows())
        a.receive(emptyList(), listOf(mark, mark.copy(removedAtMillis = 2)))
        assertEquals(setOf<Any>(mark), a.rows())
        assertFailsWith<IllegalArgumentException> { a.sets.remove(MARKS, listOf("source")) }
    }

    @Test
    fun aGestureThatComesAfterTheDeletionWritesNothingAboutTheSource() = test {
        a.sources.delete("source")
        a.organise("source")
        assertEquals(a.marks().toSet<Any>(), a.rows())

        // Of two sources, the other one is served.
        val profile = a.editor.profile("one")
        val members = listOf("source", "other").map { Delivered(Channel(it, "c"), "Channel") }
        val (group, result) = profile.createGroup("Mine", "V", members)
        result.issued()
        assertEquals(setOf(Channel("other", "c")), profile.members(group))
        assertEquals("Mine", profile.groups().getValue(group).name)
    }

    @Test
    fun aSourceTakenBackLeavesNoTraceAndADeletedOneNeverReturnsUnderItsIdentifier() = test {
        val id = a.sources.add(SourceType.STALKER, "Source", null)
        a.organise(id)

        a.sources.discard(id)

        assertNull(a.sources.get(id))
        assertEquals(emptySet(), a.rows())
        val next = a.sources.add(SourceType.STALKER, "Source", null)
        assertNotEquals(id, next)
    }

    private companion object {
        val GROUP = PersonalGroup("mine")
        val MARKS = OverlayRecord.DeletedSources.encode()
    }
}
