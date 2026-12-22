package io.github.zimbrel.qorvel.teststreams

import java.net.InetAddress
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest

/** The path of a list of two channels: a blue one over HLS, then a red one over TS. */
private const val LIST = "/list.m3u"

/** Serves the test streams and [LIST] to an emulator of this machine, on the port given as the only argument, until it is killed. */
fun main(args: Array<String>) {
    serveStreams(args.single().toInt())
    Thread.currentThread().join()
}

/** Any free port for 0. */
fun serveStreams(port: Int): MockWebServer {
    val streams = TestStreams.dispatcher()
    return MockWebServer().apply {
        dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse =
                if (request.url.encodedPath == LIST) MockResponse(body = list("http://${request.headers["Host"]}")) else streams.dispatch(request)
        }
        start(InetAddress.getByName("127.0.0.1"), port)
    }
}

private fun list(server: String): String = buildString {
    appendLine("#EXTM3U")
    listOf("Blue channel" to TestStreams.hls.first(), "Red channel" to TestStreams.ts.first()).forEach { (name, stream) ->
        appendLine("#EXTINF:-1 group-title=\"Test\",$name")
        appendLine(server + stream.path)
    }
}
