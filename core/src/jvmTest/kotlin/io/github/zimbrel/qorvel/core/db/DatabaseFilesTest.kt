package io.github.zimbrel.qorvel.core.db

import java.io.File
import kotlin.io.path.createTempDirectory
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** A damaged database is moved whole or not at all, wherever the move stops. */
class DatabaseFilesTest {

    private val folder = createTempDirectory("database-files").toFile()
    private val database = File(folder, "test.db")
    private val live = mapOf("test.db" to "main", "test.db-wal" to "wal", "test.db-shm" to "shm")

    private class Killed : Error()

    /** The renames left before the process is killed, or before they fail. */
    private var renames = Int.MAX_VALUE

    @AfterTest
    fun tearDown() {
        folder.deleteRecursively()
    }

    private fun files(whenSpent: () -> Boolean = { false }) =
        DatabaseFiles(database) { from, to -> if (renames-- > 0) from.renameTo(to) else whenSpent() }

    private fun write(content: Map<String, String>) = content.forEach { (name, text) -> File(folder, name).writeText(text) }

    /** The files of [directory], folders left out. */
    private fun read(directory: File = folder): Map<String, String> =
        directory.listFiles().orEmpty().filter { it.isFile }.associate { it.name to it.readText() }

    private val aside get() = read(File(folder, "test.db.aside"))

    @Test
    fun theDatabaseAndItsJournalsAreKeptTogetherUnderAnotherFolder() {
        write(live + ("other.db" to "other"))

        files().setAside()

        assertEquals(live, aside)
        assertEquals(mapOf("other.db" to "other"), read())
    }

    @Test
    fun aRollbackJournalGoesWithItsDatabase() {
        val content = mapOf("test.db" to "main", "test.db-journal" to "journal")
        write(content)

        files().setAside()

        assertEquals(content, aside)
    }

    @Test
    fun theLastCopyTakesThePlaceOfThePreviousOne() {
        write(live)
        files().setAside()
        write(mapOf("test.db" to "second"))

        files().setAside()

        assertEquals(mapOf("test.db" to "second"), aside)
        assertEquals(listOf("test.db.aside"), folder.list()!!.toList())
    }

    @Test
    fun thePreviousCopyStaysWhenThereIsNothingToSetAside() {
        write(live)
        files().setAside()

        files().setAside()

        assertEquals(live, aside)
    }

    @Test
    fun aMoveThatFailsPutsEveryFileBackAndKeepsThePreviousCopy() {
        write(mapOf("test.db" to "first"))
        files().setAside()
        write(live)

        for (allowed in 0 until live.size) {
            renames = allowed
            var failed = false
            // One rename fails, the ones that put the files back do not.
            val files = DatabaseFiles(database) { from, to ->
                if (renames-- == 0 && !failed) false.also { failed = true } else from.renameTo(to)
            }
            assertFailsWith<SetAsideException>("after $allowed renames") { files.setAside() }
            assertEquals(live, read(), "after $allowed renames")
            assertEquals(mapOf("test.db" to "first"), aside)
        }
    }

    /** The previous copy may be held by another app. The new one is whole by then: nothing is lost, and nothing is said to be done. */
    @Test
    fun aCopyThatCannotTakeItsPlaceIsToldAndEndedByTheNextOpening() {
        write(live)
        files().noteDamage()
        renames = live.size

        assertFailsWith<SetAsideException> { files().setAside() }

        assertTrue(files().isDamageNoted)
        assertEquals(live, read(File(folder, "test.db.aside.part")))
        renames = 0
        files().recover()
        assertFailsWith<SetAsideException>("nothing is written over it") {
            write(mapOf("test.db" to "a new one"))
            files().setAside()
        }
        assertEquals(live, read(File(folder, "test.db.aside.part")))
        assertEquals("a new one", database.readText())

        renames = Int.MAX_VALUE
        files().recover()
        assertEquals(live, aside)
        assertEquals("a new one", database.readText())
    }

    /** Opened without its log, the database would lose its last writes, or take them for good. */
    @Test
    fun aMoveCutShortIsUndoneOrEndedBeforeTheNextOpening() {
        for (allowed in 0..live.size) {
            folder.listFiles()!!.forEach { it.deleteRecursively() }
            write(live)
            renames = allowed
            assertFailsWith<Killed> { files { throw Killed() }.setAside() }

            renames = Int.MAX_VALUE
            files().recover()

            val (kept, gone) = if (allowed == live.size) aside to read() else read() to aside
            assertEquals(live, kept, "killed after $allowed renames")
            assertTrue(gone.isEmpty(), "killed after $allowed renames")
            assertFalse(File(folder, "test.db.aside.part").exists())
        }
    }

    @Test
    fun nothingOpensWhileAPartOfTheDatabaseIsElsewhere() {
        write(live)
        renames = 1
        assertFailsWith<Killed> { files { throw Killed() }.setAside() }

        renames = 0
        assertFailsWith<SetAsideException> { files().recover() }
    }

    @Test
    fun theDamageIsRememberedUntilTheDatabaseIsCheckedOrSetAside() {
        write(live)
        assertFalse(files().isDamageNoted)

        files().noteDamage()
        assertTrue(files().isDamageNoted)
        files().clearDamage()
        assertFalse(files().isDamageNoted)

        files().noteDamage()
        files().setAside()
        assertFalse(files().isDamageNoted)
    }

    @Test
    fun theCopyTellsItsSizeAndSinceWhenItIsThere() {
        assertNull(files().copy())
        write(live)
        assertNull(files().copy(), "the database in use is no copy")
        val before = System.currentTimeMillis()

        files().setAside()
        write(mapOf("test.db" to "the new database"))

        val copy = assertNotNull(files().copy())
        assertEquals("mainwalshm".length.toLong(), copy.bytes)
        // Some file systems keep whole seconds.
        assertTrue(copy.since.toEpochMilliseconds() in before - 2_000..System.currentTimeMillis(), "${copy.since}")
    }

    @Test
    fun onlyTheCopyIsDeleted() {
        write(live)
        files().setAside()
        write(mapOf("test.db" to "the new database"))
        // Being made: the next opening ends it.
        val unfinished = File(folder, "test.db.aside.part").apply { mkdirs() }

        assertTrue(files().deleteCopy())

        assertNull(files().copy())
        assertEquals(mapOf("test.db" to "the new database"), read())
        assertTrue(unfinished.exists())
        assertTrue(files().deleteCopy(), "nothing is left of it")
    }

    @Test
    fun aCopyBeingMadeIsNotOne() {
        write(live)
        renames = live.size - 1
        assertFailsWith<Killed> { files { throw Killed() }.setAside() }

        assertNull(files().copy())
    }
}
