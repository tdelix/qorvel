package io.github.zimbrel.qorvel.core.profile

import app.cash.sqldelight.db.QueryResult
import io.github.zimbrel.qorvel.core.db.ChannelStore
import io.github.zimbrel.qorvel.core.db.DeviceSettingStore
import io.github.zimbrel.qorvel.core.db.EffectiveListStore
import io.github.zimbrel.qorvel.core.db.FIXED_INSTANT
import io.github.zimbrel.qorvel.core.db.ListedProgramme
import io.github.zimbrel.qorvel.core.db.EpisodeResumeStore
import io.github.zimbrel.qorvel.core.db.MovieResumeStore
import io.github.zimbrel.qorvel.core.db.ReminderEnd
import io.github.zimbrel.qorvel.core.db.ReminderStore
import io.github.zimbrel.qorvel.core.db.SettableClock
import io.github.zimbrel.qorvel.core.db.SourceStore
import io.github.zimbrel.qorvel.core.db.WatchHistoryStore
import io.github.zimbrel.qorvel.core.db.createDatabase
import io.github.zimbrel.qorvel.core.db.inMemoryDriver
import io.github.zimbrel.qorvel.core.db.replaceCache
import io.github.zimbrel.qorvel.core.model.ChannelRanking
import io.github.zimbrel.qorvel.core.model.GroupMode
import io.github.zimbrel.qorvel.core.model.ListGrouping
import io.github.zimbrel.qorvel.core.model.SourceAddress
import io.github.zimbrel.qorvel.core.model.SourceType
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.Delivered
import io.github.zimbrel.qorvel.core.overlay.DeviceSettingHlcStore
import io.github.zimbrel.qorvel.core.overlay.GroupCorrection
import io.github.zimbrel.qorvel.core.overlay.HybridLogicalClock
import io.github.zimbrel.qorvel.core.overlay.ListItem
import io.github.zimbrel.qorvel.core.overlay.ListLayout
import io.github.zimbrel.qorvel.core.overlay.OrderContainer
import io.github.zimbrel.qorvel.core.overlay.OverlayEditor
import io.github.zimbrel.qorvel.core.overlay.OverlayRecord
import io.github.zimbrel.qorvel.core.overlay.ProfileOverlay
import io.github.zimbrel.qorvel.core.overlay.ProviderGroup
import io.github.zimbrel.qorvel.core.overlay.issued
import io.github.zimbrel.qorvel.core.secret.AesGcmCipher
import io.github.zimbrel.qorvel.core.secret.CipherSecretVault
import io.github.zimbrel.qorvel.core.sources.ReadCategory
import io.github.zimbrel.qorvel.core.sources.ReadChannel
import io.github.zimbrel.qorvel.core.sources.StreamRef
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours

/** Two profiles on one database, of which one does all that a profile can do. Fictive values only. */
class ProfileIsolationTest {

    private val driver = inMemoryDriver()
    private val database = createDatabase(driver)
    private val testScope = TestScope()
    private val io = StandardTestDispatcher(testScope.testScheduler)
    private val clock = SettableClock()
    private val sources = SourceStore(database, clock)
    private val vault = CipherSecretVault.memoryOnly(AesGcmCipher.sessionKey(), io)
    private val channels = ChannelStore(database, vault, io)
    private val editor = OverlayEditor(
        database, vault, HybridLogicalClock("device", clock, FIXED_INSTANT - 1.days, DeviceSettingHlcStore(DeviceSettingStore(database, clock), io)), io,
    )
    private val lists = EffectiveListStore(database, vault, io)
    private val history = WatchHistoryStore(database, clock, io)
    private val resumes = MovieResumeStore(database, clock, io)
    private val episodes = EpisodeResumeStore(database, clock, io)
    private val reminders = ReminderStore(database, clock, FIXED_INSTANT - 1.days, io)
    private val pins = ProfilePins(database, clock, { 1.hours }, io)
    private var ids = 0
    private val profiles = ProfileStore(database, clock, newId = { "profile-${++ids}" })
    private lateinit var source: String

    @AfterTest
    fun closeDriver() = driver.close()

    private fun test(body: suspend TestScope.() -> Unit) = testScope.runTest {
        profiles.ensureDefault()
        assertEquals(OTHER, profiles.create("Other"))
        source = sources.add(SourceType.XTREAM, "Fictive", SourceAddress("example.invalid"))
        channels.replaceCache(
            source, listOf(ReadCategory("g", "Group", 0)),
            listOf("a", "b", "c", "d").map { ReadChannel(it, "Name $it", number = null, groupKey = "g", logoUrl = null, stream = StreamRef.ProviderId(it)) },
            refreshedAt = clock.now(),
        )
        listOf(ME, OTHER).forEach { assertTrue(lists.compute(it)) }
        body()
    }

    private fun item(key: String) = Channel(source, key)

    private fun channel(key: String) = Delivered(item(key), "Name $key", null)

    private suspend fun organize(profile: ProfileOverlay) {
        profile.setRanking(ChannelRanking.THEME).issued()
        profile.setGroupMode(GroupMode.entries.last()).issued()
        profile.hide(channel("a")).issued()
        profile.addFavourite(channel("b")).issued()
        profile.place(OrderContainer.Favourites, item("b"), "V").issued()
        profile.place(ProviderGroup(source, "g"), item("d"), "1").issued()
        profile.createGroup("Evening", "V", listOf(channel("c"))).result.issued()
    }

    /** What a profile reads of itself, its list aside. */
    private suspend fun said(id: String): List<Any?> = editor.profile(id).run {
        listOf(
            layout(), hidden(), favourites(), groups(), positions(OrderContainer.Favourites), positions(ProviderGroup(source, "g")),
            lists.hidden(id), lists.followHidden(id).first(), history.latest(id).first(), resumes.read(id, source, "m"), episodes.ofSeries(id, source, "s").first(), episodes.last(id, source, "s"), reminders.follow(id, "en").first(), pins.isSet(id),
        )
    }

    private suspend fun listed(id: String): List<String> {
        assertTrue(lists.compute(id))
        return ListGrouping.entries.flatMap { grouping -> assertNotNull(lists.read(id, grouping)).groups.map { "${it.key}=${it.channels}" } }
    }

    private fun texts(sql: String): List<String> = driver.executeQuery(null, sql, { cursor ->
        QueryResult.Value(buildList { while (cursor.next().value) add(cursor.getString(0).orEmpty()) })
    }, 0).value

    @Test
    fun whatAProfileDoesIsItsOwn() = test {
        val before = said(OTHER) to listed(OTHER)
        assertEquals(listOf(ListLayout(null, null), emptySet<ListItem>(), emptySet<Channel>()), before.first.take(3))

        organize(editor.profile(ME))
        history.add(ME, item("b"), 1.hours)
        resumes.write(ME, source, "m", 60_000L, 600_000L)
        resumes.writeSeen(ME, source, "seen")
        episodes.write(ME, source, "s", "e", 60_000L, 600_000L)
        episodes.writeSeen(ME, source, "s", "seen")
        reminders.add(ME, item("b"), ListedProgramme(FIXED_INSTANT, FIXED_INSTANT + 1.hours, "Film"))
        pins.create(ME, assertNotNull(Pin.of("4711")))
        profiles.setUiLanguage(ME, "de")
        profiles.setTrackLanguages(ME, listOf("nl"), emptyList())
        profiles.use(ME)

        assertNotEquals(before.first, said(ME))
        assertNotEquals(before.second, listed(ME))
        assertEquals(before, said(OTHER) to listed(OTHER))
        assertEquals(ViewerProfile(OTHER, "Other", uiLanguage = null), profiles.all().last())
    }

    /**
     * Read from the database itself: a table added later is to be added here, and to the gestures above, or this fails. The rows of the
     * overlay name their profile in their record.
     */
    @Test
    fun noTableNamesAnotherProfileThanTheOneThatDidIt() = test {
        organize(editor.profile(ME))
        history.add(ME, item("b"), 1.hours)
        resumes.write(ME, source, "m", 60_000L, 600_000L)
        resumes.writeSeen(ME, source, "seen")
        episodes.write(ME, source, "s", "e", 60_000L, 600_000L)
        episodes.writeSeen(ME, source, "s", "seen")
        reminders.add(ME, item("b"), ListedProgramme(FIXED_INSTANT, FIXED_INSTANT + 1.hours, "Film"))

        val scoped = texts("SELECT name FROM sqlite_master WHERE type = 'table' AND sql LIKE '%profile_id%'").toSet()
        assertEquals(setOf("effective_list", "episode_resume", "episode_seen", "history", "movie_resume", "movie_seen", "reminder", "series_watched"), scoped)
        // Each has its list, whatever the other does.
        assertEquals(listOf(ME, OTHER), texts("SELECT profile_id FROM effective_list ORDER BY profile_id"))
        assertEquals(2, texts("SELECT DISTINCT list_id FROM effective_list").size)
        assertEquals(listOf(ME), texts("SELECT DISTINCT profile_id FROM history"))
        assertEquals(listOf(ME), texts("SELECT DISTINCT profile_id FROM movie_resume"))
        assertEquals(listOf(ME), texts("SELECT DISTINCT profile_id FROM movie_seen"))
        assertEquals(listOf(ME), texts("SELECT DISTINCT profile_id FROM episode_resume"))
        assertEquals(listOf(ME), texts("SELECT DISTINCT profile_id FROM series_watched"))
        assertEquals(listOf(ME), texts("SELECT DISTINCT profile_id FROM episode_seen"))
        assertEquals(listOf(ME), texts("SELECT DISTINCT profile_id FROM reminder"))

        val records = texts("SELECT DISTINCT record_id FROM overlay_field UNION SELECT DISTINCT record_id FROM overlay_set").map { it to assertNotNull(OverlayRecord.decode(it), it) }
        val ofProfiles = records.filter { (_, record) -> record.profileId != null }
        assertEquals(setOf<String?>(ME), ofProfiles.map { (_, record) -> record.profileId }.toSet())
        // Every kind of record a profile has.
        assertEquals(
            setOf("layout", "hidden", "favorites", "order", "personal_group"),
            ofProfiles.map { (id, _) -> id.substringBefore('/') }.toSet(),
        )
        // The others say what the provider calls the items, the same for all.
        assertEquals(setOf("channel_meta"), (records - ofProfiles.toSet()).map { (id, _) -> id.substringBefore('/') }.toSet())
    }

    private fun rows(): Map<String, List<String>> = texts("SELECT name FROM sqlite_master WHERE type = 'table' AND name NOT LIKE 'sqlite_%' AND name NOT LIKE 'programme_fts%'").associateWith { table ->
        val columns = texts("SELECT name FROM pragma_table_info('$table')")
        texts("SELECT ${columns.joinToString(" || '|' || ") { "quote(\"$it\")" }} FROM $table ORDER BY 1")
    }

    /** Read from the database itself, every table compared but the index of the search, which names no profile: what is not of the profile is as if it had never been there. Only the mark of its deletion stays. */
    @Test
    fun aDeletedProfileTakesWhatIsItsOwnAndNothingElse() = test {
        suspend fun live(id: String) {
            organize(editor.profile(id))
            history.add(id, item("b"), 1.hours)
            resumes.write(id, source, "m", 60_000L, 600_000L)
            resumes.writeSeen(id, source, "seen")
            episodes.write(id, source, "s", "e", 60_000L, 600_000L)
            episodes.writeSeen(id, source, "s", "seen")
            reminders.add(id, item("b"), ListedProgramme(FIXED_INSTANT, FIXED_INSTANT + 1.hours, "Film"))
            assertTrue(lists.compute(id))
        }
        live(OTHER)
        checkNotNull(editor.profile(OTHER).correctChannel(channel("a"), GroupCorrection.Name("Renamed"))).issued()
        val before = rows()
        val third = assertNotNull(profiles.create("Third"))
        live(third)
        profiles.use(third)
        val with = rows()
        assertEquals(
            setOf("profile", "device_setting", "history", "movie_resume", "movie_seen", "episode_resume", "episode_seen", "series_watched", "reminder", "effective_list", "effective_group", "effective_channel", "effective_member", "overlay_field", "overlay_set"),
            with.keys.filter { with[it] != before[it] }.toSet(), "every table that has something of a profile",
        )

        assertEquals(ProfileChange.DONE, profiles.delete(third))
        // Told late by a screen that closes.
        history.add(third, item("c"), 1.hours)
        resumes.write(third, source, "m", 60_000L, 600_000L)
        episodes.write(third, source, "s", "e", 60_000L, 600_000L)
        episodes.writeSeen(third, source, "s", "seen")
        assertEquals(ReminderEnd.FAILED, reminders.add(third, item("c"), ListedProgramme(FIXED_INSTANT, FIXED_INSTANT + 1.hours, "Late")))
        // The rows of a list that is no longer anyone's go with those of the lists replaced.
        assertTrue(lists.compute(third))
        lists.purgeReplaced()

        // Its gestures wrote again, at their time, the names the provider gives: these are of the household, and stay.
        val expected = before + ("overlay_field" to with.getValue("overlay_field").filterNot { third in it })
        assertEquals(before.getValue("overlay_field").size, expected.getValue("overlay_field").size)
        // Of the device: the last value its clock gave.
        val marked = rows().getValue("overlay_set") - before.getValue("overlay_set").toSet()
        assertEquals(listOf("'deleted_profiles'|'$third'"), marked.map { it.split('|').take(2).joinToString("|") })
        val left = rows() + ("overlay_set" to rows().getValue("overlay_set") - marked.toSet())
        assertEquals(expected - "device_setting", left - "device_setting")
        assertTrue(left.values.flatten().none { third in it })
    }

    private companion object {
        const val ME = "profile-1"
        const val OTHER = "profile-2"
    }
}
