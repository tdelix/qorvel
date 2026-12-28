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
 * TS stream, an HLS stream, a TS stream lost midway and a 404. Records every request, headers included.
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
                return when (request.url.encodedPath) {
                    LOST_PATH -> TestStreams.lostMidway(TestStreams.ts.first().path)
                    MOVIE_PATH -> TestStreams.inParts(TestStreams.movie.path, request.headers["Range"])
                    BROADCAST_PATH -> TestStreams.inParts(TestStreams.ts.first().path, request.headers["Range"])
                    WHOLE_PATH -> TestStreams.inParts(TestStreams.movie.path, range = null)
                    else -> streams.dispatch(request)
                }
            }
        }
        server.start(InetAddress.getByName(LOOPBACK), 0)
    }

    /** The address of [path] on this server, written from the literal loopback address (no reverse lookup). */
    fun url(path: String): String = "http://$LOOPBACK:${server.port}$path"

    val playable = PlaybackItem(url(TestStreams.ts.first().path))
    val otherPlayable = PlaybackItem(url(TestStreams.hls.first().path))
    val subtitled = PlaybackItem(url(TestStreams.subtitledByImages.path))
    val lostMidway = PlaybackItem(url(LOST_PATH))

    /** A movie, its server giving the parts it is asked for. */
    val movie = PlaybackItem(url(MOVIE_PATH), isRecording = true, isMovable = true)

    /** One in the format of the channels, which says nowhere how long it is, from the same server. */
    val broadcastMovie = PlaybackItem(url(BROADCAST_PATH), isRecording = true, isMovable = true)

    /** [movie] from a server that gives it from its beginning, whatever it is asked: a Matroska file, which libVLC takes for one to move in. */
    val wholeMovie = PlaybackItem(url(WHOLE_PATH), isRecording = true, isMovable = true)
    val unreachable = PlaybackItem(url("/streams/none.ts"))

    /** The paths served so far, oldest first. */
    fun paths(): List<String> = requests.map { it.url.encodedPath }

    /** The item among [playable], [otherPlayable], [subtitled], [lostMidway] and [unreachable] whose stream was requested last. */
    fun lastRequested(): PlaybackItem? {
        val path = requests.lastOrNull()?.url?.encodedPath ?: return null
        return listOf(playable, otherPlayable, subtitled, lostMidway, unreachable).firstOrNull { item ->
            val itemPath = item.url.substringAfter(":${server.port}")
            path == itemPath || (itemPath.endsWith(".m3u8") && path.startsWith(itemPath.substringBeforeLast('/') + "/"))
        }
    }

    /** How many times the address of [item] itself was requested. */
    fun timesRequested(item: PlaybackItem): Int = requests.count { url(it.url.encodedPath) == item.url }

    override fun close() = server.close()

    private companion object {
        const val LOOPBACK = "127.0.0.1"
        const val LOST_PATH = "/streams/lost.ts"
        const val MOVIE_PATH = "/streams/movie.mkv"
        const val BROADCAST_PATH = "/streams/movie.ts"
        const val WHOLE_PATH = "/streams/whole-movie.mkv"
    }
}
