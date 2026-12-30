package io.github.zimbrel.qorvel.core.backup

import io.github.zimbrel.qorvel.core.backup.AutomaticBackupState.Failure
import io.github.zimbrel.qorvel.core.db.SettableClock
import io.github.zimbrel.qorvel.core.db.inMemoryDriver
import io.github.zimbrel.qorvel.core.sync.JournalBench
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import kotlin.coroutines.CoroutineContext
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import kotlinx.io.Buffer
import kotlinx.io.RawSource
import kotlinx.io.Source
import kotlinx.io.buffered
import kotlinx.io.readByteArray

/** A folder that never answers, as that of a server that is off: whoever asks it is held for good. The time is that of the test. Fictive values only. */
@OptIn(ExperimentalCoroutinesApi::class)
class SilentFolderTest {
    private val driver = inMemoryDriver()
    private val clock = SettableClock()
    private val testScope = TestScope()
    private val io = StandardTestDispatcher(testScope.testScheduler)
    private val directory: File = Files.createTempDirectory("backup").toFile()
    private val dead = Silent(File(directory, "dead"))
    private val other = Silent(File(directory, "other"))
    private val own = FileBackupFolder(File(directory, "own"))
    private val threads = Threads()
    private var folder: BackupFolder = dead

    /** One for each thing that is asked, which the time of the test waits for unless it is held. */
    private class Threads : CoroutineDispatcher() {
        private val all = CopyOnWriteArrayList<Thread>()

        override fun dispatch(context: CoroutineContext, block: Runnable) {
            val thread = Thread(block).apply { isDaemon = true }
            all += thread
            thread.start()
            thread.join(HELD_MS)
        }

        fun held() = all.count { it.isAlive }

        fun begun() = all.size

        fun end() = all.forEach { it.join() }
    }

    /** Holds whoever does there what it is [held] at, until [go]: for long enough, as a test that waited for it would never end. */
    private class Silent(val at: File, private val real: BackupFolder = FileBackupFolder(at)) : BackupFolder {
        override val key get() = real.key
        private var latch = CountDownLatch(1)

        @Volatile
        var held: String? = null

        var longestS = LONGEST_S

        @Volatile
        var isAfter = false

        fun go() {
            held = null
            latch.countDown()
            latch = CountDownLatch(1)
        }

        private fun <T> at(what: String, act: () -> T): T {
            val waits = latch.takeIf { held == what }
            if (!isAfter) waits?.await(longestS, TimeUnit.SECONDS)
            return act().also { if (isAfter) waits?.await(longestS, TimeUnit.SECONDS) }
        }

        override fun files() = at("files") { real.files() }

        override fun write(name: String, content: Source) = at("write") { real.write(name, content) }

        override fun rename(from: String, to: String) = at("rename") { real.rename(from, to) }

        override fun delete(name: String) = real.delete(name)

        override fun read(name: String): Source = at("read") { real.read(name) }

        fun names() = at.list().orEmpty().toSet()
    }

    @AfterTest
    fun clean() {
        listOf(dead, other).forEach { it.go() }
        threads.end()
        driver.close()
        directory.deleteRecursively()
    }

    private fun test(body: suspend TestScope.(JournalBench) -> Unit) = testScope.runTest {
        val tv = JournalBench.launch(driver, clock, io)
        tv.profiles.ensureDefault()
        body(tv)
    }

    private suspend fun <T> inTime(act: suspend () -> T): T = withTimeout(10.minutes) { act() }

    @Test
    fun itIsAsOneThatRefuses() = test { tv ->
        tv.makeVault()
        val files = tv.backupFiles(calls = FolderCalls(threads)) { folder }
        dead.held = "files"
        assertNull(inTime { files.list() })
        assertEquals(ExportedFile.FolderRefused, inTime { files.export(tv.backup) })
        assertEquals(1, threads.held(), "it is not asked again meanwhile")
        dead.go()
        threads.end()
        assertEquals(emptyList(), files.list())
    }

    @Test
    fun theAutomaticOneSaysSoAndGoesOnElsewhere() = test { tv ->
        tv.makeVault()
        val calls = FolderCalls(threads)
        val automatic = tv.automaticBackup(calls = calls) { folder }
        dead.held = "files"
        var running: Job = launch { automatic.run() }
        advanceTimeBy(2.minutes)
        runCurrent()
        assertEquals(Failure.FOLDER, automatic.state.value.failure)
        // Chosen while it is silent still.
        running.cancelAndJoin()
        folder = own
        running = launch { automatic.run() }
        advanceTimeBy(2.minutes)
        runCurrent()
        assertNull(automatic.state.value.failure)
        assertNotNull(automatic.state.value.writtenAt)
        assertTrue(File(directory, "own").list()!!.single().endsWith(AutomaticBackup.EXTENSION))
        assertEquals(1, threads.held())
        running.cancelAndJoin()
    }

    /** Whoever has another folder take the backups does not wait for the one before. */
    @Test
    fun whatIsAskedOfItIsLeftAtOnce() = test { tv ->
        tv.makeVault()
        val calls = FolderCalls(threads)
        dead.held = "files"
        val asked = async { tv.backupFiles(calls = calls) { dead }.list() }
        runCurrent()
        val before = testScheduler.currentTime
        asked.cancelAndJoin()
        assertEquals(before, testScheduler.currentTime)
        assertEquals(emptyList(), tv.backupFiles(calls = calls) { other }.list())
        assertEquals(before, testScheduler.currentTime)
    }

    /** What was asked first wakes last: nothing of it takes the place of what came since, nor passes for written. */
    @Test
    fun whatWasGivenUpWritesNothingOnceItWakes() = test { tv ->
        tv.makeVault()
        val files = tv.backupFiles(calls = FolderCalls(threads)) { folder }
        for (what in listOf("write", "rename")) {
            // Held once that file is there: it is not finished, or it has its place already.
            dead.isAfter = what == "write"
            dead.held = what
            assertEquals(ExportedFile.FolderRefused, inTime { files.export(tv.backup) })
            assertEquals(ExportedFile.FolderRefused, inTime { files.export(tv.backup) }, "nothing newer goes there before it is over")
            assertEquals(1, threads.held())
            dead.go()
            threads.end()
            if (what == "write") assertEquals(emptySet(), dead.names())
        }
        dead.isAfter = false
        val written = assertIs<ExportedFile.Written>(files.export(tv.backup))
        assertEquals(setOf(written.name), dead.names())
    }

    /** The one of the state of before came to its place too late to be known: it is not taken for that of now. */
    @Test
    fun theAutomaticOneIsWrittenAgainOnceItAnswers() = test { tv ->
        tv.makeVault()
        val automatic = tv.automaticBackup(calls = FolderCalls(threads)) { folder }
        dead.held = "rename"
        val running = launch { automatic.run() }
        advanceTimeBy(7.minutes)
        runCurrent()
        assertEquals(Failure.FOLDER, automatic.state.value.failure)
        assertNull(automatic.state.value.writtenAt)
        dead.go()
        threads.end()
        val late = dead.at.listFiles()!!.single()
        val before = clock.instant.toEpochMilliseconds()
        late.setLastModified(before)
        advanceTimeBy(6.minutes)
        runCurrent()
        assertNull(automatic.state.value.failure)
        assertNotEquals(before, dead.at.listFiles()!!.single().lastModified())
        running.cancelAndJoin()
    }

    @Test
    fun theyDoNotHoldEveryThreadAndThatOfTheAppStaysThere() = test { _ ->
        val calls = FolderCalls(threads)
        val all = List(12) { number -> Silent(File(directory, "$number")).also { it.held = "files" } }
        try {
            repeat(2) {
                for (one in all) assertTrue(runCatching { inTime { calls.look(one, BackupFolder::files) } }.exceptionOrNull() is IOException)
            }
            assertTrue(threads.held() < FolderCalls.THREADS, "${threads.held()}")
            assertFalse(calls.look(own) { true }.not())
        } finally {
            all.forEach { it.go() }
        }
        threads.end()
        assertEquals(emptyMap(), calls.look(all.last(), BackupFolder::files))
    }

    /** Each part waits for [parts]: a large vault over a slow link. */
    private inner class Slow : BackupFolder {
        val parts = Semaphore(0)

        @Volatile
        var taken = 0

        private fun one() {
            check(parts.tryAcquire(LONGEST_S, TimeUnit.SECONDS)) { "never let go" }
            taken++
        }

        override fun files() = emptyMap<String, Instant>()

        override fun write(name: String, content: Source) {
            val part = Buffer()
            while (true) {
                one()
                if (content.readAtMostTo(part, PART) == -1L) return
            }
        }

        override fun rename(from: String, to: String) = Unit

        override fun delete(name: String) = Unit

        override fun read(name: String): Source = object : RawSource {
            override fun readAtMostTo(sink: Buffer, byteCount: Long): Long {
                one()
                if (taken > PARTS) return -1
                sink.write(ByteArray(PART.toInt()))
                return PART
            }

            override fun close() = Unit
        }.buffered()
    }

    @Test
    fun whatGoesOnSlowlyIsNotGivenUp() = test { _ ->
        val asked = listOf<suspend FolderCalls.(Slow) -> Long>(
            { folder -> write(folder) { it.write("a", Buffer().apply { write(ByteArray((PARTS * PART).toInt())) }); PARTS * PART } },
            { folder -> read(folder) { it.read("a").use { source -> source.readByteArray().size.toLong() } } },
        )
        for (ask in asked) {
            val folder = Slow()
            val asking = async { FolderCalls(threads).ask(folder) }
            repeat(PARTS + 1) {
                runCurrent()
                advanceTimeBy(4.minutes)
                assertFalse(asking.isCompleted, "given up after $it parts")
                folder.parts.release()
                val until = System.nanoTime() + 5_000_000_000
                while (folder.taken <= it && System.nanoTime() < until) Thread.sleep(5)
                Thread.sleep(20)
            }
            threads.end()
            assertEquals(PARTS * PART, asking.await())
        }
    }

    /** Two days of it, the automatic one trying again all along and the user as well. */
    @Test
    fun neitherTheThreadsNorTheMemoryGrowWhileItIsSilent() = test { tv ->
        tv.makeVault()
        val calls = FolderCalls(threads)
        val automatic = tv.automaticBackup(calls = calls) { dead }
        val files = tv.backupFiles(calls = calls) { dead }
        dead.held = "files"
        dead.longestS = 120
        val running = launch { automatic.run() }
        var before = 0L
        repeat(TURNS) { turn ->
            assertNull(files.list())
            assertEquals(ExportedFile.FolderRefused, files.export(tv.backup))
            // Whoever leaves the page, and has it opened again.
            launch { files.list() }.also { runCurrent() }.cancelAndJoin()
            advanceTimeBy(AutomaticBackup.RETRY)
            runCurrent()
            if (turn == WARM) before = heap()
        }
        val after = heap()
        println("$TURNS turns: ${threads.begun()} threads begun, ${threads.held()} held, $before then $after bytes")
        assertEquals(Failure.FOLDER, automatic.state.value.failure)
        assertEquals(1, threads.held())
        assertEquals(1, threads.begun(), "it was asked once")
        assertTrue(after - before < MOST_GROWN, "$before, then $after")
        running.cancelAndJoin()
    }

    private fun heap(): Long {
        repeat(3) { System.gc(); Thread.sleep(50) }
        return Runtime.getRuntime().run { totalMemory() - freeMemory() }
    }

    private companion object {
        const val PARTS = 5
        const val PART = 8192L
        const val TURNS = 600
        const val WARM = 100
        const val MOST_GROWN = 4L * 1024 * 1024

        const val HELD_MS = 300L
        const val LONGEST_S = 5L
    }
}
