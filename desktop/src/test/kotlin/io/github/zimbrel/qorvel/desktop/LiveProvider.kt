package io.github.zimbrel.qorvel.desktop

import io.github.zimbrel.qorvel.teststreams.TestStreams
import io.github.zimbrel.qorvel.teststreams.WatchedConnections
import java.net.InetAddress
import java.util.concurrent.CopyOnWriteArrayList
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest

/** A provider on this computer: a list of three channels that go on as live ones do, from the same server. */
internal class LiveProvider : AutoCloseable {
    /** What was asked for: `list`, or the number of a channel. */
    val asked: MutableList<String> = CopyOnWriteArrayList()
    val agents: MutableList<String?> = CopyOnWriteArrayList()
    val channels: List<String> get() = asked - "list"

    private val server: MockWebServer = MockWebServer().apply {
        val streams = TestStreams.pacedDispatcher(1.5)
        dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val channel = request.url.queryParameter("channel")
                asked += channel ?: "list"
                agents += request.headers["User-Agent"]
                if (channel != null) return streams.dispatch(request)
                return MockResponse.Builder().body((1..3).joinToString("\n", "#EXTM3U\n") { "#EXTINF:-1 group-title=\"News\",Channel $it\n${addressOf(it)}" }).build()
            }
        }
        start(InetAddress.getByName("127.0.0.1"), 0)
    }
    private val watched: WatchedConnections = WatchedConnections(server.port)

    val list: String get() = watched.url("/list.m3u")

    private fun addressOf(channel: Int) = watched.url("${(if (channel == WITH_TRACKS) TestStreams.lastingWithTracks else TestStreams.lastingTs).path}?channel=$channel")

    /** The most connections it had open at once. */
    fun most(): Int = watched.most()

    fun openNow(): Int = watched.openNow()

    override fun close() {
        watched.close()
        server.close()
    }

    private companion object {
        /** The channel with two sounds and subtitles, the others having one sound. */
        const val WITH_TRACKS = 2
    }
}
