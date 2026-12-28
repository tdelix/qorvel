package io.github.zimbrel.qorvel.core.refresh

import io.github.zimbrel.qorvel.core.classify.ChannelDatabase
import io.github.zimbrel.qorvel.core.classify.ClassifyDictionaries
import io.github.zimbrel.qorvel.core.classify.Csv
import io.github.zimbrel.qorvel.core.classify.readBundledChannelDatabase
import io.github.zimbrel.qorvel.core.db.ChannelClassifier
import io.github.zimbrel.qorvel.core.db.ChannelStore
import io.github.zimbrel.qorvel.core.db.DeviceSettingStore
import io.github.zimbrel.qorvel.core.db.EpgMatchStore
import io.github.zimbrel.qorvel.core.db.FIXED_INSTANT
import io.github.zimbrel.qorvel.core.db.FixedClock
import io.github.zimbrel.qorvel.core.db.GuideStore
import io.github.zimbrel.qorvel.core.db.SettableClock
import io.github.zimbrel.qorvel.core.db.SourceRegistry
import io.github.zimbrel.qorvel.core.db.SourceStore
import io.github.zimbrel.qorvel.core.db.createDatabase
import io.github.zimbrel.qorvel.core.db.inMemoryDriver
import io.github.zimbrel.qorvel.core.model.SourceAddress
import io.github.zimbrel.qorvel.core.net.NetClient
import io.github.zimbrel.qorvel.core.net.NetConfig
import io.github.zimbrel.qorvel.core.net.RedirectingInterceptor
import io.github.zimbrel.qorvel.core.secret.AesGcmCipher
import io.github.zimbrel.qorvel.core.secret.CipherSecretVault
import io.github.zimbrel.qorvel.core.sources.SourceReaders
import io.github.zimbrel.qorvel.core.sources.SourceSecrets
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.io.files.Path
import kotlinx.serialization.json.JsonPrimitive
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.OkHttpClient
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.measureTime

/**
 * A large list is imported and classified, by the copy of the iptv-org database the app carries, within a budget; the copy is
 * read once per process. A local server answers: no source is asked anything.
 *
 * Budgets: at least three times what the builder measured while the tests of the app ran beside: [LIST_BUDGET] for the import
 * and the classification of [CHANNELS] channels (1.9 s for M3U, 1.3 s for Xtream), [READ_BUDGET] for the reading of the copy
 * (0.8 s). A copy read again for each channel goes well past them; one read at each import is caught by the count. The first
 * import, which warms the code up, is not timed; the copy is read during it.
 */
class ImportTimeBudgetTest {

    private val server = MockWebServer()
    private val spoolDir: File = Files.createTempDirectory("import-budget-test").toFile()

    // One thread: the in-memory driver has one connection, which transactions of two threads would share.
    private val io = Dispatchers.IO.limitedParallelism(1)
    private val net = NetClient(OkHttpClient.Builder().addInterceptor(RedirectingInterceptor(server) { null }).build(), NetConfig(appVersion = "1.0"), Dispatchers.IO)
    private val driver = inMemoryDriver()
    private val database = createDatabase(driver)
    private val vault = CipherSecretVault.memoryOnly(AesGcmCipher.sessionKey(), io)
    private val registry = SourceRegistry(SourceStore(database, FixedClock(FIXED_INSTANT)), vault, io)
    private val channels = ChannelStore(database, vault, io)
    private val matches = EpgMatchStore(database, io)
    private val guides = GuideStore(database, vault, matches, FixedClock(FIXED_INSTANT), io)
    private val announced = AnnouncedGuides(registry, channels, guides, importGuide = { GuideImportResult.Empty }, importDue = {})
    private val importer = SourceImporter(registry, channels, matches, announced, SourceReaders(net, Path(spoolDir.path), FixedClock(FIXED_INSTANT), io), SettableClock(), io, "1.0")
    private val classifier = ChannelClassifier(database, DeviceSettingStore(database, FixedClock(FIXED_INSTANT)), io)

    @BeforeTest
    fun startServer() = server.start()

    @AfterTest
    fun cleanUp() {
        server.close()
        net.close()
        driver.close()
        spoolDir.deleteRecursively()
    }

    @Test
    fun aLargeListIsImportedAndClassifiedWithinItsBudgetAndTheCopyIsReadOnce() = runBlocking {
        val list = list()
        serve(list)
        importAndClassify(registry.add("Warm-up", null, M3U))

        val m3u = importAndClassify(registry.add("List", null, M3U))
        val xtream = importAndClassify(registry.add("Panel", PANEL, XTREAM))

        println("Import and classification of $CHANNELS channels: M3U $m3u, Xtream $xtream")
        assertTrue(m3u < LIST_BUDGET, "M3U: $m3u")
        assertTrue(xtream < LIST_BUDGET, "Xtream: $xtream")
        assertEquals(1, ChannelDatabase.bundledReads)
    }

    @Test
    fun theCopyIsReadWithinItsBudget() {
        val read = measureTime {
            ChannelDatabase.read(
                readBundledChannelDatabase("channels.csv"),
                readBundledChannelDatabase("qorvel-fr-be-ch.csv"),
                readBundledChannelDatabase("SOURCE"),
                ClassifyDictionaries.bundled,
                readBundledChannelDatabase("casing.tsv"),
            )
        }
        println("Reading of the copy: $read")
        assertTrue(read < READ_BUDGET, "$read")
    }

    private suspend fun importAndClassify(id: String): Duration = measureTime {
        assertEquals(ImportResult.Imported(channels = CHANNELS, skipped = 0), importer.import(id))
        classifier.classifyDue()
    }

    /** Names as lists write them: a third by the id of a known channel, a third by its name behind a prefix, a third unknown. */
    private fun list(): List<Entry> {
        val known = Csv.records(readBundledChannelDatabase("channels.csv")).drop(1).filter { it.size > 1 && it[1].isNotBlank() }
        return (1..CHANNELS).map { n ->
            val row = known[(n * 7) % known.size]
            val group = GROUPS[n % GROUPS.size]
            when (n % 3) {
                0 -> Entry(n, row[1], row[0], group)
                1 -> Entry(n, "${group.substringBefore('|')}| ${row[1]} HD", null, group)
                else -> Entry(n, "Fictive $n", null, group)
            }
        }
    }

    private class Entry(val number: Int, val name: String, val tvgId: String?, val group: String)

    private fun serve(list: List<Entry>) {
        val m3u = "#EXTM3U\n" + list.joinToString("") { entry ->
            val id = entry.tvgId?.let { " tvg-id=\"$it\"" }.orEmpty()
            "#EXTINF:-1$id group-title=\"${entry.group}\",${entry.name}\nhttp://stream.invalid/${entry.number}\n"
        }
        val categories = GROUPS.withIndex().joinToString(",", "[", "]") { (index, name) -> """{"category_id":"$index","category_name":${JsonPrimitive(name)}}""" }
        val streams = list.joinToString(",", "[", "]") { entry ->
            val id = entry.tvgId?.let { ",\"epg_channel_id\":${JsonPrimitive(it)}" }.orEmpty()
            """{"num":${entry.number},"stream_id":${entry.number},"name":${JsonPrimitive(entry.name)},"category_id":"${GROUPS.indexOf(entry.group)}"$id}"""
        }
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = MockResponse.Builder().body(
                when (request.url.queryParameter("action")) {
                    null -> if (request.url.encodedPath.endsWith(".m3u")) m3u else """{"user_info":{"auth":1,"status":"Active"}}"""
                    "get_live_categories" -> categories
                    else -> streams
                },
            ).build()
        }
    }

    private companion object {
        const val CHANNELS = 10_000
        val LIST_BUDGET = 6.seconds
        val READ_BUDGET = 3.seconds
        val PANEL = SourceAddress("panel.example.invalid", "https", "/panel")
        val M3U = SourceSecrets.M3u("http://list.example.invalid/list.m3u")
        val XTREAM = SourceSecrets.Xtream("fictive-user", "fictive-pass")
        val GROUPS = listOf(
            "FR| GENERALISTES", "FR| SPORTS", "FR| CINEMA", "FR| ENFANTS", "BE| INFO", "UK| NEWS", "UK| ENTERTAINMENT", "DE| SPORT",
            "DE| KINDER", "IT| CALCIO", "ES| DEPORTES", "NL| FILMS", "US| MOVIES", "AR| ARABIC", "PT| NOTICIAS", "XXX| ADULTS",
        )
    }
}
