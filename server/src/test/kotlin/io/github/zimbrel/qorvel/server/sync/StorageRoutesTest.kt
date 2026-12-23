package io.github.zimbrel.qorvel.server.sync

import io.github.zimbrel.qorvel.server.ServerModule
import io.github.zimbrel.qorvel.server.qorvelServer
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.put
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsBytes
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import java.nio.ByteBuffer
import java.security.SecureRandom
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The keyring, snapshot and attachment routes. */
class StorageRoutesTest {
    private val random = SecureRandom()

    private class Vault(val store: SyncStore) {
        val id = randomId()
        val deviceToken = newToken(SecureRandom())
        val recoveryToken = newToken(SecureRandom())
        val first = fakeKeyring(id, 1)

        init {
            check(store.createVault(id, randomId(), sha256(recoveryToken), first, 1, sha256(deviceToken)) == CreateResult.Created)
        }

        val bearer get() = "Bearer ${encodeBase64Url(deviceToken)}"
        val recoveryBearer get() = "Bearer ${encodeBase64Url(recoveryToken)}"
    }

    private fun withServer(quota: Long = SyncService.DEFAULT_QUOTA_BYTES, block: suspend ApplicationTestBuilder.(SyncStore) -> Unit) = runTest {
        SyncDatabase.open(tempDirectory()).use { db ->
            val clock = ManualClock()
            val store = SyncStore(db.database, clock)
            val sync = SyncService(store, sha256("code".toByteArray()), FailureLimiter(10, 60_000), quotaBytes = quota)
            testApplication {
                application { qorvelServer(setOf(ServerModule.Sync), sync = sync) }
                block(store)
            }
        }
    }

    private fun next(vault: String, current: ByteArray, version: Long) = fakeKeyring(vault, version, previous = sha256(current))

    private suspend fun HttpResponse.code() = Json.parseToJsonElement(bodyAsText()).jsonObject["code"]!!.jsonPrimitive.content

    private suspend fun ApplicationTestBuilder.getKeyring(v: Vault, path: String = "", bearer: String? = v.bearer) =
        client.get("/api/v1/vaults/${v.id}/keyring$path") { if (bearer != null) header(HttpHeaders.Authorization, bearer) }

    private suspend fun ApplicationTestBuilder.putKeyring(v: Vault, bytes: ByteArray, ifMatch: String?, bearer: String? = v.bearer) =
        client.put("/api/v1/vaults/${v.id}/keyring") {
            if (bearer != null) header(HttpHeaders.Authorization, bearer)
            if (ifMatch != null) header(HttpHeaders.IfMatch, ifMatch)
            contentType(ContentType.Application.OctetStream)
            setBody(bytes)
        }

    private suspend fun ApplicationTestBuilder.putBlob(v: Vault, id: String, bytes: ByteArray, bearer: String? = v.bearer) =
        client.put("/api/v1/vaults/${v.id}/blobs/$id") {
            if (bearer != null) header(HttpHeaders.Authorization, bearer)
            contentType(ContentType.Application.OctetStream)
            setBody(bytes)
        }

    private suspend fun ApplicationTestBuilder.getBlob(v: Vault, id: String, bearer: String? = v.bearer) =
        client.get("/api/v1/vaults/${v.id}/blobs/$id") { if (bearer != null) header(HttpHeaders.Authorization, bearer) }

    private fun snapshotHeader(blob: String, epoch: Int = 1): ByteArray {
        val out = ByteBuffer.allocate(45 + 256 + 16)
        out.put(1)
        out.putInt(epoch)
        out.put(unhex(blob))
        out.put(ByteArray(24 + 256 + 16).also(random::nextBytes))
        return out.array()
    }

    private suspend fun ApplicationTestBuilder.snapshot(v: Vault, blob: String, sealed: ByteArray = snapshotHeader(blob), covers: String = "0", bearer: String? = v.bearer) =
        client.post("/api/v1/vaults/${v.id}/snapshots") {
            if (bearer != null) header(HttpHeaders.Authorization, bearer)
            contentType(ContentType.Application.Json)
            setBody("""{"blob":"$blob","header":"${encodeBase64Url(sealed)}","covers":"$covers"}""")
        }

    // ---- Keyring ----

    @Test
    fun theKeyringInForceAndEveryVersionAreReadWithTheirVersionInTheETag() = withServer { store ->
        val v = Vault(store)
        val inForce = getKeyring(v)
        assertEquals(HttpStatusCode.OK, inForce.status)
        assertEquals("\"1\"", inForce.headers[HttpHeaders.ETag])
        assertArrayEquals(v.first, inForce.bodyAsBytes())
        val second = next(v.id, v.first, 2)
        assertEquals(HttpStatusCode.NoContent, putKeyring(v, second, "\"1\"").status)
        assertEquals("\"2\"", getKeyring(v).headers[HttpHeaders.ETag])
        assertArrayEquals(v.first, getKeyring(v, "/1").bodyAsBytes())
        assertArrayEquals(second, getKeyring(v, "/2").bodyAsBytes())
        getKeyring(v, "/3").let { assertEquals(HttpStatusCode.NotFound, it.status); assertEquals("not_found", it.code()) }
        listOf("/0", "/x", "/01", "/4294967296", "/-1").forEach { assertEquals(it, HttpStatusCode.BadRequest, getKeyring(v, it).status) }
    }

    @Test
    fun aSwapNeedsIfMatchAndAStaleOneIsRefusedWhileTheRightOneWorks() = withServer { store ->
        val v = Vault(store)
        val second = next(v.id, v.first, 2)
        assertEquals("if_match_required", putKeyring(v, second, null).also { assertEquals(HttpStatusCode.PreconditionRequired, it.status) }.code())
        listOf("1", "\"0\"", "\"01\"", "W/\"1\"", "*").forEach { assertEquals(it, HttpStatusCode.BadRequest, putKeyring(v, second, it).status) }
        assertEquals(HttpStatusCode.NoContent, putKeyring(v, second, "\"1\"").status)
        val late = next(v.id, v.first, 2)
        putKeyring(v, late, "\"1\"").let { assertEquals(HttpStatusCode.PreconditionFailed, it.status); assertEquals("keyring_changed", it.code()) }
        assertArrayEquals(second, getKeyring(v).bodyAsBytes())
        // A version that does not exist yet is as stale as an old one.
        assertEquals(HttpStatusCode.PreconditionFailed, putKeyring(v, next(v.id, second, 3), "\"9\"").status)
    }

    @Test
    fun aKeyringOffTheChainIsMalformedAndChangesNothing() = withServer { store ->
        val v = Vault(store)
        val other = Vault(store)
        val skips = fakeKeyring(v.id, 3, previous = sha256(v.first))
        val wrongPrevious = fakeKeyring(v.id, 2)
        val anotherVault = next(other.id, v.first, 2)
        listOf(skips, wrongPrevious, anotherVault, "garbage".toByteArray()).forEach {
            val r = putKeyring(v, it, "\"1\"")
            assertEquals(HttpStatusCode.BadRequest, r.status)
            assertEquals("malformed", r.code())
        }
        assertArrayEquals(v.first, getKeyring(v).bodyAsBytes())
    }

    @Test
    fun theRecoveryTokenMayFollowAnyVersionKeptAndTheVersionsItSetsAsideAreNoLongerServed() = withServer { store ->
        val v = Vault(store)
        val second = next(v.id, v.first, 2)
        val third = next(v.id, second, 3)
        putKeyring(v, second, "\"1\"")
        putKeyring(v, third, "\"2\"")
        // A device may not do it.
        assertEquals(HttpStatusCode.PreconditionFailed, putKeyring(v, next(v.id, v.first, 2), "\"1\"").status)
        val fork = next(v.id, v.first, 2)
        assertEquals(HttpStatusCode.NoContent, putKeyring(v, fork, "\"1\"", bearer = v.recoveryBearer).status)
        assertArrayEquals(fork, getKeyring(v).bodyAsBytes())
        assertEquals("\"2\"", getKeyring(v).headers[HttpHeaders.ETag])
        assertEquals(HttpStatusCode.NotFound, getKeyring(v, "/3").status)
        assertEquals("all versions stay kept: 1, 2, 3 and the fork", 4L, store.keyringCount(v.id))
    }

    @Test
    fun theRecoveryTokenOfAnotherVaultAndAnUnknownVaultAreForbidden() = withServer { store ->
        val v = Vault(store)
        val other = Vault(store)
        assertEquals(HttpStatusCode.Forbidden, putKeyring(v, next(v.id, v.first, 2), "\"1\"", bearer = other.recoveryBearer).status)
        assertEquals(HttpStatusCode.Forbidden, getKeyring(v, bearer = other.bearer).status)
        assertEquals(HttpStatusCode.Forbidden, getKeyring(v, bearer = v.recoveryBearer).status)
        assertEquals(HttpStatusCode.Unauthorized, getKeyring(v, bearer = null).status)
        assertArrayEquals(v.first, getKeyring(v).bodyAsBytes())
    }

    @Test
    fun aKeyringOverOneMebibyteIsRefused() = withServer { store ->
        val v = Vault(store)
        assertEquals(HttpStatusCode.PayloadTooLarge, putKeyring(v, ByteArray(1_048_577), "\"1\"").status)
    }

    // ---- Attachments ----

    @Test
    fun anAttachmentComesBackIdenticalTheSameBytesAgainAreAcceptedAndOtherBytesAreNot() = withServer { store ->
        val v = Vault(store)
        val id = randomId()
        val bytes = ByteArray(5 * 1024 * 1024).also(random::nextBytes)
        assertEquals(HttpStatusCode.Created, putBlob(v, id, bytes).status)
        assertArrayEquals(bytes, getBlob(v, id).bodyAsBytes())
        assertEquals(HttpStatusCode.Created, putBlob(v, id, bytes).status)
        putBlob(v, id, ByteArray(10)).let { assertEquals(HttpStatusCode.Conflict, it.status); assertEquals("blob_exists", it.code()) }
        assertArrayEquals("the first bytes are kept", bytes, getBlob(v, id).bodyAsBytes())
        getBlob(v, randomId()).let { assertEquals(HttpStatusCode.NotFound, it.status); assertEquals("not_found", it.code()) }
        assertEquals(HttpStatusCode.BadRequest, getBlob(v, "zz").status)
    }

    @Test
    fun anAttachmentOverTheLimitIsRefusedBeforeItIsRead() = withServer { store ->
        val v = Vault(store)
        val id = randomId()
        val big = putBlob(v, id, ByteArray((StorageLimits.BLOB_BYTES + 1).toInt()))
        assertEquals(HttpStatusCode.PayloadTooLarge, big.status)
        assertEquals("too_large", big.code())
        assertEquals(HttpStatusCode.NotFound, getBlob(v, id).status)
    }

    @Test
    fun anAttachmentOfOneVaultIsNeitherReadNorWrittenByAnother() = withServer { store ->
        val v = Vault(store)
        val other = Vault(store)
        val id = randomId()
        putBlob(v, id, ByteArray(100))
        assertEquals(HttpStatusCode.Forbidden, getBlob(v, id, bearer = other.bearer).status)
        assertEquals(HttpStatusCode.Forbidden, putBlob(v, randomId(), ByteArray(1), bearer = other.bearer).status)
        assertEquals(HttpStatusCode.Forbidden, getBlob(v, id, bearer = v.recoveryBearer).status)
        assertEquals(HttpStatusCode.Unauthorized, putBlob(v, randomId(), ByteArray(1), bearer = null).status)
        assertEquals(HttpStatusCode.NotFound, getBlob(other, id).status)
    }

    @Test
    fun theQuotaRefusesAnAttachmentThatWouldPassItBeforeReadingIt() = withServer(quota = 5_000) { store ->
        val v = Vault(store)
        assertEquals(HttpStatusCode.Created, putBlob(v, randomId(), ByteArray(2_000)).status)
        val over = putBlob(v, randomId(), ByteArray(3_000))
        assertEquals(HttpStatusCode.PayloadTooLarge, over.status)
        assertEquals("quota_exceeded", over.code())
    }

    // ---- Snapshots ----

    @Test
    fun aSnapshotNeedsItsAttachmentAndIsGivenBackWithTheReads() = withServer { store ->
        val v = Vault(store)
        val blob = randomId()
        snapshot(v, blob).let { assertEquals(HttpStatusCode.Conflict, it.status); assertEquals("blob_missing", it.code()) }
        putBlob(v, blob, ByteArray(500))
        assertEquals(HttpStatusCode.NoContent, snapshot(v, blob).status)
        val page = client.get("/api/v1/vaults/${v.id}/entries") { header(HttpHeaders.Authorization, v.bearer) }
        val ref = Json.parseToJsonElement(page.bodyAsText()).jsonObject["snapshot"]!!.jsonObject
        assertEquals(blob, ref["blob"]!!.jsonPrimitive.content)
        assertEquals("0", ref["covers"]!!.jsonPrimitive.content)
        assertTrue(ref["header"] != JsonNull)
    }

    @Test
    fun aSnapshotThatIsOlderBadlyFramedOrBeyondTheJournalIsRefused() = withServer { store ->
        val v = Vault(store)
        val other = Vault(store)
        val blob = randomId()
        putBlob(v, blob, ByteArray(500))
        // Beyond what the journal ever reached.
        assertEquals(HttpStatusCode.BadRequest, snapshot(v, blob, covers = "1").status)
        assertEquals(HttpStatusCode.BadRequest, snapshot(v, blob, covers = "-1").status)
        assertEquals(HttpStatusCode.BadRequest, snapshot(v, blob, covers = "x").status)
        // A header that does not name the attachment, or is not framed as one.
        assertEquals(HttpStatusCode.BadRequest, snapshot(v, blob, sealed = snapshotHeader(randomId())).status)
        assertEquals(HttpStatusCode.BadRequest, snapshot(v, blob, sealed = "garbage".toByteArray()).status)
        assertEquals(HttpStatusCode.BadRequest, snapshot(v, blob, sealed = snapshotHeader(blob).also { it[0] = 2 }).status)
        // An attachment of another vault is not mine.
        val foreign = randomId()
        putBlob(other, foreign, ByteArray(500))
        assertEquals("blob_missing", snapshot(v, foreign).code())
        val appended = client.post("/api/v1/vaults/${v.id}/entries") {
            header(HttpHeaders.Authorization, v.bearer)
            contentType(ContentType.Application.Json)
            setBody("""{"entries":["${encodeBase64Url(ByteBuffer.allocate(45 + 256 + 16).also { it.put(1); it.putInt(1); it.put(unhex(randomId())) }.array())}"]}""")
        }
        assertEquals(HttpStatusCode.OK, appended.status)
        assertEquals(HttpStatusCode.NoContent, snapshot(v, blob, covers = "1").status)
        val older = randomId()
        putBlob(v, older, ByteArray(500))
        snapshot(v, older, covers = "0").let { assertEquals(HttpStatusCode.Conflict, it.status); assertEquals("snapshot_older", it.code()) }
    }

    @Test
    fun aSnapshotOfAnotherEpochThanTheKeyringInForceIsRefused() = withServer { store ->
        val v = Vault(store)
        val blob = randomId()
        putBlob(v, blob, ByteArray(500))
        val next = fakeKeyring(v.id, 2, epoch = 2, previous = sha256(v.first))
        assertTrue(store.swapKeyring(v.id, 1, next, anyKept = false, maxBytes = Long.MAX_VALUE) is SwapResult.Swapped)
        val late = snapshot(v, blob, sealed = snapshotHeader(blob, epoch = 1))
        assertEquals(HttpStatusCode.Conflict, late.status)
        assertEquals("epoch_older", late.code())
        val early = snapshot(v, blob, sealed = snapshotHeader(blob, epoch = 3))
        assertEquals(HttpStatusCode.Conflict, early.status)
        assertEquals("epoch_newer", early.code())
        assertEquals(HttpStatusCode.NoContent, snapshot(v, blob, sealed = snapshotHeader(blob, epoch = 2)).status)
    }

    @Test
    fun onlyADeviceOfTheVaultPublishesASnapshot() = withServer { store ->
        val v = Vault(store)
        val other = Vault(store)
        val blob = randomId()
        putBlob(v, blob, ByteArray(500))
        assertEquals(HttpStatusCode.Forbidden, snapshot(v, blob, bearer = other.bearer).status)
        assertEquals(HttpStatusCode.Forbidden, snapshot(v, blob, bearer = v.recoveryBearer).status)
        assertEquals(HttpStatusCode.Unauthorized, snapshot(v, blob, bearer = null).status)
    }
}
