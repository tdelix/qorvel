package io.github.zimbrel.qorvel.tv.sync

import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.zimbrel.qorvel.syncclient.HttpJournalStorage
import io.github.zimbrel.qorvel.syncclient.HttpRecoveryStorage
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.net.InetAddress
import kotlin.time.Instant

/**
 * The client of the storage with the classes the device has: Android 7 lacks some of those of Java, which the tests of the client, played on a computer, cannot
 * see. What it says to a storage that is not one; TwoDevicesInstrumentedTest exchanges with the real one.
 */
@RunWith(AndroidJUnit4::class)
class StorageClientInstrumentedTest {
    private val server = MockWebServer()
    private val client = HttpClient(OkHttp)
    private val origin get() = "http://127.0.0.1:${server.port}"

    @Before
    fun setUp() = server.start(InetAddress.getByName("127.0.0.1"), 0)

    @After
    fun tearDown() {
        client.close()
        server.close()
    }

    /** Bytes whose text is another one in the alphabet of the addresses, and would end with padding. */
    private val bytes = byteArrayOf(0xFB.toByte(), 0xFF.toByte())
    private val written = "-_8"

    @Test
    fun aTokenIsWrittenAsTheStorageReadsIt() {
        server.enqueue(MockResponse(body = """{"vault":"fake-vault"}"""))
        assertEquals("fake-vault", runBlocking { HttpRecoveryStorage(client, origin).findVault(bytes) })
        assertEquals("Bearer $written", server.takeRequest().headers["Authorization"])
    }

    @Test
    fun theJournalIsWrittenAndReadWithTheDateOfTheStorage() = runBlocking {
        val storage = HttpJournalStorage(client, origin, "fake-vault", "fake-token")
        server.enqueue(MockResponse.Builder().body("""{"cursor":"1"}""").setHeader("Date", "Thu, 24 Dec 2026 03:00:00 GMT").build())
        storage.append(listOf(bytes))
        val sent = checkNotNull(server.takeRequest().body).utf8()
        assertTrue(sent, "\"$written\"" in sent)
        assertEquals(Instant.parse("2026-12-24T03:00:00Z"), storage.lastContact?.date)
        server.enqueue(MockResponse(body = """{"entries":["$written"],"cursor":"2","more":false}"""))
        val page = storage.readSince(POSITION, limit = 10)
        assertArrayEquals(bytes, page.entries.single())
        assertEquals("a position is sent whole, whatever it holds", POSITION, server.takeRequest().url.queryParameter("after"))
    }

    private companion object {
        const val POSITION = "a b+c/d&é"
    }
}
