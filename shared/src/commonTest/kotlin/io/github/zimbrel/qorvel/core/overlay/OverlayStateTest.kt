package io.github.zimbrel.qorvel.core.overlay

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class OverlayStateTest {

    @Test
    fun theMergeIsCommutativeAssociativeAndIdempotent() {
        val random = Random(SEED)
        var deletions = 0
        repeat(3_000) {
            val (a, b, c) = List(3) { random.nextState() }
            assertEquals(a + b, b + a)
            assertEquals((a + b) + c, a + (b + c))
            assertEquals(a, a + a)
            assertEquals(a, a + OverlayState())
            if ((a + b).elementsOf(DELETED).isNotEmpty()) deletions++
        }
        assertTrue(deletions > 100, "sources deleted in $deletions rounds alone")
    }

    /** Whatever each received at once, twice or late, all that hold every write show the same. */
    @Test
    fun devicesThatReceivedTheSameWritesInAnyOrderEndAlike() {
        val random = Random(SEED)
        repeat(300) {
            val fields = List(random.nextInt(12)) { random.nextField() }
            val entries = List(random.nextInt(12)) { random.nextEntry() }
            val ends = List(3) {
                val writes = (fields + fields.take(3)).map<OverlayField, Any> { it } + entries + entries.take(3)
                writes.shuffled(random).chunked(1 + random.nextInt(5)).fold(OverlayState()) { state, batch ->
                    state.mergedWith(batch.filterIsInstance<OverlayField>(), batch.filterIsInstance<OverlaySetEntry>())
                }
            }
            assertEquals(1, ends.toSet().size)
        }
    }

    @Test
    fun itsTextNamesNothingTheUserDid() {
        val state = OverlayState().mergedWith(
            listOf(OverlayField("hidden/P", "name", OverlayValue.Text("secret"), Hlc(1, 0, "a"))),
            listOf(OverlaySetEntry("favorites/P", "channel/S/secret", Hlc(1, 0, "a"), null)),
        )
        assertEquals("OverlayState(1 records, 1 sets)", state.toString())
    }

    /** The writes of a device come in any parts: the key of one index is never to be read with the digest of another. */
    @Test
    fun anIndexIsThereOnceAllOfItIsOfOneClockValue() {
        fun written(id: String, at: Long) = SourceIndexContent(Attachment(id, "key", "sha", 1, 2), "digest", 3, "author").fields()
            .map { (field, value) -> OverlayField("source_index/S", field, value, Hlc(at, 0, "a")) }

        val former = OverlayState().mergedWith(written("former", 1), emptyList())
        assertEquals("former", former.indexOf("S")?.attachment?.id)
        assertNull(former.indexOf("T"))
        val later = written("later", 2)
        later.forEach { assertNull(former.mergedWith(listOf(it), emptyList()).indexOf("S"), it.field) }
        val unknown = OverlayField("source_index/S", "of_a_later_version", OverlayValue.Integer(1), Hlc(9, 0, "a"))
        assertEquals("later", former.mergedWith(later + unknown, emptyList()).indexOf("S")?.attachment?.id)
    }

    @Test
    fun theSourcesAndTheProfilesComeInTheOrderTheyWereMade() {
        fun source(id: String, at: Long) = SourceContent("Source $id", null, null, 0, 1, null, at).fields().map { (field, value) -> OverlayField("source/$id", field, value, Hlc(1, 0, "a")) }
        fun profile(id: String, at: Long) = ProfileContent("Profile $id", false, null, null, null, null, null, null, null, at).fields()
            .map { (field, value) -> OverlayField("profile/$id", field, value, Hlc(1, 0, "a")) }

        val half = OverlayField("source/half", "name", OverlayValue.Text("Half"), Hlc(1, 0, "a"))
        val state = OverlayState().mergedWith(source("b", 2) + source("c", 1) + source("a", 2) + profile("q", 1) + profile("p", 1) + half, emptyList())
        assertEquals(listOf("c", "a", "b"), state.sources().keys.toList())
        assertEquals(listOf("p", "q"), state.profiles().keys.toList())
    }

    private companion object {
        const val SEED = 18
        val DELETED = OverlayRecord.DeletedSources.encode()

        operator fun OverlayState.plus(other: OverlayState) = mergedWith(other.fields, other.entries)

        /** Drawn from few values, so that two states write the same fields, share additions and are about a source the other deleted. */
        fun Random.nextState() = OverlayState().mergedWith(List(nextInt(5)) { nextField() }, List(nextInt(5)) { nextEntry() })

        fun Random.nextHlc() = Hlc(nextLong(2), nextInt(2), "d${nextInt(2)}")

        fun Random.nextField() = OverlayField(
            listOf("channel_meta/S/a", "channel_meta/T/a", "order/P/favorites").random(this),
            listOf("name", "channel/S/a", "channel/T/a").random(this),
            when (nextInt(3)) {
                0 -> OverlayValue.Cleared
                1 -> OverlayValue.Integer(nextLong(2))
                else -> OverlayValue.Text(nextInt(2).toString())
            },
            nextHlc(),
        )

        fun Random.nextEntry(): OverlaySetEntry {
            val removedAt = nextLong(4).takeIf { it > 0 }
            if (nextInt(8) == 0) return OverlaySetEntry(DELETED, listOf("S", "T").random(this), Hlc(0, 0, ""), removedAt)
            return OverlaySetEntry(listOf("favorites/P", "hidden/P").random(this), listOf("channel/S/a", "channel/T/a", "country/BE").random(this), nextHlc(), removedAt)
        }
    }
}
