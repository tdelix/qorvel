package io.github.zimbrel.qorvel.core.overlay

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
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
