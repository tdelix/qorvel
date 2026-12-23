package io.github.zimbrel.qorvel.core.backup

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
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.util.TimeZone
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.time.Duration.Companion.days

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
    private var hasFolder = true
    private lateinit var tv: JournalBench
    private lateinit var words: String
    private lateinit var files: BackupFiles

    private inner class Breaking(private val real: BackupFolder) : BackupFolder by real {
        override fun rename(from: String, to: String) = if (isBroken) throw IOException("fictive") else real.rename(from, to)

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
    fun withoutAVaultThereIsNothingToWrite() = test {
        val other = JournalBench.launch(drivers[1], clock, io, OTHER)
        assertEquals(ExportedFile.NoVault, other.files().export(other.backup))
        assertEquals(emptyList(), files.list())
    }

    private companion object {
        const val OTHER = "00000000-0000-4000-8000-0000000000b2"
    }
}
