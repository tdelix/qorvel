package io.github.zimbrel.qorvel.core.refresh

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import io.github.zimbrel.qorvel.core.db.*
import io.github.zimbrel.qorvel.core.model.SourceAddress
import io.github.zimbrel.qorvel.core.model.SourceType
import io.github.zimbrel.qorvel.core.net.NetClient
import io.github.zimbrel.qorvel.core.net.NetConfig
import io.github.zimbrel.qorvel.core.net.Online
import io.github.zimbrel.qorvel.core.net.RedirectingInterceptor
import io.github.zimbrel.qorvel.core.profile.ProfileStore
import io.github.zimbrel.qorvel.core.secret.AesGcmCipher
import io.github.zimbrel.qorvel.core.secret.CipherSecretVault
import io.github.zimbrel.qorvel.core.sources.*
import io.github.zimbrel.qorvel.core.sources.xmltv.XmltvReader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.io.files.Path
import mockwebserver3.*
import okhttp3.OkHttpClient
import okio.BufferedSink
import okio.source
import java.io.File
import java.nio.file.Files
import java.sql.DriverManager
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Properties
import kotlin.test.Test
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.measureTime

class RefreshOnlineBenchTest {
    private val format = DateTimeFormatter.ofPattern("yyyyMMddHHmmss +0000").withZone(ZoneOffset.UTC)
    private val desc = "Une description fictive assez longue pour ressembler à celles des guides, avec des mots qui se suivent. ".repeat(3)

    private fun guideFile(channels: Int): File = File.createTempFile("guide", ".xml").apply {
        val from = Instant.now().epochSecond / 3600 * 3600 - 86_400
        bufferedWriter().use { out ->
            out.write("<tv>\n")
            repeat(channels) { out.write("<channel id=\"c$it.fr\"><display-name>Channel $it</display-name></channel>\n") }
            repeat(channels) { channel ->
                repeat(8 * 32) { at ->
                    val start = from + at * 2700L
                    out.write("<programme start=\"${format.format(Instant.ofEpochSecond(start))}\" stop=\"${format.format(Instant.ofEpochSecond(start + 2700))}\" channel=\"c$channel.fr\"><title lang=\"fr\">Émission $at de $channel</title><desc lang=\"fr\">$desc</desc><category>Film</category></programme>\n")
                }
            }
            out.write("</tv>")
        }
    }

    private class FileBody(private val file: File) : MockResponseBody {
        override val contentLength get() = file.length()
        override fun writeTo(sink: BufferedSink) { file.source().use { sink.writeAll(it) } }
    }

    @Test
    fun bench() = runBlocking {
        for (channels in listOf(200, 1000, 1000)) guide(channels)
        for (channels in listOf(10_000, 30_000, 30_000, 60_000)) xtream(channels)
    }

    private inner class App {
        val file = File.createTempFile("bench", ".db").also { it.delete() }
        val url = "jdbc:sqlite:${file.path}"
        init { DriverManager.getConnection(url).use { it.createStatement().use { s -> s.execute("PRAGMA journal_mode=WAL") } } }
        val driver = JdbcSqliteDriver(url, Properties(), QorvelDatabase.Schema)
        val database = createDatabase(driver)
        val io = Dispatchers.IO.limitedParallelism(1)
        val clock = Clock.System
        val server = MockWebServer().apply { start() }
        val net = NetClient(OkHttpClient.Builder().addInterceptor(RedirectingInterceptor(server) { null }).build(), NetConfig(appVersion = "1.0"), Dispatchers.IO)
        val vault = CipherSecretVault.memoryOnly(AesGcmCipher.sessionKey(), io)
        val sources = SourceStore(database, clock)
        val registry = SourceRegistry(sources, vault, io)
        val channels = ChannelStore(database, vault, io)
        val matches = EpgMatchStore(database, io)
        val guides = GuideStore(database, vault, matches, clock, io)
        val reader = XmltvReader(net)
        val importer = GuideImporter(guides, GuideContentStore(database, io), matches, ProfileStore(database, clock), reader, clock, io, deviceLanguages = { listOf("fr") }, freeSpace = { Long.MAX_VALUE }, appVersion = "1.0")
        val spool: File = Files.createTempDirectory("bench").toFile()
        val sourceImporter = SourceImporter(registry, channels, matches, AnnouncedGuides(registry, channels, guides, importGuide = { GuideImportResult.Empty }, importDue = {}), SourceReaders(net, Path(spool.path), clock, io), clock, io, "1.0")
        fun close() { server.close(); net.close(); driver.close(); spool.deleteRecursively(); listOf("", "-wal", "-shm").forEach { File(file.path + it).delete() } }
    }

    private suspend fun timed(run: suspend (Online) -> Any): Triple<Any, Duration, Duration> {
        var online = Duration.ZERO
        lateinit var result: Any
        val whole = measureTime { result = run { ask -> online += measureTime { ask() } } }
        return Triple(result, online, whole)
    }

    private suspend fun guide(count: Int) {
        val app = App()
        val xml = guideFile(count)
        app.server.dispatcher = object : Dispatcher() { override fun dispatch(request: RecordedRequest) = MockResponse.Builder().body(FileBody(xml)).build() }
        val source = app.sources.add(SourceType.XTREAM, "Fictive", SourceAddress("example.invalid"))
        app.channels.replaceCache(source, channels = (0 until count).map { ReadChannel(key = "$it", name = "Channel $it", tvgId = "c$it.fr", stream = StreamRef.ProviderId("$it")) })
        val id = app.guides.add("http://example.invalid/guide.xml")
        app.guides.link(source, id, GuideOrigin.MANUAL)
        val read = measureTime { app.reader.read("http://example.invalid/guide.xml", {}, {}) }
        for (name in listOf("first", "again")) {
            val (result, online, whole) = timed { app.importer.import(id, it) }
            println("BENCH guide channels=$count xmlMB=${xml.length() / 1_000_000} $name readAloneMs=${read.inWholeMilliseconds} onlineMs=${online.inWholeMilliseconds} wholeMs=${whole.inWholeMilliseconds} requests=${app.server.requestCount} $result")
        }
        app.close()
        xml.delete()
    }

    private suspend fun xtream(count: Int) {
        val app = App()
        val categories = (0 until 200).joinToString(",", "[", "]") { """{"category_id":"$it","category_name":"FR| Category $it"}""" }
        val streams = (1..count).joinToString(",", "[", "]") { """{"num":$it,"stream_id":$it,"name":"FR| Channel fictive $it HD","stream_icon":"http://logo.example.invalid/images/$it.png","epg_channel_id":"c$it.fr","added":"1700000000","category_id":"${it % 200}","tv_archive":1,"tv_archive_duration":"7","direct_source":""}""" }
        app.server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest) = MockResponse.Builder().body(when (request.url.queryParameter("action")) {
                null -> """{"user_info":{"auth":1,"status":"Active"}}"""
                "get_live_categories" -> categories
                else -> streams
            }).build()
        }
        val id = app.registry.add("Panel", SourceAddress("panel.example.invalid", "http", ""), SourceSecrets.Xtream("fictive-user", "fictive-pass"))
        for (name in listOf("first", "again")) {
            val (result, online, whole) = timed { app.sourceImporter.import(id, it) }
            println("BENCH xtream channels=$count jsonMB=${streams.length / 1_000_000} $name onlineMs=${online.inWholeMilliseconds} wholeMs=${whole.inWholeMilliseconds} $result")
        }
        app.close()
    }
}
