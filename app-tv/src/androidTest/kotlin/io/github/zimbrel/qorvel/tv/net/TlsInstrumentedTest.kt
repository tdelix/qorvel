package io.github.zimbrel.qorvel.tv.net

import android.security.NetworkSecurityPolicy
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.zimbrel.qorvel.core.net.NetClient
import io.github.zimbrel.qorvel.core.net.NetConfig
import io.github.zimbrel.qorvel.core.net.NetException
import io.ktor.utils.io.readRemaining
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.io.readByteArray
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.net.InetAddress
import java.net.ServerSocket
import java.security.Security
import javax.net.ssl.TrustManagerFactory
import kotlin.concurrent.thread

/**
 * TLS on the real Android 7.0 (API 24), which lacks ISRG Root X1: Conscrypt first among the
 * providers, the ISRG roots added by the network security config, plain HTTP still allowed.
 * Needs Internet from the emulator for the Let's Encrypt hosts.
 */
@RunWith(AndroidJUnit4::class)
class TlsInstrumentedTest {

    private val okHttp = OkHttpClient()
    private val client = NetClient(okHttp, NetConfig(appVersion = "test"), Dispatchers.IO)

    @After
    fun tearDown() {
        client.close()
        okHttp.dispatcher.executorService.shutdown()
        okHttp.connectionPool.evictAll()
    }

    @Test
    fun conscryptIsFirstAndLeavesTrustToTheNetworkSecurityConfig() {
        assertEquals("Conscrypt", Security.getProviders().first().name)
        // A Conscrypt trust manager would read the system store only and skip the ISRG anchors.
        val trustProvider = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).provider.name
        assertNotEquals("Conscrypt", trustProvider)
    }

    @Test
    fun httpsToLetsEncryptHostsSucceedsThroughTheSharedClient() = runBlocking {
        // community: YR2 -> Root YR -> ISRG Root X1; letsencrypt.org: YE1 -> Root YE -> ISRG Root X2 -> X1.
        listOf("https://community.letsencrypt.org/", "https://letsencrypt.org/").forEach { url ->
            val size = try {
                client.get(url) { it.readRemaining().readByteArray().size }
            } catch (_: NetException.HttpStatus) {
                // The site answered, if only to refuse (429, 5xx): its certificates were accepted, which is all that is tested here.
                return@forEach
            }
            assertTrue("empty body from $url", size > 0)
        }
    }

    @Test
    fun plainHttpIsStillAllowed() = runBlocking {
        assertTrue(NetworkSecurityPolicy.getInstance().isCleartextTrafficPermitted("iptv.example"))
        ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { server ->
            val worker = thread { serveOnce(server) }
            val body = client.get("http://127.0.0.1:${server.localPort}/list.m3u") { it.readRemaining().readByteArray() }
            worker.join(SERVER_JOIN_MILLIS)
            assertEquals(BODY, String(body))
        }
    }

    // Answers a single request with a fixed body, enough for a GET over HTTP/1.1.
    private fun serveOnce(server: ServerSocket) {
        server.accept().use { socket ->
            val reader = socket.getInputStream().bufferedReader()
            while (!reader.readLine().isNullOrEmpty()) Unit
            val response = "HTTP/1.1 200 OK\r\nContent-Length: ${BODY.length}\r\nConnection: close\r\n\r\n$BODY"
            socket.getOutputStream().apply { write(response.toByteArray()); flush() }
        }
    }

    private companion object {
        const val BODY = "#EXTM3U\n"
        const val SERVER_JOIN_MILLIS = 5_000L
    }
}
