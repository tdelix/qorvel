package io.github.zimbrel.qorvel.core.sync

import io.github.zimbrel.qorvel.core.db.FIXED_INSTANT
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes

class ImportTurnsTest {
    private val televisions = setOf("a", "b", "c")

    private fun mayBegin(own: String, afterMinutes: Int, chosen: String? = null, among: Set<String> = televisions): Boolean {
        val now = FIXED_INSTANT + afterMinutes.minutes
        val next = ImportTurns(own, among, chosen).next(FIXED_INSTANT, now)
        assertTrue(next >= now)
        return next == now
    }

    @Test
    fun aSingleTelevisionNeverWaits() = assertTrue((0..200).all { mayBegin("b", it, among = setOf("b")) })

    /** A clock ahead by minutes, or an import that lasts, does not make two of them meet. */
    @Test
    fun noTwoTelevisionsBeginWithinTenMinutes() = listOf(null, "a", "b").forEach { chosen ->
        val begin = (0..300).flatMap { minute -> televisions.filter { mayBegin(it, minute, chosen) }.map { minute to it } }
        televisions.forEach { own -> assertTrue(begin.any { it.second == own }) }
        for ((minute, own) in begin) for ((other, its) in begin) {
            // The one that was chosen has the first minutes for itself, up to the end.
            if (own != its && minute >= ImportTurns.FIRST.inWholeMinutes && other >= minute) assertTrue(other - minute >= 10, "$own at $minute, $its at $other")
        }
    }

    @Test
    fun theChosenOneGoesFirstAndAloneForAWhile() {
        assertTrue((0 until 15).all { mayBegin("c", it, chosen = "c") })
        assertEquals(emptyList(), (0 until 30).filter { mayBegin("a", it, chosen = "c") || mayBegin("b", it, chosen = "c") })
        assertTrue(mayBegin("a", 30, chosen = "c"))
    }

    /** Revoked, or a phone: nobody would import. */
    @Test
    fun oneThatIsNoTelevisionOfTheHouseholdCountsForNothing() = assertTrue(mayBegin("a", 0, chosen = "gone"))

    @Test
    fun theNextTurnIsWhenItMayBegin() {
        val now = FIXED_INSTANT + 7.minutes
        listOf("a" to 45, "b" to 15, "c" to 30).forEach { (own, minutes) ->
            val next = ImportTurns(own, televisions, null).next(FIXED_INSTANT, now)
            assertEquals(FIXED_INSTANT + minutes.minutes, next)
            assertEquals(next, ImportTurns(own, televisions, null).next(FIXED_INSTANT, next))
        }
    }
}
