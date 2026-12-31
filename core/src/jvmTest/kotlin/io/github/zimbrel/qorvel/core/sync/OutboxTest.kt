package io.github.zimbrel.qorvel.core.sync

import io.github.zimbrel.qorvel.core.db.GuideOrigin
import io.github.zimbrel.qorvel.core.db.LastWatched
import io.github.zimbrel.qorvel.core.db.ListedProgramme
import io.github.zimbrel.qorvel.core.db.SettableClock
import io.github.zimbrel.qorvel.core.db.inMemoryDriver
import io.github.zimbrel.qorvel.core.model.ChannelRanking
import io.github.zimbrel.qorvel.core.model.SourceAddress
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.ChannelCorrection
import io.github.zimbrel.qorvel.core.overlay.Delivered
import io.github.zimbrel.qorvel.core.overlay.GroupCorrection
import io.github.zimbrel.qorvel.core.overlay.Hlc
import io.github.zimbrel.qorvel.core.overlay.OverlayField
import io.github.zimbrel.qorvel.core.overlay.OverlaySetEntry
import io.github.zimbrel.qorvel.core.overlay.OverlayValue
import io.github.zimbrel.qorvel.core.overlay.ProviderGroup
import io.github.zimbrel.qorvel.core.overlay.TitleCategory
import io.github.zimbrel.qorvel.core.overlay.TitleKind
import io.github.zimbrel.qorvel.core.profile.Pin
import io.github.zimbrel.qorvel.core.profile.PinAttempt
import io.github.zimbrel.qorvel.core.profile.PinPass
import io.github.zimbrel.qorvel.core.sources.SourceSecrets
import io.github.zimbrel.qorvel.core.vault.DeviceDescription
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes

/** What waits to be told to the other devices, from every place that writes. Fictive values only. */
class OutboxTest {
    private val driver = inMemoryDriver()
    private val clock = SettableClock()
    private val testScope = TestScope()
    private val io = StandardTestDispatcher(testScope.testScheduler)
    private lateinit var tv: JournalBench

    @AfterTest
    fun closeDriver() = driver.close()

    private fun test(body: suspend () -> Unit) = testScope.runTest {
        tv = JournalBench.launch(driver, clock, io)
        tv.profiles.ensureDefault()
        body()
    }

    /** What [change] adds to what waits. */
    private suspend fun noted(change: suspend () -> Unit): Set<String> {
        tv.sql("DELETE FROM outbox")
        clock.instant += 1.milliseconds
        change()
        return tv.waiting()
    }

    /** One write of every kind there is, from every store. Returns what each noted, by its name. */
    private suspend fun writeEverything(): Map<String, Set<String>> = buildMap {
        suspend fun step(name: String, change: suspend () -> Unit) = put(name, noted(change))
        val viewer = tv.profiles.current().id
        lateinit var source: String
        lateinit var guide: String
        lateinit var child: String
        step("source") { source = tv.registry.add("Panel", SourceAddress("example.invalid"), SourceSecrets.Xtream("fictive-user", "fictive-pass")) }
        step("source name") { tv.registry.update(source, "Renamed", SourceAddress("example.invalid"), null) }
        step("source secrets") { tv.registry.update(source, "Renamed", SourceAddress("example.invalid"), null, SourceSecrets.Xtream("fictive-user", "other-pass")) }
        step("source offset") { tv.registry.setOffset(source, 60) }
        step("source interval") { tv.registry.setRefreshInterval(source, 12.hours) }
        step("guide") { guide = tv.guides.add("https://example.invalid/guide.xml") }
        step("link") { tv.guides.link(source, guide, GuideOrigin.MANUAL) }
        step("guide settings") { tv.guides.update(guide, 30, 5) }
        step("guide address") { tv.guides.follow(tv.guides.open(guide)!!, "https://example.invalid/other.xml") }
        step("unlink") { tv.guides.unlink(source, guide) }
        step("announced") { tv.guides.addAnnounced(source, "https://example.invalid/announced.xml") }
        val channel = Channel(source, "one")
        step("correction") { tv.editor.profile(viewer).correctChannel(Delivered(channel, "One", "https://example.invalid/logo.png"), GroupCorrection.Name("First")) }
        step("logo") { tv.editor.profile(viewer).correctChannel(Delivered(channel, "One"), ChannelCorrection.Logo("https://example.invalid/fictive.png")) }
        step("group") { tv.editor.profile(viewer).correctGroup(Delivered(ProviderGroup(source, "g"), "G"), GroupCorrection.Name("Group")) }
        step("favourite") { tv.editor.profile(viewer).addFavourite(Delivered(channel, "One")) }
        step("no favourite") { tv.editor.profile(viewer).removeFavourite(channel) }
        step("hidden together") { tv.editor.profile(viewer).hide(listOf(Delivered(channel, "One"), Delivered(ProviderGroup(source, "g"), "G")), emptySet()) }
        step("hidden categories") {
            val categories = listOf("7", "8").associate { TitleCategory(TitleKind.MOVIES, source, it) to "Category $it" }
            tv.editor.profile(viewer).hide(categories)
        }
        step("ranking") { tv.editor.profile(viewer).setRanking(ChannelRanking.entries.last()) }
        step("field") { tv.overlay.write("setting/theme", mapOf("value" to OverlayValue.Text("night"))) }
        step("set") { tv.sets.add("hidden/$viewer", listOf("theme/news")) }
        step("no set") { tv.sets.remove("hidden/$viewer", listOf("theme/news")) }
        step("history") { tv.history.add(viewer, channel, 5.minutes) }
        step("no history") { tv.history.clear(viewer) }
        step("movie") { tv.movies.write(viewer, source, "m1", 5_000, null) }
        step("movie further") { tv.movies.write(viewer, source, "m1", 9_000, null) }
        step("movie seen") { tv.movies.writeSeen(viewer, source, "m1") }
        step("episode") { tv.episodes.write(viewer, source, "s1", "e1", 5_000, null) }
        step("episode further") { tv.episodes.write(viewer, source, "s1", "e1", 9_000, null) }
        step("episode seen") { tv.episodes.writeSeen(viewer, source, "s1", "e1") }
        val last = tv.episodes.last(viewer, source, "s1")?.let { LastWatched(it, 1) }!!
        step("no series") { tv.episodes.take(viewer, source, "s1") }
        step("series back") { tv.episodes.putBack(viewer, source, "s1", last) }
        step("reminder") { tv.reminders.add(viewer, channel, ListedProgramme(clock.instant + 1.hours, clock.instant + 2.hours, "Fictive film")) }
        val reminder = tv.reminders.follow(viewer, "en").first().single()
        step("no reminder") { tv.reminders.remove(viewer, reminder.id) }
        step("reminder back") { tv.reminders.restore(viewer, reminder) }
        val secret = tv.pins.secretOf(Pin.of("1234")!!)
        step("child") { child = tv.profiles.createChild("Zoé", secret)!! }
        step("profile name") { tv.profiles.rename(child, "Léa") }
        step("cap") { tv.profiles.setRatingCap(child, 12) }
        step("languages") { tv.profiles.setTrackLanguages(child, listOf("fr"), emptyList()) }
        step("interface") { tv.profiles.setUiLanguage(child, "fr") }
        step("colours") { tv.profiles.setColors(child, "#102030", "night") }
        val another = tv.profiles.create("Another")!!
        step("pin") { tv.profiles.setPin(another, secret) }
        step("no pin") { tv.profiles.clearPin(another, tv.pins.attempt(another, Pin.of("1234")!!).let { (it as PinAttempt.Right).pass }) }
        step("no profile") { tv.profiles.delete(another) }
        step("own pin") { tv.pins.create(viewer, Pin.of("1234")!!) }
        step("no guide") { tv.guides.delete(guide) }
        step("no source") { tv.registry.delete(source) }
        put("ids", setOf(source, guide, child, viewer, another))
    }

    @Test
    fun withoutAVaultNothingIsWrittenAnywhereOfTheJournal() = test {
        val noted = writeEverything() - "ids"
        assertEquals(emptyMap(), noted.filterValues { it.isNotEmpty() })
        assertEquals(SealOutcome.NO_VAULT, tv.seal())
        assertEquals(listOf("0", "0", "0"), listOf("outbox", "vault", "keyring").map { tv.texts("SELECT count(*) || '' FROM $it").single() })
        assertEquals(emptyList(), tv.journal.sealed(10))
        // Words that are shown and left change nothing to it. The adult has a PIN by now.
        tv.household.prepare(DeviceDescription("TV", "android-tv"), listOf(PinPass(tv.profiles.current().id)))!!.close()
        tv.profiles.create("Later")
        assertEquals(emptySet(), tv.waiting())
    }

    /** The same writes: each of them notes what it changed, so that the test above would see one that notes too much. */
    @Test
    fun withAVaultEveryWriteNotesWhatItChanged() = test {
        tv.makeVault()
        val noted = writeEverything()
        val (source, guide, child, viewer, another) = noted.getValue("ids").toList()
        val access = "source/$source access"
        fun of(record: String, vararg fields: String) = fields.map { "$record $it" }.toSet()
        val link = "source/$source epg_source/$guide +"
        val expected = mapOf(
            "source" to setOf(access) + of(
                "source/$source", "name", "stream_format", "offset_minutes", "refresh_interval_ms", "max_connections", "created_at",
            ),
            "source name" to of("source/$source", "name"),
            "source secrets" to setOf(access),
            "source offset" to of("source/$source", "offset_minutes"),
            "source interval" to of("source/$source", "refresh_interval_ms"),
            "guide" to of("epg_source/$guide", "guide_url", "offset_minutes", "refresh_interval_ms", "created_at", "announced_by"),
            "link" to setOf(link),
            "guide settings" to of("epg_source/$guide", "offset_minutes", "refresh_interval_ms"),
            "guide address" to of("epg_source/$guide", "guide_url"),
            "unlink" to setOf(link),
            "correction" to of("channel_meta/$source/one", "name", "delivered_name", "delivered_logo"),
            "logo" to of("channel_meta/$source/one", "logo", "delivered_name", "delivered_logo"),
            "group" to of("group_meta/$source/g", "name", "delivered_name"),
            "favourite" to setOf("favorites/$viewer channel/$source/one +") + of("channel_meta/$source/one", "delivered_name", "delivered_logo"),
            "no favourite" to setOf("favorites/$viewer channel/$source/one +"),
            "hidden together" to setOf("hidden/$viewer channel/$source/one +", "hidden/$viewer group/$source/g +") +
                of("channel_meta/$source/one", "delivered_name", "delivered_logo") + of("group_meta/$source/g", "delivered_name"),
            "hidden categories" to listOf("7", "8").flatMap { listOf("hidden_categories/$viewer movie_category/$source/$it +", "movie_category_meta/$source/$it delivered_name") }.toSet(),
            "ranking" to of("layout/$viewer", "ranking"),
            "field" to of("setting/theme", "value"),
            "set" to setOf("hidden/$viewer theme/news +"),
            "no set" to setOf("hidden/$viewer theme/news +"),
            "history" to of("history/$viewer/$source/one", "watched_at", "watched_ms"),
            "no history" to of("history_erasure/$viewer", "erased"),
            "movie" to of("resume/$viewer/movie/$source/m1", "position_ms", "duration_ms", "device_name", "stopped_at"),
            // Even never told: another device may have stopped the same movie, and not said so yet.
            "movie seen" to of("resume/$viewer/movie/$source/m1", "position_ms") + of("movies_seen/$viewer/$source", "movie/m1"),
            "movie further" to of("resume/$viewer/movie/$source/m1", "position_ms", "device_name", "stopped_at"),
            "episode" to of("resume/$viewer/episode/$source/s1/e1", "position_ms", "duration_ms", "device_name", "stopped_at") + of("series_watched/$viewer/$source/s1", "last"),
            "episode further" to of("resume/$viewer/episode/$source/s1/e1", "position_ms", "device_name", "stopped_at") + of("series_watched/$viewer/$source/s1", "last"),
            "episode seen" to of("resume/$viewer/episode/$source/s1/e1", "position_ms") + of("series_watched/$viewer/$source/s1", "last") +
                of("episodes_seen/$viewer/$source/s1", "episode/e1"),
            "no series" to of("series_watched/$viewer/$source/s1", "last"),
            "series back" to of("series_watched/$viewer/$source/s1", "last"),
            "child" to of(
                "profile/$child", "name", "is_child", "pin_hash", "pin_salt", "rating_cap", "ui_language", "audio_languages", "subtitle_languages", "accent", "background",
                "created_at",
            ),
            "profile name" to of("profile/$child", "name"),
            "cap" to of("profile/$child", "rating_cap"),
            "languages" to of("profile/$child", "audio_languages", "subtitle_languages"),
            "interface" to of("profile/$child", "ui_language"),
            "colours" to of("profile/$child", "accent", "background"),
            "pin" to of("profile/$another", "pin_hash", "pin_salt"),
            "no pin" to of("profile/$another", "pin_hash", "pin_salt"),
            "no profile" to setOf("deleted_profiles $another +"),
            "own pin" to of("profile/$viewer", "pin_hash", "pin_salt"),
            "no guide" to emptySet(),
            "no source" to setOf("deleted_sources $source +"),
        )
        assertEquals(setOf("ids", "announced", "reminder", "no reminder", "reminder back"), noted.keys - expected.keys)
        // By a digest of what it is.
        val reminder = noted.getValue("reminder").map { it.substringBefore(' ') }.toSet().single()
        assertTrue(Regex("reminder/$viewer/$source/[0-9a-f]{64}").matches(reminder), reminder)
        assertEquals(of(reminder, "channel_key", "start", "stop", "title", "in_guide", "created_at"), noted["reminder"])
        assertEquals(of(reminder, "start"), noted["no reminder"])
        assertEquals(noted["reminder"], noted["reminder back"])
        assertEquals(6, noted.getValue("announced").size)
        expected.forEach { (step, changes) -> assertEquals(changes, noted[step], step) }
    }

    @Test
    fun aChangeAndItsNoteStayOrGoTogether() = test {
        tv.makeVault()
        val source = tv.registry.add("Panel", SourceAddress("example.invalid"), SourceSecrets.Xtream("fictive-user", "fictive-pass"))
        val viewer = tv.profiles.current()
        val before = tv.waiting()
        tv.sql("CREATE TRIGGER fail_here BEFORE INSERT ON outbox BEGIN SELECT RAISE(ABORT, 'fictive'); END")
        val channel = Channel(source, "one")
        listOf<suspend () -> Unit>(
            { tv.profiles.rename(viewer.id, "Other") },
            { tv.registry.setOffset(source, 60) },
            { tv.guides.add("https://example.invalid/guide.xml") },
            { tv.editor.profile(viewer.id).addFavourite(Delivered(channel, "One")) },
            { tv.history.add(viewer.id, channel, 1.minutes) },
            { tv.movies.write(viewer.id, source, "m", 1, null) },
            { tv.movies.writeSeen(viewer.id, source, "m") },
            { tv.episodes.write(viewer.id, source, "s", "e", 1, null) },
            { tv.episodes.writeSeen(viewer.id, source, "s", "e") },
            { tv.reminders.add(viewer.id, channel, ListedProgramme(clock.instant, clock.instant + 1.hours, "Film")) },
            { tv.registry.delete(source) },
        ).forEach { assertFailsWith<Exception> { it() } }
        tv.sql("DROP TRIGGER fail_here")

        assertEquals(viewer, tv.profiles.current())
        assertEquals(0, tv.rows.get(source)?.offset_minutes)
        assertEquals(emptyList(), tv.guides.all())
        assertEquals(emptySet(), tv.editor.profile(viewer.id).favourites())
        assertEquals(List(7) { "0" }, listOf("reminder", "history", "movie_resume", "movie_seen", "episode_resume", "series_watched", "episode_seen").map { tv.texts("SELECT count(*) || '' FROM $it").single() })
        assertEquals(before, tv.waiting())

        // The other way round: what fails after the note.
        assertFailsWith<IllegalStateException> {
            tv.database.transaction {
                tv.profiles.rename(viewer.id, "Other")
                assertTrue(tv.waiting().containsAll(before))
                error("fictive")
            }
        }
        assertEquals(before, tv.waiting())
    }

    @Test
    fun whatAnotherDeviceWroteDoesNotWait() = test {
        tv.makeVault()
        val hlc = Hlc(5, 0, "another")
        assertEquals(
            emptySet(),
            noted {
                tv.overlay.merge(listOf(OverlayField("layout/P", "ranking", OverlayValue.Text("theme"), hlc)))
                tv.sets.merge(listOf(OverlaySetEntry("favorites/P", "channel/S/one", hlc, null)))
            },
        )
    }

    @Test
    fun aDeletedSourceOrProfileTakesWhatWaitedOfItAway() = test {
        tv.makeVault()
        val source = tv.registry.add("Panel", SourceAddress("example.invalid"), SourceSecrets.Xtream("fictive-user", "fictive-pass"))
        val kept = tv.registry.add("Kept", SourceAddress("example.invalid"), SourceSecrets.Xtream("fictive-user", "fictive-pass"))
        val profile = tv.profiles.create("Another")!!
        tv.guides.addAnnounced(source, "https://example.invalid/announced.xml")
        listOf(source, kept).forEach {
            tv.editor.profile(profile).addFavourite(Delivered(Channel(it, "one"), "One"))
            tv.history.add(profile, Channel(it, "one"), 1.minutes)
        }

        tv.registry.delete(source)
        val waiting = tv.waiting()
        assertEquals(setOf("deleted_sources $source +"), waiting.filterTo(HashSet()) { source in it })
        assertFalse(waiting.any { "epg_source" in it })
        assertTrue(waiting.any { kept in it && profile in it })

        tv.profiles.delete(profile)
        assertEquals(setOf("deleted_profiles $profile +"), tv.waiting().filterTo(HashSet()) { profile in it })
        assertTrue(tv.waiting().any { kept in it })
    }

    @Test
    fun aSourceTakenBackBeforeItWasToldLeavesNothing() = test {
        tv.makeVault()
        val before = tv.waiting()
        val source = tv.registry.add("Panel", SourceAddress("example.invalid"), SourceSecrets.Xtream("fictive-user", "fictive-pass"))
        tv.guides.addAnnounced(source, "https://example.invalid/announced.xml")
        tv.seal()
        tv.registry.discard(source)
        assertEquals(emptySet(), tv.waiting())
        assertTrue(before.isNotEmpty())
        assertFalse(tv.entries().any { source in "${it.records}" || "announced.xml" in "${it.records}" })
    }

    /** What the device wrote before it had a vault is told too. */
    @Test
    fun aNewVaultNotesAllThereIs() = test {
        val source = tv.registry.add("Panel", SourceAddress("example.invalid"), SourceSecrets.Xtream("fictive-user", "fictive-pass"))
        val guide = tv.guides.add("https://example.invalid/guide.xml")
        tv.guides.link(source, guide, GuideOrigin.MANUAL)
        val viewer = tv.profiles.current().id
        tv.history.add(viewer, Channel(source, "one"), 1.minutes)
        tv.movies.write(viewer, source, "m", 1, null)
        tv.movies.writeSeen(viewer, source, "m2")
        tv.episodes.writeSeen(viewer, source, "s", "e1")
        tv.episodes.write(viewer, source, "s", "e2", 1, null)
        tv.editor.profile(viewer).addFavourite(Delivered(Channel(source, "one"), "One"))
        assertEquals(emptySet(), tv.waiting())

        tv.makeVault()

        val records = tv.waiting().map { it.substringBefore(' ') }.toSet()
        assertEquals(
            setOf("source/$source", "epg_source/$guide", "profile/$viewer", "history/$viewer/$source/one", "resume/$viewer/movie/$source/m", "favorites/$viewer", "channel_meta/$source/one") +
                setOf("resume/$viewer/episode/$source/s/e2", "series_watched/$viewer/$source/s", "episodes_seen/$viewer/$source/s", "movies_seen/$viewer/$source"),
            records,
        )
        assertTrue("source/$source epg_source/$guide +" in tv.waiting())
    }

    @Test
    fun aRenamedChannelTakesWhatWasWatchedOfItAlong() = test {
        tv.makeVault()
        val source = tv.registry.add("Panel", SourceAddress("example.invalid"), SourceSecrets.Xtream("fictive-user", "fictive-pass"))
        val viewer = tv.profiles.current().id
        val gone = Channel(source, "one")
        tv.history.add(viewer, gone, 1.minutes)
        tv.sql("UPDATE source SET last_refreshed_at = 1")
        assertEquals(setOf("watched_at", "watched_ms"), tv.told().of("history/$viewer/$source/one").keys)
        clock.instant += 1.milliseconds
        tv.editor.moveHistory(gone, "two", clock.instant.toEpochMilliseconds())

        val told = tv.told()
        assertEquals(mapOf("watched_at" to OverlayValue.Cleared), told.of("history/$viewer/$source/one").mapValues { it.value.value })
        assertEquals(OverlayValue.Integer(60_000), told.of("history/$viewer/$source/two")["watched_ms"]?.value)
    }

    /** A note says where a change is, never what it is. */
    @Test
    fun noSecretIsInWhatWaits() = test {
        tv.makeVault()
        writeEverything()
        val columns = tv.texts("SELECT name FROM pragma_table_info('outbox')")
        assertTrue("record_id" in columns)
        val rows = tv.texts("SELECT ${columns.joinToString(" || '|' || ") { "quote(\"$it\")" }} FROM outbox")
        assertFalse(rows.any { row -> listOf("fictive", "other-pass", "example.invalid", "1234").any { it in row } })
    }
}
