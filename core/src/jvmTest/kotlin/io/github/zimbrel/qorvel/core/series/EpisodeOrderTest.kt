package io.github.zimbrel.qorvel.core.series

import io.github.zimbrel.qorvel.core.db.MovieResume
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
        fun toWatch(last: String?, vararg seen: String) = EpisodeOrder.toWatch(episodes, last, seen.toSet(), emptyMap())?.key
        assertEquals("12", toWatch("12", "11"))
        assertEquals("31", toWatch("12", "11", "12"))
        assertEquals("31", toWatch("31", "31"))
    }

    @Test
    fun aSeriesNeverWatchedBeginsWithItsFirstEpisodeThatIsNoSpecial() {
        assertEquals("11", EpisodeOrder.toWatch(episodes, last = null, seen = emptySet(), emptyMap())?.key)
        assertEquals("11", EpisodeOrder.toWatch(episodes, last = "gone", seen = setOf("gone"), emptyMap())?.key)
        assertEquals("s1", EpisodeOrder.toWatch(episodes.take(2), last = null, seen = emptySet(), emptyMap())?.key)
        assertNull(EpisodeOrder.toWatch(emptyList(), last = null, seen = emptySet(), emptyMap()))
    }

    /** What was watched last is forgotten, and not what was begun or seen. */
    @Test
    fun withoutTheLastOneItGoesOnWithTheOneBegunLast() {
        val resumes = mapOf("11" to MovieResume(60_000, null, 5), "12" to MovieResume(60_000, null, 9), "31" to MovieResume(60_000, null, 7), "gone" to MovieResume(60_000, null, 10))
        assertEquals("12", EpisodeOrder.toWatch(episodes, last = null, seen = setOf("31"), resumes)?.key)
        assertEquals("12", EpisodeOrder.toWatch(episodes, last = "gone", seen = setOf("12"), resumes)?.key)
        assertEquals("11", EpisodeOrder.toWatch(episodes, last = "11", seen = emptySet(), resumes)?.key)
    }

    @Test
    fun withoutTheLastOneNorAnyBegunItFollowsTheFurthestOneSeen() {
        fun toWatch(vararg seen: String) = EpisodeOrder.toWatch(episodes, last = null, seen.toSet(), emptyMap())?.key
        assertEquals("31", toWatch("s1", "12"))
        assertEquals("12", toWatch("11", "s2"))
        assertEquals("31", toWatch("11", "31"))
        assertEquals("11", toWatch("s1"), "the specials lead nowhere")
    }
}
