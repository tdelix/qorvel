package io.github.zimbrel.qorvel.core.backup

import io.github.zimbrel.qorvel.core.db.SettableClock
import io.github.zimbrel.qorvel.core.db.inMemoryDriver
import io.github.zimbrel.qorvel.core.sync.JournalBench
import java.io.File
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.io.Buffer
import kotlinx.io.RawSource
import kotlinx.io.Source
import kotlinx.io.buffered

/** A folder that takes its time, as that of a network or of a disk that sleeps: the database, which has one thread, does not wait for it. */
class SlowFolderTest {
    private val driver = inMemoryDriver()
    private val clock = SettableClock()
    private val database = Executors.newSingleThreadExecutor().asCoroutineDispatcher()
    private val files = Executors.newSingleThreadExecutor().asCoroutineDispatcher()
    private val directory: File = Files.createTempDirectory("backup").toFile()
    private val folder = Slow(FileBackupFolder(directory))

    /** Answers nothing between [stop] and [go]. */
    private class Slow(private val real: BackupFolder) : BackupFolder {
        private var asked = CountDownLatch(0)
        private var answers = CountDownLatch(0)

        fun stop() {
            asked = CountDownLatch(1)
            answers = CountDownLatch(1)
        }

        fun isAsked() = asked.await(10, TimeUnit.SECONDS)

        fun go() = answers.countDown()

        private fun <T> slowly(act: () -> T): T {
            asked.countDown()
            check(answers.await(20, TimeUnit.SECONDS)) { "never let go" }
            return act()
        }

        override fun files() = slowly { real.files() }

        override fun write(name: String, content: Source) = slowly { real.write(name, content) }

        override fun rename(from: String, to: String) = slowly { real.rename(from, to) }

        override fun delete(name: String) = slowly { real.delete(name) }

        /** Its content comes no sooner than its name. */
        override fun read(name: String): Source = real.read(name).let { source ->
            object : RawSource by source {
                override fun readAtMostTo(sink: Buffer, byteCount: Long) = slowly { source.readAtMostTo(sink, byteCount) }
            }.buffered()
        }
    }

    @AfterTest
    fun clean() {
        folder.go()
        database.close()
        files.close()
        driver.close()
        directory.deleteRecursively()
    }

    private fun test(body: suspend CoroutineScope.(JournalBench) -> Unit) = runBlocking {
        val tv = JournalBench.launch(driver, clock, database)
        withContext(database) { tv.profiles.ensureDefault() }
        body(tv)
    }

    /** What [act] gives, the database having answered while the folder did not. */
    private suspend fun <T> CoroutineScope.besideTheDatabase(tv: JournalBench, act: suspend () -> T): T {
        folder.stop()
        val acting = async { act() }
        assertTrue(withContext(Dispatchers.Default) { folder.isAsked() }, "the folder was asked nothing")
        try {
            withTimeout(5.seconds) { withContext(database) { tv.profiles.current() } }
        } finally {
            folder.go()
        }
        return acting.await()
    }

    @Test
    fun theDatabaseAnswersWhileTheFolderIsAsked() = test { tv ->
        val words = tv.makeVault()
        val backups = tv.backupFiles(files) { folder }
        assertEquals(emptyList(), besideTheDatabase(tv) { backups.list() })
        val written = assertIs<ExportedFile.Written>(besideTheDatabase(tv) { backups.export(tv.backup) })
        assertEquals(ImportOutcome.DONE, besideTheDatabase(tv) { backups.import(tv.backup, written.name, words) })
        tv.changeCode(words)
        assertEquals(1, besideTheDatabase(tv) { backups.ofFormerWords(tv.backup) }?.files?.size)
    }

    @Test
    fun theDatabaseAnswersWhileTheAutomaticOneLooksAtTheFolder() = test { tv ->
        tv.makeVault()
        val automatic = tv.automaticBackup(files) { folder }
        folder.stop()
        val running = async { automatic.run() }
        assertTrue(withContext(Dispatchers.Default) { folder.isAsked() })
        try {
            withTimeout(5.seconds) { withContext(database) { tv.profiles.current() } }
        } finally {
            folder.go()
            running.cancel()
        }
    }
}
