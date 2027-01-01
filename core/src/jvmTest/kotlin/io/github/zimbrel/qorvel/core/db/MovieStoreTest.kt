package io.github.zimbrel.qorvel.core.db

import io.github.zimbrel.qorvel.core.movies.TitleOrder
import io.github.zimbrel.qorvel.core.movies.TitleSort
import io.github.zimbrel.qorvel.core.sources.TitleFacts
import kotlinx.coroutines.flow.first
import kotlin.time.Duration.Companion.days
import kotlinx.coroutines.flow.flowOf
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
import kotlin.time.measureTime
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

    /** Which SQLite cannot do by itself: its NOCASE folds the ASCII letters only. Two names that only an accent tells apart keep a steady order. */
    @Test
    fun theOrderByNameFoldsTheCaseAndTheAccents() = test {
        val names = listOf("zebra", "Éclair", "apple", "Banana", "eclair")
        store.write(sourceId, emptyList(), names.mapIndexed { i, n -> ReadMovie("m$i", n, "21", null, "mkv") }.asFlow())

        assertEquals(listOf("apple", "Banana", "eclair", "Éclair", "zebra"), moviesOf(sourceId, "21").map { it.name })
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
        store.write(sourceId, CATEGORIES, flowOf(told("A", day = 1), told("B", day = 2)))
        assertEquals(setOf(TitleOrder.ADDED, TitleOrder.PROVIDER), store.sortable(sourceId).first())
        sources.delete(sourceId)
        assertEquals(0L, count("device_setting"))
    }

    // --- the lists

    @Test
    fun aListIsReadWithoutDecryptingAnyPoster() = test {
        store.write(sourceId, CATEGORIES, MOVIES.asFlow())

        store.movies(sourceId, "21")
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
    }

    // --- the sorts

    private suspend fun sorted(sort: TitleSort, category: String? = "21", limit: Int? = null) = store.movies(sourceId, category, limit, sort).movies.joinToString("") { it.name }

    private fun told(name: String, day: Int? = null, year: Int? = null, rating: Double? = null) =
        ReadMovie("key $name", name, "21", null, "mkv", TitleFacts(day?.let { FIXED_INSTANT + it.days }, year, rating))

    @Test
    fun eachSortPutsLastWhatHasNothingToBeSortedByBothWays() = test {
        store.write(sourceId, CATEGORIES, flowOf(
            told("D", day = 1, year = 1999, rating = 6.0),
            told("b", day = 3, year = 2005, rating = 9.5),
            told("F"),
            told("C", day = 3, year = 2005, rating = 9.5),
            told("a"),
            told("E", day = 2, year = 2020, rating = 10.0),
        ))

        assertEquals("bCEDaF", sorted(TitleSort(TitleOrder.ADDED)))
        assertEquals("abCDEF", sorted(TitleSort(TitleOrder.NAME)))
        assertEquals("FEDCba", sorted(TitleSort(TitleOrder.NAME, isReversed = true)))
        assertEquals("EbCDaF", sorted(TitleSort(TitleOrder.YEAR)))
        assertEquals("DbCEaF", sorted(TitleSort(TitleOrder.YEAR, isReversed = true)))
        assertEquals("EbCDaF", sorted(TitleSort(TitleOrder.RATING)))
        assertEquals("DbFCaE", sorted(TitleSort(TitleOrder.PROVIDER)))
        assertEquals("Eb", sorted(TitleSort(TitleOrder.YEAR), limit = 2))
        TitleOrder.entries.forEach { assertEquals("", sorted(TitleSort(it), category = null)) }
    }

    /** Stored as it comes, then put in place at once: the names are compared as they show, without the label of the provider nor the accents. */
    @Test
    fun byNameNeitherTheLabelOfTheProviderNorTheAccentsNorTheCaseCount() = test {
        val names = listOf("Zoo", "|FR| Avatar", "Été", "...Dune", "FR - Œuvre", "Eta", "|EN| bravo", "Fable", "?!", "Oz")
        repeat(2) {
            store.write(sourceId, CATEGORIES, names.map { told(it) }.asFlow())
            val sorted = listOf("?!", "|FR| Avatar", "|EN| bravo", "...Dune", "Eta", "Été", "Fable", "FR - Œuvre", "Oz", "Zoo")
            assertEquals(sorted, store.movies(sourceId, "21").movies.map { it.name })
            assertEquals(sorted.reversed(), store.movies(sourceId, "21", sort = TitleSort(TitleOrder.NAME, isReversed = true)).movies.map { it.name })
            // Without a date, a year, nor a rating, they are all of one rank there.
            for (order in listOf(TitleOrder.ADDED, TitleOrder.YEAR, TitleOrder.RATING)) assertEquals(sorted, store.movies(sourceId, "21", sort = TitleSort(order)).movies.map { it.name }, "$order")
        }
    }

    @Test
    fun ofOneDateOneYearOrOneRatingTheTitlesAreByNameWithoutTheirLabels() = test {
        store.write(sourceId, CATEGORIES, listOf("Bravo", "|FR| Été", "|FR| Alpha", "Fable").map { told(it, 1, 2000, 5.0) }.asFlow())
        val sorts = listOf(TitleSort(TitleOrder.ADDED), TitleSort(TitleOrder.YEAR), TitleSort(TitleOrder.YEAR, isReversed = true), TitleSort(TitleOrder.RATING))
        for (sort in sorts) assertEquals("|FR| AlphaBravo|FR| ÉtéFable", sorted(sort), "$sort")
    }

    /** Whether it is the first read, stored as it comes, or a later one, put in place at once; and a movie refused leaves its place. */
    @Test
    fun theOrderOfTheProviderFollowsEachRead() = test {
        store.write(sourceId, CATEGORIES, flowOf(told("C"), told("A"), told("B")))
        assertEquals("CAB", sorted(TitleSort(TitleOrder.PROVIDER)))
        store.write(sourceId, CATEGORIES, flowOf(told("B"), told("N"), told("C"), told("A")))
        assertEquals("BNCA", sorted(TitleSort(TitleOrder.PROVIDER)))
    }

    @Test
    fun aCatalogueTellsWhatItCanBeSortedByEachTimeItIsRead() = test {
        assertEquals(emptySet(), store.sortable(sourceId).first())
        // All have a date, one out of four a year, one out of five a rating.
        val read = (0 until 20).map { index -> told("$index", index, (1990 + index).takeIf { index < 5 }, (5.0 + index).takeIf { index < 4 }) }
        store.write(sourceId, CATEGORIES, read.asFlow())
        assertEquals(setOf(TitleOrder.ADDED, TitleOrder.YEAR, TitleOrder.PROVIDER), store.sortable(sourceId).first())
        // The same date for all sorts nothing.
        store.write(sourceId, CATEGORIES, read.map { it.copy(facts = TitleFacts(FIXED_INSTANT, rating = 1.0 + it.key.length)) }.asFlow())
        assertEquals(setOf(TitleOrder.RATING, TitleOrder.PROVIDER), store.sortable(sourceId).first())
        store.write(sourceId, CATEGORIES, read.map { it.copy(facts = TitleFacts.NONE) }.asFlow())
        assertEquals(setOf(TitleOrder.PROVIDER), store.sortable(sourceId).first())
    }

    /** The share of those that have a year goes down as the rest comes: what was offered stays until the catalogue is whole. */
    @Test
    fun anOrderThatIsOfferedWhileAFirstCatalogueComesInIsTakenBackOnlyOnceItIsWhole() = test {
        val offered = mutableListOf<Set<TitleOrder>>()
        val years = (0 until 500).map { told("a$it", year = 1900 + it % 100) }
        val rest = (0 until 2_000).map { told("b$it", day = it) }
        store.write(sourceId, CATEGORIES, flow {
            for (batch in listOf(years, rest.take(500), rest.subList(500, 1_000), rest.subList(1_000, 1_500), rest.drop(1_500))) {
                batch.forEach { emit(it) }
                offered += store.sortable(sourceId).first()
            }
        })
        assertEquals(List(5) { true }, offered.map { TitleOrder.YEAR in it })
        val whole = setOf(TitleOrder.ADDED, TitleOrder.PROVIDER)
        assertEquals(setOf(TitleOrder.YEAR, TitleOrder.PROVIDER), offered.first())
        assertEquals(List(4) { whole + TitleOrder.YEAR }, offered.drop(1))
        assertEquals(whole, store.sortable(sourceId).first())
    }

    /** All in one category: it opens on the latest as it opened by name, whose first ones an index gives both ways. */
    @Test
    fun aCategoryOfTwentyThousandMoviesOpensAtOnceWhateverTheSort() = test {
        val written = measureTime {
            store.write(sourceId, CATEGORIES, (0 until 20_000).asFlow().map { told("Film ${it * 7919 % 20_000}", day = it * 31 % 9_000 - 9_000, year = (1930 + it % 90).takeIf { _ -> it % 3 != 0 }, rating = (it % 90 / 10.0 + 1).takeIf { _ -> it % 2 == 0 }) })
        }
        val sorts = TitleOrder.entries.flatMap { listOfNotNull(TitleSort(it), TitleSort(it, isReversed = true).takeIf { _ -> it.hasTwoWays }) }
        sorts.forEach { store.movies(sourceId, "21", limit = 60, sort = it) }
        val taken = sorts.associateWith { sort ->
            val first = List(5) { measureTimedValue { store.movies(sourceId, "21", limit = 60, sort = sort) } }
            assertEquals(60, first[0].value.movies.size)
            val whole = measureTimedValue { store.movies(sourceId, "21", sort = sort) }
            assertEquals(20_000, whole.value.movies.size)
            assertEquals(whole.value.movies.take(60), first[0].value.movies)
            first.minOf { it.duration } to whole.duration
        }
        println("20000 movies written in $written; first 60, then all: $taken")
        assertTrue(taken.values.all { (first, whole) -> first < 1.seconds && whole < 5.seconds }, "$taken")
    }

    /** On a table with neither key nor date too, as the migration leaves it: its rows are as many equals to an index that begins with them. */
    @Test
    fun byNameAndByDateAnIndexGivesTheFirstOnes() = test {
        store.write(sourceId, CATEGORIES, listOf(told("Alpha", day = 1)).asFlow())
        val orders = listOf(
            "sort_name, name COLLATE NOCASE" to "movie_by_category",
            "sort_name DESC, name COLLATE NOCASE DESC" to "movie_by_category",
            "added_at DESC, sort_name, name COLLATE NOCASE" to "movie_by_added",
        )
        for (table in listOf("movie", "series")) for ((order, index) in orders) {
            val plan = driver.executeQuery(null, "EXPLAIN QUERY PLAN SELECT key, name FROM $table WHERE source_id = 's' AND category_key IS 'c' ORDER BY $order LIMIT 60", { cursor ->
                QueryResult.Value(buildList { while (cursor.next().value) add(cursor.getString(3).orEmpty()) })
            }, 0).value
            assertEquals(1, plan.size, "sorted apart: $plan")
            assertTrue(plan.single().contains(index.replace("movie", table)), "$plan")
        }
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
