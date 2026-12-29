package io.github.zimbrel.qorvel.server.sync

import io.github.zimbrel.qorvel.server.ServerModule
import io.github.zimbrel.qorvel.server.qorvelServer
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.prepareGet
import io.ktor.client.request.put
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import io.ktor.utils.io.ByteReadChannel
import io.ktor.utils.io.readUTF8Line
import java.nio.ByteBuffer
import java.security.SecureRandom
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** The change stream: events, heartbeat, revocation. Real time: these tests wait for what they test. */
class ChangesRouteTest {
    @get:Rule
    val tempDirectory = TempDirectories()

    private class Vault(val store: SyncStore) {
        val id = randomId()
        val device = randomId()
        val deviceToken = newToken(SecureRandom())
        val recoveryToken = newToken(SecureRandom())
        val first = fakeKeyring(id, 1)

        init {
            check(store.createVault(id, device, sha256(recoveryToken), first, 1, sha256(deviceToken)) == CreateResult.Created)
        }

        val bearer get() = "Bearer ${encodeBase64Url(deviceToken)}"
    }

    private fun withServer(heartbeat: Long = 150, block: suspend ApplicationTestBuilder.(SyncStore, SyncService) -> Unit) =
        runBlocking(Dispatchers.Default) {
            withTimeout(30_000) {
                SyncDatabase.open(tempDirectory()).use { db ->
                    val store = SyncStore(db.database)
                    val sync = SyncService(store, sha256("code".toByteArray()), FailureLimiter(10, 60_000), heartbeatMillis = heartbeat)
                    testApplication {
                        application { qorvelServer(setOf(ServerModule.Sync), sync = sync) }
                        block(store, sync)
                    }
                }
            }
        }

    private suspend fun ApplicationTestBuilder.stream(v: Vault, bearer: String? = v.bearer, block: suspend (HttpResponse, ByteReadChannel) -> Unit) =
        client.prepareGet("/api/v1/vaults/${v.id}/changes") { if (bearer != null) header(HttpHeaders.Authorization, bearer) }.execute {
            block(it, it.bodyAsChannel())
        }

    /** The next line that says something: an `event:` line or a comment. Null when the stream ended. */
    private suspend fun ByteReadChannel.next(): String? {
        while (true) {
            val line = readUTF8Line() ?: return null
            if (line.isNotEmpty()) return line
        }
    }

    private fun entry(): ByteArray {
        val out = ByteBuffer.allocate(45 + 256 + 16)
        out.put(1)
        out.putInt(1)
        out.put(unhex(randomId()))
        return out.array()
    }

    private suspend fun ApplicationTestBuilder.append(v: Vault) = client.post("/api/v1/vaults/${v.id}/entries") {
        header(HttpHeaders.Authorization, v.bearer)
        contentType(ContentType.Application.Json)
        setBody("""{"entries":["${encodeBase64Url(entry())}"]}""")
    }

    @Test
    fun theHeartbeatIsTwentyFiveSecondsByDefault() {
        assertEquals(25_000L, HEARTBEAT_MILLIS)
        assertEquals(25_000L, SyncService(SyncStore(tempDirectory.database().database), ByteArray(32), FailureLimiter(1, 1)).heartbeatMillis)
    }

    @Test
    fun anAppendIsToldToTheStreamsOfItsVaultWithinTheSecondAndToNoOther() = withServer(heartbeat = 400) { store, _ ->
        val v = Vault(store)
        val other = Vault(store)
        stream(other) { _, otherLines ->
            stream(v) { response, lines ->
                assertEquals(HttpStatusCode.OK, response.status)
                assertEquals("text/event-stream", response.headers[HttpHeaders.ContentType]?.substringBefore(';'))
                assertEquals(": open", lines.next())
                val started = System.nanoTime()
                assertEquals(HttpStatusCode.OK, append(v).status)
                assertEquals("event: entries", lines.next())
                assertTrue("within a second", (System.nanoTime() - started) < 1_000_000_000L)
                assertEquals("data: {}", lines.next())
                // The other vault heard nothing: its stream only has comments, up to its heartbeat.
                assertEquals(": open", otherLines.next())
                assertEquals(": keepalive", otherLines.next())
            }
        }
    }

    @Test
    fun aQuietStreamGetsACommentLineEachHeartbeat() = withServer { store, _ ->
        val v = Vault(store)
        stream(v) { _, lines ->
            assertEquals(": open", lines.next())
            repeat(3) { assertEquals(": keepalive", lines.next()) }
        }
    }

    @Test
    fun aSnapshotAndAKeyringAreToldToo() = withServer(heartbeat = 5_000) { store, _ ->
        val v = Vault(store)
        stream(v) { _, lines ->
            assertEquals(": open", lines.next())
            client.put("/api/v1/vaults/${v.id}/keyring") {
                header(HttpHeaders.Authorization, v.bearer)
                header(HttpHeaders.IfMatch, "\"1\"")
                contentType(ContentType.Application.OctetStream)
                setBody(fakeKeyring(v.id, 2, previous = sha256(v.first)))
            }.also { assertEquals(HttpStatusCode.NoContent, it.status) }
            assertEquals("event: keyring", lines.next())
        }
    }

    @Test
    fun revokingTheDeviceEndsItsStreamAtOnceAndAnyOtherRevocationAtTheNextHeartbeat() = withServer { store, _ ->
        val v = Vault(store)
        val second = randomId()
        val secondToken = newToken(SecureRandom())
        store.addDevice(v.id, second, sha256(secondToken))
        val secondBearer = "Bearer ${encodeBase64Url(secondToken)}"
        stream(v, secondBearer) { _, lines ->
            assertEquals(": open", lines.next())
            client.delete("/api/v1/vaults/${v.id}/devices/$second") { header(HttpHeaders.Authorization, v.bearer) }
            drain(lines)
        }
        // Revoked behind the hub's back: the heartbeat finds it.
        stream(v) { _, lines ->
            assertEquals(": open", lines.next())
            store.revokeDevice(v.id, v.device)
            drain(lines)
        }
    }

    /** Reads until the stream ends: it does, or the test times out. */
    private suspend fun drain(lines: ByteReadChannel) {
        while (lines.next() != null) Unit
    }

    @Test
    fun aStreamNeedsADeviceTokenOfTheVault() = withServer { store, _ ->
        val v = Vault(store)
        val other = Vault(store)
        suspend fun status(bearer: String?, vault: String = v.id) =
            client.get("/api/v1/vaults/$vault/changes") { if (bearer != null) header(HttpHeaders.Authorization, bearer) }
        assertEquals(HttpStatusCode.Unauthorized, status(null).status)
        assertEquals(HttpStatusCode.Forbidden, status(other.bearer).status)
        assertEquals(HttpStatusCode.Forbidden, status("Bearer ${encodeBase64Url(v.recoveryToken)}").status)
        assertEquals(HttpStatusCode.Forbidden, status(v.bearer, randomId()).status)
    }

    @Test
    fun aDeviceHoldsEightStreamsAtMostAndTheOldestOneGivesItsPlace() = withServer(heartbeat = 5_000) { store, service ->
        val v = Vault(store)
        val subscribers = (1..8).map { service.changes.subscribe(v.id, v.device) }
        val other = service.changes.subscribe(v.id, randomId())
        stream(v) { response, lines ->
            assertEquals(HttpStatusCode.OK, response.status)
            assertEquals(": open", lines.next())
            assertEquals(listOf(true) + List(7) { false }, subscribers.map { it.closed })
            assertFalse(other.closed)
            assertEquals(9, service.changes.openStreams())
        }
    }
}
