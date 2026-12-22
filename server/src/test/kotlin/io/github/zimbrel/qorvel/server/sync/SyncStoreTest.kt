package io.github.zimbrel.qorvel.server.sync

import app.cash.sqldelight.db.QueryResult
import io.github.zimbrel.qorvel.server.db.ServerDatabase
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files
import java.sql.DriverManager
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import kotlin.io.path.readBytes

class SyncStoreTest {
    private val directory = tempDirectory()

    private fun open() = SyncDatabase.open(directory)

    private fun pragma(db: SyncDatabase, name: String): String = db.driver.executeQuery(
        null,
        "PRAGMA $name",
        { cursor ->
            cursor.next()
            QueryResult.Value(cursor.getString(0).orEmpty())
        },
        0,
    ).value

    private class Fixture(val vault: String = randomId(), val device: String = randomId()) {
        val recoveryHash = randomHash()
        val tokenHash = randomHash()
        val keyring = fakeKeyring(vault, 1)
    }

    private fun SyncStore.create(f: Fixture) = createVault(f.vault, f.device, f.recoveryHash, f.keyring, 1, f.tokenHash)

    @Test
    fun schemaIsCreatedWithTheWriteAheadLogAndForeignKeys() {
        open().use { db ->
            assertEquals(ServerDatabase.Schema.version.toString(), pragma(db, "user_version"))
            assertEquals("wal", pragma(db, "journal_mode"))
            assertEquals("1", pragma(db, "foreign_keys"))
        }
    }

    @Test
    fun reopeningKeepsTheDataAndDoesNotRecreateTheSchema() {
        val f = Fixture()
        open().use { SyncStore(it.database).create(f) }
        open().use { db ->
            assertEquals(f.vault, SyncStore(db.database).findVault(f.recoveryHash))
            assertEquals(ServerDatabase.Schema.version.toString(), pragma(db, "user_version"))
        }
    }

    @Test
    fun creationKeepsHashesAndTheFirstKeyringAndNothingInTheClear() {
        val f = Fixture()
        val token = randomHash()
        open().use { db ->
            val store = SyncStore(db.database)
            assertEquals(CreateResult.Created, store.createVault(f.vault, f.device, f.recoveryHash, f.keyring, 1, sha256(token)))
            assertEquals(f.vault to f.device, store.authenticateDevice(sha256(token)))
            assertNull("the token itself is not what is looked up", store.authenticateDevice(token))
            val inForce = store.keyringInForce(f.vault)!!
            assertEquals(1L, inForce.version)
            assertArrayEquals(f.keyring, inForce.bytes)
            assertArrayEquals(sha256(f.keyring), inForce.hash)
            assertArrayEquals(f.recoveryHash, store.recoveryHashOf(f.vault))
        }
        // The raw token is in none of the files of the database (main file and write-ahead log).
        Files.list(directory).use { files ->
            files.forEach { file ->
                val content = String(file.readBytes(), Charsets.ISO_8859_1)
                assertFalse("${file.fileName} holds the token", String(token, Charsets.ISO_8859_1) in content)
            }
        }
    }

    @Test
    fun aVaultOrARecoveryHashAlreadyThereIsRefusedAndNothingIsWritten() {
        val f = Fixture()
        open().use { db ->
            val store = SyncStore(db.database)
            store.create(f)
            val sameVault = Fixture(vault = f.vault)
            assertEquals(CreateResult.Exists, store.create(sameVault))
            val sameHash = Fixture()
            assertEquals(
                CreateResult.Exists,
                store.createVault(sameHash.vault, sameHash.device, f.recoveryHash, sameHash.keyring, 1, sameHash.tokenHash),
            )
            assertNull(store.keyringInForce(sameHash.vault))
            assertNull(store.authenticateDevice(sameHash.tokenHash))
            assertNull(store.authenticateDevice(sameVault.tokenHash))
        }
    }

    @Test
    fun aNewRecoveryCodeKeepsTheVaultReplacesThePointerAndKeepsEveryKeyring() {
        val f = Fixture()
        open().use { db ->
            val store = SyncStore(db.database)
            store.create(f)
            val next = fakeKeyring(f.vault, 2, epoch = 2, previous = sha256(f.keyring))
            val newHash = randomHash()
            assertEquals(ChangeRecoveryResult.Changed, store.changeRecovery(f.vault, 1, next, newHash))
            assertEquals(f.vault, store.findVault(newHash))
            assertNull("the old token is unknown from then on", store.findVault(f.recoveryHash))
            assertArrayEquals(newHash, store.recoveryHashOf(f.vault))
            assertEquals(2L, store.keyringInForce(f.vault)!!.version)
            assertArrayEquals(f.keyring, store.keyringVersion(f.vault, 1))
            assertArrayEquals(next, store.keyringVersion(f.vault, 2))
            assertEquals(2L, store.keyringCount(f.vault))
            assertEquals("the device token still opens the vault", f.vault to f.device, store.authenticateDevice(f.tokenHash))
        }
    }

    @Test
    fun aFailureInTheChangeOfRecoveryChangesNothing() {
        val f = Fixture()
        open().use { db ->
            val store = SyncStore(db.database)
            store.create(f)
            val next = fakeKeyring(f.vault, 2, epoch = 2, previous = sha256(f.keyring))
            val newHash = randomHash()
            val failure = runCatching { store.changeRecovery(f.vault, 1, next, newHash) { error("cut off") } }.exceptionOrNull()
            assertTrue(failure is IllegalStateException)
            assertEquals(f.vault, store.findVault(f.recoveryHash))
            assertNull(store.findVault(newHash))
            assertEquals(1L, store.keyringInForce(f.vault)!!.version)
            assertEquals(1L, store.keyringCount(f.vault))
        }
    }

    @Test
    fun aKeyringThatDoesNotFollowTheOneInForceIsNotTaken() {
        val f = Fixture()
        open().use { db ->
            val store = SyncStore(db.database)
            store.create(f)
            val newHash = randomHash()
            val wrongPrevious = fakeKeyring(f.vault, 2, previous = randomHash())
            val skipsAVersion = fakeKeyring(f.vault, 3, previous = sha256(f.keyring))
            val otherVault = fakeKeyring(randomId(), 2, previous = sha256(f.keyring))
            val right = fakeKeyring(f.vault, 2, previous = sha256(f.keyring))
            listOf(wrongPrevious, skipsAVersion, otherVault, "garbage".toByteArray()).forEach {
                assertEquals(ChangeRecoveryResult.Malformed, store.changeRecovery(f.vault, 1, it, newHash))
            }
            assertEquals("a stale If-Match", ChangeRecoveryResult.KeyringChanged, store.changeRecovery(f.vault, 7, right, newHash))
            assertArrayEquals(f.recoveryHash, store.recoveryHashOf(f.vault))
            assertEquals(1L, store.keyringCount(f.vault))
        }
    }

    @Test
    fun aNewHashOfAnotherVaultIsRefused() {
        val a = Fixture()
        val b = Fixture()
        open().use { db ->
            val store = SyncStore(db.database)
            store.create(a)
            store.create(b)
            val next = fakeKeyring(a.vault, 2, previous = sha256(a.keyring))
            assertEquals(ChangeRecoveryResult.Refused, store.changeRecovery(a.vault, 1, next, b.recoveryHash))
            assertEquals(a.vault, store.findVault(a.recoveryHash))
            assertEquals(b.vault, store.findVault(b.recoveryHash))
        }
    }

    @Test
    fun aRevokedDeviceIsNotAuthenticatedAndKeepsItsIdentifier() {
        val f = Fixture()
        open().use { db ->
            val store = SyncStore(db.database)
            store.create(f)
            db.database.deviceQueries.revokeDevice(1L, f.vault, f.device)
            assertNull(store.authenticateDevice(f.tokenHash))
            assertEquals(1L, db.database.deviceQueries.deviceExists(f.vault, f.device).executeAsOne())
        }
    }

    @Test
    fun entriesComeBackInTheOrderTheyWereReceivedAndAnIdentifierIsOnlyOnce() {
        val f = Fixture()
        open().use { db ->
            val store = SyncStore(db.database)
            store.create(f)
            val q = db.database.entryQueries
            val first = randomId()
            val second = randomId()
            db.database.vaultQueries.bumpSeq(f.vault)
            q.insertEntry(f.vault, first, 1, byteArrayOf(1), 1)
            db.database.vaultQueries.bumpSeq(f.vault)
            q.insertEntry(f.vault, second, 1, byteArrayOf(2), 2)
            val all = q.entriesAfter(f.vault, 0, 10).executeAsList()
            assertEquals(listOf<Byte>(1, 2), all.map { it.bytes[0] })
            assertEquals(listOf<Byte>(2), q.entriesAfter(f.vault, all[0].seq, 10).executeAsList().map { it.bytes[0] })
            db.database.vaultQueries.bumpSeq(f.vault)
            assertTrue(runCatching { q.insertEntry(f.vault, first, 1, byteArrayOf(9), 3) }.isFailure)
            assertNotNull(q.entryById(f.vault, first).executeAsOneOrNull())
        }
    }

    @Test
    fun aWriteWaitsForTheLockAnotherConnectionHolds() {
        val f = Fixture()
        open().use { db ->
            val store = SyncStore(db.database)
            store.create(f)
            DriverManager.getConnection("jdbc:sqlite:${directory.resolve(SyncDatabase.FILE_NAME)}").use { other ->
                other.createStatement().use { it.execute("BEGIN IMMEDIATE") }
                val next = fakeKeyring(f.vault, 2, previous = sha256(f.keyring))
                val swap = CompletableFuture.supplyAsync { store.swapKeyring(f.vault, 1, next, anyKept = false, maxBytes = Long.MAX_VALUE) }
                // A write that does not wait fails here, with another exception.
                assertThrows(TimeoutException::class.java) { swap.get(500, TimeUnit.MILLISECONDS) }
                other.createStatement().use { it.execute("COMMIT") }
                assertEquals(2L, (swap.get(5, TimeUnit.SECONDS) as SwapResult.Swapped).version)
            }
        }
    }

    @Test
    fun attachmentsAndSnapshotsAreKeptAndGoWithTheirVault() {
        val f = Fixture()
        open().use { db ->
            val store = SyncStore(db.database)
            store.create(f)
            val blob = randomId()
            db.database.attachmentQueries.insertAttachment(f.vault, blob, 3, byteArrayOf(7, 8, 9), 1)
            db.database.snapshotQueries.insertSnapshot(f.vault, blob, byteArrayOf(5), 12, 2, null)
            assertEquals(12L, db.database.snapshotQueries.latestSnapshot(f.vault).executeAsOne().covers)
            assertEquals(3L, db.database.attachmentQueries.vaultUsage(f.vault).executeAsOne())
            assertTrue("a snapshot needs its attachment", runCatching {
                db.database.snapshotQueries.insertSnapshot(f.vault, randomId(), byteArrayOf(5), 13, 3, null)
            }.isFailure)
            db.database.vaultQueries.deleteVault(f.vault)
            assertEquals(0L, db.database.keyringQueries.countKeyrings(f.vault).executeAsOne())
            assertNull(store.authenticateDevice(f.tokenHash))
            assertNull(db.database.snapshotQueries.latestSnapshot(f.vault).executeAsOneOrNull())
            assertNull(db.database.attachmentQueries.attachmentById(f.vault, blob).executeAsOneOrNull())
        }
    }

    @Test
    fun theKeyringHeaderIsReadFromTheFraming() {
        val vault = randomId()
        val header = KeyringHeader.parse(fakeKeyring(vault, 4, epoch = 3, previous = ByteArray(32) { 1 }))!!
        assertEquals(vault, header.vault)
        assertEquals(4L, header.version)
        assertEquals(3L, header.epoch)
        assertNull("version 1 names no previous keyring", KeyringHeader.parse(fakeKeyring(vault, 1, previous = ByteArray(32) { 1 })))
        assertNull(KeyringHeader.parse(fakeKeyring(vault, 1).copyOf(100)))
        assertNull(KeyringHeader.parse(fakeKeyring(vault, 1).also { it[0] = 2 }))
        assertNull(KeyringHeader.parse(ByteArray(0)))
    }
}
