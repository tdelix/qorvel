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
        val twice = listOf(titled("1a", 1, "Le départ VF"), titled("1b", 1, "Le départ"), titled("2a", 2, "Le retour"), titled("2b", 2, "Le retour"), titled("na", null, "", season = 2), titled("nb", null, "", season = 2))
        assertEquals(listOf("2a", "2a", "na", "na", "nb", null), twice.map { EpisodeOrder.after(twice, it.key)?.key })
        assertNull(EpisodeOrder.after(twice.take(2), "1a"))
    }

    private fun titled(key: String, number: Int?, title: String, season: Int = 1) = EpisodeEntry(key, season, number, title, null, "mkv")

    private fun List<EpisodeEntry>.nextOf(vararg keys: String) = keys.map { EpisodeOrder.after(this, it)?.key }

    @Test
    fun theNextOneIsInTheLanguageOfTheOneBefore() {
        val inEach = listOf(
            titled("1f", 1, "Alpha S01E01 VF"), titled("1o", 1, "Alpha S01E01 VOSTFR"),
            titled("2o", 2, "Alpha S01E02 VOSTFR"), titled("2f", 2, "Alpha S01E02 VF"),
            titled("1f2", 1, "FR - Le retour", season = 2), titled("1o2", 1, "The Return [VOSTFR]", season = 2),
            titled("2f2", 2, "FR - La fin", season = 2),
        )
        assertEquals(listOf("2f", "2o", "1o2", "1f2", "2f2", "2f2", null), inEach.nextOf("1f", "1o", "2o", "2f", "1f2", "1o2", "2f2"))
        assertEquals("2o", EpisodeOrder.toWatch(inEach, last = "1o", seen = setOf("1o"), emptyMap())?.key)
        assertEquals("1o2", EpisodeOrder.toWatch(inEach, last = null, seen = setOf("1f", "2o"), emptyMap())?.key)
    }

    /** Neither the language wanted nor a word on it: the first one there is. */
    @Test
    fun withoutItsLanguageTheFirstVersionFollows() {
        val some = listOf(titled("1f", 1, "Un VF"), titled("1o", 1, "Un VOSTFR"), titled("2m", 2, "Deux MULTI"), titled("2e", 2, "Deux VOSTFR"), titled("3a", 3, "Trois"), titled("3b", 3, "Trois"))
        assertEquals(listOf("2m", "2e", "3a", "3a"), some.nextOf("1f", "1o", "2m", "2e"))
        val unsaid = listOf(titled("1", 1, "Le retour"), titled("1o", 1, "The Return VOSTFR"), titled("2o", 2, "The End VOSTFR"), titled("2", 2, "La fin"))
        assertEquals(listOf("2", "2o", null, null), unsaid.nextOf("1", "1o", "2o", "2"))
        val near = listOf(titled("1", 1, "Un VFF"), titled("2o", 2, "Deux VO"), titled("2f", 2, "Deux TRUEFRENCH"))
        assertEquals(listOf("2f"), near.nextOf("1"))
    }

    /** A provider that gives one number to all of a season: only the title tells what is the same. */
    @Test
    fun aSeasonUnderOneNumberIsFollowedThrough() {
        fun season(vararg titles: String) = titles.mapIndexed { index, title -> titled("$index", 1, title) }
        assertEquals(listOf("1", "2", null), season("Le départ", "La nuit", "Le retour").nextOf("0", "1", "2"))
        assertEquals(listOf("1", "2", null), season("Alpha S01E01", "Alpha S01E02", "Alpha S01E03").nextOf("0", "1", "2"))
        assertEquals(listOf("1", "2", null), season("Alpha", "Alpha", "Alpha").nextOf("0", "1", "2"), "nothing tells them apart, nor that they are the same")
        assertEquals(listOf("1", "2", null), season("", "", "").nextOf("0", "1", "2"))
        // Each in two languages, one language after the other.
        assertEquals(listOf("1", null, "3", null), season("Le départ VF", "Le retour VF", "Le départ VOSTFR", "Le retour VOSTFR").nextOf("0", "1", "2", "3"))
        assertEquals(listOf("1", null), season("Le départ VF", "The Return VOSTFR").nextOf("0", "1"), "the languages alone do not say so")
    }

    /** One number given twice by mistake, in a season that is numbered. */
    @Test
    fun twoEpisodesUnderOneNumberAreTwoWithoutMoreToSayTheyAreOne() {
        val mistaken = listOf(titled("1", 1, "Le départ"), titled("2", 2, "La nuit"), titled("3", 2, "Le retour"), titled("4", 4, "S01E04 VF"), titled("5", 4, "S01E05 VOSTFR"))
        assertEquals(listOf("2", "3", "4", "5", null), mistaken.nextOf("1", "2", "3", "4", "5"))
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
