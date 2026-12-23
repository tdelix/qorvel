package io.github.zimbrel.qorvel.tv.player

import io.github.zimbrel.qorvel.teststreams.TestStreams
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import java.net.InetAddress
import java.util.concurrent.CopyOnWriteArrayList

/**
 * The generated streams of :test-streams on a local server, as the items of the contract suite: a
 * TS stream, an HLS stream and a 404. Records every request, headers included.
 */
class LocalStreamServer : AutoCloseable {
    private val server = MockWebServer()
    private val streams = TestStreams.dispatcher()

    /** Every request served, oldest first. */
    val requests: MutableList<RecordedRequest> = CopyOnWriteArrayList()

    init {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                requests += request
                return streams.dispatch(request)
            }
        }
        server.start(InetAddress.getByName(LOOPBACK), 0)
    }

    /** The address of [path] on this server, written from the literal loopback address (no reverse lookup). */
    fun url(path: String): String = "http://$LOOPBACK:${server.port}$path"

    val playable = PlaybackItem(url(TestStreams.ts.first().path))
    val otherPlayable = PlaybackItem(url(TestStreams.hls.first().path))
    val subtitled = PlaybackItem(url(TestStreams.subtitledByImages.path))
    val unreachable = PlaybackItem(url("/streams/none.ts"))

    /** The item among [playable], [otherPlayable], [subtitled] and [unreachable] whose stream was requested last. */
    fun lastRequested(): PlaybackItem? {
        val path = requests.lastOrNull()?.url?.encodedPath ?: return null
        return listOf(playable, otherPlayable, subtitled, unreachable).firstOrNull { item ->
            val itemPath = item.url.substringAfter(":${server.port}")
            path == itemPath || (itemPath.endsWith(".m3u8") && path.startsWith(itemPath.substringBeforeLast('/') + "/"))
        }
    }

    override fun close() = server.close()

    private companion object {
        const val LOOPBACK = "127.0.0.1"
    }
}
