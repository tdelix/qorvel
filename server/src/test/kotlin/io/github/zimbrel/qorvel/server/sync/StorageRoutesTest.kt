package io.github.zimbrel.qorvel.server.sync

import io.github.zimbrel.qorvel.server.ServerModule
import io.github.zimbrel.qorvel.server.qorvelServer
import io.ktor.client.request.delete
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
import io.ktor.http.content.OutgoingContent
import io.ktor.http.contentType
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import io.ktor.utils.io.ByteWriteChannel
import io.ktor.utils.io.writeFully
import java.nio.ByteBuffer
import java.security.SecureRandom
import java.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** The keyring, snapshot and attachment routes. */
class StorageRoutesTest {
    @get:Rule
    val tempDirectory = TempDirectories()

    private val random = SecureRandom()

    private class Vault(val store: SyncStore) {
        val id = randomId()
        val deviceToken = newToken(SecureRandom())
        val recoveryToken = newToken(SecureRandom())
        val device = randomId()
        val first = fakeKeyring(id, 1, devices = listOf(device))

        init {
            check(store.createVault(id, device, sha256(recoveryToken), first, 1, sha256(deviceToken)) == CreateResult.Created)
        }

        val bearer get() = "Bearer ${encodeBase64Url(deviceToken)}"
        val recoveryBearer get() = "Bearer ${encodeBase64Url(recoveryToken)}"
    }

    private fun withServer(quota: Long = SyncService.DEFAULT_QUOTA_BYTES, memory: MemoryBudget = MemoryBudget(), graceMillis: Long = 60_000, free: () -> Long = { Long.MAX_VALUE }, block: suspend ApplicationTestBuilder.(SyncStore) -> Unit) = runTest {
        SyncDatabase.open(tempDirectory()).use { db ->
            val clock = ManualClock()
            val store = SyncStore(db.database, clock)
            val sync = SyncService(store, sha256("code".toByteArray()), FailureLimiter(10, 60_000), quotaBytes = quota, memory = memory, bodyGraceMillis = graceMillis, freeBytes = free, reservedBytes = 10_000)
            testApplication {
                application { qorvelServer(setOf(ServerModule.Sync), sync = sync) }
                block(store)
            }
        }
    }

    private fun next(v: Vault, current: ByteArray, version: Long) = fakeKeyring(v.id, version, previous = sha256(current), devices = listOf(v.device))

    private suspend fun HttpResponse.code() = Json.parseToJsonElement(bodyAsText()).jsonObject["code"]!!.jsonPrimitive.content

    private suspend fun ApplicationTestBuilder.getKeyring(v: Vault, path: String = "", bearer: String? = v.bearer) =
        client.get("/api/v1/vaults/${v.id}/keyring$path") { if (bearer != null) header(HttpHeaders.Authorization, bearer) }

    /** The recovery token goes with the hash of the keyring in force; [hash] is another one, or none when it is empty. */
    private suspend fun ApplicationTestBuilder.putKeyring(v: Vault, bytes: ByteArray, ifMatch: String?, bearer: String? = v.bearer, hash: String? = null) =
        client.put("/api/v1/vaults/${v.id}/keyring") {
            if (bearer != null) header(HttpHeaders.Authorization, bearer)
            if (ifMatch != null) header(HttpHeaders.IfMatch, ifMatch)
            (hash ?: encodeBase64Url(v.store.keyringInForce(v.id)!!.hash).takeIf { bearer == v.recoveryBearer })?.ifEmpty { null }?.let { header(KEYRING_HASH, it) }
            contentType(ContentType.Application.OctetStream)
            setBody(bytes)
        }

    private suspend fun ApplicationTestBuilder.putBlob(v: Vault, id: String, bytes: ByteArray, bearer: String? = v.bearer, query: String = "") =
        client.put("/api/v1/vaults/${v.id}/blobs/$id$query") {
            if (bearer != null) header(HttpHeaders.Authorization, bearer)
            contentType(ContentType.Application.OctetStream)
            setBody(bytes)
        }

    private suspend fun ApplicationTestBuilder.deleteBlob(v: Vault, id: String, bearer: String = v.bearer) =
        client.delete("/api/v1/vaults/${v.id}/blobs/$id") { header(HttpHeaders.Authorization, bearer) }

    private suspend fun ApplicationTestBuilder.append(v: Vault) = client.post("/api/v1/vaults/${v.id}/entries") {
        header(HttpHeaders.Authorization, v.bearer)
        contentType(ContentType.Application.Json)
        setBody("""{"entries":["${encodeBase64Url(ByteBuffer.allocate(45 + 256 + 16).also { it.put(1); it.putInt(1); it.put(unhex(randomId())) }.array())}"]}""")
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

    private suspend fun ApplicationTestBuilder.snapshot(v: Vault, blob: String, sealed: ByteArray = snapshotHeader(blob), covers: String = v.store.cursorOf(v.id, 0), bearer: String? = v.bearer) =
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
        val second = next(v, v.first, 2)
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
        val second = next(v, v.first, 2)
        assertEquals("if_match_required", putKeyring(v, second, null).also { assertEquals(HttpStatusCode.PreconditionRequired, it.status) }.code())
        listOf("1", "\"0\"", "\"01\"", "W/\"1\"", "*").forEach { assertEquals(it, HttpStatusCode.BadRequest, putKeyring(v, second, it).status) }
        assertEquals(HttpStatusCode.NoContent, putKeyring(v, second, "\"1\"").status)
        val late = next(v, v.first, 2)
        putKeyring(v, late, "\"1\"").let { assertEquals(HttpStatusCode.PreconditionFailed, it.status); assertEquals("keyring_changed", it.code()) }
        assertArrayEquals(second, getKeyring(v).bodyAsBytes())
        // A version that does not exist yet is as stale as an old one.
        assertEquals(HttpStatusCode.PreconditionFailed, putKeyring(v, next(v, second, 3), "\"9\"").status)
    }

    @Test
    fun aKeyringOffTheChainIsMalformedAndChangesNothing() = withServer { store ->
        val v = Vault(store)
        val other = Vault(store)
        val skips = fakeKeyring(v.id, 3, previous = sha256(v.first))
        val wrongPrevious = fakeKeyring(v.id, 2)
        val anotherVault = next(other, v.first, 2)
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
        val second = next(v, v.first, 2)
        val third = next(v, second, 3)
        putKeyring(v, second, "\"1\"")
        putKeyring(v, third, "\"2\"")
        // A device may not do it.
        assertEquals(HttpStatusCode.PreconditionFailed, putKeyring(v, next(v, v.first, 2), "\"1\"").status)
        val fork = next(v, v.first, 2)
        assertEquals(HttpStatusCode.NoContent, putKeyring(v, fork, "\"1\"", bearer = v.recoveryBearer).status)
        assertArrayEquals(fork, getKeyring(v).bodyAsBytes())
        assertEquals("\"2\"", getKeyring(v).headers[HttpHeaders.ETag])
        assertEquals(HttpStatusCode.NotFound, getKeyring(v, "/3").status)
        assertEquals("all versions stay kept: 1, 2, 3 and the fork", 4L, store.keyringCount(v.id))
    }

    /** A version that was set aside gives its number back: the hash alone tells one keyring from another. */
    @Test
    fun theRecoveryTokenSaysWhichKeyringItSawInForce() = withServer { store ->
        val v = Vault(store)
        val second = next(v, v.first, 2)
        val seen = encodeBase64Url(sha256(v.first))
        assertEquals("keyring_hash_required", putKeyring(v, second, "\"1\"", v.recoveryBearer, hash = "").also { assertEquals(HttpStatusCode.PreconditionRequired, it.status) }.code())
        assertEquals("malformed", putKeyring(v, second, "\"1\"", v.recoveryBearer, hash = "short").code())
        putKeyring(v, second, "\"1\"")
        val late = putKeyring(v, next(v, v.first, 2), "\"1\"", v.recoveryBearer, hash = seen)
        assertEquals(HttpStatusCode.PreconditionFailed, late.status)
        assertEquals("keyring_changed", late.code())
        assertArrayEquals("what came meanwhile is not set aside", second, getKeyring(v).bodyAsBytes())
        assertEquals(HttpStatusCode.NoContent, putKeyring(v, next(v, v.first, 2), "\"1\"", v.recoveryBearer).status)
    }

    @Test
    fun theKeyringInForceComesWithTheLastVersionOfTheWords() = withServer { store ->
        val v = Vault(store)
        suspend fun hint() = getKeyring(v).headers[WORDS_VERSION]
        assertEquals("1", hint())
        val second = next(v, v.first, 2)
        val third = next(v, second, 3)
        putKeyring(v, second, "\"1\"")
        assertEquals("1", hint())
        putKeyring(v, third, "\"2\"", v.recoveryBearer)
        assertEquals("3", hint())
        assertEquals(null, getKeyring(v, "/3").headers[WORDS_VERSION])
        putKeyring(v, next(v, second, 3), "\"2\"", v.recoveryBearer)
        assertEquals("the one set aside does not count", "3", hint())
        val fourth = next(v, store.keyringInForce(v.id)!!.bytes, 4)
        assertEquals(ChangeRecoveryResult.Changed, store.changeRecovery(v.id, 3, fourth, randomHash()))
        assertEquals("4", hint())
    }

    @Test
    fun aTokenThatWaitsForAKeyringPutsNoneInForce() = withServer { store ->
        val v = Vault(store)
        val token = newToken(random)
        val guest = randomId()
        store.addDevice(v.id, guest, sha256(token))
        val bearer = "Bearer ${encodeBase64Url(token)}"
        val noise = fakeKeyring(v.id, 2, previous = sha256(v.first), devices = listOf(guest))
        putKeyring(v, noise, "\"1\"", bearer).let { assertEquals(HttpStatusCode.Forbidden, it.status); assertEquals("forbidden", it.code()) }
        assertArrayEquals(v.first, getKeyring(v).bodyAsBytes())
        val second = fakeKeyring(v.id, 2, previous = sha256(v.first), devices = listOf(v.device, guest))
        assertEquals(HttpStatusCode.NoContent, putKeyring(v, second, "\"1\"").status)
        assertEquals("named, it may", HttpStatusCode.NoContent, putKeyring(v, fakeKeyring(v.id, 3, previous = sha256(second), devices = listOf(v.device, guest)), "\"2\"", bearer).status)
    }

    @Test
    fun aDevicePutsTwentyKeyringsInForceInAnHourAndHoldsUpNobodyElse() = withServer { store ->
        val v = Vault(store)
        var last = v.first
        (2L..21L).forEach { version ->
            last = next(v, last, version)
            assertEquals("$version", HttpStatusCode.NoContent, putKeyring(v, last, "\"${version - 1}\"").status)
        }
        val more = putKeyring(v, next(v, last, 22), "\"21\"")
        assertEquals(HttpStatusCode.TooManyRequests, more.status)
        assertTrue(more.headers[HttpHeaders.RetryAfter]!!.toLong() in 1..3_600)
        assertEquals(HttpStatusCode.NoContent, putKeyring(v, next(v, last, 22), "\"21\"", v.recoveryBearer).status)
    }

    @Test
    fun theRecoveryTokenOfAnotherVaultAndAnUnknownVaultAreForbidden() = withServer { store ->
        val v = Vault(store)
        val other = Vault(store)
        assertEquals(HttpStatusCode.Forbidden, putKeyring(v, next(v, v.first, 2), "\"1\"", bearer = other.recoveryBearer).status)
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

    /** Otherwise it would stay full: only a snapshot has entries deleted. */
    @Test
    fun aVaultThatIsFullStillTakesASnapshotAndAKeyringAndEmptiesAfterThirtyDays() = withServer(quota = 5_000) { store ->
        val v = Vault(store)
        while (append(v).status == HttpStatusCode.OK) Unit
        assertEquals("quota_exceeded", append(v).code())
        val covers = store.cursorOf(v.id, store.lastSeq(v.id))
        val state = randomId()
        assertEquals("quota_exceeded", putBlob(v, state, ByteArray(2_000)).code())
        val bytes = ByteArray(2_000)
        repeat(2) { assertEquals(HttpStatusCode.Created, putBlob(v, state, bytes, query = "?for=snapshot").status) }
        assertEquals(HttpStatusCode.NoContent, snapshot(v, state, covers = covers).status)
        assertEquals("the reserve is not for entries", "quota_exceeded", append(v).code())
        val second = next(v, v.first, 2)
        assertEquals("whoever leaves is still shut out", HttpStatusCode.NoContent, putKeyring(v, second, "\"1\"").status)
        val hash = randomHash()
        assertEquals(ChangeRecoveryResult.Changed, store.changeRecovery(v.id, 2, next(v, second, 3), hash, maxBytes = 5_000))
        (store.clock as ManualClock).advance(Duration.ofDays(31))
        val token = newToken(random)
        store.addDevice(v.id, randomId(), sha256(token))
        val page = client.get("/api/v1/vaults/${v.id}/entries") { header(HttpHeaders.Authorization, "Bearer ${encodeBase64Url(token)}") }
        assertEquals("[]", Json.parseToJsonElement(page.bodyAsText()).jsonObject["entries"].toString())
        assertTrue(store.usageBytes(v.id) < 5_000)
    }

    @Test
    fun theReserveHoldsOneStateAndAStateThatNoSnapshotNamesGoesAfterAnHour() = withServer(quota = 1_000) { store ->
        val v = Vault(store)
        val large = ByteArray(30 * 1_048_576)
        val (forgotten, named, last) = List(3) { randomId() }
        assertEquals(HttpStatusCode.Created, putBlob(v, forgotten, large, query = "?for=snapshot").status)
        assertEquals("quota_exceeded", putBlob(v, named, large, query = "?for=snapshot").code())
        (store.clock as ManualClock).advance(Duration.ofMinutes(61))
        assertEquals(HttpStatusCode.Created, putBlob(v, named, large, query = "?for=snapshot").status)
        assertEquals(HttpStatusCode.NotFound, getBlob(v, forgotten).status)
        assertEquals(HttpStatusCode.NoContent, snapshot(v, named).status)
        (store.clock as ManualClock).advance(Duration.ofMinutes(61))
        assertEquals(HttpStatusCode.Created, putBlob(v, last, ByteArray(10), query = "?for=snapshot").status)
        assertEquals("the state of a snapshot stays", HttpStatusCode.OK, getBlob(v, named).status)
        assertEquals(HttpStatusCode.BadRequest, putBlob(v, randomId(), ByteArray(10), query = "?for=else").status)
    }

    @Test
    fun anAttachmentIsDeletedWhenNothingNeedsItAnyMoreButNotTheStateOfASnapshot() = withServer(quota = 5_000) { store ->
        val v = Vault(store)
        val other = Vault(store)
        val (former, state) = List(2) { randomId() }
        putBlob(v, former, ByteArray(3_000))
        assertEquals(HttpStatusCode.Forbidden, deleteBlob(v, former, other.bearer).status)
        assertEquals(HttpStatusCode.Forbidden, deleteBlob(v, former, v.recoveryBearer).status)
        repeat(2) { assertEquals(HttpStatusCode.NoContent, deleteBlob(v, former).status) }
        assertEquals(HttpStatusCode.NotFound, getBlob(v, former).status)
        assertEquals("its place is free", HttpStatusCode.Created, putBlob(v, state, ByteArray(3_000)).status)
        assertEquals(HttpStatusCode.NoContent, snapshot(v, state).status)
        deleteBlob(v, state).let { assertEquals(HttpStatusCode.Conflict, it.status); assertEquals("blob_in_use", it.code()) }
    }

    /** A connection that died says nothing: it would hold its part of the memory for good. */
    @Test
    fun aBodyThatDoesNotComeIsGivenUpAndLeavesItsRoom() = withServer(memory = MemoryBudget(1_000, 50.milliseconds), graceMillis = 300) { store ->
        val v = Vault(store)
        val stalled = client.put("/api/v1/vaults/${v.id}/blobs/${randomId()}") {
            header(HttpHeaders.Authorization, v.bearer)
            setBody(object : io.ktor.http.content.OutgoingContent.WriteChannelContent() {
                override val contentLength = 1_000L

                override suspend fun writeTo(channel: io.ktor.utils.io.ByteWriteChannel) {
                    channel.writeFully(ByteArray(10))
                    channel.flush()
                    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { kotlinx.coroutines.delay(1_500) }
                }
            })
        }
        assertEquals(HttpStatusCode.BadRequest, stalled.status)
        assertEquals(HttpStatusCode.Created, putBlob(v, randomId(), ByteArray(1_000)).status)
    }

    @Test
    fun aDiskThatIsNearlyFullTakesNothingLargeButAKeyringAndSaysSo() {
        var free = Long.MAX_VALUE
        withServer(free = { free }) { store ->
            val v = Vault(store)
            suspend fun health() = client.get("/api/v1/health")
            assertEquals(HttpStatusCode.NoContent, health().status)
            free = 10_500
            assertEquals(HttpStatusCode.InsufficientStorage, putBlob(v, randomId(), ByteArray(501)).status)
            assertEquals(HttpStatusCode.Created, putBlob(v, randomId(), ByteArray(500)).status)
            free = 9_999
            append(v).let { assertEquals(HttpStatusCode.InsufficientStorage, it.status); assertEquals("storage_full", it.code()) }
            health().let { assertEquals(HttpStatusCode.ServiceUnavailable, it.status); assertEquals("storage_full", it.code()) }
            assertEquals(HttpStatusCode.NoContent, putKeyring(v, next(v, v.first, 2), "\"1\"").status)
            assertEquals("reading goes on", HttpStatusCode.OK, getKeyring(v).status)
        }
    }

    @Test
    fun theHealthOfAStorageWhoseDatabaseCannotBeReadIsNotGood() = runTest {
        SyncDatabase.open(tempDirectory()).use { db ->
            val sync = SyncService(SyncStore(db.database), ByteArray(32), FailureLimiter(10, 60_000))
            db.driver.execute(null, "ALTER TABLE vaults RENAME TO gone", 0)
            testApplication {
                application { qorvelServer(setOf(ServerModule.Sync), sync = sync) }
                client.get("/api/v1/health").let { assertEquals(HttpStatusCode.ServiceUnavailable, it.status); assertEquals("database_unreadable", it.code()) }
            }
        }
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
        assertEquals(store.cursorOf(v.id, 0), ref["covers"]!!.jsonPrimitive.content)
        assertTrue(ref["header"] != JsonNull)
    }

    @Test
    fun aSnapshotThatIsOlderBadlyFramedOrBeyondTheJournalIsRefused() = withServer { store ->
        val v = Vault(store)
        val other = Vault(store)
        val blob = randomId()
        putBlob(v, blob, ByteArray(500))
        // Beyond what the journal ever reached.
        assertEquals(HttpStatusCode.BadRequest, snapshot(v, blob, covers = store.cursorOf(v.id, 1)).status)
        assertEquals(HttpStatusCode.BadRequest, snapshot(v, blob, covers = "1").status)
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
        assertEquals(HttpStatusCode.NoContent, snapshot(v, blob, covers = store.cursorOf(v.id, 1)).status)
        val older = randomId()
        putBlob(v, older, ByteArray(500))
        snapshot(v, older).let { assertEquals(HttpStatusCode.Conflict, it.status); assertEquals("snapshot_older", it.code()) }
    }

    @Test
    fun aSnapshotOfAnotherEpochThanTheKeyringInForceIsRefused() = withServer { store ->
        val v = Vault(store)
        val blob = randomId()
        putBlob(v, blob, ByteArray(500))
        val next = fakeKeyring(v.id, 2, epoch = 2, previous = sha256(v.first), devices = listOf(v.device))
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

    /** For whoever cannot read the latest one. */
    @Test
    fun aDeviceOfTheVaultReadsTheSnapshotsThatAreKeptAndNobodyElseDoes() = withServer { store ->
        val v = Vault(store)
        suspend fun read(bearer: String?) = client.get("/api/v1/vaults/${v.id}/snapshots") { if (bearer != null) header(HttpHeaders.Authorization, bearer) }
        assertEquals("""{"snapshots":[],"whole":true}""", read(v.bearer).bodyAsText())
        val sent = List(2) { randomId() }.map { blob ->
            putBlob(v, blob, ByteArray(500))
            assertEquals(HttpStatusCode.NoContent, snapshot(v, blob).status)
            blob
        }
        val body = Json.parseToJsonElement(read(v.bearer).bodyAsText()).jsonObject
        assertEquals("the newest first", sent.reversed(), body["snapshots"]!!.jsonArray.map { it.jsonObject["blob"]!!.jsonPrimitive.content })
        assertEquals(setOf("blob", "header", "covers"), body["snapshots"]!!.jsonArray.first().jsonObject.keys)
        assertEquals("true", body["whole"]!!.jsonPrimitive.content)
        assertEquals(HttpStatusCode.Forbidden, read(Vault(store).bearer).status)
        assertEquals(HttpStatusCode.Forbidden, read(v.recoveryBearer).status)
        assertEquals(HttpStatusCode.Unauthorized, read(null).status)
    }

    /** The [text] of a request whose sender loses its token once it was let in, before the end came. */
    private fun cutOffMeanwhile(v: Vault, text: String) = cutOffMeanwhile(v, text.encodeToByteArray(), ContentType.Application.Json)

    private fun cutOffMeanwhile(v: Vault, bytes: ByteArray, type: ContentType) = object : OutgoingContent.WriteChannelContent() {
        override val contentType = type
        override val contentLength = bytes.size.toLong()

        override suspend fun writeTo(channel: ByteWriteChannel) {
            channel.writeFully(bytes, 0, 10)
            channel.flush()
            withContext(Dispatchers.IO) {
                delay(500)
                v.store.revokeDevice(v.id, v.device)
            }
            channel.writeFully(bytes, 10, bytes.size)
        }
    }

    @Test
    fun aDeviceCutOffWhileItsRequestComesWritesNothing() = withServer { store ->
        val v = Vault(store)
        val entry = encodeBase64Url(ByteBuffer.allocate(45 + 256 + 16).also { it.put(1); it.putInt(1); it.put(unhex(randomId())) }.array())
        val appended = client.post("/api/v1/vaults/${v.id}/entries") {
            header(HttpHeaders.Authorization, v.bearer)
            setBody(cutOffMeanwhile(v, """{"entries":["$entry"]}"""))
        }
        assertEquals(HttpStatusCode.Unauthorized, appended.status)
        assertEquals(0L, store.lastSeq(v.id))

        val w = Vault(store)
        val blob = randomId()
        putBlob(w, blob, ByteArray(500))
        val published = client.post("/api/v1/vaults/${w.id}/snapshots") {
            header(HttpHeaders.Authorization, w.bearer)
            setBody(cutOffMeanwhile(w, """{"blob":"$blob","header":"${encodeBase64Url(snapshotHeader(blob))}","covers":"${store.cursorOf(w.id, 0)}"}"""))
        }
        assertEquals(HttpStatusCode.Unauthorized, published.status)
        assertEquals(0, store.readSnapshots(w.id).snapshots.size)

        val x = Vault(store)
        val file = randomId()
        val sent = client.put("/api/v1/vaults/${x.id}/blobs/$file") {
            header(HttpHeaders.Authorization, x.bearer)
            setBody(cutOffMeanwhile(x, ByteArray(500), ContentType.Application.OctetStream))
        }
        assertEquals(HttpStatusCode.Unauthorized, sent.status)
        assertEquals("token_invalid", sent.code())
        assertEquals(null, store.blobSize(x.id, file))
        assertEquals("nothing of it is kept", 0L, store.uploadsBytes())
    }

    /** It may have waited for its turn. */
    @Test
    fun aDeviceCutOffBeforeItsFileBeginsDoesNotSendIt() = withServer { store ->
        val v = Vault(store)
        store.revokeDevice(v.id, v.device)
        assertEquals(BlobBegin.TokenInvalid, store.beginBlob(v.id, randomId(), 500, Long.MAX_VALUE, device = v.device))
        assertEquals(0L, store.uploadsBytes())
    }
}
