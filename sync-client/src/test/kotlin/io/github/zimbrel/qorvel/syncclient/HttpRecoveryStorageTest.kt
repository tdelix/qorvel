package io.github.zimbrel.qorvel.syncclient

import com.sun.net.httpserver.HttpServer
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import java.net.InetAddress
import java.net.InetSocketAddress
import java.util.concurrent.Executors
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HttpRecoveryStorageTest {
    private val threads = Executors.newCachedThreadPool()

    /** Gives a byte now and then, for as long as it is listened to: never silent, never done. */
    private val trickling = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0).apply {
        executor = threads
        createContext("/") { exchange ->
            exchange.sendResponseHeaders(200, 0)
            runCatching {
                while (true) {
                    exchange.responseBody.write(' '.code)
                    exchange.responseBody.flush()
                    Thread.sleep(20)
                }
            }
        }
        start()
    }
    private val client = HttpClient(OkHttp)

    @After
    fun stop() {
        client.close()
        trickling.stop(0)
        threads.shutdownNow()
    }

    private fun storage(answerMillis: Long) = HttpRecoveryStorage(client, "http://127.0.0.1:${trickling.address.port}", answerMillis)

    @Test
    fun aStorageThatNeverEndsItsAnswerIsNotWaitedForWithoutEnd() = runBlocking(Dispatchers.Default) {
        val token = ByteArray(32)
        val requests = mapOf<String, suspend (HttpRecoveryStorage) -> Any?>(
            "find" to { it.findVault(token) },
            "keyring" to { it.keyring("a".repeat(32), "token", null) },
            "entries" to { it.entries("a".repeat(32), "token", null, 10) },
            "keep" to { it.keepOnly("a".repeat(32), emptySet(), 1, token, null, token) },
        )
        for ((name, request) in requests) {
            val failure = withTimeoutOrNull(5_000) { runCatching { request(storage(answerMillis = 300)) }.exceptionOrNull() }
            assertTrue("$name: $failure", failure is SyncHttpException)
            assertEquals(name, 0 to "unreachable", (failure as SyncHttpException).let { it.status to it.code })
        }
    }

    /** The end of the one who asks is not a storage that does not answer. */
    @Test
    fun whoeverGivesUpIsNotToldOfTheStorage() = runBlocking(Dispatchers.Default) {
        var failure: Throwable? = null
        val asked = async(start = CoroutineStart.UNDISPATCHED) {
            try {
                storage(answerMillis = 60_000).findVault(ByteArray(32))
            } catch (e: Throwable) {
                failure = e
                throw e
            }
        }
        asked.cancelAndJoin()
        assertTrue("$failure", failure is CancellationException)
    }
}
