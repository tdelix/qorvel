package io.github.zimbrel.qorvel.desktop

import io.github.zimbrel.qorvel.core.sources.SourceEntry
import io.github.zimbrel.qorvel.teststreams.TestStreams
import io.github.zimbrel.qorvel.teststreams.WatchedConnections
import java.awt.Color
import java.awt.image.BufferedImage
import java.net.InetAddress
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import javax.imageio.ImageIO
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okio.Buffer

/** A fictive panel on this computer: two channels, a few movies and a series, whose streams last and come from the same server. */
internal class MovieProvider(private val arePlayable: Boolean = false, private val hasReplay: Boolean = false) : AutoCloseable {
    /** What was asked for: the action, or the file of a stream. */
    val asked: MutableList<String> = CopyOnWriteArrayList()
    val streams: List<String> get() = asked.filter { it.endsWith(".ts") || it.endsWith(".mkv") || it.endsWith(".mp4") }

    private val server: MockWebServer = MockWebServer().apply {
        dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.url.encodedPath
                if (path.endsWith(".png")) return picture(path)
                if (path.endsWith("xmltv.php")) return MockResponse(body = guide()).also { asked += "guide" }
                if (!path.endsWith("player_api.php")) return if (arePlayable) played(path, request.headers["Range"]) else stream(path)
                val action = request.url.queryParameter("action") ?: "user"
                asked += action
                return MockResponse(body = ANSWERS[action]?.replace(HERE, server.url("/pictures").toString())?.let { if (hasReplay) it.replace("\"stream_id\":7,", "\"stream_id\":7,\"tv_archive\":1,\"tv_archive_duration\":\"3\",").replace("\"server_info\":{}", "\"server_info\":{\"timezone\":\"UTC\"}") else it } ?: "[]")
            }
        }
        start(InetAddress.getByName("127.0.0.1"), 0)
    }
    private val watched: WatchedConnections = WatchedConnections(server.port)

    val source = SourceEntry.Xtream(watched.url("/"), "fictive-user", "fictive-word")

    val guideAddress: String = watched.url("/xmltv.php")

    /** It says what each channel shows: the provider is asked nothing more of it beside a stream. */
    private fun guide(): String {
        val now = Instant.now()
        fun at(hours: Long) = DateTimeFormatter.ofPattern("yyyyMMddHHmmss +0000").withZone(ZoneOffset.UTC).format(now.plus(hours, ChronoUnit.HOURS))
        return listOf("gamma", "delta").joinToString("", "<tv>", "</tv>") { id ->
            """<channel id="$id"><display-name>$id</display-name></channel>""" +
                (-1L..4L).joinToString("") { """<programme start="${at(it)}" stop="${at(it + 1)}" channel="$id"><title>The news</title></programme>""" }
        }
    }

    /** The first channel and the first movie have a picture, green; the server has not those of the second ones. */
    private fun picture(path: String): MockResponse {
        asked += path.substringAfterLast('/')
        if ("missing" in path) return MockResponse(code = 404)
        val image = BufferedImage(64, 64, BufferedImage.TYPE_INT_RGB).apply { createGraphics().apply { color = Color(GREEN); fillRect(0, 0, 64, 64) } }
        return MockResponse.Builder().addHeader("Content-Type", "image/png").body(Buffer().also { ImageIO.write(image, "png", it.outputStream()) }).build()
    }

    private fun stream(path: String): MockResponse {
        asked += path.substringAfterLast('/')
        // A minute of it.
        return MockResponse.Builder().addHeader("Content-Type", "video/mp2t").body(Buffer().write(ByteArray(1_200 * 1_024))).throttleBody(1_024, 50, TimeUnit.MILLISECONDS).build()
    }

    /** A minute of a picture, two sounds and French subtitles, as a server of files gives it. */
    private fun played(path: String, range: String?): MockResponse {
        asked += path.substringAfterLast('/')
        return TestStreams.inParts(TestStreams.lastingWithTracks.path, range)
    }

    /** The most connections it had open at once, those for the pictures aside: they are asked for beside a stream, as if of another server. */
    fun most(): Int = watched.most()

    override fun close() {
        watched.close()
        server.close()
    }

    companion object {
        const val GREEN = 0xFF00C040.toInt()
        private const val HERE = "http://pictures.invalid"
        private val ANSWERS = mapOf(
            "user" to """{"user_info":{"auth":1,"status":"Active","max_connections":"1"},"server_info":{}}""",
            "get_live_categories" to """[{"category_id":"1","category_name":"News"}]""",
            "get_live_streams" to """[{"stream_id":7,"name":"Gamma","epg_channel_id":"gamma","stream_icon":"http://pictures.invalid/channel.png","category_id":"1"},{"stream_id":8,"name":"Delta","epg_channel_id":"delta","stream_icon":"http://pictures.invalid/missing-channel.png","category_id":"1"}]""",
            "get_vod_categories" to """[{"category_id":"21","category_name":"Action"},{"category_id":"23","category_name":"Drama"}]""",
            "get_vod_streams" to """[
                {"stream_id":2001,"name":"Alpha Road","stream_icon":"http://pictures.invalid/movie.png","category_id":"21","container_extension":"mkv"},
                {"stream_id":2002,"name":"Beta Road","stream_icon":"http://pictures.invalid/missing-movie.png","category_id":"21","container_extension":"mp4"},
                {"stream_id":2005,"name":"Epsilon","category_id":"23","container_extension":"mp4"}]""",
            "get_vod_info" to """{"info":{"plot":"A fictive story.","duration_secs":7200,"releasedate":"2019-05-12"},"movie_data":{"stream_id":2001}}""",
            "get_series_categories" to """[{"category_id":"31","category_name":"Police"}]""",
            "get_series" to """[{"series_id":3001,"name":"Alpha Harbour","category_id":"31"},{"series_id":3002,"name":"Beta Harbour","category_id":"31"}]""",
            "get_series_info" to """{"info":{"plot":"A fictive harbour."},"episodes":{
                "1":[{"id":"4001","episode_num":1,"title":"The Quay","container_extension":"mkv","season":1,"info":{"duration_secs":2880}}],
                "2":[{"id":"4002","episode_num":1,"title":"The Crane","container_extension":"mkv","season":2,"info":{"duration_secs":2880}}]}}""",
        )
    }
}
