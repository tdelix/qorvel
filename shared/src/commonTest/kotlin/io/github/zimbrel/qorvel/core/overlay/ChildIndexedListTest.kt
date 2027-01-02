package io.github.zimbrel.qorvel.core.overlay

import io.github.zimbrel.qorvel.core.classify.AdultDetector
import kotlin.test.Test
import kotlin.test.assertEquals

/** What whoever has the published indexes alone shows a child's profile, `P`, and an adult's, `Q`, of a source that a parent refused. Fictive values only. */
class ChildIndexedListTest {
    private var state = OverlayState()
    private var at = 1_000L
    private val sources = listOf("S", "T").mapIndexed { rank, id ->
        val channels = listOf("1", "2", "3").mapIndexed { order, key -> IndexedChannel(DeliveredChannel("${id.lowercase()}$key", "g", order.toLong(), "FR", "news"), "Name $id$key", null, null, isAdult = false, quality = null) }
        IndexedSource(id, rank.toLong(), listOf(IndexedGroup("g", "Group $id", 0, isAdult = false)), channels)
    }

    init {
        listOf("P" to 1L, "Q" to 0L).forEach { (id, isChild) -> write("profile/$id", "name" to OverlayValue.Text(id), "is_child" to OverlayValue.Integer(isChild), "created_at" to OverlayValue.Integer(1)) }
        listOf("P", "Q").forEach { profile ->
            // Of T, one that is gone and one that is there on each side of one of S.
            write("playlist/$profile/L", "name" to OverlayValue.Text("Evening"), "position" to OverlayValue.Text("V"), "first_number" to OverlayValue.Integer(1))
            listOf("channel/T/gone", "channel/T/t1", "channel/S/s1", "channel/S/lost").forEach { put("playlist/$profile/L", it) }
            listOf("channel/T/t2", "group/T/other", "channel/S/s2", "country/BE").forEach { put("hidden/$profile", it) }
        }
    }

    private fun write(record: String, vararg fields: Pair<String, OverlayValue>) {
        at++
        state = state.mergedWith(fields.map { (field, value) -> OverlayField(record, field, value, Hlc(at, 0, "a")) }, emptyList())
    }

    private fun put(record: String, element: String) {
        state = state.mergedWith(emptyList(), listOf(OverlaySetEntry(record, element, Hlc(++at, 0, "a"), null)))
    }

    private fun answer(sourceId: String, isAllowed: Boolean) = write("child_sources/P", "allowed/$sourceId" to OverlayValue.Integer(if (isAllowed) 1 else 0))

    private fun shown(profile: String) = state.listOf(profile, sources).groups.flatMapTo(HashSet()) { group -> group.channels.map { it.channel.key } }

    private fun playlist(profile: String) = state.listOf(profile, sources).playlists.single().channels.map { "${it.number} ${it.channel.encode()}" }

    private fun hidden(profile: String) = state.hiddenOf(profile, sources, AdultDetector(emptyList(), emptyList(), emptyList())).map { it.item.encode() }

    @Test
    fun aRefusedSourceIsInNothingThatAChildIsShown() {
        assertEquals(setOf("s1", "s3", "t1", "t3"), shown("P"))
        assertEquals(listOf("1 channel/T/gone", "2 channel/T/t1", "3 channel/S/s1", "4 channel/S/lost"), playlist("P"), "nobody answered yet")

        answer("T", isAllowed = false)

        assertEquals(setOf("s1", "s3"), shown("P"))
        assertEquals(setOf("s1", "s3", "t1", "t3"), shown("Q"))
        assertEquals(listOf("3 channel/S/s1", "4 channel/S/lost"), playlist("P"), "the numbers stay what they were")
        assertEquals(listOf("channel/S/s2", "country/BE"), hidden("P"))
        assertEquals(listOf("channel/T/t2", "channel/S/s2", "group/T/other", "country/BE"), hidden("Q"))
        assertEquals(4, playlist("Q").size)
    }

    @Test
    fun aRefusedSourceWhoseIndexIsNotReadLeavesNoEmptyPlace() {
        answer("T", isAllowed = false)

        assertEquals(listOf("3 channel/S/s1", "4 channel/S/lost"), state.listOf("P", sources.take(1)).playlists.single().channels.map { "${it.number} ${it.channel.encode()}" })
    }

    @Test
    fun theChannelsOfARefusedSourceThatAHiddenCountryCoversAreNotToldEither() {
        listOf("P", "Q").forEach { put("hidden/$it", "country/FR") }
        answer("T", isAllowed = false)

        assertEquals(listOf("s3"), state.coveredOf("P", sources).map { it.channel.key })
        assertEquals(listOf("s3", "t3"), state.coveredOf("Q", sources).map { it.channel.key })
    }

    @Test
    fun aRefusalOfAnAdultsProfileClosesNothing() {
        write("child_sources/Q", "allowed/T" to OverlayValue.Integer(0))

        assertEquals(4, playlist("Q").size)
    }
}
