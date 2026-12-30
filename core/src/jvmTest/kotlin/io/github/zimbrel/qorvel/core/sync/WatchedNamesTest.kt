package io.github.zimbrel.qorvel.core.sync

import io.github.zimbrel.qorvel.core.classify.AdultDictionary
import io.github.zimbrel.qorvel.core.model.SourceAddress
import io.github.zimbrel.qorvel.core.overlay.OverlayValue
import io.github.zimbrel.qorvel.core.overlay.Title
import io.github.zimbrel.qorvel.core.overlay.TitleKind
import io.github.zimbrel.qorvel.core.overlay.WatchedNames
import io.github.zimbrel.qorvel.core.overlay.issued
import io.github.zimbrel.qorvel.core.sources.SourceSecrets
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.time.Duration
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** The names of what was watched, for whoever has no catalogue: the phone here. Fictive titles only. */
class WatchedNamesTest : SyncBench() {
    private lateinit var viewer: String
    private lateinit var source: String

    private suspend fun furnish() {
        tv.profiles.ensureDefault()
        viewer = tv.profiles.current().id
        source = tv.registry.add("Panel", SourceAddress("example.invalid"), SourceSecrets.Xtream("fictive-user", "fictive-pass"))
        tv.sql("UPDATE source SET last_refreshed_at = 1")
        for (kind in listOf("movie", "series")) {
            tv.sql("INSERT INTO ${kind}_category (source_id, key, name, sort_order) VALUES ('$source', 'plain', 'Drama', 0), ('$source', 'late', 'XXX', 1)")
        }
        tv.movie("m1", "AC/DC, the film")
        tv.series("s1", "Long story")
        tv.episode("s1", "e1", 1, 2, "One/Two")
        tv.isRead()
    }

    private fun watching(body: suspend () -> Unit) = test(::furnish) { body() }

    private fun String.sql() = replace("'", "''")

    private fun JournalBench.movie(key: String, name: String, category: String = "plain") =
        sql("INSERT OR REPLACE INTO movie (source_id, key, name, category_key, extension) VALUES ('$source', '$key', '${name.sql()}', '$category', 'mkv')")

    private fun JournalBench.series(key: String, name: String, category: String = "plain") =
        sql("INSERT OR REPLACE INTO series (source_id, key, name, category_key) VALUES ('$source', '$key', '${name.sql()}', '$category')")

    private fun JournalBench.episode(series: String, key: String, season: Int, number: Int?, title: String) = sql(
        "INSERT OR REPLACE INTO episode (source_id, series_key, key, season, number, title, extension, sort_order) VALUES ('$source', '$series', '$key', $season, $number, '${title.sql()}', 'mkv', 0)",
    )

    /** Its catalogues are read again, now. */
    private fun JournalBench.isRead() = clock.instant.toEpochMilliseconds().let {
        settings.put("movies_read:$source", "$it")
        settings.put("series_read:$source", "$it")
    }

    private suspend fun JournalBench.watchMovie(key: String, profile: String = viewer) {
        movies.write(profile, source, key, 60_000, null)
        names.movieWatched(profile, source, key)
    }

    private suspend fun JournalBench.watchEpisode(series: String, key: String, profile: String = viewer) {
        episodes.write(profile, source, series, key, 60_000, null)
        names.episodeWatched(profile, source, series, key)
    }

    /** Every name there is, by its title, and its field for an episode; a cleared one is told by a dash. */
    private fun JournalBench.known(): Map<String, String> = texts(
        "SELECT replace(record_id, '/$source/', ' ') || CASE field WHEN 'delivered_name' THEN '' ELSE ' ' || field END || '=' || coalesce(value_text, '-') FROM overlay_field " +
            "WHERE record_id LIKE 'movie_meta/%' OR record_id LIKE 'series_meta/%' ORDER BY record_id, field",
    ).associate { it.substringBefore('=') to it.substringAfter('=') }

    /** The app of [device] is open for [time], with what brings the names up to date beside the exchange. A launch of the app has [names] of its own. */
    private suspend fun run(device: JournalBench = tv, time: Duration = 30.seconds, names: WatchedNames = namesOf(device), meanwhile: suspend () -> Unit = {}) = coroutineScope {
        val engine = device.engine(storage)
        val app = launch { engine.run() }
        val beside = launch { names.follow(engine, device.viewing) { throw it } }
        meanwhile()
        delay(time)
        beside.cancelAndJoin()
        app.cancelAndJoin()
    }

    private fun namesOf(device: JournalBench, words: AdultDictionary? = null, mostNameBytes: Long = 6_000_000, mostStateBytes: Long = 20_000_000) =
        if (words == null) WatchedNames(device.database, device.editor, device.settings, io, mostNameBytes = mostNameBytes, mostStateBytes = mostStateBytes)
        else WatchedNames(device.database, device.editor, device.settings, io, { words })

    // --- as it is watched

    @Test
    fun whatIsWatchedIsNamedForThoseWithoutItsCatalogue() = watching {
        tv.watchMovie("m1")
        tv.watchEpisode("s1", "e1")
        exchange()
        val expected = mapOf("movie_meta m1" to "AC/DC, the film", "series_meta s1" to "Long story", "series_meta s1 episode/e1" to "1/2/One%2FTwo")
        assertEquals(expected, tv.known())
        assertEquals(expected, phone.known())
    }

    @Test
    fun nothingIsNamedForWhoIsShownNoMovie() = watching {
        tv.sql("INSERT INTO profile (id, name, is_child, created_at, updated_at) VALUES ('child', 'Child', 1, 1, 1)")
        tv.sql("INSERT INTO profile (id, name, rating_cap, created_at, updated_at) VALUES ('capped', 'Capped', 12, 1, 1)")
        for (profile in listOf("child", "capped", "nobody-knows")) {
            tv.names.movieWatched(profile, source, "m1")
            tv.names.episodeWatched(profile, source, "s1", "e1")
        }
        tv.sql("INSERT INTO movie_seen (profile_id, source_id, movie_key, seen_at) VALUES ('child', '$source', 'm1', 1), ('capped', '$source', 'm1', 1)")
        run()
        assertEquals(emptyMap(), tv.known())
        // The same title, by someone else.
        tv.watchMovie("m1")
        assertEquals(setOf("movie_meta m1"), tv.known().keys)
    }

    @Test
    fun whatIsForAdultsIsNeverNamed() = watching {
        tv.movie("byName", "Some XXX film")
        tv.movie("byCategory", "Night", "late")
        tv.movie("byItsEnd", "x".repeat(299) + " XXX")
        tv.series("byCategory", "Nights", "late")
        tv.episode("byCategory", "e1", 1, 1, "First")
        tv.episode("s1", "e2", 1, 3, "The XXX one")
        for (key in listOf("byName", "byCategory", "byItsEnd")) tv.watchMovie(key)
        tv.watchEpisode("byCategory", "e1")
        tv.watchEpisode("s1", "e2")
        val titles = tv.editor.profile(viewer).titles
        titles.addFavourite(Title(TitleKind.MOVIES, source, "byName"), "Some XXX film").issued()
        titles.create(TitleKind.MOVIES, "Mine", Title(TitleKind.MOVIES, source, "byCategory") to "Night").result.issued()
        run()
        assertEquals(mapOf("series_meta s1" to "Long story", "series_meta s1 episode/e2" to "1/3/"), tv.known())
    }

    @Test
    fun aFavouriteIsNamedAsWhatIsWatched() = watching {
        tv.editor.profile(viewer).titles.addFavourite(Title(TitleKind.MOVIES, source, "m1"), "y".repeat(299) + "\uD83D\uDCFA").issued()
        assertEquals(mapOf("movie_meta m1" to "y".repeat(299)), tv.known())
    }

    /** A provider that names nothing says nothing: the name there is stays. */
    @Test
    fun aFavouriteWithoutANameKeepsTheOneThereIs() = watching {
        tv.watchMovie("m1")
        val movie = Title(TitleKind.MOVIES, source, "m1")
        val titles = tv.editor.profile(viewer).titles
        titles.addFavourite(movie, "").issued()
        val list = titles.create(TitleKind.MOVIES, "Mine", movie to "").also { it.result.issued() }.id
        titles.add(list, movie, "").issued()
        assertEquals(mapOf("movie_meta m1" to "AC/DC, the film"), tv.known())
    }

    /** Two devices whose words differ do not answer each other. */
    @Test
    fun aNameIsWrittenOnceForAsLongAsTheAppRuns() = watching {
        tv.watchMovie("m1")
        clock.instant += 1.minutes
        val clear = "UPDATE overlay_field SET value_text = NULL, hlc_time = ${clock.instant.toEpochMilliseconds()} WHERE record_id LIKE 'movie_meta/%'"
        tv.sql(clear)
        clock.instant += 1.minutes
        tv.watchMovie("m1")
        run(names = tv.names)
        assertEquals(mapOf("movie_meta m1" to "-"), tv.known())
        // The next time that the app runs.
        namesOf(tv).movieWatched(viewer, source, "m1")
        assertEquals(mapOf("movie_meta m1" to "AC/DC, the film"), tv.known())
    }

    @Test
    fun nothingIsNamedOnceTheStateIsTooLarge() = watching {
        exchange()
        tv.movies.write(viewer, source, "m1", 60_000, null)
        val size = tv.database.stateBytes()
        val names = namesOf(tv, mostStateBytes = size - 1)
        names.movieWatched(viewer, source, "m1")
        run(names = names)
        assertEquals(emptyMap(), tv.known())
        namesOf(tv, mostStateBytes = size + 1_000).movieWatched(viewer, source, "m1")
        assertEquals(setOf("movie_meta m1"), tv.known().keys)
    }

    // --- the pass

    private fun watchedBefore(count: Int, prefix: String = "f") = repeat(count) {
        tv.movie("$prefix$it", "Film $it")
        tv.sql("INSERT INTO movie_seen (profile_id, source_id, movie_key, seen_at) VALUES ('$viewer', '$source', '$prefix$it', ${1_000 + it})")
    }

    @Test
    fun whatWasWatchedBeforeIsNamedOnce() = watching {
        tv.episodes.write(viewer, source, "s1", "e1", 60_000, null)
        tv.movies.writeSeen(viewer, source, "m1")
        tv.movie("chosen", "Chosen")
        tv.sql("INSERT INTO overlay_set (record_id, element, tag) VALUES ('title_playlist/$viewer/gone', 'movie/$source/chosen', '000000000000001:0000000000:a')")
        run()
        val expected = mapOf(
            "movie_meta chosen" to "Chosen", "movie_meta m1" to "AC/DC, the film", "series_meta s1" to "Long story", "series_meta s1 episode/e1" to "1/2/One%2FTwo",
        )
        assertEquals(expected, tv.known())
        open(phone)
        assertEquals(expected, phone.known())
        // It is done: what goes since is no matter, until the catalogue is read again.
        tv.sql("DELETE FROM overlay_field WHERE record_id LIKE 'movie_meta/%/m1'")
        run()
        assertEquals(expected - "movie_meta m1", tv.known())
        clock.instant += 1.days
        tv.isRead()
        run()
        assertEquals(expected, tv.known())
    }

    @Test
    fun theLastWatchedComeFirstAndWaitForWhatPlays() = watching {
        watchedBefore(600)
        val sizes = mutableListOf<Int>()
        run(time = 60.seconds) {
            while (tv.known().isEmpty()) delay(10)
            sizes += tv.known().size
            tv.viewing.value = Viewing.PLAYING
            delay(30.seconds)
            sizes += tv.known().size
            assertEquals((344..599).map { "movie_meta f$it" }.toSet(), tv.known().keys)
            assertEquals(emptyList(), tv.journal.sealed(10), "they left")
            tv.viewing.value = Viewing.NOTHING
        }
        assertEquals(listOf(256, 256), sizes)
        assertEquals(600, tv.known().size)
    }

    @Test
    fun theNamesTakeNoMoreThanTheirPlace() = watching {
        watchedBefore(100)
        run(names = namesOf(tv, mostNameBytes = 10_000))
        val bytes = tv.database.overlayFieldQueries.selectBytesBetween("movie_meta/", "movie_meta0").executeAsOne()
        assertEquals(true, bytes in 9_000..10_000, "$bytes")
        assertEquals("Film 99", tv.known()["movie_meta f99"])
        assertEquals(null, tv.known()["movie_meta f0"])
    }

    /** A former version wrote the names of the favourites whatever they were. */
    @Test
    fun theAdultNamesThereAreGoWithThePassAlone() = watching {
        tv.movie("late", "Night", "late")
        tv.series("late", "Nights", "late")
        exchange()
        val former = mapOf("movie_meta/$source/late" to "Night", "movie_meta/$source/gone" to "Gone XXX", "movie_meta/$source/left" to "Left", "series_meta/$source/late" to "Nights")
        for ((record, name) in former) phone.overlay.write(record, mapOf("delivered_name" to OverlayValue.Text(name))).issued()
        phone.overlay.write("series_meta/$source/late", mapOf("episode/e1" to OverlayValue.Text("1/1/First"))).issued()
        phone.overlay.write("series_meta/$source/s1", mapOf("episode/e1" to OverlayValue.Text("1/1/An XXX one"))).issued()
        open(phone)
        open(tv)
        assertEquals("Night", tv.known()["movie_meta late"])
        run()
        val expected = mapOf(
            "movie_meta gone" to "-", "movie_meta late" to "-", "movie_meta left" to "Left", "series_meta late" to "-", "series_meta late episode/e1" to "-", "series_meta s1 episode/e1" to "1/1/",
        )
        assertEquals(expected, tv.known())
        open(phone)
        assertEquals(expected, phone.known())
    }

    /** A name that is there since a moment, as another device told it. */
    private fun JournalBench.hasHeard(record: String, field: String, text: String) = sql(
        "INSERT INTO overlay_field (record_id, field, value_text, hlc_time, hlc_counter, device_id) VALUES ('$record', '$field', '$text', ${clock.instant.toEpochMilliseconds() - 1_000}, 0, 'fictive')",
    )

    private fun JournalBench.cleared() = known().values.count { it == "-" }

    /** What was there before a film opened is not what is written over once it ends. */
    @Test
    fun aNameGivenBetweenTwoWritingsIsNotCleared() = watching {
        for (movie in 100 until 400) tv.hasHeard("movie_meta/$source/a$movie", "delivered_name", "Film $movie XXX")
        run(time = 60.seconds) {
            while (tv.cleared() == 0) delay(10)
            tv.viewing.value = Viewing.PLAYING
            delay(30.seconds)
            assertEquals(256, tv.cleared())
            tv.overlay.write("movie_meta/$source/a399", mapOf("delivered_name" to OverlayValue.Text("Another film"))).issued()
            tv.viewing.value = Viewing.NOTHING
        }
        assertEquals("Another film", tv.known()["movie_meta a399"])
        assertEquals(299, tv.cleared())
    }

    /** Its own name alone tells that they are for adults: cleared first, and the app left then, it would leave them for ever. */
    @Test
    fun theEpisodesOfAnAdultSeriesAreClearedWithItsName() = watching {
        tv.hasHeard("series_meta/$source/gone", "delivered_name", "Gone XXX")
        for (episode in 100 until 400) tv.hasHeard("series_meta/$source/gone", "episode/e$episode", "1/$episode/First")
        run(time = 5.seconds) {
            while (tv.cleared() == 0) delay(10)
            tv.viewing.value = Viewing.PLAYING
        }
        tv.viewing.value = Viewing.NOTHING
        run()
        assertEquals(301, tv.cleared())
    }

    /** The key was of an adult series: what it is called now is no secret, unlike what its episodes were. */
    @Test
    fun theAdultTitlesOfTheEpisodesGoWhereTheSeriesIsCorrected() = watching {
        tv.hasHeard("series_meta/$source/s1", "delivered_name", "Former XXX")
        tv.hasHeard("series_meta/$source/s1", "episode/e1", "1/1/An XXX one")
        tv.hasHeard("series_meta/$source/s1", "episode/e2", "1/2/First")
        run()
        assertEquals(mapOf("series_meta s1" to "Long story", "series_meta s1 episode/e1" to "1/1/", "series_meta s1 episode/e2" to "1/2/First"), tv.known())
    }

    @Test
    fun aSourceDeletedDuringThePassLeavesNothing() = watching {
        watchedBefore(1)
        fun done() = tv.texts("SELECT key FROM device_setting WHERE key LIKE 'names_shared%'")
        run(time = 60.seconds) {
            while (tv.known().isEmpty()) delay(10)
            tv.viewing.value = Viewing.PLAYING
            delay(5.seconds)
            assertEquals(emptyList(), done(), "the pass is not over")
            tv.registry.delete(source)
            tv.viewing.value = Viewing.NOTHING
            // An exchange that follows would take it away: it is never there.
            repeat(500) {
                delay(10)
                assertEquals(emptyList(), done())
            }
        }
        assertEquals(emptyList(), done())
        assertEquals(emptyMap(), tv.known())
    }

    @Test
    fun namesThatCannotBeOpenedAreToldAndACancellationIsNot() = watching {
        val told = mutableListOf<String?>()
        suspend fun follow(open: suspend () -> WatchedNames) = followNames(open, tv.engine(storage), tv.viewing) { told += it.message }
        follow { error("closed") }
        assertEquals(listOf<String?>("closed"), told)
        assertFailsWith<CancellationException> { follow { throw CancellationException("left") } }
        coroutineScope {
            val opening = launch { follow { awaitCancellation() } }
            delay(1.seconds)
            opening.cancelAndJoin()
        }
        assertEquals(1, told.size)
    }

    @Test
    fun aNameThatWasClearedComesBackOnlyOnceItsTitleIsWatched() = watching {
        tv.movies.writeSeen(viewer, source, "m1")
        clock.instant += 1.hours
        tv.sql("INSERT INTO overlay_field (record_id, field, hlc_time, hlc_counter, device_id) VALUES ('movie_meta/$source/m1', 'delivered_name', ${clock.instant.toEpochMilliseconds()}, 0, 'fictive')")
        run()
        assertEquals(mapOf("movie_meta m1" to "-"), tv.known())
        clock.instant += 1.hours
        tv.movies.writeSeen(viewer, source, "m1")
        tv.isRead()
        run()
        assertEquals(mapOf("movie_meta m1" to "AC/DC, the film"), tv.known())
    }

    /** The same key may be of another film there. Otherwise, two devices whose catalogues differ would each put theirs back. */
    @Test
    fun aNameIsCorrectedOnceItsSourceHasAnotherAddress() = watching {
        tv.watchMovie("m1")
        exchange()
        clock.instant += 1.hours
        tv.movie("m1", "Another film")
        tv.isRead()
        run()
        assertEquals("AC/DC, the film", tv.known()["movie_meta m1"], "the address is the same")
        clock.instant += 1.hours
        tv.registry.update(source, "Panel", SourceAddress("other.example.invalid"), streamFormatOverride = null, SourceSecrets.Xtream("fictive-user", "fictive-pass"))
        tv.movie("m1", "Another film")
        tv.sql("INSERT OR REPLACE INTO movie_seen (profile_id, source_id, movie_key, seen_at) VALUES ('$viewer', '$source', 'm1', 1)")
        clock.instant += 1.hours
        tv.isRead()
        run()
        assertEquals("Another film", tv.known()["movie_meta m1"])
        // Written since: another catalogue does not answer.
        tv.movie("m1", "A third one")
        clock.instant += 1.hours
        tv.isRead()
        run()
        assertEquals("Another film", tv.known()["movie_meta m1"])
    }

    @Test
    fun theNamesGoWithTheirSource() = watching {
        tv.watchMovie("m1")
        tv.watchEpisode("s1", "e1")
        exchange()
        tv.registry.delete(source)
        exchange()
        assertEquals(emptyMap(), tv.known())
        assertEquals(emptyMap(), phone.known())
        assertEquals(emptyList(), tv.texts("SELECT key FROM device_setting WHERE key LIKE 'names_shared%'"))
    }
}
