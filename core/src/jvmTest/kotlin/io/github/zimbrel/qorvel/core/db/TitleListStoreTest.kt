package io.github.zimbrel.qorvel.core.db

import io.github.zimbrel.qorvel.core.model.SourceAddress
import io.github.zimbrel.qorvel.core.model.SourceType
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.Delivered
import io.github.zimbrel.qorvel.core.overlay.DeviceSettingHlcStore
import io.github.zimbrel.qorvel.core.overlay.HlcResult
import io.github.zimbrel.qorvel.core.overlay.HybridLogicalClock
import io.github.zimbrel.qorvel.core.overlay.OverlayEditor
import io.github.zimbrel.qorvel.core.overlay.OverlayRecord
import io.github.zimbrel.qorvel.core.overlay.Title
import io.github.zimbrel.qorvel.core.overlay.TitleKind.MOVIES
import io.github.zimbrel.qorvel.core.overlay.TitleKind.SERIES
import io.github.zimbrel.qorvel.core.profile.ProfileChange
import io.github.zimbrel.qorvel.core.profile.ProfileStore
import io.github.zimbrel.qorvel.core.secret.AesGcmCipher
import io.github.zimbrel.qorvel.core.secret.CipherSecretVault
import io.github.zimbrel.qorvel.core.sources.MovieEntry
import io.github.zimbrel.qorvel.core.sources.ReadCategory
import io.github.zimbrel.qorvel.core.sources.ReadMovie
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.asFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days

/** The movies and the series a profile keeps, from the gesture to what a catalogue holds of them. */
class TitleListStoreTest {

    private val testScope = TestScope()
    private val io = StandardTestDispatcher(testScope.testScheduler)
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
    private val vault = CipherSecretVault.memoryOnly(AesGcmCipher.sessionKey(), io)
    private val editor = OverlayEditor(database, vault, HybridLogicalClock("device", clock, FIXED_INSTANT - 1.days, DeviceSettingHlcStore(DeviceSettingStore(database, clock), io)), io)
    private val mine = editor.profile(me).titles
    private val store = TitleListStore(database, io)

    @AfterTest
    fun closeDriver() = driver.close()

    private fun test(body: suspend TestScope.() -> Unit) = testScope.runTest { body() }

    private fun movie(key: String, of: String = source) = Title(MOVIES, of, key)

    private fun series(key: String, of: String = source) = Title(SERIES, of, key)

    private fun has(vararg keys: String, of: String = source) = keys.forEach { database.movieQueries.replace(of, it, "Film $it", "c", null, "mkv", null, null, null, null, null) }

    private fun HlcResult?.issued() = assertIs<HlcResult.Issued>(this)

    private suspend fun movies(profile: String = me, of: String = source) = store.movies(profile, of).first()

    private suspend fun favourites(profile: String = me) = movies(profile).favourites.titles.map { it.key }

    private suspend fun lists(profile: String = me) = movies(profile).playlists.map { list -> list.name to list.titles.titles.joinToString("") { it.key } }

    private suspend fun like(vararg keys: String) = keys.forEach { mine.addFavourite(movie(it), "Film $it").issued() }

    private suspend fun make(name: String, vararg keys: String): String = mine.create(MOVIES, name).also { it.result.issued() }.id
        .also { id -> keys.forEach { mine.add(id, movie(it), "Film $it").issued() } }

    @Test
    fun theFavouritesAreOfTheirProfileTheLastOneAddedAtTheEnd() = test {
        has("1", "2", "3")
        like("3", "1", "2", "3")
        assertEquals(listOf("3", "1", "2"), favourites())
        assertEquals(emptyList(), favourites(other))
        mine.removeFavourite(movie("1")).issued()
        assertEquals(listOf("3", "2"), favourites())
        like("1")
        assertEquals(listOf("3", "2", "1"), favourites())
    }

    /** One source, one key: a movie, a series and a channel stay apart. */
    @Test
    fun aMovieASeriesAndAChannelOfOneKeyAreNeverTakenForOneAnother() = test {
        has("7")
        database.seriesQueries.replace(source, "7", "Series 7", "c", null, null, null, null, null, null)
        like("7")
        assertEquals(emptyList(), store.series(me, source).first().favourites.titles)
        val profile = editor.profile(me)
        assertEquals(emptySet(), profile.favourites())
        assertEquals(emptyMap(), profile.playlists.all())
        mine.addFavourite(series("7"), "Series 7").issued()
        profile.addFavourite(Delivered(Channel(source, "7"), "Seven")).issued()
        mine.removeFavourite(movie("7")).issued()
        assertEquals(emptyList(), favourites())
        assertEquals(listOf("Series 7"), store.series(me, source).first().favourites.titles.map { it.name })
        assertEquals(1, profile.favourites().size)
    }

    @Test
    fun aListIsOfMoviesOrOfSeriesAndShowsThereAlone() = test {
        has("1")
        database.seriesQueries.replace(source, "1", "Series 1", "c", null, null, null, null, null, null)
        val films = make("Evening", "1")
        val shows = mine.create(SERIES, "Winter", series("1") to "Series 1").also { it.result.issued() }.id
        assertEquals(listOf("Evening" to "1"), lists())
        assertEquals(listOf("Winter" to listOf("Series 1")), store.series(me, source).first().playlists.map { list -> list.name to list.titles.titles.map { it.name } })
        assertNull(mine.add(films, series("1"), "Series 1"), "of the other kind")
        assertNull(mine.add(shows, movie("1"), "Film 1"))
        assertNull(mine.add("none", movie("1"), "Film 1"))
        assertEquals(emptyList(), lists(other))
    }

    /** The same profile, the same gestures: neither sees the lists of the other. */
    @Test
    fun theListsOfChannelsStayAsTheyWere() = test {
        has("1")
        val channels = editor.profile(me).playlists
        val list = channels.create("News", listOf(Delivered(Channel(source, "1"), "One"))).id
        val before = channels.all()
        val films = make("Evening", "1")
        mine.rename(films, "Night").issued()
        mine.remove(films, movie("1")).issued()
        mine.putBack(films, movie("1")).issued()
        assertEquals(listOf("Night" to "1"), lists())
        mine.delete(films).issued()
        assertEquals(before, channels.all())
        assertEquals(listOf(Channel(source, "1")), channels.members(list))
        assertEquals(emptyList(), lists())
    }

    @Test
    fun theListsAreInTheOrderTheyWereMadeAndAnythingButAnAdditionIsTakenBack() = test {
        has("1", "2", "3")
        val first = make("B", "2", "1")
        make("A", "3")
        mine.add(first, movie("3"), "Film 3").issued()
        mine.add(first, movie("2"), "Film 2").issued()
        assertEquals(listOf("B" to "213", "A" to "3"), lists())
        mine.rename(first, "C").issued()
        mine.remove(first, movie("1")).issued()
        assertEquals(listOf("C" to "23", "A" to "3"), lists())
        mine.putBack(first, movie("1")).issued()
        assertEquals("213", lists().first().second, "where it was")
        mine.delete(first).issued()
        assertEquals(listOf("A" to "3"), lists())
        mine.rename(first, "C").issued()
        assertEquals(listOf("C" to "213", "A" to "3"), lists())
    }

    /** What the user chose is no cache: the catalogue goes and comes back, they stay. */
    @Test
    fun theyOutliveTheCatalogue() = test {
        val catalogue = MovieStore(database, vault, clock, io)
        suspend fun write(vararg keys: String) = catalogue.write(source, listOf(ReadCategory("c", "Drama", 0)), keys.toList().map { ReadMovie(it, "Film $it", "c", null, "mkv") }.asFlow())
        write("1", "2", "3")
        like("2", "1")
        make("Evening", "1", "2")

        write("1", "3", "4")
        assertEquals(listOf("1"), favourites())
        assertEquals(listOf("Evening" to "1"), lists())
        write("3", "4")
        assertEquals(KeptTitles(emptyList(), isAway = true), movies().favourites)
        assertTrue(movies().playlists.single().titles.isAway)
        write("1", "2", "3")
        assertEquals(listOf("2", "1"), favourites())
        assertEquals(listOf("Evening" to "12"), lists())
        assertFalse(movies().favourites.isAway)
    }

    @Test
    fun thoseOfAnotherSourceAreKeptAndNotShown() = test {
        has("1")
        has("1", "2", of = elsewhere)
        val list = make("Evening")
        assertFalse(movies().playlists.single().titles.isAway, "empty")
        mine.add(list, movie("2", elsewhere), "Film 2").issued()
        assertTrue(movies().playlists.single().titles.isAway)
        assertEquals(listOf("2"), movies(of = elsewhere).playlists.single().titles.titles.map { it.key })
    }

    private suspend fun ofAll() = store.moviesOfAll(me).first()

    /** Each by its source, then its key. */
    private fun KeptTitles<SourceTitle<MovieEntry>>.movies() = titles.joinToString(" ") { (if (it.sourceId == source) "A" else "B") + it.entry.key }

    /** Two of them have a movie 1. A list is there once, away only when none of them has any of its titles. */
    @Test
    fun thoseOfAllTheSourcesAreInOneOrder() = test {
        has("1", "2")
        has("1", of = elsewhere)
        like("1")
        mine.addFavourite(movie("1", elsewhere), "Film 1").issued()
        like("2")
        val evening = make("Evening", "1")
        mine.add(evening, movie("1", elsewhere), "Film 1").issued()
        mine.add(evening, movie("2"), "Film 2").issued()
        val late = make("Late")
        mine.add(late, movie("1", elsewhere), "Film 1").issued()
        make("Gone", "9")
        assertEquals("A1 B1 A2", ofAll().favourites.movies())
        assertEquals(
            listOf(Triple("Evening", "A1 B1 A2", false), Triple("Late", "B1", false), Triple("Gone", "", true)),
            ofAll().playlists.map { Triple(it.name, it.titles.movies(), it.titles.isAway) },
        )
        mine.removeFavourite(movie("1", elsewhere)).issued()
        assertEquals("A1 A2", ofAll().favourites.movies(), "the other movie 1")
        sources.delete(source)
        assertEquals("", ofAll().favourites.movies())
        assertEquals(listOf(Triple("Evening", "B1", false), Triple("Late", "B1", false), Triple("Gone", "", false)), ofAll().playlists.map { Triple(it.name, it.titles.movies(), it.titles.isAway) })
    }

    @Test
    fun theSeriesOfAllTheSourcesAreReadTheSame() = test {
        listOf(source, elsewhere).forEach { database.seriesQueries.replace(it, "1", "Series of $it", "c", null, null, null, null, null, null) }
        mine.addFavourite(series("1", elsewhere), "Series 1").issued()
        mine.create(SERIES, "Winter", series("1") to "Series 1").also { it.result.issued() }
        val all = store.seriesOfAll(me).first()
        assertEquals(listOf(elsewhere to "Series of $elsewhere"), all.favourites.titles.map { it.sourceId to it.entry.name })
        assertEquals(listOf(source to "Series of $source"), all.playlists.single().titles.titles.map { it.sourceId to it.entry.name })
        assertEquals(TitleLists(KeptTitles(emptyList<SourceTitle<MovieEntry>>(), isAway = false), emptyList()), ofAll())
    }

    /** A catalogue that is read wakes them too, whichever its source. */
    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun aChangeInAnySourceIsTold() = test {
        val told = mutableListOf<String>()
        val reading = backgroundScope.launch(io) { store.moviesOfAll(me).collect { told += it.favourites.movies() } }
        mine.addFavourite(movie("1", elsewhere), "Film 1").issued()
        runCurrent()
        assertEquals("", told.last())
        has("1", of = elsewhere)
        runCurrent()
        assertEquals("B1", told.last())
        reading.cancel()
    }

    @Test
    fun theyGoWithTheirSource() = test {
        has("1")
        has("2", of = elsewhere)
        like("1")
        mine.addFavourite(movie("2", elsewhere), "Film 2").issued()
        val list = make("Evening", "1")
        mine.add(list, movie("2", elsewhere), "Film 2").issued()
        sources.delete(source)
        assertEquals(emptyList(), rows().filter { source in it && !it.startsWith("deleted_sources") })
        assertEquals("2", movies(of = elsewhere).playlists.single().titles.titles.single().key)
        assertEquals("2", movies(of = elsewhere).favourites.titles.single().key)
        // Written late, by a screen that was open: nothing of it comes back.
        like("1")
        assertEquals(emptyList(), rows().filter { source in it && !it.startsWith("deleted_sources") })
    }

    @Test
    fun theyGoWithTheirProfile() = test {
        has("1")
        like("1")
        make("Evening", "1")
        editor.profile(other).titles.addFavourite(movie("1"), "Film 1").issued()
        assertEquals(ProfileChange.DONE, profiles.delete(me))
        // Only that it was deleted stays, for the other devices to be told.
        assertEquals(listOf("${OverlayRecord.DeletedProfiles.encode()} $me"), rows().filter { me in it })
        assertEquals(listOf("1"), favourites(other))
    }

    /** The records and the elements of the overlay. */
    private fun rows(): List<String> = database.overlayFieldQueries.selectMentioning("").executeAsList().map { "${it.record_id} ${it.field_}" } +
        database.overlaySetQueries.selectMentioning("").executeAsList().map { "${it.record_id} ${it.element}" }

    /** Tens of thousands of channels are not to be arranged again for a movie. */
    @Test
    fun theListOfTheChannelsDoesNotWaitForThem() = test {
        database.effectiveListQueries.open(ALL_SOURCES, newListRequest(), me)
        fun request() = database.effectiveListQueries.selectList(me, ALL_SOURCES).executeAsOne().request
        val before = request()
        like("1")
        mine.removeFavourite(movie("1")).issued()
        val list = make("Evening", "1")
        mine.rename(list, "Night").issued()
        mine.remove(list, movie("1")).issued()
        mine.putBack(list, movie("1")).issued()
        mine.delete(list).issued()
        assertEquals(before, request())
        editor.profile(me).addFavourite(Delivered(Channel(source, "1"), "One")).issued()
        assertNotEquals(before, request())
    }

    @Test
    fun moreThanAQueryTakesAreRead() = test {
        val keys = (1..1_200).map { "$it" }
        database.transaction { has(*keys.toTypedArray()) }
        editor.gesture { add(OverlayRecord.TitleFavourites(me), keys.map { movie(it) }) }.issued()
        assertEquals(keys.toSet(), favourites().toSet())
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun aChangeIsToldWhereverItComesFrom() = test {
        val told = mutableListOf<List<String>>()
        val reading = backgroundScope.launch(io) { store.movies(me, source).collect { told += it.favourites.titles.map { film -> film.key } } }
        runCurrent()
        like("1")
        runCurrent()
        assertEquals(emptyList(), told.last())
        has("1")
        runCurrent()
        assertEquals(listOf("1"), told.last())
        mine.removeFavourite(movie("1")).issued()
        runCurrent()
        assertEquals(emptyList(), told.last())
        reading.cancel()
    }

    /** As for the lists of channels. */
    @Test
    fun theListsOfAChildWaitForItsPin() = test {
        database.profileQueries.insertChild("child", "child", ByteArray(32), ByteArray(16), 1L, 1L)
        assertTrue(editor.profile("child").titles.isLocked(null))
        assertFalse(mine.isLocked(null))
    }
}
