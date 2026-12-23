package io.github.zimbrel.qorvel.server.sync

import io.github.zimbrel.qorvel.server.runCommand
import io.github.zimbrel.qorvel.spec.store.EntryFraming
import io.github.zimbrel.qorvel.spec.store.Sealed
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.PosixFilePermissions
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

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

    @Test
    fun aCopyNeverTakesThePlaceOfAFileAndAnUnknownCommandDoesNothing() {
        serve { create() }
        val there = Files.createTempFile("there", ".db").also { Files.writeString(it, "mine") }
        assertTrue(runCatching { runCommand(listOf("backup", there.toString()), directory) }.isFailure)
        assertEquals("mine", Files.readString(there))
        assertTrue(runCatching { runCommand(listOf("restore"), directory) }.exceptionOrNull() is IllegalArgumentException)
    }
}
