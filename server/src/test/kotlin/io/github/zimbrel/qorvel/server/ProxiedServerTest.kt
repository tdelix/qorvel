package io.github.zimbrel.qorvel.server

import io.github.zimbrel.qorvel.server.sync.TempDirectories
import io.github.zimbrel.qorvel.server.sync.TrustedProxies
import io.github.zimbrel.qorvel.server.sync.randomHash
import io.github.zimbrel.qorvel.server.sync.encodeBase64Url
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

/** The server on a real connection from this machine, as the proxy in front of it makes one. */
class ProxiedServerTest {
    @get:Rule
    val tempDirectory = TempDirectories()

    private val http = HttpClient.newHttpClient()

    private fun withServer(proxies: TrustedProxies, block: (ask: (forwardedFor: String?) -> Int) -> Unit) {
        val server = startServer(ServerConfig(setOf(ServerModule.Sync), port = 0, dataDirectory = tempDirectory(), creationCode = "the code of the tests", trustedProxies = proxies), host = "127.0.0.1")
        try {
            val port = runBlocking { server.port() }
            block { forwardedFor ->
                val request = HttpRequest.newBuilder(URI("http://127.0.0.1:$port/api/v1/recovery"))
                    .header("Authorization", "Bearer ${encodeBase64Url(randomHash())}")
                    .apply { if (forwardedFor != null) header("X-Forwarded-For", forwardedFor) }
                    .build()
                http.send(request, HttpResponse.BodyHandlers.discarding()).statusCode()
            }
        } finally {
            server.stop()
        }
    }

    @Test
    fun withoutADeclaredProxyTheHeaderOfAVisitorChangesNothing() = withServer(TrustedProxies.NONE) { ask ->
        repeat(10) { assertEquals(401, ask("10.9.8.$it")) }
        assertEquals(429, ask("10.9.8.99"))
        assertEquals(429, ask(null))
    }

    @Test
    fun fromADeclaredProxyEachForwardedAddressHasItsOwnFailures() = withServer(TrustedProxies.of("127.0.0.1", "::1")) { ask ->
        repeat(10) { assertEquals(401, ask("203.0.113.7")) }
        assertEquals(429, ask("203.0.113.7"))
        // Another visitor of the same proxy, and a visitor who writes the address of the first at the left of what the proxy appended.
        assertEquals(401, ask("203.0.113.8"))
        assertEquals(401, ask("203.0.113.7, 203.0.113.9"))
        // The proxy itself, when it forwards nothing, is one address of its own.
        assertEquals(401, ask(null))
    }
}
