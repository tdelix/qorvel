package io.github.zimbrel.qorvel.tv.player.media3

import io.github.zimbrel.qorvel.tv.player.PlaybackItem
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.Headers.Companion.headersOf
import okhttp3.Headers.Companion.toHeaders
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import org.junit.Assert.assertEquals
import org.junit.Test

/** Where a channel's private headers may go: its origin, and the plain upgrade to https of it. */
class ChannelOriginTest {
    @Test
    fun theHeadersStayInTheOriginAndItsHttpsUpgrade() {
        val cases = listOf(
            Triple("http://panel.test/1.ts", "http://PANEL.test:80/2.ts", true),
            Triple("http://panel.test/1.ts", "https://panel.test/1.ts", true),
            Triple("https://panel.test/1.ts", "http://panel.test/1.ts", false),
            Triple("http://panel.test:8080/1.ts", "https://panel.test/1.ts", false),
            Triple("http://panel.test/1.ts", "https://panel.test:8443/1.ts", false),
            Triple("http://panel.test/1.ts", "http://panel.test:8080/1.ts", false),
            Triple("http://panel.test/1.ts", "http://cdn.panel.test/1.ts", false),
            Triple("http://panel.test/1.ts", "https://cdn.test/1.ts", false),
        )
        cases.forEach { (channel, target, kept) ->
            assertEquals("$channel to $target", kept, target.toHttpUrl().isInOriginOf(channel.toHttpUrl()))
        }
    }

    /** On OkHttp directly: the engine has nothing to add, Media3PlaybackEngineTest covers its wiring. */
    @Test
    fun aRedirectFromHttpsDownToHttpKeepsTheUserAgentAndTheRefererAlone() {
        val certificate = HeldCertificate.Builder().addSubjectAlternativeName("localhost").build()
        val serverTls = HandshakeCertificates.Builder().heldCertificate(certificate).build()
        val clientTls = HandshakeCertificates.Builder().addTrustedCertificate(certificate.certificate).build()
        val client = OkHttpClient.Builder().sslSocketFactory(clientTls.sslSocketFactory(), clientTls.trustManager).build()
        MockWebServer().use { cdn ->
            MockWebServer().use { panel ->
                cdn.enqueue(MockResponse(body = "stream"))
                cdn.start()
                panel.useHttps(serverTls.sslSocketFactory())
                panel.enqueue(MockResponse(code = 302, headers = headersOf("Location", cdn.url("/1.ts").toString())))
                panel.start()
                val headers = mapOf("user-agent" to "ChannelAgent/1.0", "Referer" to "http://referer.test/", "Cookie" to "session=fake-token")
                val item = PlaybackItem(panel.url("/live.ts").toString(), headers)
                val request = Request(item.url.toHttpUrl(), headers.toHeaders())

                val body = client.forChannel(item).newCall(request).execute().use { it.body.string() }

                assertEquals("stream", body)
                assertEquals(listOf("session=fake-token"), panel.takeRequest().headers.values("Cookie"))
                val followed = cdn.takeRequest().headers
                assertEquals(emptyList<String>(), followed.values("Cookie"))
                assertEquals(listOf("http://referer.test/"), followed.values("Referer"))
                assertEquals(listOf("ChannelAgent/1.0"), followed.values("User-Agent"))
            }
        }
    }
}
