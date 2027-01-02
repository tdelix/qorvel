package io.github.zimbrel.qorvel.core.overlay

import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The tables of the app and [OverlayState], which the web holds in memory, make the same of the same writes. */
class OverlayStateOfTheTablesTest {

    @Test
    fun whateverIsReceivedBothHoldTheSame() = runTest {
        val random = Random(SEED)
        var deletions = 0
        repeat(25) { round ->
            OverlayTestDevice("device-a", StandardTestDispatcher(testScheduler)).use { device ->
                var state = OverlayState()
                repeat(20) {
                    val fields = List(random.nextInt(4)) { random.nextField() }
                    val entries = List(random.nextInt(4)) { random.nextEntry() }
                    device.receive(fields, entries)
                    state = state.mergedWith(fields, entries)
                    assertEquals(device.allFields(), state.fields, "round $round")
                    assertEquals(device.allEntries(), state.entries, "round $round")
                }
                if (state.elementsOf(DELETED).isNotEmpty()) deletions++
            }
        }
        assertTrue(deletions in 5..24, "a source deleted in $deletions rounds")
    }

    private companion object {
        const val SEED = 18
        val DELETED = OverlayRecord.DeletedSources.encode()

        fun Random.nextHlc() = Hlc(nextLong(1, 4), nextInt(2), "d${nextInt(2)}")

        /** The address of a logo among them, which the tables hold encrypted. */
        fun Random.nextField() = OverlayField(
            listOf("channel_meta/S/a", "channel_meta/T/a", "order/P/favorites", "order/P/group/S/g", "profile/P", "layout/Q", "child_sources/P", "source_twins/S", "source_twins/U").random(this),
            listOf("name", "logo", "channel/S/a", "channel/T/a", "ranking/S", "source_country/T/BE", "allowed/S", "merged/S", "merged/T").random(this),
            when (nextInt(3)) {
                0 -> OverlayValue.Cleared
                1 -> OverlayValue.Integer(nextLong(2))
                else -> OverlayValue.Text("https://example.invalid/${nextInt(2)}")
            },
            nextHlc(),
        )

        fun Random.nextEntry(): OverlaySetEntry {
            val removedAt = nextLong(4).takeIf { it > 0 }
            if (nextInt(20) == 0) return OverlaySetEntry(DELETED, listOf("S", "T").random(this), Hlc(0, 0, ""), removedAt)
            if (nextInt(20) == 0) return OverlaySetEntry("deleted_profiles", listOf("P", "Q").random(this), Hlc(0, 0, ""), removedAt)
            return OverlaySetEntry(
                listOf("favorites/P", "hidden/P").random(this), listOf("channel/S/a", "channel/T/a", "country/S", "source_country/S/BE", "shown_theme/T/news").random(this), nextHlc(), removedAt,
            )
        }
    }
}
