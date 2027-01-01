package io.github.zimbrel.qorvel.core.sync

import io.github.zimbrel.qorvel.core.db.TitleListStore
import io.github.zimbrel.qorvel.core.model.SourceAddress
import io.github.zimbrel.qorvel.core.overlay.ProfileTitles
import io.github.zimbrel.qorvel.core.overlay.Title
import io.github.zimbrel.qorvel.core.overlay.TitleKind
import io.github.zimbrel.qorvel.core.overlay.issued
import io.github.zimbrel.qorvel.core.sources.SourceSecrets
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes

/** The favourites and the lists that a profile makes of the movies and of the series, from one device of the vault to the other. Fictive titles only. */
class TitleListsExchangeTest : SyncBench() {
    private lateinit var viewer: String
    private lateinit var source: String
    private lateinit var elsewhere: String

    /** Both devices know the sources, and each has read their catalogues by itself. */
    private fun shared(body: suspend () -> Unit) = test({
        tv.profiles.ensureDefault()
        viewer = tv.profiles.current().id
        source = tv.registry.add("Panel", SourceAddress("example.invalid"), SourceSecrets.Xtream("fictive-user", "fictive-pass"))
        elsewhere = tv.registry.add("Second", SourceAddress("second.example.invalid"), SourceSecrets.Xtream("fictive-user", "fictive-pass"))
        // One that was never read is not told to the other devices.
        tv.sql("UPDATE source SET last_refreshed_at = 1")
    }) {
        exchange()
        for (device in listOf(tv, phone)) for (of in listOf(source, elsewhere)) for (key in listOf("1", "2", "3")) {
            device.sql("INSERT INTO movie (source_id, key, name, category_key, extension) VALUES ('$of', '$key', 'Film $key', NULL, 'mkv')")
            device.sql("INSERT INTO series (source_id, key, name, category_key) VALUES ('$of', '$key', 'Series $key', NULL)")
        }
        later()
        body()
    }

    private fun later() {
        clock.instant += 1.minutes
    }

    private suspend fun everywhere(check: suspend (JournalBench) -> Unit) {
        later()
        exchange()
        assertSame()
        listOf(tv, phone).forEach { check(it) }
        later()
    }

    private val JournalBench.titles: ProfileTitles get() = editor.profile(viewer).titles

    private suspend fun JournalBench.like(title: Title) = titles.addFavourite(title, "Some ${title.key}").issued().also { later() }

    private suspend fun JournalBench.add(list: String, title: Title) = titles.add(list, title, "Some ${title.key}").issued().also { later() }

    /** What the screens of this device show of them in the catalogue of [of], the favourites first, each list by its name. */
    private suspend fun JournalBench.shown(kind: TitleKind, of: String = source): List<Pair<String, String>> {
        val store = TitleListStore(database, io)
        val kept = when (kind) {
            TitleKind.MOVIES -> store.movies(viewer, of).map { all -> all.mapped { it.key } }
            TitleKind.SERIES -> store.series(viewer, of).map { all -> all.mapped { it.key } }
        }.first()
        return listOf("" to kept.favourites.titles.joinToString("")) + kept.playlists.map { it.name to it.titles.titles.joinToString("") }
    }

    private fun theyTravel(kind: TitleKind) = shared {
        fun title(key: String) = Title(kind, source, key)
        tv.like(title("2"))
        tv.like(title("1"))
        val evening = tv.titles.create(kind, "Evening", title("3") to "Some 3").also { it.result.issued() }.id
        later()
        tv.add(evening, title("1"))
        val winter = tv.titles.create(kind, "Winter").also { it.result.issued() }.id
        everywhere { assertEquals(listOf("" to "21", "Evening" to "31", "Winter" to ""), it.shown(kind)) }
        val other = TitleKind.entries.single { it != kind }
        assertEquals(listOf("" to ""), phone.shown(other), "the other kind has the same keys")
        assertEquals(tv.titles.playlists(), phone.titles.playlists())

        phone.titles.removeFavourite(title("2")).issued()
        phone.add(winter, title("2"))
        phone.titles.remove(evening, title("3")).issued()
        phone.titles.rename(evening, "Night").issued()
        everywhere { assertEquals(listOf("" to "1", "Night" to "1", "Winter" to "2"), it.shown(kind)) }

        tv.titles.putBack(evening, title("3")).issued()
        tv.titles.delete(winter).issued()
        everywhere { assertEquals(listOf("" to "1", "Night" to "31"), it.shown(kind)) }
        phone.titles.rename(winter, "Winter").issued()
        everywhere { assertEquals(listOf("" to "1", "Night" to "31", "Winter" to "2"), it.shown(kind), "its deletion is taken back elsewhere") }
    }

    @Test
    fun thoseOfTheMoviesGoFromOneDeviceToTheOther() = theyTravel(TitleKind.MOVIES)

    @Test
    fun thoseOfTheSeriesGoFromOneDeviceToTheOther() = theyTravel(TitleKind.SERIES)

    /** Neither had heard of the other. */
    @Test
    fun whatBothAddedIsKept() = shared {
        fun movie(key: String) = Title(TitleKind.MOVIES, source, key)
        val evening = tv.titles.create(TitleKind.MOVIES, "Evening", movie("1") to "Some 1").also { it.result.issued() }.id
        everywhere { assertEquals(listOf("" to "", "Evening" to "1"), it.shown(TitleKind.MOVIES)) }
        tv.like(movie("1"))
        tv.add(evening, movie("2"))
        phone.like(movie("3"))
        phone.add(evening, movie("3"))
        everywhere {
            val (favourites, list) = it.shown(TitleKind.MOVIES)
            assertEquals("13", favourites.second)
            assertEquals(setOf('1', '2', '3'), list.second.toSet())
        }
        assertEquals(tv.shown(TitleKind.MOVIES), phone.shown(TitleKind.MOVIES), "in one order")
    }

    /** The list stays, with what it has of the other source; nothing is left of the one that went. [isToldLate], the phone tells what it wrote of it before it hears of the deletion. */
    private fun theyGoWithTheirSource(isToldLate: Boolean) = shared {
        val lists = TitleKind.entries.associateWith { kind ->
            tv.like(Title(kind, source, "1"))
            tv.like(Title(kind, elsewhere, "2"))
            tv.titles.create(kind, "Evening", Title(kind, source, "1") to "Some 1").also { it.result.issued(); later() }.id
                .also { tv.add(it, Title(kind, elsewhere, "2")) }
        }
        everywhere { for (kind in TitleKind.entries) assertEquals(listOf("" to "1", "Evening" to "1"), it.shown(kind)) }

        tv.registry.delete(source)
        later()
        for ((kind, list) in lists) {
            phone.like(Title(kind, source, "3"))
            phone.add(list, Title(kind, source, "3"))
        }
        if (isToldLate) {
            val told = storage.entries.size
            open(phone)
            assertTrue(storage.entries.size > told, "sent")
            for (kind in TitleKind.entries) assertEquals(listOf("" to "13", "Evening" to "13"), phone.shown(kind), "not heard of yet")
        }
        everywhere { device ->
            for (kind in TitleKind.entries) {
                assertEquals(listOf("" to "", "Evening" to ""), device.shown(kind))
                assertEquals(listOf("" to "2", "Evening" to "2"), device.shown(kind, elsewhere))
            }
            val left = device.texts("SELECT record_id || ' ' || field FROM overlay_field") + device.texts("SELECT record_id || ' ' || element FROM overlay_set")
            assertEquals(emptyList(), left.filter { "/$source/" in it })
        }
    }

    /** What the phone still had to tell as it hears of the deletion is not told. */
    @Test
    fun theTitlesOfASourceThatIsDeletedGoEverywhere() = theyGoWithTheirSource(isToldLate = false)

    /** The television deleted the source while it was away, and then reads of more of its titles. */
    @Test
    fun theTitlesToldLateOfADeletedSourceDoNotComeBack() = theyGoWithTheirSource(isToldLate = true)
}
