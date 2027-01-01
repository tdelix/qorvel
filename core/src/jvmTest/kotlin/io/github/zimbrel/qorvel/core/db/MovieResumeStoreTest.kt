package io.github.zimbrel.qorvel.core.db

import app.cash.sqldelight.db.QueryResult
import io.github.zimbrel.qorvel.core.model.SourceAddress
import io.github.zimbrel.qorvel.core.model.SourceType
import io.github.zimbrel.qorvel.core.profile.ProfileStore
import io.github.zimbrel.qorvel.core.sources.MovieEntry
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class MovieResumeStoreTest {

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

    @AfterTest
    fun closeDriver() = driver.close()

    private fun test(body: suspend TestScope.(MovieResumeStore) -> Unit) =
        runTest { body(MovieResumeStore(database, clock, StandardTestDispatcher(testScheduler))) }

    @Test
    fun aResumeReadsBackAndAnotherWriteReplacesIt() = test { store ->
        store.write(me, source, "21", 90_000, 7_200_000)
        assertEquals(MovieResume(90_000, 7_200_000, FIXED_INSTANT.toEpochMilliseconds()), store.read(me, source, "21"))
        clock.instant += kotlin.time.Duration.parse("1m")
        store.write(me, source, "21", 150_000, null)
        assertEquals(MovieResume(150_000, null, (FIXED_INSTANT + kotlin.time.Duration.parse("1m")).toEpochMilliseconds()), store.read(me, source, "21"))
        assertEquals(1L, count("movie_resume"))
    }

    @Test
    fun eachProfileHasItsOwnAndSeeingOneLeavesTheOther() = test { store ->
        store.write(me, source, "21", 60_000, 600_000)
        store.write(other, source, "21", 120_000, 600_000)
        assertEquals(60_000L, store.read(me, source, "21")?.positionMs)
        assertEquals(120_000L, store.read(other, source, "21")?.positionMs)
        store.writeSeen(me, source, "21")
        assertNull(store.read(me, source, "21"))
        assertEquals(120_000L, store.read(other, source, "21")?.positionMs)
        assertEquals(listOf("$me 21"), seen())
    }

    @Test
    fun whenAMovieWasLastSeenToItsEndIsKnownForTheProfileThatSawIt() = test { store ->
        assertNull(store.seenAt(me, source, "21"))
        store.writeSeen(me, source, "21")
        clock.instant += kotlin.time.Duration.parse("1m")
        store.write(me, source, "21", 60_000, 600_000)
        assertEquals(FIXED_INSTANT.toEpochMilliseconds(), store.seenAt(me, source, "21"))
        store.writeSeen(me, source, "21")
        assertEquals(clock.instant.toEpochMilliseconds(), store.seenAt(me, source, "21"))
        assertNull(store.seenAt(other, source, "21"))
    }

    private fun seen(): List<String> = listOf(me, other).flatMap { profile -> database.movieSeenQueries.selectByProfile(profile).executeAsList().map { "$profile ${it.movie_key}" } }

    /** Begun again, it stays one that was seen; only taken out of those begun, it never was. */
    @Test
    fun aMovieIsSeenOnceItsEndIsThereAndThenStaysSo() = test { store ->
        store.write(me, source, "21", 60_000, 600_000)
        store.take(me, source, "21")
        assertEquals(emptyList(), seen())
        store.writeSeen(me, source, "21")
        store.write(me, source, "21", 90_000, 600_000)
        assertEquals(listOf("$me 21"), seen())
        assertEquals(90_000L, store.read(me, source, "21")?.positionMs)
        clock.instant += kotlin.time.Duration.parse("1m")
        store.writeSeen(me, source, "21")
        assertEquals(clock.instant.toEpochMilliseconds(), database.movieSeenQueries.selectOne(me, source, "21").executeAsOne())
        store.writeSeen(me, elsewhere, "21")
        sources.delete(source)
        store.writeSeen(me, source, "21")
        store.writeSeen("nobody", elsewhere, "21")
        assertEquals(1L, count("movie_seen"))
        assertEquals(listOf("$me 21"), seen())
    }

    /** Taken out of those begun, it starts from the beginning; put back, it is where it was among them, unless it was begun again. */
    @Test
    fun aMovieTakenAwayIsNoLongerBegunAndComesBackInItsPlace() = test { store ->
        for (key in listOf("1", "2", "3")) {
            database.movieQueries.replace(source, key, "Film $key", "c", null, "mkv", null, null, null, null, null)
            clock.instant += kotlin.time.Duration.parse("1m")
            store.write(me, source, key, 60_000, 600_000)
            store.write(other, source, key, 70_000, 600_000)
        }
        suspend fun begun(profile: String) = store.begun(profile, source).first().map { it.movie.key }
        val was = checkNotNull(store.read(me, source, "2"))

        assertEquals(was, store.take(me, source, "2"))
        assertNull(store.read(me, source, "2"))
        assertEquals(listOf("3", "1"), begun(me))
        assertEquals(listOf("3", "2", "1"), begun(other))
        assertNull(store.take(me, source, "2"))

        clock.instant += kotlin.time.Duration.parse("1m")
        store.putBack(me, source, "2", was)
        assertEquals(was, store.read(me, source, "2"))
        assertEquals(listOf("3", "2", "1"), begun(me))

        store.take(me, source, "2")
        store.write(me, source, "2", 90_000, 600_000)
        store.putBack(me, source, "2", was)
        assertEquals(90_000L, store.read(me, source, "2")?.positionMs)
        assertEquals(listOf("2", "3", "1"), begun(me))
        sources.delete(source)
        store.putBack(me, source, "1", was)
        assertEquals(0L, count("movie_resume"))
    }

    @Test
    fun deletingTheSourceOrTheProfileDeletesTheirResumesAndOnlyThem() = test { store ->
        store.write(me, source, "21", 60_000, 600_000)
        store.write(other, source, "21", 60_000, 600_000)
        store.write(me, elsewhere, "21", 60_000, 600_000)
        for ((profile, of) in listOf(me to source, other to source, me to elsewhere)) store.writeSeen(profile, of, "seen in $of")
        sources.delete(source)
        assertEquals(listOf(me to elsewhere), rows())
        assertEquals(listOf("$me seen in $elsewhere"), seen())
        store.write(other, elsewhere, "5", 60_000, 600_000)
        store.writeSeen(other, elsewhere, "5")
        profiles.delete(other)
        assertEquals(listOf(me to elsewhere), rows())
        assertEquals(1L, count("movie_seen"))
    }

    @Test
    fun aWriteForASourceOrAProfileThatIsGoneWritesNothing() = test { store ->
        sources.delete(elsewhere)
        store.write(me, elsewhere, "21", 60_000, 600_000)
        store.write("nobody", source, "21", 60_000, 600_000)
        assertEquals(0L, count("movie_resume"))
    }

    @Test
    fun theMoviesBegunAreThoseOfTheCatalogueTheLastOneFirst() = test { store ->
        for (key in listOf("1", "2", "3")) database.movieQueries.replace(source, key, "Film $key", "c", null, "mkv", null, null, null, null, null)
        database.movieQueries.replace(elsewhere, "1", "Film elsewhere", null, null, "mkv", null, null, null, null, null)
        for ((profile, of, key) in listOf(Triple(me, source, "1"), Triple(me, source, "3"), Triple(me, source, "gone"), Triple(me, elsewhere, "1"), Triple(other, source, "2"))) {
            clock.instant += kotlin.time.Duration.parse("1m")
            store.write(profile, of, key, 60_000, if (key == "3") null else 600_000)
        }
        val begun = store.begun(me, source).first()
        assertEquals(listOf(MovieEntry("3", "Film 3", "c", "mkv"), MovieEntry("1", "Film 1", "c", "mkv")), begun.map { it.movie })
        assertEquals(listOf(null, 600_000L), begun.map { it.resume.durationMs })
        assertEquals(listOf("Film 2"), store.begun(other, source).first().map { it.movie.name })
        store.writeSeen(me, source, "3")
        assertEquals(listOf("Film 1"), store.begun(me, source).first().map { it.movie.name })
    }

    @Test
    fun noAddressNorAccountIdentifierIsStored() = test { store ->
        store.write(me, source, "21", 60_000, 600_000)
        val columns = driver.executeQuery(null, "SELECT name FROM pragma_table_info('movie_resume')", { cursor ->
            val names = mutableListOf<String>()
            while (cursor.next().value) names += cursor.getString(0).orEmpty()
            QueryResult.Value(names)
        }, 0).value
        assertEquals(listOf("profile_id", "source_id", "movie_key", "position_ms", "duration_ms", "updated_at"), columns)
        assertEquals(emptyList(), columns.filter { Regex("user|pass|url|address|direct").containsMatchIn(it) })
    }

    private fun rows(): List<Pair<String, String>> = database.movieResumeQueries.run {
        listOf(me, other).flatMap { id -> selectLatest(id, 10).executeAsList().map { it.profile_id to it.source_id } }
    }

    private fun count(table: String): Long = driver.executeQuery(null, "SELECT count(*) FROM $table", { cursor ->
        cursor.next()
        QueryResult.Value(cursor.getLong(0)!!)
    }, 0).value
}
