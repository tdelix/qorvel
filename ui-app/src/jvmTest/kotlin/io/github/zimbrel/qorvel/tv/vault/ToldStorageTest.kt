package io.github.zimbrel.qorvel.tv.vault

import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.Headers.Companion.headersOf
import okhttp3.OkHttpClient

/** An address that came with a QR code: whatever is there sends this device nowhere else, where it could ask in the name of whoever is in front of it. */
class ToldStorageTest {
    private val told = MockWebServer()
    private val elsewhere = MockWebServer()

    @BeforeTest
    fun start() {
        told.start()
        elsewhere.start()
    }

    @AfterTest
    fun stop() {
        told.close()
        elsewhere.close()
    }

    @Test
    fun aRedirectionLeadsNowhere() = runBlocking {
        repeat(2) { told.enqueue(MockResponse(code = 307, headers = headersOf("Location", "${elsewhere.url("/router/reboot")}"))) }
        val storages = StorageClient(OkHttpClient(), emptyFlow())
        val origin = "${told.url("/")}".removeSuffix("/")
        assertTrue(runCatching { storages.toldGuestAt(origin).look("00".repeat(16)) }.isFailure)
        assertEquals(1, told.requestCount)
        assertEquals(0, elsewhere.requestCount)
    }
}
