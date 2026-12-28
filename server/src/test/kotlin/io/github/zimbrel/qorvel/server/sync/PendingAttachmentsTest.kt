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
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.contentType
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import java.nio.ByteBuffer
import java.nio.file.Files
import java.nio.file.Path
import java.security.SecureRandom
import java.sql.DriverManager
import java.time.Duration
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Rule
import org.junit.Test

/** An attachment sent for an entry (`for=entry`) waits for the entry that names it (`blobs`), and is deleted when none did for thirty days. */
class PendingAttachmentsTest {
    @get:Rule
    val tempDirectory = TempDirectories()

    private class Household(val server: ApplicationTestBuilder, val store: SyncStore) {
        val id = randomId()
        private val token = newToken(SecureRandom())
        val keyring = fakeKeyring(id, 1)

        init {
            check(store.createVault(id, randomId(), randomHash(), keyring, 1, sha256(token)) == CreateResult.Created)
        }

        private val bearer = "Bearer ${encodeBase64Url(token)}"

        fun days(count: Long) = (store.clock as ManualClock).advance(Duration.ofDays(count))

        suspend fun send(blob: String, bytes: ByteArray = content, query: String = "?for=entry") = server.client.put("/api/v1/vaults/$id/blobs/$blob$query") {
            header(HttpHeaders.Authorization, bearer)
            contentType(ContentType.Application.OctetStream)
            setBody(bytes)
        }.said()

        suspend fun isThere(blob: String) = server.client.get("/api/v1/vaults/$id/blobs/$blob") { header(HttpHeaders.Authorization, bearer) }.status.value == 200

        suspend fun delete(blob: String) = server.client.delete("/api/v1/vaults/$id/blobs/$blob") { header(HttpHeaders.Authorization, bearer) }.said()

        suspend fun append(entries: List<ByteArray>, vararg blobs: String) = server.client.post("/api/v1/vaults/$id/entries") {
            header(HttpHeaders.Authorization, bearer)
            contentType(ContentType.Application.Json)
            val named = if (blobs.isEmpty()) "" else ""","blobs":[${blobs.joinToString(",") { "\"$it\"" }}]"""
            setBody("""{"entries":[${entries.joinToString(",") { "\"${encodeBase64Url(it)}\"" }}]$named}""")
        }.said()

        suspend fun publish(state: String) = server.client.post("/api/v1/vaults/$id/snapshots") {
            header(HttpHeaders.Authorization, bearer)
            contentType(ContentType.Application.Json)
            setBody("""{"blob":"$state","header":"${encodeBase64Url(sealed(state))}","covers":"${store.cursorOf(id, store.lastSeq(id))}"}""")
        }.said()

        val entries get() = store.lastSeq(id)

        /** The status, and the code of what was refused. */
        private suspend fun HttpResponse.said() =
            if (status.value < 300) "${status.value}" else "${status.value} ${Json.parseToJsonElement(bodyAsText()).jsonObject["code"]!!.jsonPrimitive.content}"
    }

    private fun withVault(quota: Long = SyncService.DEFAULT_QUOTA_BYTES, block: suspend Household.() -> Unit) = runTest {
        SyncDatabase.open(tempDirectory()).use { db ->
            val store = SyncStore(db.database, ManualClock())
            val sync = SyncService(store, sha256("code".toByteArray()), FailureLimiter(10, 60_000), quotaBytes = quota, freeBytes = { Long.MAX_VALUE }, reservedBytes = 0)
            testApplication {
                application { qorvelServer(setOf(ServerModule.Sync), sync = sync) }
                Household(this, store).block()
            }
        }
    }

    /** The entry that named it came after the copy. Its author does not send it again but tells of it in a snapshot, which the server cannot read: nothing would name it any more. */
    @Test
    fun oneThatWaitsInACopyThatIsPutBackIsNeverDeleted() = withVault {
        val named = randomId()
        assertEquals("201", send(named))
        store.renewJournals()
        days(31)
        assertEquals("201", send(randomId()))
        assertEquals(true, isThere(named))
    }

    @Test
    fun oneThatNoEntryNamedGoesAtTheNextSendingAfterThirtyDaysAndNoOther() = withVault {
        val (alone, plain, named) = List(3) { randomId() }
        assertEquals("201", send(alone))
        assertEquals("201", send(plain, query = ""))
        assertEquals("201", send(named))
        assertEquals("200", append(listOf(sealed()), named))
        days(29)
        assertEquals("201", send(randomId()))
        assertEquals("not before its time", true, isThere(alone))
        days(2)
        assertEquals("201", send(randomId(), query = ""))
        assertEquals(false, isThere(alone))
        assertEquals("one sent for nothing in particular stays", true, isThere(plain))
        assertEquals("one that an entry named stays", true, isThere(named))
    }

    @Test
    fun aBatchThatNamesOneThatIsNotThereStoresNothingAndConfirmsNothing() = withVault {
        val there = randomId()
        assertEquals("201", send(there))
        assertEquals("409 blob_missing", append(listOf(sealed(), sealed()), there, randomId()))
        assertEquals(0L, entries)
        val other = Household(server, store)
        val foreign = randomId()
        assertEquals("201", other.send(foreign))
        assertEquals("one of another vault is not there", "409 blob_missing", append(listOf(sealed()), foreign))
        days(31)
        assertEquals("201", send(randomId()))
        assertEquals("the refused batch did not keep it", false, isThere(there))
    }

    @Test
    fun aBatchSentAgainIsAnsweredAsTheFirstTimeWhateverBecameOfTheAttachment() = withVault {
        val blob = randomId()
        val batch = listOf(sealed(), sealed())
        assertEquals("201", send(blob))
        repeat(2) { assertEquals("200", append(batch, blob, blob)) }
        assertEquals("204", delete(blob))
        assertEquals("200", append(batch, blob))
        assertEquals(2L, entries)
        assertEquals("a new entry needs it", "409 blob_missing", append(batch + sealed(), blob))
        assertEquals(2L, entries)
    }

    /** The entry may have been stored by a sending that did not say what it names. */
    @Test
    fun anEntryAlreadyStoredStillKeepsTheAttachmentItsBatchNames() = withVault {
        val blob = randomId()
        val batch = listOf(sealed())
        assertEquals("201", send(blob))
        assertEquals("200", append(batch))
        assertEquals("200", append(batch, blob))
        days(31)
        assertEquals("201", send(randomId()))
        assertEquals(true, isThere(blob))
    }

    @Test
    fun theSameBytesAgainWaitThirtyDaysMoreIfTheyWait() = withVault {
        val (waits, named, kept) = List(3) { randomId() }
        listOf(waits, named, kept).forEach { assertEquals("201", send(it)) }
        assertEquals("200", append(listOf(sealed()), named))
        days(20)
        listOf(waits, named).forEach { assertEquals("201", send(it)) }
        assertEquals("sent for nothing in particular, it waits no more", "201", send(kept, query = ""))
        days(20)
        assertEquals("201", send(randomId()))
        assertEquals(listOf(true, true, true), listOf(waits, named, kept).map { isThere(it) })
        days(11)
        assertEquals("201", send(randomId()))
        assertEquals(listOf(false, true, true), listOf(waits, named, kept).map { isThere(it) })
    }

    /** Its time has come, but its sender is back: what it sends again is what is there. */
    @Test
    fun oneThatIsSentAgainAfterItsTimeIsNotDeletedUnderItsSender() = withVault {
        val blob = randomId()
        assertEquals("201", send(blob))
        days(31)
        assertEquals("409 blob_exists", send(blob, ByteArray(10)))
        assertEquals("201", send(blob))
        assertEquals("201", send(randomId()))
        assertEquals(true, isThere(blob))
    }

    @Test
    fun itCountsInTheQuotaWithoutTheReserveOfTheStates() = withVault(quota = 5_000) {
        assertEquals("413 quota_exceeded", send(randomId(), ByteArray(5_000)))
        assertEquals("201", send(randomId(), ByteArray(3_000)))
        assertEquals("413 quota_exceeded", send(randomId(), ByteArray(3_000)))
    }

    @Test
    fun aFullVaultGivesItBackForAnEntryButNotToTheEntryThatNamesIt() = withVault(quota = 5_000) {
        val blob = randomId()
        assertEquals("201", send(blob, ByteArray(3_000)))
        while (append(listOf(sealed())) == "200") Unit
        val before = entries
        assertEquals("413 quota_exceeded", append(listOf(sealed())))
        days(31)
        assertEquals("413 quota_exceeded", append(listOf(sealed()), blob))
        assertEquals("the entry that names it was refused, it still waits", true, isThere(blob))
        assertEquals("200", append(listOf(sealed())))
        assertEquals(before + 1, entries)
        assertEquals(false, isThere(blob))
    }

    @Test
    fun oneThatASnapshotNamesStaysAndStopsNoSending() = withVault {
        val state = randomId()
        assertEquals("201", send(state))
        assertEquals("204", publish(state))
        days(31)
        assertEquals("201", send(randomId()))
        assertEquals(true, isThere(state))
    }

    @Test
    fun aListOfAttachmentsThatIsNotOneIsRefused() = withVault {
        val blob = randomId()
        assertEquals("201", send(blob))
        assertEquals("400 malformed", append(listOf(sealed()), "zz"))
        assertEquals("400 malformed", append(listOf(sealed()), *Array(101) { blob }))
        assertEquals(0L, entries)
    }

    /** The devices of before do not say what their entries name. */
    @Test
    fun oneStoredByAFormerVersionIsNeverDeleted() {
        val directory = tempDirectory()
        val vault = randomId()
        val blob = randomId()
        val file = directory.resolve(SyncDatabase.FILE_NAME)
        Files.copy(Path.of("src/main/sqldelight/databases/1.db"), file)
        DriverManager.getConnection("jdbc:sqlite:$file").use { connection ->
            connection.createStatement().use {
                it.execute("PRAGMA user_version = 1")
                it.execute("INSERT INTO vaults (id, recovery_hash, created_at) VALUES ('$vault', x'01', 1)")
                it.execute("INSERT INTO attachment (vault, id, size, bytes, created_at) VALUES ('$vault', '$blob', 3, x'010203', 1)")
            }
        }
        SyncDatabase.open(directory).use { db ->
            val store = SyncStore(db.database, ManualClock())
            assertEquals(BlobResult.Stored, store.putBlob(vault, randomId(), ByteArray(10), Long.MAX_VALUE))
            assertNotNull(store.getBlob(vault, blob))
        }
    }

    private companion object {
        val content = ByteArray(1_000) { it.toByte() }

        /** Sealed bytes as an entry, or the header of a snapshot, frames them: epoch 1, then what they are or name. */
        fun sealed(id: String = randomId()): ByteArray = ByteBuffer.allocate(45 + 256 + 16).also { it.put(1); it.putInt(1); it.put(unhex(id)) }.array()
    }
}
