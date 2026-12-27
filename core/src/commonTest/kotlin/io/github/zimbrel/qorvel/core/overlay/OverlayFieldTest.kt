package io.github.zimbrel.qorvel.core.overlay

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class OverlayFieldTest {

    private fun name(value: String, time: Long, counter: Int = 0, device: String = "device-a") =
        OverlayField("record", "name", OverlayValue.Text(value), Hlc(time, counter, device))

    private fun assertWins(winner: OverlayField, loser: OverlayField) {
        assertEquals(winner, winner.mergedWith(loser))
        assertEquals(winner, loser.mergedWith(winner))
    }

    @Test
    fun theLatestWriteWinsWhicheverComesFirst() {
        assertWins(name("new", time = 2), name("old", time = 1, counter = 9))
        assertWins(name("new", time = 1, counter = 1), name("old", time = 1, device = "device-b"))
    }

    @Test
    fun theDeviceBreaksATie() = assertWins(name("b", time = 1, device = "device-b"), name("a", time = 1))

    @Test
    fun aClearedFieldWinsOverAnOlderValue() =
        assertWins(OverlayField("record", "name", OverlayValue.Cleared, Hlc(2, 0, "device-a")), name("old", time = 1))

    @Test
    fun theValueBreaksATieOfOneDevice() {
        val hlc = Hlc(1, 0, "device-a")
        val ordered = listOf(
            OverlayValue.Cleared,
            OverlayValue.Integer(-1),
            OverlayValue.Integer(7),
            OverlayValue.Text(""),
            OverlayValue.Text("📺"),
            // Above the previous one by UTF-16 code unit, below it by code point.
            OverlayValue.Text("Ａ"),
        ).map { OverlayField("record", "name", it, hlc) }
        for (i in ordered.indices) for (j in 0..i) assertWins(ordered[i], ordered[j])
    }

    @Test
    fun theMergeIsCommutativeAssociativeAndIdempotent() {
        val random = Random(SEED)
        repeat(20_000) {
            val (a, b, c) = List(3) { random.nextField() }
            assertEquals(a.mergedWith(b), b.mergedWith(a), "$a, $b")
            assertEquals(a.mergedWith(b).mergedWith(c), a.mergedWith(b.mergedWith(c)), "$a, $b, $c")
            assertEquals(a, a.mergedWith(a))
        }
    }

    @Test
    fun twoFieldsAreNeverMergedTogether() {
        val field = name("a", time = 1)
        assertFailsWith<IllegalArgumentException> { field.mergedWith(field.copy(field = "logo")) }
        assertFailsWith<IllegalArgumentException> { field.mergedWith(field.copy(recordId = "other")) }
    }

    private companion object {
        const val SEED = 6

        /** Drawn from few values, so that ties of every kind come up. */
        fun Random.nextField() = OverlayField(
            "record",
            "name",
            when (nextInt(3)) {
                0 -> OverlayValue.Cleared
                1 -> OverlayValue.Integer(nextLong(2))
                else -> OverlayValue.Text(nextInt(2).toString())
            },
            Hlc(nextLong(2), nextInt(2), "device-${nextInt(2)}"),
        )
    }
}
