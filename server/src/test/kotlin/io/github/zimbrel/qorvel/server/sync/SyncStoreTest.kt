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
import java.time.Duration
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CountDownLatch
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

    private fun <T> onFile(file: java.nio.file.Path, body: (java.sql.Statement) -> T): T =
        DriverManager.getConnection("jdbc:sqlite:$file").use { connection -> connection.createStatement().use(body) }

    @Test
    fun aDatabaseOfALaterVersionIsRefusedAndLeftAsItIs() {
        val f = Fixture()
        open().use { SyncStore(it.database).create(f) }
        val file = directory.resolve(SyncDatabase.FILE_NAME)
        onFile(file) { it.execute("PRAGMA user_version = 99") }
        assertTrue(runCatching { open() }.exceptionOrNull() is IllegalStateException)
        assertEquals(99, onFile(file) { it.executeQuery("PRAGMA user_version").getInt(1) })
    }

    /** From the first schema, as its file has it. */
    @Test
    fun aDatabaseOfAnEarlierVersionIsCopiedThenMigrated() {
        val file = directory.resolve(SyncDatabase.FILE_NAME)
        Files.createDirectories(directory)
        Files.copy(java.nio.file.Path.of("src/main/sqldelight/databases/1.db"), file)
        onFile(file) {
            it.execute("PRAGMA user_version = 1")
            it.execute("INSERT INTO vaults (id, recovery_hash, created_at) VALUES ('${"ab".repeat(16)}', x'01', 1)")
        }
        open().use { db ->
            assertTrue(SyncStore(db.database).vaultExists("ab".repeat(16)))
            assertEquals(ServerDatabase.Schema.version.toString(), pragma(db, "user_version"))
        }
        assertEquals(1, onFile(directory.resolve("qorvel-version-1.db")) { it.executeQuery("PRAGMA user_version").getInt(1) })
        assertEquals(1, onFile(directory.resolve("qorvel-version-1.db")) { it.executeQuery("SELECT COUNT(*) FROM vaults").getInt(1) })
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
            val next = fakeKeyring(f.vault, 2, epoch = 2, previous = sha256(f.keyring), devices = listOf(f.device))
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

    /**
     * The words put a keyring in the place of what one of two devices wrote. The other branch let one in and took one out: the first goes with it, the second and the
     * author of that branch, which are both in the keyring they had in common, keep their tokens.
     */
    @Test
    fun aDeviceOfTheBranchThatTheWordsSetAsideKeepsItsTokenWhenItIsInTheNewKeyring() {
        val f = Fixture()
        val (author, other, letIn) = List(3) { randomId() to randomHash() }
        open().use { db ->
            val store = SyncStore(db.database)
            fun next(version: Long, previous: ByteArray, vararg devices: String) = fakeKeyring(f.vault, version, previous = sha256(previous), envelopes = 4, devices = devices.toList())
            store.create(f)
            listOf(author, other).forEach { (device, hash) -> store.addDevice(f.vault, device, hash) }
            val common = next(2, f.keyring, f.device, author.first, other.first)
            store.swapKeyring(f.vault, 1, common, anyKept = false, maxBytes = Long.MAX_VALUE)
            store.addDevice(f.vault, letIn.first, letIn.second)
            store.swapKeyring(f.vault, 2, next(3, common, f.device, author.first, other.first, letIn.first), anyKept = false, maxBytes = Long.MAX_VALUE)
            assertNotNull(store.authenticateDevice(letIn.second))
            store.swapKeyring(f.vault, 2, next(3, common, f.device, author.first, other.first), anyKept = true, maxBytes = Long.MAX_VALUE)
            listOf(f.tokenHash, author.second, other.second).forEach { assertNotNull(store.authenticateDevice(it)) }
            assertNull(store.authenticateDevice(letIn.second))
        }
    }

    @Test
    fun aTokenIsGoodForADayUntilAKeyringNamesItsDevice() {
        val f = Fixture()
        val (named, forgotten) = List(2) { randomId() to randomHash() }
        val clock = ManualClock()
        open().use { db ->
            val store = SyncStore(db.database, clock)
            store.create(f)
            listOf(named, forgotten).forEach { (device, hash) -> store.addDevice(f.vault, device, hash) }
            clock.advance(Duration.ofHours(23))
            assertNotNull(store.authenticateDevice(forgotten.second))
            store.swapKeyring(f.vault, 1, fakeKeyring(f.vault, 2, previous = sha256(f.keyring), devices = listOf(named.first)), anyKept = false, maxBytes = Long.MAX_VALUE)
            clock.advance(Duration.ofHours(2))
            assertNull(store.authenticateDevice(forgotten.second))
            assertFalse(store.deviceActive(f.vault, forgotten.first))
            assertTrue("its identifier does not come back", store.deviceKnown(f.vault, forgotten.first))
            listOf(named.second, f.tokenHash).forEach { assertNotNull(store.authenticateDevice(it)) }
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

    /** The next writes of a thread that did not get the lock are each a transaction of their own, and those of others still get it. */
    @Test
    fun aThreadThatDidNotGetTheLockStillWritesAllOrNothing() {
        val f = Fixture()
        open().use { db ->
            val store = SyncStore(db.database)
            store.create(f)
            val next = fakeKeyring(f.vault, 2, epoch = 2, previous = sha256(f.keyring))
            DriverManager.getConnection("jdbc:sqlite:${directory.resolve(SyncDatabase.FILE_NAME)}").use { other ->
                other.createStatement().use { it.execute("BEGIN IMMEDIATE") }
                assertTrue(runCatching { store.swapKeyring(f.vault, 1, next, anyKept = false, maxBytes = Long.MAX_VALUE) }.isFailure)
                other.createStatement().use { it.execute("COMMIT") }
            }
            val newHash = randomHash()
            assertTrue(runCatching { store.changeRecovery(f.vault, 1, next, newHash) { error("cut off") } }.isFailure)
            assertEquals(1L, CompletableFuture.supplyAsync { store.keyringInForce(f.vault)!!.version }.get(20, TimeUnit.SECONDS))
            assertEquals(1L, store.keyringCount(f.vault))
            assertEquals(ChangeRecoveryResult.Changed, store.changeRecovery(f.vault, 1, next, newHash))
        }
    }

    @Test
    fun aStorageTakesSoManyVaultsAndNoMore() {
        open().use { db ->
            val store = SyncStore(db.database)
            fun create(f: Fixture) = store.createVault(f.vault, f.device, f.recoveryHash, f.keyring, 1, f.tokenHash, maxVaults = 2)
            val first = Fixture()
            assertEquals(listOf(CreateResult.Created, CreateResult.Created, CreateResult.TooMany, CreateResult.Exists), listOf(first, Fixture(), Fixture(), first).map(::create))
        }
    }

    @Test
    fun aReadWaitsForNoWrite() {
        val f = Fixture()
        open().use { db ->
            val store = SyncStore(db.database)
            store.create(f)
            DriverManager.getConnection("jdbc:sqlite:${directory.resolve(SyncDatabase.FILE_NAME)}").use { other ->
                other.createStatement().use { it.execute("BEGIN IMMEDIATE") }
                val read = CompletableFuture.supplyAsync { store.usageBytes(f.vault) to store.readEntries(f.vault, null, 10) }
                assertEquals(f.keyring.size.toLong(), read.get(3, TimeUnit.SECONDS).first)
                other.createStatement().use { it.execute("COMMIT") }
            }
        }
    }

    @Test
    fun aVersionOfTheKeyringIsServedOnce() {
        val f = Fixture()
        open().use { db ->
            SyncStore(db.database).create(f)
            assertTrue(runCatching { db.database.keyringQueries.insertKeyring(f.vault, 1, byteArrayOf(1), randomHash(), 1) }.isFailure)
            db.database.keyringQueries.setAsideAbove(f.vault, 0)
            db.database.keyringQueries.insertKeyring(f.vault, 1, byteArrayOf(1), randomHash(), 1)
        }
    }

    /** A long upload keeps the others waiting their turn, however long, and does not make them fail. */
    @Test
    fun theShortWritesWaitTheirTurn() {
        val f = Fixture()
        open().use { db ->
            val store = SyncStore(db.database)
            store.create(f)
            val started = CountDownLatch(1)
            val hold = CountDownLatch(1)
            val long = CompletableFuture.runAsync { runCatching { store.changeRecovery(f.vault, 1, fakeKeyring(f.vault, 2, previous = sha256(f.keyring)), randomHash()) { started.countDown(); hold.await(); error("cut off") } } }
            assertTrue(started.await(10, TimeUnit.SECONDS))
            val writes = listOf<() -> Any?>({ store.create(Fixture()) }, { store.addDevice(f.vault, randomId(), randomHash()) }, { store.revokeDevice(f.vault, randomId()) })
                .map { write -> CompletableFuture.supplyAsync { runCatching(write).isSuccess } }
            // Longer than SQLite waits.
            Thread.sleep(6_000)
            hold.countDown()
            long.get(10, TimeUnit.SECONDS)
            assertEquals(listOf(true, true, true), writes.map { it.get(10, TimeUnit.SECONDS) })
        }
    }

    @Test
    fun attachmentsAndSnapshotsAreKeptAndGoWithTheirVault() {
        val f = Fixture()
        open().use { db ->
            val store = SyncStore(db.database)
            store.create(f)
            val blob = randomId()
            db.database.attachmentQueries.insertAttachment(f.vault, blob, 3, 1, 0, "")
            db.database.attachmentQueries.insertChunk(f.vault, blob, "", 0, byteArrayOf(7, 8, 9))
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
            assertNull(db.database.attachmentQueries.attachmentChunk(f.vault, blob, "", 0).executeAsOneOrNull())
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
