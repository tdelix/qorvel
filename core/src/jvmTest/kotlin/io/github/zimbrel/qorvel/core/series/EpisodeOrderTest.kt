package io.github.zimbrel.qorvel.core.series

import io.github.zimbrel.qorvel.core.sources.EpisodeEntry
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class EpisodeOrderTest {

    private val episodes = listOf(episode("s1", 0), episode("s2", 0), episode("11", 1), episode("12", 1), episode("31", 3))

    private fun episode(key: String, season: Int) = EpisodeEntry(key, season, null, "", null, "mkv")

    @Test
    fun anEpisodeIsFollowedInItsSeasonThenByTheNextSeasonThereIs() {
        assertEquals(listOf("12", "31", null), listOf("11", "12", "31").map { EpisodeOrder.after(episodes, it)?.key })
        assertNull(EpisodeOrder.after(episodes, "gone"))
    }

    @Test
    fun theSpecialsDoNotLeadToTheFirstSeason() {
        assertEquals(listOf("s2", null), listOf("s1", "s2").map { EpisodeOrder.after(episodes, it)?.key })
    }

    @Test
    fun oneGoesOnWithTheLastEpisodeUntilItIsSeen() {
        fun toWatch(last: String?, vararg seen: String) = EpisodeOrder.toWatch(episodes, last, seen.toSet())?.key
        assertEquals("12", toWatch("12", "11"))
        assertEquals("31", toWatch("12", "11", "12"))
        assertEquals("31", toWatch("31", "31"))
    }

    @Test
    fun aSeriesNeverWatchedBeginsWithItsFirstEpisodeThatIsNoSpecial() {
        assertEquals("11", EpisodeOrder.toWatch(episodes, last = null, seen = emptySet())?.key)
        assertEquals("11", EpisodeOrder.toWatch(episodes, last = "gone", seen = setOf("gone"))?.key)
        assertEquals("s1", EpisodeOrder.toWatch(episodes.take(2), last = null, seen = emptySet())?.key)
        assertNull(EpisodeOrder.toWatch(emptyList(), last = null, seen = emptySet()))
    }
}
