package io.github.zimbrel.qorvel.core.backup

import io.github.zimbrel.qorvel.core.backup.AutomaticBackupState.Failure
import io.github.zimbrel.qorvel.core.crypto.DevicePairStore
import io.github.zimbrel.qorvel.core.db.SettableClock
import io.github.zimbrel.qorvel.core.db.inMemoryDriver
import io.github.zimbrel.qorvel.core.model.SourceAddress
import io.github.zimbrel.qorvel.core.sources.SourceSecrets
import io.github.zimbrel.qorvel.core.sync.JournalBench
import io.github.zimbrel.qorvel.core.vault.NewCodeReading
import io.github.zimbrel.qorvel.core.vault.WordsCheck
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.io.Buffer
import kotlinx.io.Source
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
import kotlin.time.Duration
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/** The file that follows the vault, in a folder of the computer. The time is that of the test. Fictive values only. */
@OptIn(ExperimentalCoroutinesApi::class)
class AutomaticBackupTest {
    private val driver = inMemoryDriver()
    private val clock = SettableClock()
    private val testScope = TestScope()
    private val io = StandardTestDispatcher(testScope.testScheduler)
    private val directory: File = Files.createTempDirectory("backup").toFile()
    private val folder = WatchedFolder(FileBackupFolder(File(directory, "made on demand")))
    private val zone = TimeZone.getDefault()
    private lateinit var tv: JournalBench
    private var running: Job? = null
    private var automatic: AutomaticBackup? = null
    private val isPlaying = MutableStateFlow(false)

    /** Counts the files written, and fails where it is told to. */
    private inner class WatchedFolder(private val real: BackupFolder) : BackupFolder {
        var written = 0
        var failing: (String) -> Boolean = { false }

        override fun files() = real.files()

        override fun write(name: String, content: Source) {
            written++
            if (failing("write")) {
                real.write(name, Buffer().apply { write(ByteArray(10)) })
                throw IOException("fictive")
            }
            real.write(name, content)
            // The computer gives a file its own time.
            file(name).setLastModified(clock.instant.toEpochMilliseconds())
        }

        override fun rename(from: String, to: String) = if (failing("rename $to")) throw IOException("fictive") else real.rename(from, to)

        override fun delete(name: String) = real.delete(name)

        override fun read(name: String) = real.read(name)
    }

    @BeforeTest
    fun setZone() = TimeZone.setDefault(TimeZone.getTimeZone("Europe/Brussels"))

    @AfterTest
    fun clean() {
        TimeZone.setDefault(zone)
        driver.close()
        directory.deleteRecursively()
    }

    private fun test(body: suspend () -> Unit) = testScope.runTest {
        tv = JournalBench.launch(driver, clock, io)
        tv.profiles.ensureDefault()
        try {
            body()
        } finally {
            running?.cancelAndJoin()
        }
    }

    private fun file(name: String) = File(File(directory, "made on demand"), name)

    private fun names() = File(directory, "made on demand").list().orEmpty().toSet()

    private fun start(failure: Failure? = null, target: () -> BackupFolder? = { folder }) {
        automatic = tv.automaticBackup(isPlaying = isPlaying, failure = failure, folder = target)
        again()
    }

    private fun again() {
        running = testScope.launch { automatic!!.run() }
        testScope.runCurrent()
    }

    private suspend fun stop() = running!!.cancelAndJoin()

    private fun pass(time: Duration) {
        clock.instant += time
        testScope.advanceTimeBy(time)
        testScope.runCurrent()
    }

    private fun rename(name: String) = tv.profiles.rename(tv.profiles.current().id, name)

    private suspend fun opens(file: File, words: String) = tv.backup.import(Buffer().apply { write(file.readBytes()) }, words)

    @Test
    fun aChangeIsWrittenOnceThirtySecondsPassed() = test {
        val words = tv.makeVault()
        start()
        pass(29.seconds)
        assertEquals(emptySet(), names())
        pass(1.seconds)
        assertEquals(setOf(CURRENT), names())
        assertEquals(AutomaticBackupState(clock.instant), automatic!!.state.value)
        assertEquals(ImportOutcome.DONE, opens(file(CURRENT), words))
    }

    @Test
    fun theLastOneIsKnownBeforeAnythingIsWritten() = test {
        tv.makeVault()
        start()
        pass(30.seconds)
        val writtenAt = clock.instant
        stop()
        clock.instant += 1.days
        start()
        assertEquals(AutomaticBackupState(writtenAt), automatic!!.state.value)
        assertEquals(1, folder.written)
    }

    /** The one that is being written goes where it began, and what the other folder has of before is not taken for it. */
    @Test
    fun aFolderChosenDuringAWriteGetsItsOwn() = test {
        val words = tv.makeVault()
        val other = File(directory, "chosen").apply { mkdirs() }
        val former = File(other, CURRENT).apply { writeText("of long ago") }
        former.setLastModified(1_000)
        var isOther = false
        folder.failing = { false.also { isOther = true } }
        start { if (isOther) FileBackupFolder(other) else folder }
        pass(30.seconds)
        assertTrue(isOther)
        assertEquals(setOf(CURRENT), names())
        stop()
        start { FileBackupFolder(other) }
        pass(30.seconds)
        assertEquals(ImportOutcome.DONE, opens(former, words))
    }

    @Test
    fun manyChangesAreOneFileAndTheNextOneWaits() = test {
        tv.makeVault()
        start()
        pass(1.minutes)
        assertEquals(1, folder.written)
        repeat(100) {
            rename("Name $it")
            pass(1.seconds)
        }
        // 100 s of changes: one file each 30 s at most, and the last change in the last.
        assertEquals(4, folder.written)
        pass(1.minutes)
        assertEquals(5, folder.written)
        val whole = file(CURRENT).readBytes()
        pass(30.minutes)
        assertEquals(5, folder.written, "nothing changed")
        assertContentEquals(whole, file(CURRENT).readBytes())
    }

    /** What is written by the backup itself is no change either. */
    @Test
    fun theNextLaunchWritesOnlyWhatWasMissed() = test {
        tv.makeVault()
        start()
        pass(5.minutes)
        stop()
        assertEquals(1, folder.written)

        tv = JournalBench.launch(driver, clock, io)
        start()
        pass(5.minutes)
        stop()
        assertEquals(1, folder.written)

        rename("Changed as the app closed")
        pass(5.minutes)
        assertEquals(1, folder.written, "nothing runs once it is closed")
        tv = JournalBench.launch(driver, clock, io)
        start()
        pass(30.seconds)
        assertEquals(2, folder.written)
    }

    @Test
    fun aFailedWriteLeavesTheFormerFileAndIsTriedAgain() = test {
        val words = tv.makeVault()
        start()
        pass(30.seconds)
        val former = file(CURRENT).readBytes()
        val at = clock.instant
        folder.failing = { true }
        rename("Changed")
        pass(30.seconds)
        assertEquals(2, folder.written)
        assertContentEquals(former, file(CURRENT).readBytes())
        assertEquals(setOf(CURRENT), names(), "no piece of a file is left")
        assertEquals(AutomaticBackupState(at, Failure.FOLDER), automatic!!.state.value)
        pass(4.minutes)
        assertEquals(2, folder.written, "not again and again")

        folder.failing = { false }
        pass(1.minutes)
        assertEquals(3, folder.written)
        assertFalse(former.contentEquals(file(CURRENT).readBytes()))
        assertNull(automatic!!.state.value.failure)
        assertEquals(ImportOutcome.DONE, opens(file(CURRENT), words))
    }

    /** The one step where the file of before has another name, and the new one none yet. */
    @Test
    fun theFormerFileStaysWhereverTheNamesStop() = test {
        val words = tv.makeVault()
        start()
        pass(30.seconds)
        val former = file(CURRENT).readBytes()
        val day = dailyName(clock.instant.toString().take(10))
        pass(1.days)
        folder.failing = { it == "rename $CURRENT" }
        rename("Changed")
        pass(30.seconds)
        assertEquals(setOf(day), names())
        assertContentEquals(former, file(day).readBytes())
        folder.failing = { false }
        pass(5.minutes)
        assertEquals(setOf(day, CURRENT), names())
        assertContentEquals(former, file(day).readBytes())
        assertEquals(ImportOutcome.DONE, opens(file(CURRENT), words))
    }

    @Test
    fun theLastFileOfEachOfSevenDaysIsKept() = test {
        tv.makeVault()
        start()
        pass(30.seconds)
        val stranger = file("holidays-2020-01-01.qorvel").apply { writeText("of the user") }
        val others = file("qorvel-00000000-2020-01-01.qorvel").apply { writeText("of another device") }
        val days = (0..9).map { day ->
            rename("First of $day")
            pass(1.minutes)
            rename("Last of $day")
            pass(1.minutes)
            val last = file(CURRENT).readBytes()
            val name = dailyName(clock.instant.toString().take(10))
            pass(1.days)
            name to last
        }
        rename("Today")
        pass(1.minutes)
        val kept = names().filter { it.startsWith("$NAME-") }.toSet()
        assertEquals(days.takeLast(7).map { it.first }.toSet(), kept)
        days.takeLast(7).forEach { (name, last) -> assertContentEquals(last, file(name).readBytes(), name) }
        assertTrue(stranger.exists() && others.exists())
    }

    @Test
    fun withoutAVaultNothingIsWrittenThenItIs() = test {
        start()
        rename("Changed")
        pass(5.minutes)
        assertEquals(emptySet(), names())
        assertEquals(AutomaticBackupState(), automatic!!.state.value)
        tv.makeVault()
        pass(30.seconds)
        assertEquals(setOf(CURRENT), names())
    }

    /** The last file stays, and nothing is newer: whoever looks is to know that no more come. */
    @Test
    fun aVaultThatDoesNotOpenAnyMoreIsSaid() = test {
        tv.makeVault()
        start()
        pass(30.seconds)
        val at = clock.instant
        stop()
        tv.rows.deleteSecret(DevicePairStore.OWNER)
        tv = JournalBench.launch(driver, clock, io)
        start()
        rename("Changed")
        pass(5.minutes)
        assertEquals(AutomaticBackupState(at, Failure.UNREADABLE), automatic!!.state.value)
        assertEquals(setOf(CURRENT), names())
    }

    @Test
    fun anotherCodeGivesAnotherFile() = test {
        val former = tv.makeVault()
        start()
        pass(30.seconds)
        val changed = assertIs<NewCodeReading.Ready>(tv.household.prepareNewCode(former, storage = null)).code.withdrawing(emptySet()).use { code ->
            code.words.joinToString(" ").also { assertEquals(WordsCheck.MADE, code.confirm(code.asked.map { code.words[it - 1] })) }
        }
        pass(30.seconds)
        assertEquals(ImportOutcome.NOT_OPENED, opens(file(CURRENT), former))
        assertEquals(ImportOutcome.DONE, opens(file(CURRENT), changed))
    }

    @Test
    fun aNewSourceIsWrittenOnceItsListIsRead() = test {
        tv.makeVault()
        val source = tv.registry.add("Panel", SourceAddress("example.invalid"), SourceSecrets.Xtream("fictive-user", "fictive-pass"))
        start()
        pass(1.minutes)
        assertEquals(1, folder.written)
        tv.rows.noteOutcome(source, failure = null, shrunkTo = null)
        tv.sql("UPDATE source SET last_refreshed_at = 1")
        pass(1.minutes)
        assertEquals(2, folder.written)
    }

    /** A source whose list was read, and what tells where a movie of it was left. */
    private suspend fun aMovie(): suspend (Duration) -> Unit {
        val source = tv.registry.add("Panel", SourceAddress("example.invalid"), SourceSecrets.Xtream("fictive-user", "fictive-pass"))
        tv.rows.noteOutcome(source, failure = null, shrunkTo = null)
        tv.sql("UPDATE source SET last_refreshed_at = 1")
        return { at -> tv.movies.write(tv.profiles.current().id, source, "m/1", at.inWholeMilliseconds, 3.hours.inWholeMilliseconds) }
    }

    /** The position is noted every 30 s: each of them would have the whole state read and written again. */
    @Test
    fun nothingIsWrittenAsAMoviePlaysThenItsLastPositionIsOnce() = test {
        tv.makeVault()
        val goTo = aMovie()
        start()
        pass(1.minutes)
        assertEquals(1, folder.written)
        isPlaying.value = true
        repeat(240) {
            goTo(30.seconds * (it + 1))
            pass(30.seconds)
        }
        assertEquals(1, folder.written)
        isPlaying.value = false
        pass(2.minutes)
        assertEquals(2, folder.written)
    }

    @Test
    fun whatWasWatchedIsWrittenOnceAnHourAndWhatTheUserDoesAtOnce() = test {
        tv.makeVault()
        val goTo = aMovie()
        start()
        pass(1.minutes)
        repeat(50) {
            goTo(1.minutes * (it + 1))
            pass(1.minutes)
        }
        assertEquals(1, folder.written)
        rename("Changed")
        pass(1.minutes)
        assertEquals(2, folder.written)
        goTo(1.hours)
        pass(55.minutes)
        assertEquals(2, folder.written)
        // Nothing changes any more: it is written all the same.
        pass(10.minutes)
        assertEquals(3, folder.written)
        pass(3.hours)
        assertEquals(3, folder.written)
    }

    /** A channel may play for as long as the app is open, beside the settings. */
    @Test
    fun whatTheUserDoesWaitsForTheEndOfAPlaybackAndNotForever() = test {
        tv.makeVault()
        val goTo = aMovie()
        start()
        pass(1.minutes)
        isPlaying.value = true
        rename("Changed")
        pass(5.minutes)
        assertEquals(1, folder.written)
        isPlaying.value = false
        // From one channel to the next.
        pass(2.seconds)
        isPlaying.value = true
        pass(5.minutes)
        assertEquals(1, folder.written)
        isPlaying.value = false
        pass(1.minutes)
        assertEquals(2, folder.written)

        isPlaying.value = true
        rename("Changed again")
        goTo(1.minutes)
        pass(14.minutes)
        assertEquals(2, folder.written)
        pass(2.minutes)
        assertEquals(3, folder.written)
    }

    @Test
    fun aFileThatIsGoneIsWrittenAgain() = test {
        tv.makeVault()
        start()
        pass(30.seconds)
        stop()
        file(CURRENT).delete()
        start()
        pass(30.seconds)
        assertEquals(setOf(CURRENT), names())
    }

    /** Another folder, or a write that a power cut undid: the file has the right name and an older content. */
    @Test
    fun anOlderFileOfThatNameIsWrittenAgain() = test {
        val words = tv.makeVault()
        start()
        pass(30.seconds)
        val older = file(CURRENT).readBytes()
        val at = file(CURRENT).lastModified()
        rename("Changed")
        pass(1.minutes)
        stop()
        file(CURRENT).writeBytes(older)
        file(CURRENT).setLastModified(at)
        start()
        pass(30.seconds)
        assertFalse(older.contentEquals(file(CURRENT).readBytes()))
        assertEquals(ImportOutcome.DONE, opens(file(CURRENT), words))
    }

    @Test
    fun noFolderIsSaid() = test {
        tv.makeVault()
        var target: BackupFolder? = null
        start { target }
        pass(30.seconds)
        assertEquals(AutomaticBackupState(null, Failure.FOLDER), automatic!!.state.value)
        target = folder
        pass(5.minutes)
        assertEquals(setOf(CURRENT), names())
        assertNull(automatic!!.state.value.failure)
    }

    /** Whoever comes back to the app would take it for backups that go on again. */
    @Test
    fun whatStoppedTheLastOneIsKnownUntilTheNextWrite() = test {
        tv.makeVault()
        var target: BackupFolder? = null
        start { target }
        pass(30.seconds)
        stop()
        start(failure = automatic!!.state.value.failure) { target }
        assertEquals(AutomaticBackupState(null, Failure.FOLDER), automatic!!.state.value)
        pass(30.seconds)
        stop()
        target = folder
        again()
        assertEquals(Failure.FOLDER, automatic!!.state.value.failure)
        pass(30.seconds)
        assertEquals(AutomaticBackupState(clock.instant), automatic!!.state.value)
    }

    /** It is what the user was told to do about it. */
    @Test
    fun aFolderIsNotToldOfForWhatAnotherOneRefused() = test {
        tv.makeVault()
        folder.failing = { true }
        var target: BackupFolder = folder
        start { target }
        pass(30.seconds)
        assertEquals(Failure.FOLDER, automatic!!.state.value.failure)
        stop()
        target = FileBackupFolder(File(directory, "chosen"))
        again()
        assertEquals(AutomaticBackupState(), automatic!!.state.value)
    }

    @Test
    fun whatNobodyForesawIsSaidAndGivenToTheCaller() = test {
        tv.makeVault()
        var isBroken = false
        automatic = tv.automaticBackup { if (isBroken) throw IllegalStateException("fictive") else folder }
        var thrown: Exception? = null
        running = testScope.launch { try { automatic!!.run() } catch (e: IllegalStateException) { thrown = e } }
        pass(30.seconds)
        val at = clock.instant
        isBroken = true
        rename("Changed")
        pass(30.seconds)
        assertEquals("fictive", thrown?.message)
        assertEquals(AutomaticBackupState(at, Failure.OTHER), automatic!!.state.value)
    }

    /** Neither the file nor what tells whether it changed gives anything away. */
    @Test
    fun nothingOfWhatItHoldsIsKeptInClear() = test {
        tv.makeVault()
        start()
        rename("Fictive name")
        pass(30.seconds)
        val kept = tv.texts("SELECT value FROM device_setting WHERE key = '${AutomaticBackup.SETTING_KEY}'").single()
        assertEquals(24, kept.substringBefore("@").length)
        assertFalse("Fictive" in file(CURRENT).readBytes().decodeToString())
        assertTrue(names().none { "Fictive" in it })
    }

    private fun dailyName(day: String) = "$NAME-$day.qorvel"

    private companion object {
        const val NAME = "qorvel-3f0c7a52"
        const val CURRENT = "$NAME.qorvel"
    }
}
