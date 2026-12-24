package io.github.zimbrel.qorvel.server.sync

import io.github.zimbrel.qorvel.server.ServerConfig
import io.github.zimbrel.qorvel.server.ServerModule
import io.github.zimbrel.qorvel.server.runCommand
import io.github.zimbrel.qorvel.server.startServer
import io.github.zimbrel.qorvel.spec.store.EntryFraming
import io.github.zimbrel.qorvel.spec.store.Sealed
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.PosixFilePermissions
import java.security.SecureRandom
import java.sql.DriverManager
import java.time.LocalDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.slf4j.LoggerFactory

/** A copy of the database put back in the place of the one that went on after it. */
class RestoreTest {
    private val directory = tempDirectory()
    private val vault = randomId()

    /** One run of the server on what [directory] holds. */
    private fun <T> serve(body: SyncStore.() -> T): T = SyncDatabase.open(directory).use { db -> SyncStore(db.database).run { renewIfCopy(); body() } }

    private fun SyncStore.create() = createVault(vault, randomId(), randomHash(), fakeKeyring(vault, 1), 1, randomHash())

    private fun SyncStore.append(count: Int): String =
        (appendEntries(vault, List(count) { Sealed.entry() }, Long.MAX_VALUE) as AppendResult.Appended).cursor

    private fun SyncStore.read(after: String?): JournalPage? = (readEntries(vault, after, 100) as? ReadResult.Read)?.page

    /** The file as it is with the server stopped, as whoever copies the volume has it. */
    private fun keep(): Path = Files.createTempDirectory("copy").resolve("kept").also { Files.copy(directory.resolve(SyncDatabase.FILE_NAME), it) }

    private fun putBack(copy: Path) {
        Files.newDirectoryStream(directory, "${SyncDatabase.FILE_NAME}*").use { files -> files.forEach(Files::delete) }
        Files.copy(copy, directory.resolve(SyncDatabase.FILE_NAME), StandardCopyOption.REPLACE_EXISTING)
    }

    @Test
    fun aCursorGoesOnFromOneRunOfTheServerToTheNext() {
        val first = serve { create(); append(2) }
        val second = serve { assertTrue(read(first)!!.entries.isEmpty()); append(2) }
        serve {
            assertEquals(2, read(first)!!.entries.size)
            assertTrue(read(second)!!.entries.isEmpty())
            assertEquals(second, read(null)!!.cursor)
        }
    }

    /** The positions come back with other entries: a device that is ahead would otherwise pass over them, and never know. */
    @Test
    fun whatWasReadPastTheCopyIsNotAPositionAnyMoreEvenOnceTheJournalIsThatLongAgain() {
        val before = serve { create(); append(2) }
        val copy = keep()
        val ahead = serve { append(2) }
        putBack(copy)
        serve {
            assertEquals(null, read(ahead))
            append(3)
            assertEquals(null, read(ahead))
            assertEquals("a snapshot of the lost part would have the new entries deleted", SnapshotResult.CursorInvalid, snapshot(ahead))
            assertEquals("what comes before the copy is the same", 3, read(before)!!.entries.size)
            assertEquals(SnapshotResult.Stored, snapshot(before))
        }
    }

    private fun SyncStore.snapshot(covers: String): SnapshotResult {
        val state = Sealed.id()
        putBlob(vault, state, ByteArray(10), Long.MAX_VALUE, isState = true)
        return putSnapshot(vault, state, Sealed.header(state), covers, Long.MAX_VALUE)
    }

    /** What a device sent and had not read again is lost too: it has to look at everything to know. */
    @Test
    fun afterACopyOfTheCommandEveryPositionIsUnknownOnce() {
        val before = serve { create(); append(2) }
        val copy = Files.createTempDirectory("copy").resolve("qorvel-copy.db")
        serve { runCommand(listOf("backup", copy.toString()), directory); append(1) }
        if (Files.getFileStore(copy).supportsFileAttributeView("posix")) assertEquals("rw-------", PosixFilePermissions.toString(Files.getPosixFilePermissions(copy)))
        serve { assertNotNull("the database that was copied goes on as it was", read(before)) }
        putBack(copy)
        val after = serve {
            assertEquals(null, read(before))
            read(null)!!.also { assertEquals(2, it.entries.map { entry -> EntryFraming.parse(entry)!!.id }.toSet().size) }.cursor
        }
        serve { assertNotNull("once, not at each start", read(after)) }
    }

    @Test
    fun theCommandDoesTheSameForACopyThatWasMadeOtherwise() {
        val before = serve { create(); append(2) }
        serve { runCommand(listOf("restored"), directory) }
        serve { assertEquals(null, read(before)); assertEquals(2, read(null)!!.entries.size) }
    }

    private fun files(): Set<String> = Files.newDirectoryStream(directory).use { files -> files.map { it.fileName.toString() }.toSet() }

    /** Leaves the files as a server that was killed does: its last write is in the log alone. */
    private fun leaveALog() {
        val files = listOf("", "-wal").map { directory.resolve(SyncDatabase.FILE_NAME + it) }
        val asKilled = DriverManager.getConnection("jdbc:sqlite:${files[0]}").use { connection ->
            connection.createStatement().use {
                it.execute("PRAGMA journal_mode = WAL")
                it.execute("INSERT OR REPLACE INTO setting (name, value) VALUES ('of the former one', x'01')")
            }
            files.map(Files::readAllBytes)
        }
        files.zip(asKilled).forEach { (file, bytes) -> Files.write(file, bytes) }
    }

    @Test
    fun theCommandPutsACopyInThePlaceOfADatabaseWhoseLogItDoesNotTake() {
        val before = serve { create(); append(2) }
        val copy = Files.createTempDirectory("copy").resolve("qorvel-copy.db")
        runCommand(listOf("backup", copy.toString()), directory)
        serve { append(3) }
        leaveALog()
        runCommand(listOf("restore", copy.toString()), directory)
        val aside = files().single { it.startsWith("before-restore-") }
        assertEquals("nothing of the former one stays beside the copy", setOf(SyncDatabase.FILE_NAME, aside), files() - "qorvel.lock")
        DriverManager.getConnection("jdbc:sqlite:${directory.resolve(aside).resolve(SyncDatabase.FILE_NAME)}").use { former ->
            val kept = former.createStatement().use { it.executeQuery("SELECT COUNT(*) FROM setting WHERE name = 'of the former one'").getInt(1) }
            assertEquals("the former one went aside whole, its last write in it", 1, kept)
        }
        serve {
            assertEquals(null, setting("of the former one"))
            assertEquals(2, read(null)!!.entries.size)
            assertEquals("every position is unknown", null, read(before))
        }
        assertTrue("the copy is still there", Files.exists(copy))
    }

    @Test
    fun aPlainCopyIsPutBackWithItsLogAndOnAnEmptyVolume() {
        serve { create(); append(2) }
        leaveALog()
        val kept = Files.createTempDirectory("copy")
        listOf("", "-wal").forEach { Files.copy(directory.resolve(SyncDatabase.FILE_NAME + it), kept.resolve("kept.db$it")) }
        val empty = tempDirectory()
        assertEquals(null, Backup.restore(empty, kept.resolve("kept.db")).aside)
        SyncDatabase.open(empty).use { db ->
            val store = SyncStore(db.database).apply { renewIfCopy() }
            assertEquals(2, store.run { read(null) }!!.entries.size)
            assertNotNull("what was only in the log", store.setting("of the former one"))
        }
    }

    /** Whatever the moment, the server finds the former database, whole, or the copy, whole. */
    @Test
    fun aRestoreCutOffLeavesAWholeDatabaseInPlaceAndCanBeDoneAgain() {
        serve { create(); append(2) }
        val copy = Files.createTempDirectory("copy").resolve("qorvel-copy.db")
        runCommand(listOf("backup", copy.toString()), directory)
        serve { append(3) }
        val seen = mutableListOf<Int>()
        var stopAt = 0
        while (true) {
            leaveALog()
            var steps = 0
            val done = runCatching { Backup.restore(directory, copy, now = LocalDateTime.now().plusDays(stopAt.toLong()), step = { if (steps++ == stopAt) error("cut off") }) }
            // As the server opens it, but without renewing the journals, which is for one that starts for good.
            SyncDatabase.open(directory).use { db ->
                val store = SyncStore(db.database)
                val entries = store.run { read(null) }!!.entries.size
                assertEquals("the log and the database are of one another", entries == 5, store.setting("of the former one") != null)
                seen += entries
            }
            if (done.isSuccess) break
            if (seen.last() == 2) serve { append(3) }
            stopAt++
        }
        assertEquals(listOf(5, 5, 5, 5, 2, 2), seen)
        assertFalse(Files.exists(directory.resolve("${SyncDatabase.FILE_NAME}.restoring")))
    }

    /** The copy that a migration made before it was cut off is of the database that goes: left there, the next migration would take it for its own. */
    @Test
    fun theCopyOfAMigrationGoesAsideAndNothingOfTheCurrentDirectoryMoves() {
        serve { create(); append(2) }
        val copy = Files.createTempDirectory("copy").resolve("qorvel-copy.db")
        runCommand(listOf("backup", copy.toString()), directory)
        Files.writeString(directory.resolve(SyncDatabase.COPY_IN_USE), "of the former one")
        // A directory of someone else, which has the name of the first one of the path of the storage.
        val current = Files.createTempDirectory("current")
        val other = Files.createDirectories(current.resolve(directory.toAbsolutePath().getName(0).toString())).resolve("mine")
        Files.writeString(other, "mine")
        assertEquals(0, serverProcess(directory, "restore", copy.toString(), from = current).waitFor())
        assertTrue("what is not of the storage stays where it is", Files.exists(other))
        val aside = files().single { it.startsWith("before-restore-") }
        assertFalse(SyncDatabase.COPY_IN_USE in files())
        assertEquals("of the former one", Files.readString(directory.resolve(aside).resolve(SyncDatabase.COPY_IN_USE)))
        serve { assertEquals(2, read(null)!!.entries.size) }
    }

    private fun server() = startServer(ServerConfig(setOf(ServerModule.Sync), port = 0, dataDirectory = directory, creationCode = "the code of the tests"), host = "127.0.0.1")

    @Test
    fun aRestoreBesideARunningServerIsRefused() {
        serve { create(); append(2) }
        val copy = Files.createTempDirectory("copy").resolve("qorvel-copy.db")
        runCommand(listOf("backup", copy.toString()), directory)
        serve { append(3) }
        val running = server()
        try {
            val refused = runCatching { runCommand(listOf("restore", copy.toString()), directory) }.exceptionOrNull()
            assertNotNull("the server is still there", refused)
            assertTrue(refused!!.message, "stop it first" in refused.message!!)
            assertFalse(files().any { it.startsWith("before-restore-") })
            runCommand(listOf("backup", copy.resolveSibling("meanwhile.db").toString()), directory)
        } finally {
            running.stop()
        }
        serve { assertEquals(5, read(null)!!.entries.size) }
        runCommand(listOf("restore", copy.toString()), directory)
        serve { assertEquals(2, read(null)!!.entries.size) }
    }

    /** It opens the database as a server does, and would delete the copy that one is writing before a migration. */
    @Test
    fun restoredBesideARunningServerIsRefused() {
        serve { create(); append(2) }
        val running = server()
        try {
            val refused = runCatching { runCommand(listOf("restored"), directory) }.exceptionOrNull()
            assertNotNull("the server is still there", refused)
            assertTrue(refused!!.message, "stop it first" in refused.message!!)
        } finally {
            running.stop()
        }
        runCommand(listOf("restored"), directory)
        serve { assertEquals(2, read(null)!!.entries.size) }
    }

    @Test
    fun aSecondServerOnTheSameStorageIsRefusedUntilTheFirstStops() {
        val first = server()
        try {
            val second = runCatching { server() }
            second.getOrNull()?.stop()
            assertTrue("two servers would each have their own idea of the storage", second.isFailure)
        } finally {
            first.stop()
        }
        server().stop()
    }

    @Test
    fun aCopyTakesThePlaceOfADamagedDatabase() {
        serve { create(); append(2) }
        val copy = Files.createTempDirectory("copy").resolve("qorvel-copy.db")
        runCommand(listOf("backup", copy.toString()), directory)
        val damaged = "damaged".repeat(1000)
        Files.writeString(directory.resolve(SyncDatabase.FILE_NAME), damaged)
        val aside = Backup.restore(directory, copy).aside!!
        assertEquals(damaged, Files.readString(aside.resolve(SyncDatabase.FILE_NAME)))
        serve { assertEquals(2, read(null)!!.entries.size) }
    }

    @Test
    fun theDrawnCodeStaysOnlyWhenItIsThatOfTheCopy() {
        val code = directory.resolve(CreationCode.FILE_NAME)
        fun draw(store: SyncStore) = CreationCode.resolve(null, null, store, LoggerFactory.getLogger("test"), SecureRandom(), code)
        serve { create(); draw(this) }
        val copy = Files.createTempDirectory("copy").resolve("qorvel-copy.db")
        runCommand(listOf("backup", copy.toString()), directory)
        assertFalse(Backup.restore(directory, copy).isCodeAside)
        assertTrue(Files.exists(code))
        Files.writeString(code, "the code of another storage")
        val done = Backup.restore(directory, copy, now = LocalDateTime.now().plusDays(1))
        assertTrue(done.isCodeAside)
        assertFalse(Files.exists(code))
        assertEquals("the code of another storage", Files.readString(done.aside!!.resolve(CreationCode.FILE_NAME)))
    }

    @Test
    fun aRestoreThatCannotBeDoneLeavesEverythingInPlace() {
        serve { create(); append(2) }
        val copy = keep()
        val before = files()
        val later = Files.copy(copy, copy.resolveSibling("later"))
        DriverManager.getConnection("jdbc:sqlite:$later").use { it.createStatement().use { s -> s.execute("PRAGMA user_version = 99") } }
        val notOne = Files.writeString(copy.resolveSibling("text"), "not a database at all, whatever its name says".repeat(20))
        listOf(copy.resolveSibling("none"), directory.resolve(SyncDatabase.FILE_NAME), later, notOne).forEach {
            assertTrue("$it", runCatching { Backup.restore(directory, it) }.isFailure)
        }
        val said = runCatching { Backup.restore(directory, copy, freeBytes = { 10 }) }.exceptionOrNull()!!.message!!
        assertTrue(said, said.startsWith("No room in "))
        assertTrue(runCatching { Backup.write(directory, copy.resolveSibling("new"), freeBytes = { 10 }) }.isFailure)
        assertFalse(Files.exists(copy.resolveSibling("new")))
        assertEquals(before, files())
        serve { assertEquals(2, read(null)!!.entries.size) }
    }

    @Test
    fun aCopyNeverTakesThePlaceOfAFileAndAnUnknownCommandDoesNothing() {
        serve { create() }
        val there = Files.createTempFile("there", ".db").also { Files.writeString(it, "mine") }
        assertTrue(runCatching { runCommand(listOf("backup", there.toString()), directory) }.isFailure)
        assertEquals("mine", Files.readString(there))
        assertTrue(runCatching { runCommand(listOf("restore"), directory) }.exceptionOrNull() is IllegalArgumentException)
    }
}
