package io.github.zimbrel.qorvel.tv.search

import io.github.zimbrel.qorvel.core.db.ListedProgramme
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.CountryTheme
import io.github.zimbrel.qorvel.core.overlay.EffectiveChannel
import io.github.zimbrel.qorvel.core.sources.MovieEntry
import io.github.zimbrel.qorvel.tv.movies.MoviesFound
import io.github.zimbrel.qorvel.tv.movies.ShelvedMovie
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Test

/** The parts the programmes found are shown in, by what each is at the time it is shown. */
class FoundPartsTest {

    private val now = Instant.parse("2026-07-10T18:41:00Z")
    private val replay = EffectiveChannel("Replay", 1, CountryTheme(null, null), true, 7)
    private val live = EffectiveChannel("Live", 2, CountryTheme(null, null), false, null)

    private fun line(title: String, from: Int, to: Int, on: EffectiveChannel = replay) =
        FoundLine(Channel("s", "${on.number}"), on, ListedProgramme(now + from.minutes, now + to.minutes, title))

    private val lines = listOf(
        line("later", 120, 180), line("soon", 10, 60), line("last night", -600, -540), line("on", -20, 30), line("on too", -40, 10, live),
        line("over", -90, -30, live), line("just over", -60, -5),
    )

    private fun List<FoundPart>.named() = map { part -> part.part to part.lines.map { (it as FoundLine).programme.title } }

    @Test
    fun onThenToSeeAgainThenToComeWithoutWhatIsGone() {
        assertEquals(
            listOf(
                SearchPart.ON_AIR to listOf("on too", "on"),
                SearchPart.REPLAY to listOf("just over", "last night"),
                SearchPart.TO_COME to listOf("soon", "later"),
            ),
            partsAt(lines, now).named(),
        )
    }

    /** As time goes by: what ends goes to see again, or away; what starts is on. */
    @Test
    fun eachLineChangesPartWithTheTime() {
        assertEquals(
            listOf(
                SearchPart.ON_AIR to listOf("soon"),
                SearchPart.REPLAY to listOf("on", "just over", "last night"),
                SearchPart.TO_COME to listOf("later"),
            ),
            partsAt(lines, now + 40.minutes).named(),
        )
    }

    /** Each part is a tab, which stays in its place with nothing in it. */
    @Test
    fun aPartWithNothingIsKeptEmptyInItsPlace() {
        assertEquals(
            listOf(SearchPart.ON_AIR to 2, SearchPart.REPLAY to 0, SearchPart.TO_COME to 2),
            partsAt(lines.filter { it.programme.stop > now }, now).map { it.part to it.lines.size },
        )
        assertEquals(listOf(0, 0, 0), partsAt(lines.filter { it.details == live }, now + 1.hours).map { it.lines.size })
    }

    @Test
    fun theMoviesComeLastAndHaveNoPartWithoutACatalogue() {
        val film = ShelvedMovie(MovieEntry("1", "Film", null, "mkv"), null)
        assertEquals(listOf(SearchPart.ON_AIR, SearchPart.REPLAY, SearchPart.TO_COME), partsAt(lines, now).map { it.part })
        assertEquals(FoundPart(SearchPart.MOVIES, listOf(FoundMovie(film))), partsAt(lines, now, MoviesFound(listOf(film))).last())
        assertEquals("none that answers", FoundPart(SearchPart.MOVIES, emptyList()), partsAt(lines, now, MoviesFound(emptyList())).last())
        val unread = partsAt(lines, now, MoviesFound(emptyList(), isRead = false))
        assertEquals(listOf(UnreadMovies), unread.last().lines)
        assertEquals(setOf(3), findsOf(unread, emptyList()).offers)
        assertEquals(emptySet<Int>(), findsOf(partsAt(lines, now, MoviesFound(listOf(film))), emptyList()).offers)
    }

    @Test
    fun theSeriesComeAfterTheMoviesAndAreThereWithoutThem() {
        val film = ShelvedMovie(MovieEntry("1", "Film", null, "mkv"), null)
        val series = ShelvedMovie(MovieEntry("1", "Series", null, ""), null)
        val both = partsAt(lines, now, MoviesFound(listOf(film)), MoviesFound(listOf(series)))
        assertEquals(SearchPart.entries, both.map { it.part })
        assertEquals(listOf(FoundMovie(film)) to listOf(FoundSeries(series)), both[3].lines to both[4].lines)
        assertEquals(FoundPart(SearchPart.SERIES, listOf(FoundSeries(series))), partsAt(lines, now, movies = null, MoviesFound(listOf(series))).last())
        val unread = MoviesFound(emptyList(), isRead = false)
        assertEquals("only the series were never read", setOf(4), findsOf(partsAt(lines, now, MoviesFound(listOf(film)), unread), emptyList()).offers)
        assertEquals(setOf(3, 4), findsOf(partsAt(lines, now, unread, unread), emptyList()).offers)
        assertEquals(4, findsOf(both, emptyList(), opensOn = SearchPart.SERIES).leads)
    }
}
