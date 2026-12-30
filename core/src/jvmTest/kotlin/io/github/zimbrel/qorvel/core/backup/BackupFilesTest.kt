package io.github.zimbrel.qorvel.core.backup

import io.github.zimbrel.qorvel.core.crypto.Identifier
import io.github.zimbrel.qorvel.core.db.SettableClock
import io.github.zimbrel.qorvel.core.db.inMemoryDriver
import io.github.zimbrel.qorvel.core.model.SourceAddress
import io.github.zimbrel.qorvel.core.sources.SourceSecrets
import io.github.zimbrel.qorvel.core.sync.JournalBench
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.io.Buffer
import kotlinx.io.RawSource
import kotlinx.io.Source
import kotlinx.io.buffered
import kotlinx.io.readByteArray
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.util.TimeZone
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days
import kotlin.uuid.Uuid

/** The backups that the user asks for, in a folder of the computer. Fictive values only. */
class BackupFilesTest {
    private val drivers = List(2) { inMemoryDriver() }
    private val clock = SettableClock()
    private val testScope = TestScope()
    private val io = StandardTestDispatcher(testScope.testScheduler)
    private val directory: File = Files.createTempDirectory("backup").toFile()
    private val zone = TimeZone.getDefault()
    private var isBroken = false
    private var isClosingBroken = false
    private var isLosing = false
    private var hasFolder = true
    private lateinit var tv: JournalBench
    private lateinit var words: String
    private lateinit var files: BackupFiles

    private inner class Breaking(private val real: BackupFolder) : BackupFolder by real {
        override fun rename(from: String, to: String) = if (isBroken) throw IOException("fictive") else real.rename(from, to)

        /** As a full or worn storage that says nothing. */
        override fun write(name: String, content: Source) = if (isLosing) real.write(name, Buffer().apply { write(content.readByteArray().dropLast(1).toByteArray()) }) else real.write(name, content)

        override fun read(name: String): Source = when {
            isBroken -> throw IOException("fictive")
            isClosingBroken -> object : RawSource {
                private val source = real.read(name)

                override fun readAtMostTo(sink: Buffer, byteCount: Long) = source.readAtMostTo(sink, byteCount)

                override fun close() {
                    source.close()
                    throw IOException("fictive")
                }
            }.buffered()
            else -> real.read(name)
        }
    }

    @BeforeTest
    fun setZone() = TimeZone.setDefault(TimeZone.getTimeZone("Europe/Brussels"))

    @AfterTest
    fun clean() {
        TimeZone.setDefault(zone)
        drivers.forEach { it.close() }
        directory.deleteRecursively()
    }

    private fun JournalBench.files() = backupFiles { Breaking(FileBackupFolder(directory)).takeIf { hasFolder } }

    private fun test(body: suspend () -> Unit) = testScope.runTest {
        tv = JournalBench.launch(drivers[0], clock, io)
        tv.profiles.ensureDefault()
        words = tv.makeVault()
        files = tv.files()
        body()
    }

    private val today get() = "qorvel-3f0c7a52-export-${clock.instant.toString().take(10)}.qorvel"

    @Test
    fun anExportIsAFileOfTheDayThatIsReadBack() = test {
        assertEquals(ExportedFile.Written(today, emptyList()), files.export(tv.backup))
        assertEquals(listOf(today), files.list()!!.map { it.name })
        assertEquals(ImportOutcome.DONE, files.import(tv.backup, today, words))
        val other = JournalBench.launch(drivers[1], clock, io, OTHER)
        assertIs<RestoreReading.Found>(other.files().read(other.restore, today, words)).vault.close()
    }

    /** The vault that it gave holds keys: it is never lost on the way. */
    @Test
    fun aFileThatWasReadIsGivenEvenIfItDoesNotClose() = test {
        files.export(tv.backup)
        isClosingBroken = true
        val other = JournalBench.launch(drivers[1], clock, io, OTHER)
        assertIs<RestoreReading.Found>(other.files().read(other.restore, today, words)).vault.close()
    }

    @Test
    fun whatIsNotWholeIsNamed() = test {
        tv.registry.add("Just added", SourceAddress("example.invalid"), SourceSecrets.Xtream("fictive-user", "fictive-pass"))
        assertEquals(ExportedFile.Written(today, listOf("Just added")), files.export(tv.backup))
    }

    @Test
    fun aFailedOneLeavesTheOneBefore() = test {
        files.export(tv.backup)
        val former = File(directory, today).readBytes()
        isBroken = true
        assertEquals(ExportedFile.FolderRefused, files.export(tv.backup))
        assertEquals(listOf(today), directory.list()!!.toList())
        assertContentEquals(former, File(directory, today).readBytes())
        assertNull(files.import(tv.backup, today, words))
        hasFolder = false
        assertEquals(ExportedFile.FolderRefused, files.export(tv.backup))
        assertNull(files.list())
    }

    /** The automatic ones are among them, and forget none of those that were asked for. */
    @Test
    fun theLatestComesFirstAndNothingElseIsShown() = test {
        files.export(tv.backup)
        File(directory, today).setLastModified(1_000)
        val old = today
        clock.instant += 1.days
        files.export(tv.backup)
        File(directory, "holidays.txt").writeText("of the user")
        File(directory, "qorvel-00000000.qorvel.new").writeText("being written")
        assertEquals(listOf(today, old), files.list()!!.map { it.name })
        assertNull(files.import(tv.backup, "gone.qorvel", words))
    }

    @Test
    fun whatTheFormerWordsOpenIsToldAndDeleted() = test {
        files.export(tv.backup)
        val former = today
        assertNull(files.ofFormerWords(tv.backup), "the words are the first ones")
        val other = JournalBench.launch(drivers[1], clock, io, OTHER)
        other.profiles.ensureDefault()
        other.makeVault()
        other.files().export(other.backup)
        val ofAnother = "qorvel-00000000-export-${today.takeLast(17)}"
        File(directory, "holidays.qorvel").writeText("of the user")
        clock.instant += 1.days

        val changed = tv.changeCode(words)
        val found = files.ofFormerWords(tv.backup)!!
        assertEquals(listOf(former) to false, found.files.map { it.name } to found.isReplaced)
        isBroken = true
        assertFalse(files.delete(tv.backup, found), "no other one can be written")
        isBroken = false
        assertEquals(ImportOutcome.DONE, files.import(tv.backup, former, words))

        files.export(tv.backup)
        val replaced = files.ofFormerWords(tv.backup)!!
        assertEquals(listOf(former) to true, replaced.files.map { it.name } to replaced.isReplaced)
        assertTrue(files.delete(tv.backup, replaced))
        assertEquals(setOf(today, ofAnother, "holidays.qorvel"), directory.list()!!.toSet())
        assertNull(files.ofFormerWords(tv.backup))
        assertEquals(ImportOutcome.DONE, files.import(tv.backup, today, changed))
    }

    /** Its head is good, and it opens no more: it is all that would be left. */
    @Test
    fun aDamagedOneOfTheWordsInForceAllowsNoDeletionByItself() = test {
        files.export(tv.backup)
        val former = today
        clock.instant += 1.days
        val changed = tv.changeCode(words)
        files.export(tv.backup)
        val damaged = File(directory, today)
        damaged.writeBytes(damaged.readBytes().let { it.copyOf(it.size - 1) })
        val found = files.ofFormerWords(tv.backup)!!
        assertTrue(found.isReplaced)
        isLosing = true
        assertFalse(files.delete(tv.backup, found))
        assertEquals(setOf(former, today), directory.list()!!.toSet())
        assertEquals(ImportOutcome.DONE, files.import(tv.backup, former, words))
        isLosing = false
        clock.instant += 1.days
        assertTrue(files.delete(tv.backup, found))
        assertFalse(File(directory, former).exists())
        assertEquals(ImportOutcome.DONE, files.import(tv.backup, today, changed))
    }

    /** A source that this device cannot write whole may be so in a former one alone. */
    @Test
    fun aBackupThatLeavesASourceOutTakesThePlaceOfNoOther() = test {
        files.export(tv.backup)
        val former = today
        clock.instant += 1.days
        tv.changeCode(words)
        tv.registry.add("Just added", SourceAddress("example.invalid"), SourceSecrets.Xtream("fictive-user", "fictive-pass"))
        assertFalse(files.delete(tv.backup, files.ofFormerWords(tv.backup)!!))
        assertEquals(setOf(former, today), directory.list()!!.toSet())
    }

    @Test
    fun aFolderThatLosesWhatItTakesIsRefused() = test {
        files.export(tv.backup)
        val former = File(directory, today).readBytes()
        isLosing = true
        assertEquals(ExportedFile.FolderRefused, files.export(tv.backup))
        assertEquals(listOf(today), directory.list()!!.toList())
        assertContentEquals(former, File(directory, today).readBytes())
    }

    /** The automatic backup is written again under its own name. */
    @Test
    fun aFileWrittenAgainMeanwhileIsNotDeleted() = test {
        files.export(tv.backup)
        tv.changeCode(words)
        val name = today
        File(directory, name).copyTo(File(directory, "copy.qorvel"))
        val found = files.ofFormerWords(tv.backup)!!
        assertEquals(2, found.files.size)
        files.export(tv.backup)
        assertTrue(files.delete(tv.backup, found))
        assertEquals(listOf(name), directory.list()!!.toList())
        hasFolder = false
        assertNull(files.ofFormerWords(tv.backup))
        assertFalse(files.delete(tv.backup, found))
    }

    /** One device out of the vault has a new key too, and the same words. */
    @Test
    fun aNewKeyAloneLeavesTheBackupsAsTheyAre() = test {
        val other = JournalBench.launch(drivers[1], clock, io, OTHER)
        tv.admit(other)
        files.export(tv.backup)
        val sealed = tv.household.open()!!.use { tv.household.without(setOf(Identifier(Uuid.parse(OTHER).toByteArray())), it.keyring)!! }
        assertTrue(tv.household.follow(sealed))
        assertEquals("2", tv.texts("SELECT max(epoch) || '' FROM keyring").single())
        assertNull(files.ofFormerWords(tv.backup))
    }

    @Test
    fun withoutAVaultThereIsNothingToWrite() = test {
        val other = JournalBench.launch(drivers[1], clock, io, OTHER)
        assertEquals(ExportedFile.NoVault, other.files().export(other.backup))
        assertEquals(emptyList(), files.list())
    }

    private companion object {
        const val OTHER = "00000000-0000-4000-8000-0000000000b2"
    }
}
