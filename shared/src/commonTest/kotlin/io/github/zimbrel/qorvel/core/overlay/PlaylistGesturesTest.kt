package io.github.zimbrel.qorvel.core.overlay

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/** Fictive values only. */
class PlaylistGesturesTest {
    private var state = OverlayState()
    private var at = 1_000L
    private val all = listOf("one-fhd" to "one", "one-hd" to "one", "b" to null, "c" to null, "d" to null)
    private var delivered = all

    private val sources get() = listOf(
        IndexedSource("S", 1, emptyList(), delivered.mapIndexed { order, (key, line) ->
            IndexedChannel(DeliveredChannel(key, null, order.toLong(), country = null, theme = null, variantKey = line, variantRank = order), "Delivered $key", null, null, isAdult = false, quality = null)
        }),
    )
    private val gestures get() = PlaylistGestures(state, "P", sources)

    private fun of(key: String) = Channel("S", key)

    private fun write(changes: List<RecordChange>) {
        at++
        var counter = 0
        val standing = state.entries.filter { it.removedAtMillis == null }
        val elements = changes.filterIsInstance<RecordChange.Element>().flatMap { change ->
            val its = standing.filter { it.recordId == change.recordId && it.element == change.element }
            if (change.isIn) listOf(OverlaySetEntry(change.recordId, change.element, Hlc(at, counter++, "a"), null)) else its.map { it.copy(removedAtMillis = at) }
        }
        state = state.mergedWith(changes.filterIsInstance<RecordChange.Field>().map { OverlayField(it.recordId, it.field, it.value, Hlc(at, counter++, "a")) }, elements)
    }

    private fun ListGesture?.made(): ListGesture = assertNotNull(this).also { write(it.changes) }

    private val lists get() = state.listOf("P", sources).playlists
    private fun keysOf(id: String) = lists.single { it.id == id }.channels.map { it.channel.key }

    private fun make(id: String, vararg keys: String) = gestures.create(id, "Named $id", keys.map(::of)).made()

    @Test
    fun aPlaylistComesAfterTheOthersAndGoesWhenItsMakingIsTakenBack() {
        make("x", "c", "one-fhd")
        val second = make("y")
        assertEquals(listOf("x", "y"), lists.map { it.id })
        assertEquals(listOf("c", "one-fhd"), keysOf("x"))
        write(second.undo)
        assertEquals(listOf("x"), lists.map { it.id })
        assertFailsWith<IllegalArgumentException> { gestures.create("z", " ", emptyList()) }
    }

    @Test
    fun aLineIsAddedOnceAndLastAndAddingItIsTakenBack() {
        make("x", "one-hd", "b", "c")
        assertEquals(emptyList(), gestures.add("x", listOf(of("one-fhd"))).made().changes, "another quality of it is there")
        write(gestures.remove("x", listOf(of("c")))!!.changes)
        val before = state
        val add = gestures.add("x", listOf(of("d"))).made()
        write(gestures.add("x", listOf(of("c")))!!.changes)
        assertEquals(listOf("one-fhd", "b", "d", "c"), keysOf("x"), "past the place it had")
        state = before
        write(add.changes)
        write(add.undo)
        assertEquals(listOf("one-fhd", "b"), keysOf("x"))
    }

    @Test
    fun aLineGoesWithItsQualitiesAndComesBackWhereItWas() {
        make("x", "one-hd", "b", "one-fhd", "c")
        val remove = gestures.remove("x", listOf(of("one-fhd"))).made()
        assertEquals(listOf("b", "c"), keysOf("x"))
        write(remove.undo)
        assertEquals(listOf("one-fhd", "b", "c"), keysOf("x"))
        assertNull(gestures.remove("x", listOf(of("d"))))
    }

    @Test
    fun aChannelMovesBesideTheFirstQualityOfAnother() {
        make("x", "b", "one-hd", "c", "one-fhd")
        val move = gestures.moveChannels("x", listOf(of("b")), after = of("one-fhd"), before = of("c")).made()
        assertEquals(listOf("one-fhd", "b", "c"), keysOf("x"))
        write(move.undo)
        assertEquals(listOf("b", "one-fhd", "c"), keysOf("x"))
        assertNull(gestures.moveChannels("x", listOf(of("b")), after = of("c"), before = of("one-fhd")))
        assertNull(gestures.moveChannels("x", listOf(of("d")), after = null, before = null))
    }

    @Test
    fun oneThatIsNoLongerDeliveredStaysAndCanBeMovedAndTakenOutButNotAdded() {
        make("x", "b", "c")
        delivered = all.filter { it.first != "b" }
        assertEquals(listOf(true, false), lists.single().channels.map { it.isMissing })
        write(gestures.moveChannels("x", listOf(of("b")), after = of("c"), before = null)!!.changes)
        assertEquals(listOf("c", "b"), keysOf("x"))
        write(gestures.remove("x", listOf(of("b")))!!.changes)
        assertEquals(listOf("c"), keysOf("x"))
        assertNull(gestures.add("x", listOf(of("b"))))
    }

    @Test
    fun aNameANumberAndAPlaceAreTakenBack() {
        listOf("x", "y", "z").forEach { make(it) }
        val rename = gestures.rename("x", "Other").made()
        val number = gestures.setFirstNumber("x", 100).made()
        val move = gestures.move("x", after = "y", before = "z").made()
        assertEquals(listOf("y", "x", "z"), lists.map { it.id })
        assertEquals("Other" to 100, lists[1].let { it.name to it.firstNumber })
        listOf(rename, number, move).forEach { write(it.undo) }
        assertEquals(listOf("x", "y", "z"), lists.map { it.id })
        assertEquals("Named x" to 1, lists[0].let { it.name to it.firstNumber })
        assertFailsWith<IllegalArgumentException> { gestures.setFirstNumber("x", 0) }
    }

    @Test
    fun aDeletedPlaylistComesBackWithItsChannelsAndNothingIsWrittenOnItMeanwhile() {
        make("x", "c", "b")
        val delete = gestures.delete("x").made()
        assertEquals(emptyList(), lists)
        listOf(gestures.rename("x", "Again"), gestures.setFirstNumber("x", 2), gestures.add("x", listOf(of("d"))), gestures.move("x", null, null), gestures.delete("x")).forEach(::assertNull)
        write(delete.undo)
        assertEquals(listOf("c", "b"), keysOf("x"))
    }
}
