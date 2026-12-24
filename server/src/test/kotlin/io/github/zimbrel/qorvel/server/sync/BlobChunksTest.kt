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
import org.junit.Test

/** An attachment is kept in chunks of [CHUNK_BYTES]: sent one at a time, it is one only once it is whole. */
class BlobChunksTest {
    private val clock = ManualClock()
    private val vault = randomId()

    private fun withStore(body: (SyncStore, SyncDatabase) -> Unit) {
        SyncDatabase.open(tempDirectory()).use { db ->
            val store = SyncStore(db.database, clock)
            check(store.createVault(vault, randomId(), randomHash(), fakeKeyring(vault, 1), 1, randomHash()) == CreateResult.Created)
            body(store, db)
        }
    }

    private fun count(db: SyncDatabase, table: String): Long =
        db.driver.executeQuery(null, "SELECT COUNT(*) FROM $table", { QueryResult.Value(if (it.next().value) it.getLong(0) else null) }, 0).value!!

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
        val token = store.beginBlob(vault, id, CHUNK_BYTES + 10L, Long.MAX_VALUE)!!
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
        val token = store.beginBlob(vault, id, 100, Long.MAX_VALUE)!!
        store.stageBlobChunk(vault, id, token, 0, bytes(100))
        store.abandonBlob(vault, id, token)
        assertEquals(0L, count(db, "attachment_chunk"))
        assertEquals(0L, count(db, "upload"))
        assertNull(store.blobHead(vault, id))
    }

    @Test
    fun aSendingNeverFinishedIsDeletedAnHourLaterWhenAnotherBegins() = withStore { store, db ->
        val id = randomId()
        val token = store.beginBlob(vault, id, 100, Long.MAX_VALUE)!!
        store.stageBlobChunk(vault, id, token, 0, bytes(100))
        clock.advance(Duration.ofMinutes(30))
        store.beginBlob(vault, randomId(), 1, Long.MAX_VALUE)
        assertEquals("30 minutes: a slow one may still be coming", 1L, count(db, "attachment_chunk"))
        clock.advance(Duration.ofMinutes(31))
        val other = randomId()
        val live = store.beginBlob(vault, other, 5, Long.MAX_VALUE)!!
        store.stageBlobChunk(vault, other, live, 0, bytes(5))
        assertEquals("the forgotten one is gone, the new one is not", 1L, count(db, "attachment_chunk"))
        assertEquals("the one begun half an hour in, and the new one", 2L, count(db, "upload"))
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
}
