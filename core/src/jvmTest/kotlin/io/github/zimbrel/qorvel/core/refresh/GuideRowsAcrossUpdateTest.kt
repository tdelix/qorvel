package io.github.zimbrel.qorvel.core.refresh

import io.github.zimbrel.qorvel.core.db.ChannelGuide
import io.github.zimbrel.qorvel.core.db.ChannelStore
import io.github.zimbrel.qorvel.core.db.DriverFactory
import io.github.zimbrel.qorvel.core.db.EpgMatchStore
import io.github.zimbrel.qorvel.core.db.FIXED_INSTANT
import io.github.zimbrel.qorvel.core.db.GuideContentStore
import io.github.zimbrel.qorvel.core.db.GuideOrigin
import io.github.zimbrel.qorvel.core.db.GuideStore
import io.github.zimbrel.qorvel.core.db.GuideWindow
import io.github.zimbrel.qorvel.core.db.GuideWindows
import io.github.zimbrel.qorvel.core.db.ListedProgramme
import io.github.zimbrel.qorvel.core.db.RecordingDriver
import io.github.zimbrel.qorvel.core.db.SettableClock
import io.github.zimbrel.qorvel.core.db.SourceRegistry
import io.github.zimbrel.qorvel.core.db.SourceStore
import io.github.zimbrel.qorvel.core.db.createDatabase
import io.github.zimbrel.qorvel.core.db.rows
import io.github.zimbrel.qorvel.core.model.SourceAddress
import io.github.zimbrel.qorvel.core.net.NetClient
import io.github.zimbrel.qorvel.core.net.NetConfig
import io.github.zimbrel.qorvel.core.net.NetException
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.profile.ProfileStore
import io.github.zimbrel.qorvel.core.secret.AesGcmCipher
import io.github.zimbrel.qorvel.core.secret.CipherSecretVault
import io.github.zimbrel.qorvel.core.sources.SourceReaders
import io.github.zimbrel.qorvel.core.sources.SourceSecrets
import io.github.zimbrel.qorvel.core.sources.xmltv.XmltvReader
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Runnable
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.io.files.Path
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.OkHttpClient
import java.io.File
import java.nio.file.Files
import java.sql.DriverManager
import java.util.concurrent.TimeUnit
import kotlin.coroutines.CoroutineContext
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/** What the lines of the channel list read of the guide, once a database of a former version is opened. Real files and sockets. Fictive values only. */
class GuideRowsAcrossUpdateTest {
    private val server = MockWebServer()
    private val folder: File = Files.createTempDirectory("guide-rows-update").toFile()
    private val io = Dispatchers.IO.limitedParallelism(1)
    private val net = NetClient(OkHttpClient(), NetConfig(appVersion = "1.0"), Dispatchers.IO)
    private val clock = SettableClock()
    /** As kept by the device from one version to the next. */
    private val vault = CipherSecretVault.memoryOnly(AesGcmCipher.sessionKey(), io)

    /** The hours of programmes each channel of the guide has from the beginning of the test on. */
    private var depths = mapOf("one" to 200, "two" to 200)
    private var isGuideRefused = false
    private var names = listOf("one", "two", "nobody")

    /** The number the provider gives each of [names], in their order, which is the key of the channel. */
    private var ids = 1
    private val asked = mutableListOf<String>()

    @BeforeTest
    fun start() {
        server.start()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.url.encodedPath
                synchronized(asked) { asked += path }
                return when {
                    path == "/player_api.php" -> MockResponse(body = answer(request.url.queryParameter("action")))
                    isGuideRefused -> MockResponse(code = 403)
                    else -> MockResponse(body = guide())
                }
            }
        }
    }

    @AfterTest
    fun cleanUp() {
        server.close()
        net.close()
        folder.deleteRecursively()
    }

    private fun answer(action: String?) = when (action) {
        "get_live_categories" -> """[{"category_id":"1","category_name":"All"}]"""
        "get_live_streams" -> names.withIndex().joinToString(",", "[", "]") { (at, it) -> """{"num":${at + 1},"stream_id":${ids + at},"name":"Channel $it","epg_channel_id":"$it","category_id":"1"}""" }
        else -> "{}"
    }

    private fun guide() = depths.entries.joinToString("", "<tv>", "</tv>") { (id, _) -> "<channel id=\"$id\"><display-name>$id</display-name></channel>" }
        .replace("</tv>", depths.entries.joinToString("") { (id, hours) -> (-3 until hours).joinToString("") { programme(id, it) } } + "</tv>")

    private fun programme(id: String, hour: Int) =
        "<programme channel=\"$id\" start=\"${time(hour)}\" stop=\"${time(hour + 1)}\"><title>$id $hour</title></programme>"

    private fun time(hour: Int) = (FIXED_INSTANT + hour.hours).toString().filter { it.isDigit() } + " +0000"

    private inner class App(file: File, version: String) : AutoCloseable {
        private val driver = DriverFactory(file.path).createDriver()
        private val database = createDatabase(driver)
        val registry = SourceRegistry(SourceStore(database, clock), vault, io)
        private val channels = ChannelStore(database, vault, io)
        /** How many times names were compared, each time with the thread of the database free. */
        var compared = 0
        private val comparing = object : CoroutineDispatcher() {
            override fun dispatch(context: CoroutineContext, block: Runnable) = Dispatchers.Default.dispatch(context) {
                runBlocking { withTimeout(10.seconds) { withContext(io) { compared++ } } }
                block.run()
            }
        }
        private val matches = EpgMatchStore(database, io, comparing)
        val guides = GuideStore(database, vault, matches, clock, io)
        val guideImporter = GuideImporter(
            guides, GuideContentStore(database, io), matches, ProfileStore(database, clock), XmltvReader(net, Path(folder.path, "spool"), Dispatchers.IO), clock, io,
            deviceLanguages = { listOf("fr") }, freeSpace = { Long.MAX_VALUE }, appVersion = version,
        )
        val announced = AnnouncedGuides(registry, channels, guides, importGuide = { guideImporter.import(it) }, importDue = { guideImporter.importIfDue(it) })
        val unmatched = mutableListOf<Exception>()
        val importer = SourceImporter(registry, channels, matches, announced, SourceReaders(net, Path(folder.path, "spool"), clock, io), clock, io, appVersion = version, onUnmatched = { unmatched += it })
        private val windows = GuideWindows(database, clock, io)
        private val onAir = ChannelGuide(database, clock, io)

        private fun keys() = names.indices.map { "${ids + it}" }

        fun execute(sql: String) = driver.execute(null, sql, 0)
        fun rowsOf(table: String) = driver.rows("SELECT * FROM $table")

        suspend fun source() = registry.all().single().id
        suspend fun guide() = guides.all().single().id

        private fun window(source: String): GuideWindow {
            val from = Instant.fromEpochMilliseconds(clock.instant.toEpochMilliseconds().let { it - it.mod(30.minutes.inWholeMilliseconds) })
            return GuideWindow(keys().map { Channel(source, it) }, from, from + 1.hours)
        }

        private fun shown(rows: List<List<ListedProgramme>>) =
            rows.map { row -> row.lastOrNull { it.start <= clock.instant }?.takeIf { clock.instant < it.stop }?.title }

        /** As the list reads its lines, then as it reads the one the remote is on: the same. */
        suspend fun lines(): List<String?> {
            val source = source()
            val read = shown(windows.follow(flowOf(window(source)), "fr").first().rows)
            assertEquals(read, keys().map { onAir.onAir(source, it, "fr").first().current?.title }, "the line under the remote")
            return read
        }

        /** The lines of a list that stays open and that nobody moves, while [change] goes on. */
        suspend fun linesLeftOpen(scope: CoroutineScope, change: suspend () -> Unit): List<List<String?>> {
            val seen = mutableListOf<List<String?>>()
            val source = source()
            val list = scope.launch(Dispatchers.Default) { windows.follow(flowOf(window(source)), "fr").collect { synchronized(seen) { seen += shown(it.rows) } } }
            while (synchronized(seen) { seen.isEmpty() }) delay(5)
            change()
            delay(300)
            list.cancelAndJoin()
            return seen.toList()
        }

        override fun close() = driver.close()
    }

    private suspend fun panel(app: App, name: String): String =
        app.registry.add(name, SourceAddress("${server.hostName}:${server.port}", scheme = "http", basePath = ""), SourceSecrets.Xtream("fictive-user", "fictive-pass"))

    /** What a former version left: its schema, and what its own code put in the tables it has. */
    private suspend fun former(schema: Long, version: String): File {
        val filled = File(folder, "filled.db")
        App(filled, version).use { app ->
            val id = panel(app, "Panel")
            app.importer.import(id)
            app.announced.addOnce(id)
            assertEquals(1, app.guides.all().size)
        }
        val file = File(folder, "former.db")
        File(System.getProperty("qorvel.sqldelight.dir"), "databases/$schema.db").copyTo(file, overwrite = true)
        DriverManager.getConnection("jdbc:sqlite:${file.path}").use { connection ->
            fun run(sql: String) = connection.createStatement().use { it.execute(sql) }
            fun read(sql: String) = connection.createStatement().use { all -> all.executeQuery(sql).use { rows -> buildList { while (rows.next()) add(rows.getString("name")) } } }
            run("PRAGMA user_version = $schema")
            run("ATTACH '${filled.path}' AS filled")
            read("SELECT name FROM main.sqlite_master WHERE type = 'table' AND name NOT LIKE 'sqlite_%' AND name NOT LIKE '%_fts%'").forEach { table ->
                val columns = read("SELECT name FROM pragma_table_info('$table')")
                // Version 38 tells which source a list is of.
                val since = if (table == "effective_list") setOf("source_id") else emptySet()
                assertEquals(columns, read("SELECT name FROM pragma_table_info('$table', 'filled')") - since, table)
                run("DELETE FROM main.$table")
                run("INSERT INTO main.$table SELECT ${columns.joinToString { "\"$it\"" }} FROM filled.$table")
            }
        }
        synchronized(asked) { asked.clear() }
        return file
    }

    private fun test(body: suspend CoroutineScope.() -> Unit) = runBlocking { withTimeout(90.seconds) { body() } }

    private fun acrossTheUpdate(schema: Long, version: String) = test {
        val file = former(schema, version)
        clock.instant += 1.hours
        App(file, "0.0.31").use { app ->
            assertEquals(listOf("one 1", "two 1", null), app.lines(), "before anything")
            app.importer.purgeOrphans()
            app.importer.replayStoredLists()
            app.guideImporter.purgeOrphans()
            assertEquals(listOf("one 1", "two 1", null), app.lines(), "once started")

            val sameList = app.linesLeftOpen(this) { assertIs<ImportResult.Imported>(app.importer.import(app.source())) }
            assertEquals(setOf(listOf("one 1", "two 1", null)), sameList.toSet(), "while the same list is read again whole")

            assertNull(app.guideImporter.importIfDue(app.guide()), "the guide is not due for the update")
            names = names + "three"
            depths = depths + ("three" to 200)
            app.importer.import(app.source())
            assertEquals(listOf("one 1", "two 1", null, null), app.lines(), "a new channel, whose programmes are still to come")
            val gained = app.linesLeftOpen(this) { app.guideImporter.import(app.guide()) }
            assertEquals(listOf("one 1", "two 1", null, "three 1"), gained.last(), "without a move")

            clock.instant += 13.hours
            isGuideRefused = true
            assertFailsWith<NetException> { app.guideImporter.importIfDue(app.guide()) }
            assertEquals(listOf("one 14", "two 14", null, "three 14"), app.lines(), "a guide that is refused leaves what is there")
        }
    }

    @Test
    fun theLinesKeepTheirProgrammesFromTheSchemaOf29() = acrossTheUpdate(35, "0.0.29")

    @Test
    fun theLinesKeepTheirProgrammesFromTheSchemaOf30() = acrossTheUpdate(37, "0.0.30")

    /** The guide of a channel that has fewer days than the others ends first, as long as nothing brings the next one. */
    @Test
    fun aGuideNotImportedForADayShowsSomeOfItsChannelsOnly() = test {
        depths = mapOf("one" to 200, "two" to 24)
        val file = former(35, "0.0.29")
        clock.instant += 23.hours
        App(file, "0.0.31").use { app -> assertFalse(app.guides.hasEnded(app.guide(), clock.now()), "each channel has its last programme still") }
        clock.instant += 3.hours
        App(file, "0.0.31").use { app ->
            app.guideImporter.purgeOrphans()
            assertEquals(listOf("one 26", null, null), app.lines())
            assertTrue(app.guides.hasProgrammes(app.guide()))
            assertTrue(app.guides.hasEnded(app.guide(), clock.now()))
            assertTrue(app.guides.plans().single().isDue(clock.now()))
            depths = mapOf("one" to 200, "two" to 200)
            app.guideImporter.importIfDue(app.guide())
            assertEquals(listOf("one 26", "two 26", null), app.lines())
            assertFalse(app.guides.hasEnded(app.guide(), clock.now()))
        }
    }

    /** Counted at the import, whatever was deleted since; of those the guide follows and a list shows alone. */
    @Test
    fun aGuideHasEndedOnceHalfOfTheChannelsItHadProgrammesForHaveNoneLeft() = test {
        names = listOf("one", "two", "three", "nobody")
        depths = mapOf("one" to 200, "two" to 5, "three" to 20, "elsewhere" to 2)
        val file = former(37, "0.0.30")
        clock.instant += 13.hours
        App(file, "0.0.32").use { app ->
            suspend fun hasEnded() = app.guides.hasEnded(app.guide(), clock.now())
            app.guideImporter.purgeOrphans()
            assertFalse(hasEnded(), "one of three")
            assertFalse(app.guides.hasEnded("unknown", clock.now()))
            clock.instant += 8.hours
            assertTrue(hasEnded(), "two of three")

            depths = depths + ("three" to 200)
            app.guideImporter.importIfDue(app.guide())
            clock.instant += 30.hours
            assertFalse(hasEnded(), "none of the two left: the other was over already at the import")
        }
    }

    /**
     * The provider gave other numbers to its channels, and they could not be matched once its list was in place: none shows the programme of another, and the
     * next start gives them theirs, without any request.
     */
    @Test
    fun channelsThatCouldNotBeMatchedAreAtTheNextStart() = test {
        val file = former(37, "0.0.30")
        App(file, "0.0.32").use { app ->
            renumbered(app)
            app.execute("DROP TRIGGER stopped")
            assertEquals(1, app.unmatched.size, "it is told")
            assertEquals(listOf(null, null, null), app.lines())
            assertNull(app.importer.importIfDue(app.source()), "the source is not due")
        }
        clock.instant += 1.hours
        App(file, "0.0.32").use { app ->
            synchronized(asked) { asked.clear() }

            app.importer.matchLeft()

            assertEquals(listOf("one 1", "two 1", null), app.lines())
            assertEquals(emptyList(), synchronized(asked) { asked.toList() })
            assertTrue(app.guides.plans().single().isDue(clock.now()), "what it kept no programme for is to come")
            val before = app.registry.all()
            app.importer.matchLeft()
            assertEquals(before, app.registry.all(), "once")
        }
    }

    /** As it is in the database of a former version, with the programme of another channel. */
    @Test
    fun theListLeftUnmatchedByAFormerVersionIsMatchedAtTheStart() = test {
        val file = former(37, "0.0.30")
        App(file, "0.0.30").use { app ->
            val matches = app.rowsOf("epg_match")
            renumbered(app)
            app.execute("DROP TRIGGER stopped")
            app.execute("DELETE FROM epg_match")
            matches.forEach { row -> app.execute("INSERT INTO epg_match VALUES (${row.joinToString { value -> value?.let { "'$it'" } ?: "NULL" }})") }
            assertEquals(listOf("two 0", null, null), app.lines())
        }
        App(file, "0.0.32").use { app ->
            app.importer.matchLeft()
            assertEquals(listOf("one 0", "two 0", null), app.lines())
        }
    }

    @Test
    fun onlyTheSourceLeftUnmatchedIsMatchedAgain() = test {
        App(File(folder, "two.db"), "0.0.32").use { app ->
            val (left, other) = listOf("Left", "Other").map { name -> panel(app, name).also { app.importer.import(it) } }
            app.announced.addOnce(left)
            app.guides.link(other, app.guide(), GuideOrigin.MANUAL)
            app.execute("DELETE FROM classification_due")
            app.execute("UPDATE epg_match SET score = 7")
            app.execute("UPDATE source SET last_checked_at = NULL WHERE id = '$left'")
            val before = app.registry.all()

            app.importer.matchLeft()

            assertEquals(1, app.compared)
            assertEquals(setOf(left), app.rowsOf("classification_due").map { it.first() }.toSet())
            val scores = app.rowsOf("epg_match").map { it[0] to it[5] }.toSet()
            assertEquals(setOf<Pair<String?, String?>>(left to "100", other to "7"), scores)
            assertEquals(before.single { it.id == other }, app.registry.all().single { it.id == other })
            assertTrue(app.registry.all().single { it.id == left }.last_checked_at != null)
        }
    }

    /** It has nothing to match, which is known once. */
    @Test
    fun aSourceWithoutAGuideIsTakenUpOnce() = test {
        App(File(folder, "none.db"), "0.0.32").use { app ->
            app.importer.import(panel(app, "Panel"))
            app.execute("UPDATE source SET last_checked_at = NULL")

            app.importer.matchLeft()
            assertTrue(app.registry.all().single().last_checked_at != null)
            assertEquals(1, app.compared)

            app.importer.matchLeft()
            assertEquals(1, app.compared)
            assertEquals(0, app.unmatched.size)
        }
    }

    /** A match that fails again leaves the list to be matched, by what comes next: here its import. */
    @Test
    fun aMatchThatFailsAtTheStartIsTriedAgain() = test {
        val file = former(37, "0.0.30")
        App(file, "0.0.32").use { app ->
            renumbered(app)
            app.importer.matchLeft()
            assertEquals(2, app.unmatched.size)
            app.execute("DROP TRIGGER stopped")
            app.importer.import(app.source())
            assertEquals(listOf("one 0", "two 0", null), app.lines())
        }
    }

    /** The process itself is stopped as the matches are written, the list being in place. */
    @Test
    fun aProcessKilledBeforeItsChannelsAreMatchedLeavesThemToTheNextStart() = test {
        val file = former(37, "0.0.30")
        ids = 2
        val java = File(System.getProperty("java.home"), "bin/java").path
        val child = ProcessBuilder(java, "-cp", System.getProperty("java.class.path"), KilledImport::class.java.name, file.path)
            .redirectErrorStream(true).redirectOutput(File(folder, "child.log")).start()
        assertTrue(child.waitFor(60, TimeUnit.SECONDS))
        assertEquals(KilledImport.KILLED, child.exitValue(), File(folder, "child.log").readText())
        App(file, "0.0.32").use { app ->
            assertEquals(listOf(null, null, null), app.lines())
            assertNull(app.registry.all().single().last_checked_at)

            app.importer.matchLeft()

            assertEquals(listOf("one 0", "two 0", null), app.lines())
        }
    }

    /** An import that puts the list of other numbers in place, and fails to match its channels. */
    private suspend fun renumbered(app: App) {
        ids = 2
        app.execute("CREATE TRIGGER stopped BEFORE INSERT ON epg_match BEGIN SELECT RAISE(ABORT, 'fictive'); END")
        assertIs<ImportResult.Imported>(app.importer.import(app.source()))
    }
}

/** A process of its own, which ends without a word as the import of the source writes the first match. */
internal object KilledImport {
    const val KILLED = 9

    @JvmStatic
    fun main(args: Array<String>): Unit = runBlocking {
        val file = args.single()
        val io = Dispatchers.IO.limitedParallelism(1)
        val clock = SettableClock()
        val driver = RecordingDriver(DriverFactory(file).createDriver())
        val database = createDatabase(driver)
        val vault = CipherSecretVault.memoryOnly(AesGcmCipher.sessionKey(), io)
        val registry = SourceRegistry(SourceStore(database, clock), vault, io)
        val source = registry.all().single()
        SourceSecrets.Xtream("fictive-user", "fictive-pass").fields().forEach { (field, value) -> vault.put(field.keyOf(source.id), value) }
        val channels = ChannelStore(database, vault, io)
        val matches = EpgMatchStore(database, io)
        val guides = GuideStore(database, vault, matches, clock, io)
        val announced = AnnouncedGuides(registry, channels, guides, importGuide = { GuideImportResult.Empty }, importDue = {})
        val net = NetClient(OkHttpClient(), NetConfig(appVersion = "1.0"), Dispatchers.IO)
        val spool = Path(File(file).parent, "child")
        driver.beforeExecute = { if ("INTO epg_match" in it) Runtime.getRuntime().halt(KILLED) }
        SourceImporter(registry, channels, matches, announced, SourceReaders(net, spool, clock, io), clock, io, appVersion = "0.0.32").import(source.id)
        error("not killed")
    }
}
