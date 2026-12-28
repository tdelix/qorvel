package io.github.zimbrel.qorvel.core.db

import io.github.zimbrel.qorvel.core.movies.TitleOrder
import io.github.zimbrel.qorvel.core.movies.TitleSort
import io.github.zimbrel.qorvel.core.sources.TitleFacts
import kotlinx.coroutines.flow.first
import app.cash.sqldelight.db.QueryResult
import io.github.zimbrel.qorvel.core.model.SourceAddress
import io.github.zimbrel.qorvel.core.model.SourceType
import io.github.zimbrel.qorvel.core.search.SearchQuery
import io.github.zimbrel.qorvel.core.secret.AesGcmCipher
import io.github.zimbrel.qorvel.core.secret.CipherSecretVault
import io.github.zimbrel.qorvel.core.sources.EpisodeEntry
import io.github.zimbrel.qorvel.core.sources.ReadCategory
import io.github.zimbrel.qorvel.core.sources.ReadEpisode
import io.github.zimbrel.qorvel.core.sources.ReadEpisodes
import io.github.zimbrel.qorvel.core.sources.ReadSeries
import io.github.zimbrel.qorvel.core.sources.SeriesEntry
import kotlinx.coroutines.flow.asFlow
import kotlinx.coroutines.flow.flow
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
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.minutes

/** The write is that of the movies, tested with them: here, that the series and their episodes go through it. */
class SeriesStoreTest {

    private val driver = inMemoryDriver()
    private val database = createDatabase(driver)
    private val testScope = TestScope()
    private val io = StandardTestDispatcher(testScope.testScheduler)
    private val clock = SettableClock()
    private val store = SeriesStore(database, CipherSecretVault.memoryOnly(AesGcmCipher.sessionKey(), io), clock, io)
    private val sources = SourceStore(database, clock)
    private val sourceId = sources.add(SourceType.XTREAM, "Fictive", SourceAddress("example.invalid"))

    @AfterTest
    fun closeDriver() = driver.close()

    private fun test(body: suspend TestScope.() -> Unit) = testScope.runTest { body() }

    private suspend fun write(vararg series: ReadSeries) = store.write(sourceId, CATEGORIES, series.asList().asFlow())

    private suspend fun keepEpisodes(series: String, vararg episodes: EpisodeEntry) = store.readEpisodes(sourceId, series) { ReadEpisodes(episodes.map { ReadEpisode(it, IMAGE.takeIf { _ -> it == FIRST }) }) }

    private suspend fun shown(category: String?) = store.inCategory(sourceId, category).series

    // --- the catalogue

    @Test
    fun aCatalogueReadsBackByCategoryAndByName() = test {
        assertEquals(MovieWrite(stored = 3, refused = 0), write(TWO, ONE, UNSORTED))

        assertEquals(CATEGORIES, store.categories(sourceId))
        assertEquals(listOf(ONE.entry(), TWO.entry()), shown("31"))
        assertEquals(listOf(UNSORTED.entry()), shown(null))
        assertEquals(SeriesPage(listOf(ONE.entry()), isWhole = false), store.inCategory(sourceId, "31", limit = 1))
        assertEquals(listOf(TWO.entry()), store.inCategory(sourceId, "31") { it.key != "3001" }.series)
        assertEquals(ONE.entry(), store.series(sourceId, "3001"))
        assertNull(store.series(sourceId, "unknown"))
        assertEquals(MoviesHeld.Whole(FIXED_INSTANT), store.held(sourceId))
    }

    @Test
    fun theSeriesAreSortedAsTheMoviesAre() = test {
        fun told(name: String, day: Int?, year: Int?, rating: Double?) = ReadSeries(name, name, "31", null, facts = TitleFacts(day?.let { FIXED_INSTANT + it.days }, year, rating))
        write(told("C", 1, 2001, 5.0), told("A", null, null, null), told("B", 2, 2000, 6.0), told("D", 3, 2002, 5.0))
        suspend fun sorted(sort: TitleSort) = store.inCategory(sourceId, "31", sort = sort).series.joinToString("") { it.name }

        assertEquals("DBCA", sorted(TitleSort(TitleOrder.ADDED)))
        assertEquals("ABCD", sorted(TitleSort(TitleOrder.NAME)))
        assertEquals("DCBA", sorted(TitleSort(TitleOrder.NAME, isReversed = true)))
        assertEquals("DCBA", sorted(TitleSort(TitleOrder.YEAR)))
        assertEquals("BCDA", sorted(TitleSort(TitleOrder.YEAR, isReversed = true)))
        assertEquals("BCDA", sorted(TitleSort(TitleOrder.RATING)))
        assertEquals("CABD", sorted(TitleSort(TitleOrder.PROVIDER)))
        assertEquals(setOf(TitleOrder.ADDED, TitleOrder.YEAR, TitleOrder.RATING, TitleOrder.PROVIDER), store.sortable(sourceId).first())
    }

    /** As the movies are: by the beginnings of words, whatever the accents, and those that are not to be shown leave their place to others. */
    /** Stored as they come, then put in place at once. */
    @Test
    fun byNameTheSeriesAreComparedAsTheyShowWithoutTheirAccents() = test {
        val names = listOf("Zoo", "|FR| Avatar", "Été", "FR - Œuvre", "Eta", "|EN| bravo", "Oz")
        repeat(2) {
            write(*names.map { ReadSeries(it, it, "31", null) }.toTypedArray())
            for (order in listOf(TitleOrder.NAME, TitleOrder.ADDED, TitleOrder.YEAR, TitleOrder.RATING)) {
                assertEquals(listOf("|FR| Avatar", "|EN| bravo", "Eta", "Été", "FR - Œuvre", "Oz", "Zoo"), store.inCategory(sourceId, "31", sort = TitleSort(order)).series.map { it.name }, "$order")
            }
        }
    }

    @Test
    fun theSeriesAreFoundByTheirNames() = test {
        write(*listOf("L'Été fictif", "Fictive A", "Fictive B", "La Suite").mapIndexed { index, name -> ReadSeries("$index", name, "31", null) }.toTypedArray())
        val names = store.names(sourceId)
        suspend fun found(text: String, count: Int = 50, isShown: (SeriesEntry) -> Boolean = { true }) = store.find(sourceId, names, checkNotNull(SearchQuery.of(text)), count, isShown).map { it.name }

        assertEquals(listOf("Fictive A", "Fictive B", "L'Été fictif"), found("fic"))
        assertEquals(listOf("L'Été fictif"), found("ete"))
        assertEquals(emptyList(), found("uite"))
        assertEquals(listOf("Fictive B"), found("fictive", count = 1) { it.name != "Fictive A" })
        write(ReadSeries("2", "Fictive B", "31", null))
        assertEquals(listOf("Fictive B"), found("fictive"), "those gone since are passed")
        assertEquals(emptyList(), store.find("another-source", store.names("another-source"), checkNotNull(SearchQuery.of("fic")), 50))
    }

    @Test
    fun aPosterIsEncryptedAndReadsBack() = test {
        write(ONE, TWO)

        assertEquals(ONE.posterUrl, store.poster(sourceId, "3001"))
        assertNull(store.poster(sourceId, "3002"))
        assertTrue(texts("SELECT quote(poster_cipher) FROM series WHERE key = '3001'").single().startsWith("X'"))
        val hex = checkNotNull(ONE.posterUrl).encodeToByteArray().joinToString("") { "%02X".format(it) }
        assertFalse(texts("SELECT quote(poster_cipher) FROM series").any { hex in it })
        val columns = listOf("series", "series_category", "series_import", "episode", "episode_list").flatMap { texts("SELECT name FROM pragma_table_info('$it')") }
        assertEquals(emptyList(), columns.filter { Regex("user|pass|url|address|direct").containsMatchIn(it) })
    }

    @Test
    fun aFirstReadShowsItsSeriesAsTheyComeAndANewerOneAtItsEndAlone() = test {
        var told = 0
        store.write(sourceId, CATEGORIES, flow {
            repeat(600) { emit(ONE.copy(key = "n$it")) }
            assertEquals(500 to MoviesHeld.Part, shown("31").size to store.held(sourceId))
        }) { told++ }
        assertEquals(3, told, "the categories, a batch and the last series")

        store.write(sourceId, CATEGORIES, flow {
            repeat(600) { emit(ONE.copy(key = "o$it")) }
            assertEquals("n0", shown("31").first().key)
        })
        assertEquals("o0", shown("31").first().key)
        assertEquals(listOf("0"), texts("SELECT count(*) FROM series_import"))
    }

    /** The two catalogues of a source do not know each other. */
    @Test
    fun theSeriesAndTheMoviesOfASourceAreReadApart() = test {
        val movies = MovieStore(database, CipherSecretVault.memoryOnly(AesGcmCipher.sessionKey(), io), clock, io)
        write(ONE)

        assertEquals(MoviesHeld.Nothing, movies.held(sourceId))
        movies.expire(sourceId)
        assertEquals(MoviesHeld.Whole(FIXED_INSTANT), store.held(sourceId))
        store.expire(sourceId)
        assertEquals(MoviesHeld.Whole(null), store.held(sourceId))
    }

    // --- a catalogue cut short by its provider, and yet valid

    private fun many(count: Int) = (1..count).map { ONE.copy(key = "n$it", name = "Series $it") }.toTypedArray()

    private fun rows() = database.seriesQueries.selectKeys(sourceId, -1).executeAsList().size

    @Test
    fun aCatalogueThatLosesMoreThanHalfOfItsSeriesIsBelievedTwoDaysLater() = test {
        write(*many(120))
        keepEpisodes("n100", FIRST)
        clock.instant += 1.days
        assertEquals(MovieWrite(stored = 0, refused = 0), write(*many(59)))
        assertEquals(120 to CATEGORIES, rows() to store.categories(sourceId))
        assertEquals(listOf(FIRST), store.episodes(sourceId, "n100")?.episodes)
        // Not asked for again at each opening.
        assertEquals(MoviesHeld.Whole(clock.now()), store.held(sourceId))
        clock.instant += 1.days
        write(*many(59))
        assertEquals(120, rows())
        clock.instant += 1.days
        assertEquals(MovieWrite(stored = 59, refused = 0), write(*many(59)))
        assertEquals(59, rows())
    }

    @Test
    fun aCatalogueThatCameBackMeanwhileIsRefusedFromTheStartTheNextTime() = test {
        write(*many(120))
        write(*many(59))
        clock.instant += 1.days
        write(*many(121))
        clock.instant += 1.days
        write(*many(59))
        assertEquals(121, rows())
    }

    /** That the user asks for it says nothing of the provider. */
    @Test
    fun aShortCatalogueIsRefusedOnDemandTooButNotWithOtherSecretsNorWhenItIsEmpty() = test {
        write(*many(120))
        store.expire(sourceId)
        write(*many(59))
        assertEquals(120, rows())
        sources.update(sourceId, "Fictive", SourceAddress("example.invalid"), null, newSecrets = true)
        write(*many(59))
        assertEquals(59, rows())
        write(*many(120))
        write()
        assertEquals(0, rows())
    }

    @Test
    fun aDeletedSourceLeavesNoTraceOfItsShortCatalogue() = test {
        write(*many(120))
        write(*many(59))
        sources.delete(sourceId)
        assertEquals(emptyList(), listOf("series_read:$sourceId", "shrunk:series_read:$sourceId").mapNotNull { database.deviceSettingQueries.selectByKey(it).executeAsOneOrNull() })
    }

    // --- the episodes

    @Test
    fun theEpisodesOfASeriesReadBackInTheirOrderWithWhenTheyWereRead() = test {
        write(ONE, TWO)
        assertNull(store.episodes(sourceId, "3001"))

        val read = keepEpisodes("3001", FIRST, SECOND, NUMBERLESS)

        assertEquals(EpisodesHeld(listOf(FIRST, SECOND, NUMBERLESS), FIXED_INSTANT), read)
        assertEquals(read, store.episodes(sourceId, "3001"))
        assertEquals(SECOND, store.episode(sourceId, "3001", "4012"))
        assertNull(store.episode(sourceId, "3002", "4012"))
        assertNull(store.episodes(sourceId, "3002"))
    }

    @Test
    fun theImageOfAnEpisodeIsEncryptedAndReadsBack() = test {
        write(ONE)
        keepEpisodes("3001", FIRST, SECOND)

        assertEquals(IMAGE, store.episodeImage(sourceId, "3001", FIRST.key))
        assertNull(store.episodeImage(sourceId, "3001", SECOND.key))
        assertNull(store.episodeImage(sourceId, "3002", FIRST.key))
        val hex = IMAGE.encodeToByteArray().joinToString("") { "%02X".format(it) }
        assertFalse(texts("SELECT quote(image_cipher) FROM episode").any { hex in it })

        // Too long to be kept, it takes nothing of its episode away.
        store.readEpisodes(sourceId, "3001") { ReadEpisodes(listOf(ReadEpisode(FIRST, "http://" + "x".repeat(ChannelLimits.MAX_ADDRESS_LENGTH)))) }
        assertNull(store.episodeImage(sourceId, "3001", FIRST.key))
        assertEquals(listOf(FIRST), store.episodes(sourceId, "3001")?.episodes)
    }

    @Test
    fun theEpisodesReadAgainReplaceThoseOfBefore() = test {
        write(ONE)
        keepEpisodes("3001", FIRST, SECOND)
        clock.instant += 5.minutes

        keepEpisodes("3001", SECOND.copy(title = "Renamed"))
        assertEquals(EpisodesHeld(listOf(SECOND.copy(title = "Renamed")), clock.instant), store.episodes(sourceId, "3001"))

        // None takes nothing away.
        val before = store.episodes(sourceId, "3001")
        clock.instant += 5.minutes
        assertEquals(before, keepEpisodes("3001"))
        assertEquals(before, store.episodes(sourceId, "3001"))
    }

    @Test
    fun aSeriesWithoutEpisodesHasBeenReadToo() = test {
        write(ONE)
        keepEpisodes("3001")
        assertEquals(EpisodesHeld(emptyList(), clock.instant), store.episodes(sourceId, "3001"))
    }

    @Test
    fun aReadOfTheEpisodesThatFailsLeavesThoseOfBefore() = test {
        write(ONE)
        val before = keepEpisodes("3001", FIRST)

        assertFailsWith<IllegalStateException> { store.readEpisodes(sourceId, "3001") { error("the provider failed") } }

        assertEquals(before, store.episodes(sourceId, "3001"))
    }

    /** What is on its way is that of the former address. */
    @Test
    fun aSourceChangedOrDeletedDuringTheReadGetsNothingOfIt() = test {
        write(ONE)
        assertNull(store.readEpisodes(sourceId, "3001") {
            clock.instant += 1.minutes
            sources.update(sourceId, "Fictive", SourceAddress("another.invalid"), null)
            ReadEpisodes(listOf(ReadEpisode(FIRST)))
        })
        assertNull(store.readEpisodes(sourceId, "3001") {
            sources.delete(sourceId)
            ReadEpisodes(listOf(ReadEpisode(FIRST)))
        })
        assertEquals(listOf("0"), texts("SELECT count(*) FROM episode"))
        assertEquals(listOf("0"), texts("SELECT count(*) FROM episode_list"))
    }

    @Test
    fun aTitleTooLongIsCut() = test {
        write(ONE)

        val held = keepEpisodes("3001", FIRST.copy(title = "x".repeat(ChannelLimits.MAX_OTHER_LENGTH + 1)))

        assertEquals(ChannelLimits.MAX_OTHER_LENGTH, held?.episodes?.single()?.title?.length)
        assertEquals(held, store.episodes(sourceId, "3001"))
    }

    @Test
    fun theSummariesReadBackOneByOne() = test {
        write(ONE.copy(summary = "In the catalogue."), TWO)
        suspend fun ofEpisodes() = listOf("4011", "4012", "unknown").map { store.episodeSummary(sourceId, "3001", it) }
        suspend fun ofSeries() = listOf("3001", "3002", "unknown").map { store.summary(sourceId, it) }
        assertEquals(listOf("In the catalogue.", null, null), ofSeries())

        store.readEpisodes(sourceId, "3001") { ReadEpisodes(listOf(ReadEpisode(FIRST, summary = "Of the first."), ReadEpisode(SECOND)), "Of the series, whole.") }
        assertEquals(listOf("Of the series, whole.", null, null), ofSeries())
        assertEquals(listOf("Of the first.", null, null), ofEpisodes())
        assertNull(store.episodeSummary(sourceId, "3002", "4011"))

        // To be read again, not gone.
        store.expire(sourceId)
        assertEquals("Of the series, whole.", store.summary(sourceId, "3001"))

        // Told with the episodes no longer, then in the catalogue neither.
        keepEpisodes("3001", FIRST)
        assertEquals(listOf(null, null, null), ofEpisodes())
        assertEquals("In the catalogue.", store.summary(sourceId, "3001"))
        write(ONE, TWO.copy(summary = "New."))
        assertEquals(listOf(null, "New.", null), ofSeries())
    }

    /** A catalogue read again tells nearly all its summaries again: only what is new of them is written. */
    @Test
    fun aSummaryThatIsThereAlreadyIsNotWrittenAgain() = test {
        driver.execute(null, "CREATE TABLE written (key TEXT NOT NULL)", 0)
        driver.execute(null, "CREATE TRIGGER on_written AFTER INSERT ON series_summary BEGIN INSERT INTO written VALUES (new.key); END", 0)
        write(ONE.copy(summary = "One."), TWO.copy(summary = "Two."))
        assertEquals(listOf("3001", "3002"), texts("SELECT key FROM written"))

        write(ONE.copy(summary = "One."), TWO.copy(summary = "Two, changed."), UNSORTED.copy(summary = "Three."))
        assertEquals(listOf("3001", "3002", "3002", "3003"), texts("SELECT key FROM written"))
        assertEquals(listOf("One.", "Two, changed.", "Three."), listOf("3001", "3002", "3003").map { store.summary(sourceId, it) })
    }

    // --- what goes with what

    @Test
    fun theEpisodesOfASeriesTheCatalogueNoLongerHasGoWithIt() = test {
        write(ONE.copy(summary = "Told."), TWO)
        store.readEpisodes(sourceId, "3001") { ReadEpisodes(listOf(ReadEpisode(FIRST, summary = "Told.")), "Told.") }
        store.readEpisodes(sourceId, "3002") { ReadEpisodes(listOf(ReadEpisode(SECOND, summary = "Told."))) }

        write(TWO)

        assertNull(store.episodes(sourceId, "3001"))
        assertEquals(listOf(SECOND), store.episodes(sourceId, "3002")?.episodes)
        assertEquals(listOf(null, null, "Told."), listOf(store.summary(sourceId, "3001"), store.episodeSummary(sourceId, "3001", "4011"), store.episodeSummary(sourceId, "3002", "4012")))
    }

    /** To be read again, not gone: they show meanwhile. */
    @Test
    fun aSourceToBeReadAgainKeepsItsEpisodesWithoutTheirDate() = test {
        write(ONE)
        keepEpisodes("3001", FIRST)
        store.expire(sourceId)
        assertEquals(EpisodesHeld(listOf(FIRST), readAt = null), store.episodes(sourceId, "3001"))

        write(ONE)
        keepEpisodes("3001", FIRST)
        sources.update(sourceId, "Fictive", SourceAddress("example.invalid"), null, newSecrets = true)
        assertEquals(MoviesHeld.Whole(null), store.held(sourceId))
        assertEquals(EpisodesHeld(listOf(FIRST), readAt = null), store.episodes(sourceId, "3001"))
    }

    @Test
    fun anotherAddressOrADeletedSourceLeavesNothing() = test {
        val other = sources.add(SourceType.XTREAM, "Other", SourceAddress("other.invalid"))
        store.write(other, CATEGORIES, listOf(ONE.copy(summary = "Told.")).asFlow())
        store.readEpisodes(other, "3001") { ReadEpisodes(listOf(ReadEpisode(FIRST, summary = "Told.")), "Told.") }
        fun counts() = TABLES.map { texts("SELECT count(*) FROM $it").single().toInt() }
        val others = counts()

        write(ONE.copy(summary = "Told."), TWO)
        store.readEpisodes(sourceId, "3001") { ReadEpisodes(listOf(ReadEpisode(FIRST, summary = "Told.")), "Told.") }
        sources.update(sourceId, "Fictive", SourceAddress("another.invalid"), null)
        assertEquals(others, counts())
        assertEquals(MoviesHeld.Nothing, store.held(sourceId))

        write(ONE.copy(summary = "Told."), TWO)
        store.readEpisodes(sourceId, "3001") { ReadEpisodes(listOf(ReadEpisode(FIRST, summary = "Told.")), "Told.") }
        sources.delete(sourceId)
        assertEquals(others, counts())
        // When those of the other were read, and what they can be sorted by.
        assertEquals(2, texts("SELECT key FROM device_setting").size)
    }

    private fun texts(sql: String): List<String> = driver.executeQuery(null, sql, { cursor ->
        QueryResult.Value(buildList { while (cursor.next().value) add(cursor.getString(0).orEmpty()) })
    }, 0).value

    private fun ReadSeries.entry() = SeriesEntry(key, name, categoryKey)

    private companion object {
        const val IMAGE = "http://posters.fictive.example/e1.jpg"
        val TABLES = listOf("series", "series_category", "series_import", "series_summary", "episode", "episode_list", "episode_summary")
        val CATEGORIES = listOf(ReadCategory("31", "Fictive Drama", 0), ReadCategory("32", "Fictive Comedy", 1))
        val ONE = ReadSeries("3001", "Fictive Series One", "31", "http://posters.fictive.example/s1.jpg")
        val TWO = ReadSeries("3002", "Fictive Series Two", "31")
        val UNSORTED = ReadSeries("3003", "Fictive Series Three")
        val FIRST = EpisodeEntry("4011", 1, 1, "First", 2_400_000, "mkv")
        val SECOND = EpisodeEntry("4012", 1, 2, "Second", null, "mp4")
        val NUMBERLESS = EpisodeEntry("4001", 2, null, "", null, "mkv")
    }
}
