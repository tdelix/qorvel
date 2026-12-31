package io.github.zimbrel.qorvel.server.sync

import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import io.github.zimbrel.qorvel.server.db.ServerDatabase
import java.nio.file.Files
import java.nio.file.Path
import java.time.Duration
import java.util.Random
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** An attachment is kept in chunks of [CHUNK_BYTES]: sent one at a time, it is one only once it is whole. */
class BlobChunksTest {
    @get:Rule
    val tempDirectory = TempDirectories()

    private val clock = ManualClock()
    private val vault = randomId()
    private val firstKeyring = fakeKeyring(vault, 1)

    private fun withStore(body: (SyncStore, SyncDatabase) -> Unit) {
        SyncDatabase.open(tempDirectory()).use { db ->
            val store = SyncStore(db.database, clock)
            check(store.createVault(vault, randomId(), randomHash(), firstKeyring, 1, randomHash()) == CreateResult.Created)
            body(store, db)
        }
    }

    private fun count(db: SyncDatabase, table: String): Long =
        db.driver.executeQuery(null, "SELECT COUNT(*) FROM $table", { QueryResult.Value(if (it.next().value) it.getLong(0) else null) }, 0).value!!

    private fun SyncStore.begin(vault: String, id: String, size: Long, maxBytes: Long, isState: Boolean = false): String =
        (beginBlob(vault, id, size, maxBytes, isState) as BlobBegin.Begun).token

    private fun bytes(size: Int, seed: Long = 1) = ByteArray(size).also { Random(seed).nextBytes(it) }

    @Test
    fun whatIsAroundAChunkSizeComesBackWhole() = withStore { store, _ ->
        listOf(0, 1, CHUNK_BYTES - 1, CHUNK_BYTES, CHUNK_BYTES + 1, 2 * CHUNK_BYTES, 2 * CHUNK_BYTES + 5).forEach { size ->
            val id = randomId()
            val content = bytes(size, size.toLong())
            assertEquals(BlobResult.Stored, store.putBlob(vault, id, content, Long.MAX_VALUE))
            assertEquals(size.toLong(), store.blobSize(vault, id))
            assertEquals((size + CHUNK_BYTES - 1) / CHUNK_BYTES, store.blobHead(vault, id)!!.parts)
            assertArrayEquals("$size bytes", content, store.getBlob(vault, id))
        }
    }

    @Test
    fun anAttachmentSentInChunksIsOneOnlyOnceItIsCommitted() = withStore { store, db ->
        val id = randomId()
        val first = bytes(CHUNK_BYTES, 1)
        val last = bytes(10, 2)
        val token = store.begin(vault, id, CHUNK_BYTES + 10L, Long.MAX_VALUE)
        store.stageBlobChunk(vault, id, token, 0, first)
        store.stageBlobChunk(vault, id, token, 1, last)
        assertNull("not an attachment yet", store.blobHead(vault, id))
        assertEquals(0L, db.database.attachmentQueries.vaultUsage(vault).executeAsOne())
        assertEquals(BlobResult.Stored, store.commitBlob(vault, id, token, CHUNK_BYTES + 10L, Long.MAX_VALUE))
        assertArrayEquals(first + last, store.getBlob(vault, id))
        assertEquals("no sending left", 0L, count(db, "upload"))
    }

    @Test
    fun aSendingThatIsAbandonedLeavesNothing() = withStore { store, db ->
        val id = randomId()
        val token = store.begin(vault, id, 100, Long.MAX_VALUE)
        store.stageBlobChunk(vault, id, token, 0, bytes(100))
        store.abandonBlob(vault, id, token)
        assertEquals(0L, count(db, "attachment_chunk"))
        assertEquals(0L, count(db, "upload"))
        assertNull(store.blobHead(vault, id))
    }

    @Test
    fun aSendingWithoutAByteForTwoMinutesIsDeletedWhenAnotherBegins() = withStore { store, db ->
        val id = randomId()
        val token = store.begin(vault, id, 100, Long.MAX_VALUE)
        store.stageBlobChunk(vault, id, token, 0, bytes(100))
        clock.advance(Duration.ofSeconds(60))
        store.beginBlob(vault, randomId(), 1, Long.MAX_VALUE)
        assertEquals("a minute: a slow one may still be coming", 1L, count(db, "attachment_chunk"))
        clock.advance(Duration.ofSeconds(61))
        val other = randomId()
        val live = store.begin(vault, other, 5, Long.MAX_VALUE)
        store.stageBlobChunk(vault, other, live, 0, bytes(5))
        assertEquals("the forgotten one is gone, the new one is not", 1L, count(db, "attachment_chunk"))
        assertEquals("the one that was quiet for a minute, and the new one", 2L, count(db, "upload"))
    }

    @Test
    fun theSameBytesAgainAreStoredAndOtherBytesAreAnAttachmentThatExists() = withStore { store, db ->
        val id = randomId()
        val content = bytes(CHUNK_BYTES + 100)
        assertEquals(BlobResult.Stored, store.putBlob(vault, id, content, Long.MAX_VALUE))
        assertEquals(BlobResult.Stored, store.putBlob(vault, id, content, Long.MAX_VALUE))
        assertEquals(BlobResult.Exists, store.putBlob(vault, id, content.copyOf().also { it[CHUNK_BYTES + 50] = (it[CHUNK_BYTES + 50] + 1).toByte() }, Long.MAX_VALUE))
        assertEquals(BlobResult.Exists, store.putBlob(vault, id, content.copyOf(CHUNK_BYTES), Long.MAX_VALUE))
        assertArrayEquals("the first bytes are kept", content, store.getBlob(vault, id))
        assertEquals("what was sent again is not kept", 2L, count(db, "attachment_chunk"))
        assertEquals(0L, count(db, "upload"))
    }

    @Test
    fun anAttachmentThatDoesNotFitLeavesNoChunk() = withStore { store, db ->
        assertEquals(BlobResult.QuotaExceeded, store.putBlob(vault, randomId(), bytes(CHUNK_BYTES + 1), CHUNK_BYTES.toLong()))
        assertEquals(0L, count(db, "attachment_chunk"))
    }

    @Test
    fun deletingAnAttachmentOrItsVaultDeletesItsChunks() = withStore { store, db ->
        val id = randomId()
        store.putBlob(vault, id, bytes(CHUNK_BYTES + 1), Long.MAX_VALUE)
        assertEquals(2L, count(db, "attachment_chunk"))
        assertEquals(true, store.deleteBlob(vault, id))
        assertEquals(0L, count(db, "attachment_chunk"))
        store.putBlob(vault, randomId(), bytes(CHUNK_BYTES + 1), Long.MAX_VALUE)
        db.database.vaultQueries.deleteVault(vault)
        assertEquals(0L, count(db, "attachment_chunk"))
        assertEquals(0L, count(db, "attachment"))
    }

    /** An attachment stored whole by the version before the chunks is cut by the migration, byte for byte. */
    @Test
    fun anAttachmentStoredWholeIsCutByTheMigration() {
        val file: Path = tempDirectory().resolve("old.db")
        Files.copy(Path.of("src/main/sqldelight/databases/1.db"), file)
        val driver = JdbcSqliteDriver("jdbc:sqlite:$file")
        try {
            val whole = bytes(2 * CHUNK_BYTES + 12_345)
            driver.execute(null, "INSERT INTO attachment (vault, id, size, bytes, created_at) VALUES (?, ?, ?, ?, ?)", 5) {
                bindString(0, vault)
                bindString(1, "aa")
                bindLong(2, whole.size.toLong())
                bindBytes(3, whole)
                bindLong(4, 1)
            }
            driver.execute(null, "INSERT INTO attachment (vault, id, size, bytes, created_at) VALUES (?, ?, ?, ?, ?)", 5) {
                bindString(0, vault)
                bindString(1, "bb")
                bindLong(2, 0)
                bindBytes(3, ByteArray(0))
                bindLong(4, 1)
            }
            ServerDatabase.Schema.migrate(driver, 1, ServerDatabase.Schema.version)
            val database = ServerDatabase(driver)
            val head = database.attachmentQueries.attachmentUpload(vault, "aa").executeAsOne()
            assertEquals(whole.size.toLong(), head.size)
            val chunks = (0 until 3).map { database.attachmentQueries.attachmentChunk(vault, "aa", head.upload, it.toLong()).executeAsOne() }
            assertEquals(listOf(CHUNK_BYTES, CHUNK_BYTES, 12_345), chunks.map { it.size })
            assertArrayEquals(whole, chunks.reduce { a, b -> a + b })
            assertNull(database.attachmentQueries.attachmentChunk(vault, "aa", head.upload, 3).executeAsOneOrNull())
            assertNull("an empty attachment has no chunk", database.attachmentQueries.attachmentChunk(vault, "bb", "", 0).executeAsOneOrNull())
        } finally {
            driver.close()
        }
    }

    @Test
    fun anAbandonAfterTheCommitKeepsTheFile() = withStore { store, _ ->
        val id = randomId()
        val content = bytes(CHUNK_BYTES + 7)
        val token = store.begin(vault, id, content.size.toLong(), Long.MAX_VALUE)
        assertEquals(true, store.stageBlobChunk(vault, id, token, 0, content.copyOf(CHUNK_BYTES)))
        assertEquals(true, store.stageBlobChunk(vault, id, token, 1, content.copyOfRange(CHUNK_BYTES, content.size)))
        assertEquals(BlobResult.Stored, store.commitBlob(vault, id, token, content.size.toLong(), Long.MAX_VALUE))
        // The request is cancelled at that very moment: what it cleans up must not be the file.
        store.abandonBlob(vault, id, token)
        assertArrayEquals(content, store.getBlob(vault, id))
    }

    @Test
    fun sendingsOfAFileThatIsThereReserveNothing() = withStore { store, _ ->
        val id = randomId()
        val quota = 4L shl 20
        assertEquals(BlobResult.Stored, store.putBlob(vault, id, bytes(CHUNK_BYTES * 3), quota))
        repeat(StorageLimits.SENDINGS) { assertTrue(store.beginBlob(vault, id, CHUNK_BYTES * 3L, quota) is BlobBegin.Begun) }
        assertEquals("a resend reserves nothing", 0L, store.uploadsBytes())
    }

    @Test
    fun sendingsUnderWayNeverRefuseAKeyring() = withStore { store, _ ->
        val big = StorageLimits.BLOB_BYTES.toLong()
        // Room enough for two announced sendings of the largest size: they are under way, and nothing is sent.
        val wide = 4 * big
        assertTrue(store.beginBlob(vault, randomId(), big, wide) is BlobBegin.Begun)
        assertTrue(store.beginBlob(vault, randomId(), big, wide) is BlobBegin.Begun)
        val next = fakeKeyring(vault, 2, epoch = 2, previous = sha256(firstKeyring))
        // Counted in the usage of the vault, those two sendings (100 MiB) would pass the quota and its reserve of a keyring (66 MiB): they are not.
        assertTrue("a keyring is not refused for them", store.swapKeyring(vault, 1, next, true, 1L shl 20) is SwapResult.Swapped)
    }

    @Test
    fun anotherSendingOfTheSameFileTakesThePlaceOfTheFirstWhichThenFails() = withStore { store, db ->
        val id = randomId()
        val old = store.begin(vault, id, 100, Long.MAX_VALUE)
        assertEquals(true, store.stageBlobChunk(vault, id, old, 0, bytes(100)))
        val new = store.begin(vault, id, 100, Long.MAX_VALUE)
        assertEquals("the first one is told", false, store.stageBlobChunk(vault, id, old, 0, bytes(100)))
        assertEquals(BlobResult.Incomplete, store.commitBlob(vault, id, old, 100, Long.MAX_VALUE))
        assertEquals(1L, count(db, "upload"))
        assertEquals("no chunk of the first is left", 0L, count(db, "attachment_chunk"))
        assertEquals(true, store.stageBlobChunk(vault, id, new, 0, bytes(100)))
        assertEquals(BlobResult.Stored, store.commitBlob(vault, id, new, 100, Long.MAX_VALUE))
    }

    @Test
    fun aCommitWithAChunkMissingStoresNothing() = withStore { store, db ->
        val id = randomId()
        val token = store.begin(vault, id, CHUNK_BYTES + 10L, Long.MAX_VALUE)
        store.stageBlobChunk(vault, id, token, 0, bytes(CHUNK_BYTES))
        assertEquals(BlobResult.Incomplete, store.commitBlob(vault, id, token, CHUNK_BYTES + 10L, Long.MAX_VALUE))
        assertNull(store.blobHead(vault, id))
        assertEquals(0L, count(db, "attachment_chunk"))
    }

    @Test
    fun aVaultHasAFewSendingsUnderWayAtMostAndTheDeadOnesGiveTheirPlaceBack() = withStore { store, _ ->
        repeat(StorageLimits.SENDINGS) { assertTrue(store.beginBlob(vault, randomId(), 10, Long.MAX_VALUE) is BlobBegin.Begun) }
        assertEquals(BlobBegin.Busy, store.beginBlob(vault, randomId(), 10, Long.MAX_VALUE))
        clock.advance(Duration.ofSeconds(121))
        assertTrue(store.beginBlob(vault, randomId(), 10, Long.MAX_VALUE) is BlobBegin.Begun)
    }

    @Test
    fun aSnapshotThatEmptiesAFullVaultIsNotHeldBackBySendingsUnderWay() = withStore { store, _ ->
        val big = StorageLimits.BLOB_BYTES.toLong()
        val quota = big
        // Two states announce the most, and send nothing yet: a third state still has its reserve, out of the reach of the files and of what is under way.
        assertTrue(store.beginBlob(vault, randomId(), big, quota, isState = true) is BlobBegin.Begun)
        assertTrue(store.beginBlob(vault, randomId(), big, quota, isState = true) is BlobBegin.Begun)
        assertTrue("a state is not held back by those", store.beginBlob(vault, randomId(), big, quota, isState = true) is BlobBegin.Begun)
        assertEquals("a file has no room left", BlobBegin.QuotaExceeded, store.beginBlob(vault, randomId(), 1, quota))
    }
}
