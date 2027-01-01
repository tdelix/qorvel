package io.github.zimbrel.qorvel.core.db

import app.cash.sqldelight.db.SqlDriver
import io.github.zimbrel.qorvel.core.model.ListGrouping
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.Delivered
import io.github.zimbrel.qorvel.core.overlay.DeviceSettingHlcStore
import io.github.zimbrel.qorvel.core.overlay.EffectiveList
import io.github.zimbrel.qorvel.core.overlay.GroupCorrection
import io.github.zimbrel.qorvel.core.overlay.HybridLogicalClock
import io.github.zimbrel.qorvel.core.overlay.OverlayEditor
import io.github.zimbrel.qorvel.core.overlay.issued
import io.github.zimbrel.qorvel.core.secret.AesGcmCipher
import io.github.zimbrel.qorvel.core.secret.CipherSecretVault
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.io.File
import java.sql.DriverManager
import kotlin.io.path.createTempDirectory
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.minutes
import kotlin.time.measureTime

/**
 * How long the lists take from a database of version 37 on, those of all the sources together then one for each source, and the room they take: two
 * sources or three, two profiles, 150 hidden channels each, one group and one list of the user with channels of all of them; then what a screen
 * that follows one waits for: its list, a gesture, a name given in the other source, another source. A source has [CHANNELS] channels, enough to
 * see that all of it works; as many as `-Pqorvel.listsBench=50000` says for a measure, which the report of the test holds. Fictive values only.
 */
class ListsBench {
    private val folder = createTempDirectory("lists-bench").toFile()
    private val count = System.getProperty("qorvel.lists.bench")?.toInt() ?: CHANNELS

    @AfterTest
    fun deleteFiles() {
        folder.deleteRecursively()
    }

    @Test
    fun theListsOfEachSourceAreMadeFromADatabaseOfVersion37() = runBlocking {
        // The first round has the code compiled: the second one is the measure.
        repeat(2) { round -> measure(File(folder, "$round").apply { mkdir() }, SOURCES.take(2), reads = 2) }
    }

    /** That in the middle is read again for the other profile. */
    @Test
    fun thoseOfThreeSourcesAreMadeInFourReadings() = runBlocking {
        measure(File(folder, "three").apply { mkdir() }, SOURCES, reads = 4)
    }

    private suspend fun measure(folder: File, sources: List<String>, reads: Int): Unit = coroutineScope {
        val file = File(folder, "qorvel-test.db")
        fun size(): Long = folder.listFiles().orEmpty().sumOf { it.length() }
        fill(file, sources)
        DriverManager.getConnection("jdbc:sqlite:${file.path}").use { it.createStatement().execute("VACUUM") }
        val opened: SqlDriver
        val migration = measureTime { opened = DriverFactory(file.path).createDriver() }
        val driver = RecordingDriver(opened)
        driver.use {
            val database = createDatabase(it)
            val vault = CipherSecretVault.memoryOnly(AesGcmCipher.sessionKey(), Dispatchers.IO)
            fun store(isListPerSource: Boolean) = EffectiveListStore(database, vault, Dispatchers.IO, isListPerSource = isListPerSource)

            val together = store(isListPerSource = false).run { made().also { purgeReplaced() } }
            val before = size()
            val lists = store(isListPerSource = true)
            var read = 0
            driver.beforeRead = { if ("variant_rank" in it && "FROM channel" in it && "ORDER BY" in it) read++ }
            // A screen is there while they are made: what is kept in memory is not the same without one.
            val screen = Screen(this, lists, sources[0])
            screen.shows { it == null }
            val apart = lists.made()
            assertEquals(reads, read, "readings of a source")
            val highest = size()
            val purge = measureTime { lists.purgeReplaced() }
            println("${sources.size} sources, $count channels each. Migration $migration. Together: first ${together.first}, all ${together.second}. " +
                "Each source: first ${apart.first}, all ${apart.second}, purge $purge. MiB: ${before.mib()} before, ${highest.mib()} at the highest, ${size().mib()} after.")

            gestures(database, vault, lists, screen, sources)

            assertEquals(emptyList(), lists.outdated())
            assertEquals(2 * sources.size, database.effectiveListQueries.selectListIds().executeAsList().size)
            sources.forEach { source ->
                val list = assertNotNull(lists.read("one", ListGrouping.PROVIDER, sourceId = source))
                assertEquals(count - HIDDEN - (if (source == sources[0]) 1 else 0), list.channels.size)
                assertEquals(5, list.groups.first { group -> group.name == "Mine" }.channels.size)
            }
        }
    }

    /** Makes every list that is to be: how long until the first one, then until the last one. */
    private suspend fun EffectiveListStore.made(): Pair<Duration, Duration> {
        // Asked again after each: what comes next depends on what was read last.
        suspend fun next(): Boolean = outdated().firstOrNull()?.let { assertTrue(compute(it.profileId, it.sourceId)) } != null
        val first = measureTime { assertTrue(next()) }
        return first to first + measureTime { while (next()) Unit }
    }

    /** What profile "one" is shown of [source], from then on. */
    private class Screen(scope: CoroutineScope, lists: EffectiveListStore, source: String) {
        /** Told apart by itself: comparing two long lists would take time. */
        private class Shown(val list: EffectiveList?)

        private val last = MutableStateFlow<Shown?>(null)
        private val following = scope.launch(Dispatchers.IO) { lists.follow("one", sourceId = source).collect { last.value = Shown(it?.get(ListGrouping.PROVIDER)) } }

        suspend fun shows(isIt: (EffectiveList?) -> Boolean) = withTimeout(5.minutes) { last.first { it != null && isIt(it.list) } }

        suspend fun leave() = following.cancelAndJoin()
    }

    private suspend fun CoroutineScope.gestures(database: QorvelDatabase, vault: CipherSecretVault, lists: EffectiveListStore, former: Screen, sources: List<String>) {
        val clock = FixedClock(FIXED_INSTANT)
        val editor = OverlayEditor(database, vault, HybridLogicalClock("device", clock, FIXED_INSTANT - 1.days, DeviceSettingHlcStore(DeviceSettingStore(database, clock), Dispatchers.IO)), Dispatchers.IO)
        val (one, other) = sources
        fun channel(source: String, at: Int) = Delivered(Channel(source, "k$at"), "Channel ${at / 2}")
        editor.profile("one").playlists.create("Evening", sources.flatMap { source -> (0..<IN_PLAYLIST).map { channel(source, it) } })
        suspend fun make() = lists.outdated().forEach { assertTrue(lists.compute(it.profileId, it.sourceId)) }
        make()
        former.leave()

        lateinit var screen: Screen
        val opened = measureTime { screen = Screen(this, lists, one).apply { shows { it?.playlists?.single()?.channels?.size == sources.size * IN_PLAYLIST } } }
        val through = measureTime { assertEquals(sources.size * (count - HIDDEN), assertNotNull(lists.lines("one")).size) }
        val hidden = measureTime {
            editor.profile("one").hide(channel(one, 9)).issued()
            make()
            screen.shows { it != null && Channel(one, "k9") !in it.channels }
        }
        val throughAgain = measureTime { assertEquals(sources.size * (count - HIDDEN) - 1, assertNotNull(lists.lines("one")).size) }
        val renamed = measureTime {
            editor.household.correctChannel(channel(other, 1), GroupCorrection.Name("Mine")).issued()
            make()
            screen.shows { list -> list!!.playlists.single().channels.any { it.name == "Mine" } }
        }
        screen.leave()
        val changed = measureTime { screen = Screen(this, lists, other).apply { shows { it != null } } }
        screen.leave()
        println("A screen: opened $opened, through all the lines $through then $throughAgain, a channel hidden $hidden, a name given in the other source $renamed, the other source $changed.")
    }

    private fun Long.mib() = this / (1L shl 20)

    private fun fill(file: File, sources: List<String>) {
        File(System.getProperty("qorvel.sqldelight.dir"), "databases/37.db").copyTo(file)
        DriverManager.getConnection("jdbc:sqlite:${file.path}").use { connection ->
            connection.autoCommit = false
            fun run(sql: String) = connection.createStatement().use { it.execute(sql) }
            run("PRAGMA user_version = 37")
            listOf("one", "two").forEach { run("INSERT INTO profile (id, name, created_at, updated_at) VALUES ('$it', '$it', 1, 1)") }
            run("INSERT INTO overlay_field (record_id, field, value_text, hlc_time, hlc_counter, device_id) VALUES ('personal_group/one/G', 'name', 'Mine', 8, 0, 'device-a')")
            sources.forEachIndexed { rank, source ->
                run("INSERT INTO source (id, type, name, host, created_at, updated_at) VALUES ('$source', 'XTREAM', 'Fictive', 'example.invalid', $rank, 1)")
                repeat(GROUPS) { run("INSERT INTO provider_group (source_id, key, name, sort_order) VALUES ('$source', 'g$it', 'Group $it', $it)") }
                connection.prepareStatement(
                    "INSERT INTO channel (source_id, key, name, group_key, provider_stream_id, country, theme, variant_key, variant_rank, shown_name, sort_order) VALUES ('$source', ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                ).use { row ->
                    repeat(count) { at ->
                        // Two names a channel, which are no qualities of one: the list has a row for each.
                        val name = "Channel ${at / 2}"
                        val values = listOf("k$at", "$name ${if (at % 2 == 0) "FHD" else "HD"}", "g${at * GROUPS / count}", "$at", COUNTRIES[at / 2 % COUNTRIES.size], THEMES[at / 2 % THEMES.size], null, at % 2, name, at)
                        values.forEachIndexed { index, value -> row.setObject(index + 1, value) }
                        row.addBatch()
                    }
                    row.executeBatch()
                }
                repeat(HIDDEN) { run("INSERT INTO overlay_set (record_id, element, tag, removed_at) VALUES ('hidden/one', 'channel/$source/k${it * 2 + 20}', '000000000000001:0000000000:a', NULL)") }
                repeat(5) { run("INSERT INTO overlay_set (record_id, element, tag, removed_at) VALUES ('personal_group/one/G', 'channel/$source/k$it', '000000000000001:0000000000:a', NULL)") }
            }
            connection.commit()
        }
    }

    private companion object {
        const val CHANNELS = 1_000

        /** Of each source. */
        const val HIDDEN = 150

        /** Channels of each source in the list of the user; none is hidden. */
        const val IN_PLAYLIST = 10
        const val GROUPS = 100
        val SOURCES = listOf("src-1", "src-2", "src-3")
        val COUNTRIES = listOf("FR", "BE", "DE", "GB", "US", "ES", "IT", null)
        val THEMES = listOf("sport", "news", "movies", null, "kids")
    }
}
