package io.github.zimbrel.qorvel.syncclient

import com.sun.net.httpserver.HttpServer
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import java.net.InetAddress
import java.net.InetSocketAddress
import java.util.concurrent.Executors
import org.junit.rules.ExternalResource

/** A storage that gives a byte now and then, for as long as it is listened to: never silent, never done. */
class TricklingServer : ExternalResource() {
    private val threads = Executors.newCachedThreadPool()
    private val server = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0)
    val origin get() = "http://127.0.0.1:${server.address.port}"
    val client = HttpClient(OkHttp)

    override fun before() {
        server.executor = threads
        server.createContext("/") { exchange ->
            exchange.sendResponseHeaders(200, 0)
            runCatching {
                while (true) {
                    // An empty line, for a stream of events as for anything else.
                    exchange.responseBody.write('\n'.code)
                    exchange.responseBody.flush()
                    Thread.sleep(20)
                }
            }
        }
        server.createContext(FLOOD) { exchange ->
            exchange.sendResponseHeaders(if (exchange.requestMethod == "PUT") 404 else 200, 0)
            runCatching { while (true) exchange.responseBody.write(ByteArray(64 * 1_024)) }
        }
        server.start()
    }

    override fun after() {
        client.close()
        server.stop(0)
        threads.shutdownNow()
    }

    companion object {
        /** Whatever is asked under it is answered as fast as the line goes, and without end. */
        const val FLOOD = "/flood"
    }
}
