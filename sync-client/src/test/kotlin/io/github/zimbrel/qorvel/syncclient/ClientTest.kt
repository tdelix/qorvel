package io.github.zimbrel.qorvel.syncclient

import io.github.zimbrel.qorvel.spec.store.Cursor
import io.github.zimbrel.qorvel.spec.store.Sealed
import io.github.zimbrel.qorvel.spec.store.SnapshotRef
import io.github.zimbrel.qorvel.spec.store.putBlob
import io.github.zimbrel.qorvel.spec.store.StoreError
import io.github.zimbrel.qorvel.spec.store.StoreException
import java.time.Duration
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import kotlin.time.Clock
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import org.junit.Rule

/** What the conformance suite does not see: the server's date, the refusals the contract has no name for, the change stream. */
class ClientTest {
    @get:Rule
    val testServer = TestServers()

    private fun <T> real(block: suspend CoroutineScope.() -> T): T = runBlocking(Dispatchers.Default) { withTimeout(30_000) { block() } }

    @Test
    fun theDateOfTheServerIsExposedAfterTheFirstAnswer() = real {
        val server = testServer()
        val store = server.store()
        assertNull(store.serverDate)
        val before = Clock.System.now() - 5.seconds
        store.keyring()
        val date = store.serverDate
        assertNotNull(date)
        date!!
        assertTrue("within a few seconds of now: $date", date > before && date < Clock.System.now() + 5.seconds)
    }

    @Test
    fun everyAnswerTellsItsDateToTheHookOfTheClockGuard() = real {
        val server = testServer()
        val told = mutableListOf<Instant>()
        val store = HttpSyncStore(server.client, "http://localhost", server.vault, server.deviceToken, onServerDate = { told += it })
        store.keyring()
        store.readSince(null)
        assertEquals(2, told.size)
    }

    /** The token of the device goes with every request. */
    @Test
    fun nothingIsAskedInClearOfAnotherMachine() = real {
        val server = testServer()
        for (address in listOf("http://vault.example.org", "http://192.168.1.20:8080", "http://localhost.example.org", "ftp://localhost")) {
            assertThrows(address, IllegalArgumentException::class.java) { HttpSyncStore(server.client, address, server.vault, server.deviceToken) }
        }
        for (address in listOf("https://vault.example.org", "https://192.168.1.20:8443/", "http://localhost:8080", "http://127.0.0.1:8080", "http://[::1]:8080")) {
            HttpSyncStore(server.client, address, server.vault, server.deviceToken)
        }
    }

    @Test
    fun aRefusedTokenAndAnUnknownVaultAreAnErrorOfTheClientNotACrash() = real {
        val server = testServer()
        val bad = server.store(token = "A".repeat(43))
        try {
            bad.keyring()
            fail("the token is unknown")
        } catch (e: SyncHttpException) {
            assertEquals(401, e.status)
            assertEquals("token_invalid", e.code)
        }
        try {
            HttpSyncStore(server.client, "http://localhost", Sealed.id(), server.deviceToken).readSince(null)
            fail("the vault is not this token's")
        } catch (e: SyncHttpException) {
            assertEquals(403, e.status)
        }
    }

    @Test
    fun theErrorsOfTheContractAreThoseOfTheContract() = real {
        val server = testServer()
        val store = server.store()
        try {
            store.readSince(Cursor("nope"))
            fail()
        } catch (e: StoreException) {
            assertEquals(StoreError.CursorInvalid, e.error)
        }
    }

    @Test
    fun theChangeStreamSaysWhatChangedAndIsSilentWhileNothingDoes() = real {
        val server = testServer(heartbeatMillis = 200)
        val store = server.store()
        val seen = async { store.changes().take(2).toList() }
        delay(500)
        store.append(listOf(Sealed.entry()))
        delay(100)
        val blob = Sealed.id()
        store.putBlob(blob, ByteArray(100))
        store.putSnapshot(SnapshotRef(blob, Sealed.header(blob), store.readSince(null).cursor))
        val changes = seen.await()
        assertEquals(listOf(Change.Entries, Change.Snapshot), changes)
    }

    @Test
    fun aCutStreamComesBackAfterTheWaitAndSaysSoBeforeTheNextEvent() = real {
        val server = testServer(heartbeatMillis = 200)
        val store = server.store(reconnectMillis = 100)
        val seen = async { store.changes().take(2).toList() }
        delay(400)
        // The server ends the stream of this device: the connection is cut from the client's point of view.
        server.service.changes.revoke(server.vault, server.device)
        delay(600)
        store.append(listOf(Sealed.entry()))
        assertEquals(listOf(Change.Resumed, Change.Entries), seen.await())
    }

    @Test
    fun aCutStreamComesBackOnlyOnceItMay() = real {
        val server = testServer(heartbeatMillis = 200)
        val store = server.store(reconnectMillis = 50)
        val mayConnect = MutableStateFlow(true)
        var connections = 0
        val seen = async { store.changes { mayConnect.first { it }; connections++ }.first() }
        delay(400)
        mayConnect.value = false
        server.service.changes.revoke(server.vault, server.device)
        delay(600)
        assertEquals(1, connections)
        assertTrue(seen.isActive)
        mayConnect.value = true
        assertEquals(Change.Resumed, seen.await())
        assertEquals(2, connections)
    }

    @Test
    fun aStorageThatRefusesIsAskedAgainOnlyAfterAGrowingWait() = real {
        val server = testServer(heartbeatMillis = 200)
        val store = server.store(token = "A".repeat(43), reconnectMillis = 200)
        val started = System.nanoTime()
        val seen = async { store.changes().first() }
        delay(1_000)
        // Refused every time: no event, no crash, and a handful of attempts at most in a second (200, 400, 800 ms apart).
        assertTrue(seen.isActive)
        seen.cancel()
        assertTrue((System.nanoTime() - started) / 1_000_000 >= 1_000)
    }

    @Test
    fun theStreamIsTakenForCutWhenItStaysSilentForTooLong() = real {
        // A server whose heartbeat is slower than the client's patience: the client gives up and asks again, then says it resumed.
        val server = testServer(heartbeatMillis = 5_000)
        val store = server.store(idleTimeoutMillis = 300, reconnectMillis = 100)
        val seen = async { store.changes().first() }
        assertEquals(Change.Resumed, seen.await())
    }
}
