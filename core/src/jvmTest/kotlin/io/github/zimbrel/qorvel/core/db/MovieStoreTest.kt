package io.github.zimbrel.qorvel.core.db

import app.cash.sqldelight.db.QueryResult
import io.github.zimbrel.qorvel.core.model.SourceAddress
import io.github.zimbrel.qorvel.core.model.SourceType
import io.github.zimbrel.qorvel.core.search.SearchQuery
import io.github.zimbrel.qorvel.core.secret.AesGcmCipher
import io.github.zimbrel.qorvel.core.secret.CipherSecretVault
import io.github.zimbrel.qorvel.core.secret.SecretVault
import io.github.zimbrel.qorvel.core.sources.MovieEntry
import io.github.zimbrel.qorvel.core.sources.ReadCategory
import io.github.zimbrel.qorvel.core.sources.ReadMovie
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.asFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlin.time.measureTimedValue

class MovieStoreTest {

    private val driver = inMemoryDriver()
    private val database = createDatabase(driver)
    private val testScope = TestScope()
    private val io = StandardTestDispatcher(testScope.testScheduler)
    private val sealing = CipherSecretVault.memoryOnly(AesGcmCipher.sessionKey(), io)
    private var decrypted = 0
    private val vault = object : SecretVault by sealing {
        override suspend fun decrypt(cipher: ByteArray): String = sealing.decrypt(cipher).also { decrypted++ }
    }
    private val clock = FixedClock(FIXED_INSTANT)
    private val store = MovieStore(database, vault, clock, io)
    private val sources = SourceStore(database, clock)
    private val sourceId = sources.add(SourceType.XTREAM, "Fictive", SourceAddress("example.invalid"))

    @AfterTest
    fun closeDriver() = driver.close()

    private fun test(body: suspend TestScope.() -> Unit) = testScope.runTest { body() }

    @Test
    fun aCatalogueReadsBackWithItsFiveFields() = test {
        val written = store.write(sourceId, CATEGORIES, MOVIES.asFlow())

        assertEquals(MovieWrite(stored = 4, refused = 0), written)
        assertEquals(CATEGORIES, store.categories(sourceId))
        assertEquals(listOf(DRAMA_ONE, DRAMA_TWO), moviesOf(sourceId, "21"))
        assertEquals(listOf(COMEDY), moviesOf(sourceId, "22"))
        assertEquals(listOf(UNSORTED), moviesOf(sourceId, null))
        assertEquals("http://posters.fictive.example/one.jpg", moviesOf(sourceId, "21").first().posterUrl)
    }

    @Test
    fun aSearchFindsTheTitlesThatHoldTheTextWhateverItsCaseAndStopsAtItsLimit() = test {
        store.write(
            sourceId, CATEGORIES,
            listOf(ReadMovie("1", "The Zebra", "21", null, "mkv"), ReadMovie("2", "zeBRa 2", null, null, "mp4"), ReadMovie("3", "Other", "21", null, "mkv")).asFlow(),
        )

        assertEquals(listOf("1", "2"), store.search(sourceId, "ZEBRA").map { it.key })
        assertEquals(1, store.search(sourceId, "zebra", limit = 1).size)
        assertEquals(emptyList(), store.search(sourceId, "nothing"))
    }

    @Test
    fun aSearchTreatsPercentAndUnderscoreAsPlainCharacters() = test {
        store.write(
            sourceId, CATEGORIES,
            listOf(ReadMovie("1", "100% Fictive", null, null, "mkv"), ReadMovie("2", "Plain", null, null, "mkv"), ReadMovie("3", "a_b", null, null, "mkv")).asFlow(),
        )

        assertEquals(listOf("1"), store.search(sourceId, "%").map { it.key })
        assertEquals(listOf("3"), store.search(sourceId, "_").map { it.key })
        assertEquals(emptyList(), store.search("another-source", "plain"))
    }

    @Test
    fun aMovieIsReadByItsKeyAndAnotherSourceHasNoneOfIt() = test {
        val other = sources.add(SourceType.XTREAM, "Other", SourceAddress("other.invalid"))
        store.write(sourceId, CATEGORIES, MOVIES.asFlow())

        assertEquals(DRAMA_ONE.entry(), store.movie(sourceId, "2001"))
        assertNull(store.movie(sourceId, "9999"))
        assertNull(store.movie(other, "2001"))
    }

    @Test
    fun theSameCatalogueWrittenAgainChangesNothing() = test {
        store.write(sourceId, CATEGORIES, MOVIES.asFlow())
        suspend fun read() = listOf("21", "22", null).map { moviesOf(sourceId, it) } + listOf(store.categories(sourceId))
        val before = read()

        store.write(sourceId, CATEGORIES, MOVIES.asFlow())

        assertEquals(before, read())
        assertEquals(4L, count("movie"))
        assertEquals(0L, count("movie_import"))
    }

    @Test
    fun aMovieTheListNoLongerHasIsGoneAndAMovedOneFollowsItsCategory() = test {
        store.write(sourceId, CATEGORIES, MOVIES.asFlow())

        store.write(sourceId, CATEGORIES, listOf(DRAMA_ONE.copy(categoryKey = "22"), COMEDY).asFlow())

        assertEquals(emptyList(), moviesOf(sourceId, "21"))
        assertEquals(listOf(COMEDY, DRAMA_ONE.copy(categoryKey = "22")).sortedBy { it.name }, moviesOf(sourceId, "22"))
        assertEquals(emptyList(), moviesOf(sourceId, null))
    }

    @Test
    fun anEmptyButValidListRetiresTheCatalogueOfBefore() = test {
        store.write(sourceId, CATEGORIES, MOVIES.asFlow())

        assertEquals(MovieWrite(0, 0), store.write(sourceId, emptyList(), emptyList<ReadMovie>().asFlow()))

        assertEquals(emptyList(), store.categories(sourceId))
        assertEquals(0L, count("movie"))
    }

    @Test
    fun aWriteCutShortLeavesTheCatalogueOfBeforeAsItWas() = test {
        store.write(sourceId, CATEGORIES, MOVIES.asFlow())
        val before = dump()
        // More than a batch before the cut: some of the new list is staged when the stream stops.
        val cut: Flow<ReadMovie> = flow {
            repeat(1_200) { emit(DRAMA_ONE.copy(key = "n$it", name = "New $it")) }
            throw IllegalStateException("the stream stopped")
        }

        assertFailsWith<IllegalStateException> { store.write(sourceId, emptyList(), cut) }

        assertEquals(before, dump())
        assertEquals(CATEGORIES, store.categories(sourceId))
        assertEquals(0L, count("movie_import"))
    }

    @Test
    fun noAccountIdentifierNorAddressIsStored() = test {
        // What a panel may put in a movie: the account in the name or the category are the provider's own text, not ours to read.
        store.write(sourceId, CATEGORIES, MOVIES.asFlow())

        val text = dump()
        val poster = "http://posters.fictive.example/one.jpg"
        listOf("://", "http", "posters.fictive").forEach { assertFalse(text.contains(it), it) }
        assertFalse(text.contains(hex(poster)), "the bytes of the poster")
        // No column can hold an account or an address but the encrypted poster.
        val columns = listOf("movie", "movie_category", "movie_import").flatMap { columnsOf(it) }
        assertEquals(emptyList(), columns.filter { Regex("user|pass|url|address|source_url|direct").containsMatchIn(it) })
        // The poster is there, encrypted: it reads back.
        assertEquals(poster, moviesOf(sourceId, "21").first().posterUrl)
        assertTrue(text.contains("X'"))
    }

    @Test
    fun deletingTheSourceDeletesItsCatalogueAndOnlyIt() = test {
        val other = sources.add(SourceType.XTREAM, "Other", SourceAddress("other.invalid"))
        store.write(sourceId, CATEGORIES, MOVIES.asFlow())
        store.write(other, CATEGORIES, listOf(COMEDY).asFlow())

        sources.delete(sourceId)

        assertEquals(emptyList(), store.categories(sourceId))
        assertEquals(emptyList(), moviesOf(sourceId, "21"))
        assertEquals(CATEGORIES, store.categories(other))
        assertEquals(listOf(COMEDY), moviesOf(other, "22"))
        assertEquals(0L, count("movie_import"))
    }

    @Test
    fun aWriteForASourceThatIsGoneWritesNothing() = test {
        sources.delete(sourceId)

        assertNull(store.write(sourceId, CATEGORIES, MOVIES.asFlow()))

        assertEquals(0L, count("movie"))
        assertEquals(0L, count("movie_category"))
        assertEquals(0L, count("movie_import"))
    }

    @Test
    fun aMovieHoldingTooMuchTextIsRefusedAndAHugePosterIsDropped() = test {
        val tooLong = DRAMA_ONE.copy(key = "big", name = "x".repeat(ChannelLimits.MAX_OTHER_LENGTH))
        val hugePoster = DRAMA_TWO.copy(posterUrl = "http://posters.fictive.example/" + "p".repeat(ChannelLimits.MAX_ADDRESS_LENGTH))

        val written = store.write(sourceId, CATEGORIES, listOf(tooLong, hugePoster, COMEDY).asFlow())

        assertEquals(MovieWrite(stored = 2, refused = 1), written)
        assertEquals(listOf(hugePoster.copy(posterUrl = null)), moviesOf(sourceId, "21"))
        assertEquals(emptyList(), moviesOf(sourceId, "21").filter { it.key == "big" })
    }

    /** The text of a movie is bounded as that of a channel: the key, the name and the category together. */
    @Test
    fun theTextOfAMovieIsBoundedToTheLimitAndNotBeyond() = test {
        val room = ChannelLimits.MAX_OTHER_LENGTH - "k1".length - "21".length
        val atLimit = ReadMovie("k1", "n".repeat(room), "21", null, "mkv")
        val over = ReadMovie("k2", "n".repeat(room + 1), "21", null, "mkv")

        val written = store.write(sourceId, CATEGORIES, listOf(atLimit, over).asFlow())

        assertEquals(MovieWrite(stored = 1, refused = 1), written)
        assertEquals(listOf("k1"), moviesOf(sourceId, "21").map { it.key })
        assertEquals(atLimit.entry(), store.movie(sourceId, "k1"))
        assertNull(store.movie(sourceId, "k2"))
    }

    @Test
    fun aKeyDeliveredTwiceKeepsItsLastMovie() = test {
        val written = store.write(sourceId, CATEGORIES, listOf(DRAMA_ONE, DRAMA_ONE.copy(name = "Renamed")).asFlow())

        assertEquals(MovieWrite(1, 0), written)
        assertEquals("Renamed", moviesOf(sourceId, "21").single().name)
    }

    /** What SQLite 3.9 does of the order by name: NOCASE folds ASCII letters only, an accent sorts after z. */
    @Test
    fun theOrderByNameFoldsTheCaseOfAsciiLettersOnly() = test {
        val names = listOf("zebra", "Éclair", "apple", "Banana", "eclair")
        store.write(sourceId, emptyList(), names.mapIndexed { i, n -> ReadMovie("m$i", n, "21", null, "mkv") }.asFlow())

        assertEquals(listOf("apple", "Banana", "eclair", "zebra", "Éclair"), moviesOf(sourceId, "21").map { it.name })
    }

    /** The movies of a list with their posters, each read as it is shown. */
    private suspend fun moviesOf(source: String, category: String?): List<ReadMovie> =
        store.movies(source, category).movies.map { ReadMovie(it.key, it.name, it.categoryKey, store.poster(source, it.key), it.extension) }

    private fun ReadMovie.entry() = MovieEntry(key, name, categoryKey, extension)

    // --- what shows before the end

    @Test
    fun aFirstReadShowsItsCategoriesThenItsMoviesAsTheyCome() = test {
        val seen = mutableListOf<Triple<Int, Int, MoviesHeld>>()
        val movies = flow<ReadMovie> {
            seen += Triple(store.categories(sourceId).size, moviesOf(sourceId, "21").size, store.held(sourceId))
            repeat(1_200) { emit(DRAMA_TWO.copy(key = "n$it")) }
            seen += Triple(store.categories(sourceId).size, moviesOf(sourceId, "21").size, store.held(sourceId))
        }
        var told = 0
        assertEquals(MoviesHeld.Nothing, store.held(sourceId))

        store.write(sourceId, CATEGORIES, movies) { told++ }

        assertEquals<List<Triple<Int, Int, MoviesHeld>>>(listOf(Triple(2, 0, MoviesHeld.Part), Triple(2, 1_000, MoviesHeld.Part)), seen)
        assertEquals(4, told, "the categories, two batches and the last movies")
        assertEquals(1_200, moviesOf(sourceId, "21").size)
        assertEquals(MoviesHeld.Whole(FIXED_INSTANT), store.held(sourceId))
    }

    @Test
    fun aFirstReadCutShortKeepsWhatItStoredAndTheNextOneEndsIt() = test {
        val gone = DRAMA_ONE.copy(key = "gone")
        assertFailsWith<IllegalStateException> {
            store.write(sourceId, CATEGORIES, flow<ReadMovie> {
                emit(gone)
                repeat(600) { emit(DRAMA_TWO.copy(key = "n$it")) }
                throw IllegalStateException("the stream stopped")
            })
        }
        assertEquals(500, moviesOf(sourceId, "21").size)
        assertEquals(MoviesHeld.Part, store.held(sourceId))

        store.write(sourceId, CATEGORIES, flow<ReadMovie> {
            assertEquals(500, moviesOf(sourceId, "21").size)
            MOVIES.forEach { emit(it) }
        })

        assertEquals(listOf(DRAMA_ONE, DRAMA_TWO), moviesOf(sourceId, "21"))
        assertEquals(4L, count("movie"))
        assertEquals(MoviesHeld.Whole(FIXED_INSTANT), store.held(sourceId))
    }

    @Test
    fun aWholeCatalogueReadAgainShowsNothingOfTheNewOneBeforeItsEnd() = test {
        store.write(sourceId, CATEGORIES, MOVIES.asFlow())

        store.write(sourceId, emptyList(), flow<ReadMovie> {
            repeat(1_200) { emit(DRAMA_ONE.copy(key = "n$it")) }
            assertEquals(listOf(DRAMA_ONE, DRAMA_TWO), moviesOf(sourceId, "21"))
            assertEquals(MoviesHeld.Whole(FIXED_INSTANT), store.held(sourceId))
        }) { throw AssertionError("told of a catalogue that is whole") }

        assertEquals(1_200, moviesOf(sourceId, "21").size)
    }

    @Test
    fun theCatalogueIsToBeReadAgainOnDemandOrWithNewSecretsAndIsGoneWithItsAddress() = test {
        val address = SourceAddress("example.invalid")
        fun update(to: SourceAddress, newSecrets: Boolean) = sources.update(sourceId, "Fictive", to, null, newSecrets)
        store.write(sourceId, CATEGORIES, MOVIES.asFlow())
        update(address, newSecrets = false)
        assertEquals(MoviesHeld.Whole(FIXED_INSTANT), store.held(sourceId))
        store.expire(sourceId)
        assertEquals(MoviesHeld.Whole(null), store.held(sourceId))

        store.write(sourceId, CATEGORIES, MOVIES.asFlow())
        update(address, newSecrets = true)
        assertEquals(MoviesHeld.Whole(null), store.held(sourceId))
        assertEquals(4L, count("movie"))

        update(SourceAddress("another.invalid"), newSecrets = false)
        assertEquals(MoviesHeld.Nothing, store.held(sourceId))
        assertEquals(0L, count("movie"))
        assertEquals(emptyList(), store.categories(sourceId))
    }

    /** Asked for or not, a catalogue that is not whole is read again anyway: it stays known as such. */
    @Test
    fun aPartOfACatalogueIsNeverTakenForAWholeOne() = test {
        assertFailsWith<IllegalStateException> { store.write(sourceId, CATEGORIES, flow<ReadMovie> { repeat(600) { emit(DRAMA_ONE.copy(key = "n$it")) }; error("cut") }) }
        store.expire(sourceId)
        sources.update(sourceId, "Fictive", SourceAddress("example.invalid"), null, newSecrets = true)

        assertEquals(MoviesHeld.Part, store.held(sourceId))
    }

    /** What is on its way is that of the former address. */
    @Test
    fun aSourceChangedDuringTheReadGetsNothingOfIt() = test {
        val later = SourceStore(database, FixedClock(FIXED_INSTANT + 1.seconds))
        val written = store.write(sourceId, CATEGORIES, flow<ReadMovie> {
            repeat(600) { emit(DRAMA_ONE.copy(key = "n$it")) }
            later.update(sourceId, "Fictive", SourceAddress("another.invalid"), null)
            repeat(600) { emit(DRAMA_ONE.copy(key = "o$it")) }
        })

        assertNull(written)
        assertEquals(MoviesHeld.Nothing, store.held(sourceId))
        assertEquals(0L, count("movie"))
    }

    @Test
    fun theSourceDeletedLeavesNoTraceOfWhenItsMoviesWereRead() = test {
        store.write(sourceId, CATEGORIES, MOVIES.asFlow())
        sources.delete(sourceId)
        assertEquals(0L, count("device_setting"))
    }

    // --- the lists

    @Test
    fun aListIsReadWithoutDecryptingAnyPoster() = test {
        store.write(sourceId, CATEGORIES, MOVIES.asFlow())

        store.movies(sourceId, "21")
        store.search(sourceId, "fictive")
        assertEquals(4, found("fictive").size)
        store.movie(sourceId, "2001")
        assertEquals(0, decrypted)

        assertEquals(DRAMA_ONE.posterUrl, store.poster(sourceId, "2001"))
        assertNull(store.poster(sourceId, "2002"))
        assertNull(store.poster(sourceId, "unknown"))
        assertEquals(1, decrypted)
    }

    @Test
    fun theFirstMoviesOfAListAreThoseOfTheWholeOneAndWhatIsNotShownIsLeftOut() = test {
        store.write(sourceId, CATEGORIES, (10..29).map { DRAMA_TWO.copy(key = "k$it", name = "Movie $it") }.asFlow())
        val whole = store.movies(sourceId, "21")
        assertEquals(20 to true, whole.movies.size to whole.isWhole)

        assertEquals(MoviePage(whole.movies.take(5), isWhole = false), store.movies(sourceId, "21", limit = 5))
        assertTrue(store.movies(sourceId, "21", limit = 21).isWhole)
        assertEquals(MoviePage(whole.movies.slice(1..4), isWhole = false), store.movies(sourceId, "21", limit = 5) { it.key != "k10" })
        assertEquals(listOf("k10"), store.search(sourceId, "movie") { it.key == "k10" }.map { it.key })
    }

    // --- the search of the whole app

    private suspend fun found(text: String, count: Int = 50, isShown: (MovieEntry) -> Boolean = { true }): List<String> =
        store.find(sourceId, store.names(sourceId), checkNotNull(SearchQuery.of(text)), count, isShown).map { it.name }

    private suspend fun named(vararg names: String) {
        store.write(sourceId, CATEGORIES, names.mapIndexed { index, name -> ReadMovie("$index", name, "21", null, "mkv") }.asFlow())
    }

    @Test
    fun aMovieIsFoundByTheBeginningsOfItsWordsInAnyOrderWithoutItsAccents() = test {
        named("L'Été fictif", "Un été ailleurs", "FR - Étéocle", "Rété", "Fictif")

        assertEquals(listOf("FR - Étéocle", "L'Été fictif", "Un été ailleurs"), found("ete"))
        assertEquals(listOf("L'Été fictif"), found("FICT éte"))
        assertEquals(emptyList(), found("rien"))
    }

    @Test
    fun theNamesThatBeginWithTheTextComeFirstEachTimeByName() = test {
        named("Le Zèbre", "Zèbre 2", "Zebre 1", "Au zèbre")

        assertEquals(listOf("Zebre 1", "Zèbre 2", "Au zèbre", "Le Zèbre"), found("zebre"))
        assertEquals(listOf("Zebre 1", "Zèbre 2", "Au zèbre"), found("zebre", count = 3))
    }

    /** What is not shown is counted out before the first ones are taken: it never takes the place of what is. */
    @Test
    fun whatIsNotShownTakesNoPlaceAmongTheFirstOnes() = test {
        named("Film A", "Film B", "Film C", "Film D")

        assertEquals(listOf("Film C", "Film D"), found("film", count = 2) { it.name !in setOf("Film A", "Film B") })
    }

    @Test
    fun aMovieGoneSinceTheNamesWereReadIsPassedAndAnotherSourceHasNone() = test {
        named("Film A", "Film B")
        val names = store.names(sourceId)
        store.write(sourceId, CATEGORIES, listOf(ReadMovie("1", "Film B", "21", null, "mkv")).asFlow())

        val query = checkNotNull(SearchQuery.of("film"))
        assertEquals(listOf("Film B"), store.find(sourceId, names, query, 50).map { it.name })
        assertEquals(emptyList(), store.find("another-source", store.names("another-source"), query, 50))
    }

    /** As many as a large provider delivers, each with a poster: no poster is decrypted, and a letter more is answered at once. */
    @Test
    fun aCatalogueOfThirtyThousandMoviesIsSearchedWithoutAPoster() = test {
        store.write(sourceId, CATEGORIES, (1..30_000).asFlow().map { ReadMovie("$it", "FR - Le Film fictif numéro $it (${1950 + it % 75})", "21", "http://posters.fictive.example/$it.jpg", "mkv") })

        val (names, prepared) = measureTimedValue { store.names(sourceId) }
        val found = listOf("fi", "film", "numero 29999", "le fictif 1950", "absent").associateWith { text ->
            measureTimedValue { store.find(sourceId, names, checkNotNull(SearchQuery.of(text)), 50) }
        }
        println("30000 movies: names ready in $prepared, " + found.entries.joinToString { (text, answer) -> "'$text' ${answer.value.size} in ${answer.duration}" })
        val old = listOf("fi", "film", "absent").associateWith { text -> measureTimedValue { store.search(sourceId, text) }.duration }
        val before = Runtime.getRuntime().let { r -> System.gc(); r.totalMemory() - r.freeMemory() }
        val again = store.names(sourceId)
        val after = Runtime.getRuntime().let { r -> System.gc(); r.totalMemory() - r.freeMemory() }
        kotlin.test.fail("MEASURE names $prepared again ${measureTimedValue { store.names(sourceId) }.duration} find ${found.mapValues { it.value.duration }} like $old bytes ${after - before} $again")

        assertEquals(listOf(50, 50, 1, 50, 0), found.values.map { it.value.size })
        assertEquals(0, decrypted)
        // Far above what they take, for a machine that does something else too.
        assertTrue(prepared < 5.seconds, "$prepared")
        assertTrue(found.values.all { it.duration < 1.seconds }, "$found")
    }

    private fun count(table: String): Long = driver.executeQuery(null, "SELECT count(*) FROM $table", { cursor ->
        cursor.next()
        QueryResult.Value(cursor.getLong(0)!!)
    }, 0).value

    /** Every column of the movie tables as text, blobs as hexadecimal. */
    private fun dump(): String = listOf(
        "SELECT quote(source_id)||quote(key)||quote(name)||quote(category_key)||quote(poster_cipher)||quote(extension) FROM movie ORDER BY key",
        "SELECT quote(source_id)||quote(key)||quote(name)||quote(sort_order) FROM movie_category ORDER BY key",
    ).joinToString("\n") { sql ->
        driver.executeQuery(null, sql, { cursor ->
            val rows = mutableListOf<String>()
            while (cursor.next().value) rows += cursor.getString(0).orEmpty()
            QueryResult.Value(rows.joinToString("\n"))
        }, 0).value
    }

    private fun columnsOf(table: String): List<String> = driver.executeQuery(null, "SELECT name FROM pragma_table_info('$table')", { cursor ->
        val names = mutableListOf<String>()
        while (cursor.next().value) names += cursor.getString(0).orEmpty()
        QueryResult.Value(names)
    }, 0).value

    private fun hex(text: String) = text.encodeToByteArray().joinToString("") { "%02X".format(it) }

    private companion object {
        val CATEGORIES = listOf(ReadCategory("21", "Fictive Drama", 0), ReadCategory("22", "Fictive Comedy", 1))
        val DRAMA_ONE = ReadMovie("2001", "Fictive Film One", "21", "http://posters.fictive.example/one.jpg", "mkv")
        val DRAMA_TWO = ReadMovie("2002", "Fictive Film Two", "21", null, "mp4")
        val COMEDY = ReadMovie("2003", "Fictive Film Three", "22", "https://posters.fictive.example/three.jpg", "avi")
        val UNSORTED = ReadMovie("2004", "Fictive Film Four", null, null, "ts")
        val MOVIES = listOf(DRAMA_TWO, DRAMA_ONE, COMEDY, UNSORTED)
    }
}
