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

    /** The same episode in two languages, under two keys. */
    @Test
    fun anEpisodeIsNotFollowedByItself() {
        fun numbered(key: String, season: Int, number: Int?) = EpisodeEntry(key, season, number, "", null, "mkv")
        val twice = listOf(numbered("1a", 1, 1), numbered("1b", 1, 1), numbered("2a", 1, 2), numbered("2b", 1, 2), numbered("na", 2, null), numbered("nb", 2, null))
        assertEquals(listOf("2a", "2a", "na", "na", "nb", null), twice.map { EpisodeOrder.after(twice, it.key)?.key })
        assertNull(EpisodeOrder.after(twice.take(2), "1a"))
    }

    /** Begun, a special is gone on with; once seen, the series is where it was. */
    @Test
    fun aSpecialDoesNotChangeWhereTheSeriesIs() {
        fun toWatch(vararg seen: String, resumes: Map<String, MovieResume> = emptyMap(), of: List<EpisodeEntry> = episodes) = EpisodeOrder.toWatch(of, last = "s1", seen.toSet(), resumes)?.key
        assertEquals("s1", toWatch())
        assertEquals("s1", toWatch("s1", "11", resumes = mapOf("s1" to MovieResume(60_000, null, 1))))
        assertEquals("11", toWatch("s1"))
        assertEquals("12", toWatch("s1", "11"))
        assertEquals("31", toWatch("s1", "11", resumes = mapOf("31" to MovieResume(60_000, null, 1))))
        assertEquals("s2", toWatch("s1", of = episodes.take(2)))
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
