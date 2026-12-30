package io.github.zimbrel.qorvel.core.db

import app.cash.sqldelight.db.QueryResult
import io.github.zimbrel.qorvel.core.model.SourceAddress
import io.github.zimbrel.qorvel.core.model.SourceType
import io.github.zimbrel.qorvel.core.profile.ProfileStore
import io.github.zimbrel.qorvel.core.sources.SeriesEntry
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.time.Duration.Companion.minutes

class EpisodeResumeStoreTest {

    private val driver = inMemoryDriver()
    private val database = createDatabase(driver)
    private val clock = SettableClock()
    private val sources = SourceStore(database, clock)
    private var ids = 0
    private val profiles = ProfileStore(database, clock, newId = { "profile-${++ids}" }).apply { ensureDefault() }
    private val me = profiles.current().id
    private val other = checkNotNull(profiles.create("Other"))
    private val source = sources.add(SourceType.XTREAM, "Fictive", SourceAddress("example.invalid"))
    private val elsewhere = sources.add(SourceType.XTREAM, "Elsewhere", SourceAddress("example.invalid"))
    private val now get() = clock.instant.toEpochMilliseconds()

    @AfterTest
    fun closeDriver() = driver.close()

    private fun test(body: suspend TestScope.(EpisodeResumeStore) -> Unit) =
        runTest { body(EpisodeResumeStore(database, clock, StandardTestDispatcher(testScheduler))) }

    @Test
    fun eachEpisodeHasItsOwnPlaceAndTheLastOneWatchedIsThatOfTheSeries() = test { store ->
        assertNull(store.last(me, source, "s"))
        store.write(me, source, "s", "e1", 60_000, 2_400_000)
        val first = MovieResume(60_000, 2_400_000, now)
        clock.instant += 1.minutes
        store.write(me, source, "s", "e2", 90_000, null)

        assertEquals(first, store.read(me, source, "s", "e1"))
        assertEquals(mapOf("e1" to first, "e2" to MovieResume(90_000, null, now)), store.ofSeries(me, source, "s").first())
        assertEquals("e2", store.last(me, source, "s"))

        store.write(me, source, "s", "e1", 70_000, 2_400_000)
        assertEquals("e1", store.last(me, source, "s"))
        assertNull(store.last(me, source, "another"))
    }

    @Test
    fun whenAnEpisodeWasLastSeenToItsEndIsKnownForTheProfileThatSawIt() = test { store ->
        store.writeSeen(me, source, "s", "e1")
        val first = now
        clock.instant += 1.minutes
        assertEquals(first, store.seenAt(me, source, "s", "e1"))
        store.writeSeen(me, source, "s", "e1")
        assertEquals(now, store.seenAt(me, source, "s", "e1"))
        assertNull(store.seenAt(me, source, "s", "e2"))
        assertNull(store.seenAt(other, source, "s", "e1"))
    }

    /** It stays one of those seen, while it is watched again as well, for the profile that saw it alone. */
    @Test
    fun anEpisodeSeenIsKnownAsOneAndDoesNotResume() = test { store ->
        assertEquals(emptySet(), store.seenOf(me, source, "s").first())
        store.write(me, source, "s", "e1", 60_000, 2_400_000)
        store.writeSeen(me, source, "s", "e1")
        assertNull(store.read(me, source, "s", "e1"))
        assertEquals("e1", store.last(me, source, "s"))
        store.writeSeen(me, source, "s", "e2")
        assertEquals("e2", store.last(me, source, "s"))

        store.write(me, source, "s", "e1", 60_000, 2_400_000)
        store.writeSeen(me, source, "s", "e1")
        assertEquals(setOf("e1", "e2"), store.seenOf(me, source, "s").first())
        assertEquals(emptySet(), store.seenOf(other, source, "s").first() + store.seenOf(me, elsewhere, "s").first() + store.seenOf(me, source, "t").first())
    }

    @Test
    fun theSeriesBegunAreThoseOfTheCatalogueTheLastOneFirst() = test { store ->
        for (key in listOf("1", "2", "3")) database.seriesQueries.replace(source, key, "Series $key", "c", null, null, null, null, null, null)
        database.seriesQueries.replace(elsewhere, "1", "Series elsewhere", null, null, null, null, null, null, null)
        for ((profile, of, key) in listOf(Triple(me, source, "1"), Triple(me, source, "3"), Triple(me, source, "gone"), Triple(me, elsewhere, "1"), Triple(other, source, "2"))) {
            clock.instant += 1.minutes
            store.write(profile, of, key, "e", 60_000, 600_000)
        }
        store.writeSeen(me, source, "1", "e")

        val begun = store.begun(me, source).first()
        assertEquals(listOf(SeriesEntry("1", "Series 1", "c"), SeriesEntry("3", "Series 3", "c")), begun.map { it.series })
        assertEquals(listOf(null, 60_000L), begun.map { it.resume?.positionMs })
        assertEquals(listOf("Series 2"), store.begun(other, source).first().map { it.series.name })
    }

    /** What was seen of its episodes and where they stopped stay; one that is watched makes it one of those begun again. */
    @Test
    fun aSeriesTakenAwayKeepsItsEpisodesAndComesBackInItsPlace() = test { store ->
        for (key in listOf("1", "2", "3")) {
            database.seriesQueries.replace(source, key, "Series $key", "c", null, null, null, null, null, null)
            clock.instant += 1.minutes
            store.writeSeen(me, source, key, "e1")
            store.write(me, source, key, "e2", 60_000, 600_000)
            store.write(other, source, key, "e1", 60_000, 600_000)
        }
        suspend fun begun(profile: String) = store.begun(profile, source).first().map { it.series.key }
        val last = LastWatched("e2", now - 1.minutes.inWholeMilliseconds)

        assertEquals(last, store.take(me, source, "2"))
        assertEquals(listOf("3", "1"), begun(me))
        assertEquals(listOf("3", "2", "1"), begun(other))
        assertNull(store.last(me, source, "2"))
        assertEquals(setOf("e1"), store.seenOf(me, source, "2").first())
        assertEquals(setOf("e2"), store.ofSeries(me, source, "2").first().keys)
        assertNull(store.take(me, source, "2"))

        clock.instant += 1.minutes
        store.putBack(me, source, "2", last)
        assertEquals(listOf("3", "2", "1"), begun(me))
        assertEquals("e2", store.last(me, source, "2"))

        store.take(me, source, "2")
        store.write(me, source, "2", "e3", 60_000, 600_000)
        store.putBack(me, source, "2", last)
        assertEquals("e3", store.last(me, source, "2"))
        assertEquals(listOf("2", "3", "1"), begun(me))
    }

    @Test
    fun deletingTheSourceOrTheProfileDeletesTheirsAndOnlyThem() = test { store ->
        for ((profile, of) in listOf(me to source, other to source, me to elsewhere, other to elsewhere)) {
            store.writeSeen(profile, of, "s", "seen")
            store.write(profile, of, "s", "e", 60_000, 600_000)
        }

        sources.delete(source)
        assertEquals(listOf(me to elsewhere, other to elsewhere).toSet(), rows("episode_resume"))
        assertEquals(rows("episode_resume"), rows("series_watched"))
        assertEquals(rows("episode_resume"), rows("episode_seen"))
        profiles.delete(other)
        assertEquals(setOf(me to elsewhere), rows("episode_resume"))
        assertEquals(setOf(me to elsewhere), rows("series_watched"))
        assertEquals(setOf(me to elsewhere), rows("episode_seen"))
    }

    @Test
    fun aWriteForASourceOrAProfileThatIsGoneWritesNothing() = test { store ->
        sources.delete(elsewhere)
        store.write(me, elsewhere, "s", "e", 60_000, 600_000)
        store.write("nobody", source, "s", "e", 60_000, 600_000)
        store.writeSeen(me, elsewhere, "s", "e")
        store.writeSeen("nobody", source, "s", "e")
        assertEquals(emptySet(), rows("episode_resume") + rows("series_watched") + rows("episode_seen"))
    }

    private fun rows(table: String): Set<Pair<String, String>> = driver.executeQuery(null, "SELECT profile_id, source_id FROM $table", { cursor ->
        QueryResult.Value(buildSet { while (cursor.next().value) add(cursor.getString(0)!! to cursor.getString(1)!!) })
    }, 0).value
}
