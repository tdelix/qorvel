package io.github.zimbrel.qorvel.ui.vault

import io.github.zimbrel.qorvel.core.backup.FolderCalls
import io.github.zimbrel.qorvel.core.db.DeviceSettingStore
import io.github.zimbrel.qorvel.ui.TestAppData
import java.io.File
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.CoroutineContext
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.io.Buffer

/** Where a computer keeps the backups. */
class FileBackupFoldersTest {
    private val support = TestAppData()
    private val own = File(support.folder, "backups")
    private val disk = File(support.folder, "disk")

    @AfterTest
    fun stop() = support.close()

    private fun run(body: suspend (FileBackupFolders) -> Unit) = runBlocking {
        body(FileBackupFolders(own, DeviceSettingStore(support.data.database.await(), support.clock), Dispatchers.IO, FolderCalls(Dispatchers.IO)))
    }

    @Test
    fun theyGoToTheFolderOfTheAppUntilAnotherOneIsChosen() = run { folders ->
        assertEquals(BackupPlace.Own, folders.place())
        assertFalse(own.exists())
        folders.current().write("a", Buffer().apply { writeByte(1) }.also { folders.current().files() })
        assertEquals(setOf("a"), own.list()!!.toSet())
        disk.mkdirs()
        assertTrue(folders.choose(disk.path))
        assertEquals(BackupPlace.Chosen(disk.path), folders.place())
        assertEquals(emptyList(), disk.list()!!.toList(), "nothing is left of the trial")
        folders.useOwn()
        assertEquals(BackupPlace.Own, folders.place())
    }

    /** Made again, it would fill the disk it is to be apart from. */
    @Test
    fun aDiskThatIsNotPluggedInIsNotMadeInItsPlace() = run { folders ->
        disk.mkdirs()
        assertTrue(folders.choose(disk.path))
        disk.delete()
        assertEquals(BackupPlace.Gone, folders.place())
        assertFailsWith<IOException> { folders.current().files() }
        assertFailsWith<IOException> { folders.current().write("a", Buffer()) }
        assertFalse(disk.exists())
        disk.mkdirs()
        assertEquals(BackupPlace.Chosen(disk.path), folders.place())
    }

    /** A key that a vault is taken back from takes the backups once that is said, and not before. */
    @Test
    fun aFolderThatIsOnlyReadIsWrittenDownOnceItIsKept() = run { folders ->
        disk.mkdirs()
        val read = ReadFolder(folders)
        read.choose(disk.path)
        assertEquals(BackupPlace.Chosen(disk.path), read.place())
        assertEquals(BackupPlace.Own, folders.place())
        assertEquals(disk.path, read.toKeep())
        assertTrue(read.keep())
        assertEquals(BackupPlace.Chosen(disk.path), folders.place())
        assertNull(read.toKeep(), "the backups go there already")
        disk.delete()
        assertEquals(BackupPlace.Gone, read.place())
        assertFailsWith<IOException> { read.current()!!.files() }
        read.useOwn()
        assertEquals(BackupPlace.Own, read.place())
        assertNull(read.toKeep())
    }

    /** A disk that sleeps: the lists of the app, which are read on the thread of the database, do not wait for it. */
    @Test
    fun theThreadOfTheDatabaseDoesNotWaitForAFolder() = runBlocking {
        val database = Executors.newSingleThreadExecutor()
        val thread = Executors.newSingleThreadExecutor()
        val wakes = CountDownLatch(1)
        try {
            val folders = FileBackupFolders(own, DeviceSettingStore(support.data.database.await(), support.clock), database.asCoroutineDispatcher(), FolderCalls(thread.asCoroutineDispatcher()))
            disk.mkdirs()
            assertTrue(folders.choose(disk.path))
            thread.execute { wakes.await() }
            val asked = listOf(async { folders.place() }, async { folders.choose(disk.path) }, async { folders.nameOf(disk.path) })
            delay(200)
            withTimeout(5.seconds) { withContext(database.asCoroutineDispatcher()) {} }
            assertTrue(asked.none { it.isCompleted })
            wakes.countDown()
            assertEquals(listOf(BackupPlace.Chosen(disk.path), true, disk.path), asked.awaitAll())
        } finally {
            wakes.countDown()
            database.shutdown()
            thread.shutdown()
        }
    }

    /** That of a server that is off: it is as gone, the others are chosen meanwhile, and what was asked of it changes nothing any more. */
    @Test
    fun aFolderThatNeverAnswersIsGoneAndTheOthersAreThere() = runBlocking {
        val holds = CountDownLatch(1)
        val pool = Executors.newCachedThreadPool()
        val held = AtomicInteger()
        // Whoever takes a thread for the dead one keeps it.
        val asked = object : CoroutineDispatcher() {
            @Volatile
            var isDead = false

            override fun dispatch(context: CoroutineContext, block: Runnable) {
                val isHeld = isDead
                pool.execute { if (isHeld) { held.incrementAndGet(); holds.await(10, TimeUnit.SECONDS) }; block.run() }
            }
        }
        val calls = FolderCalls(asked, look = 300.milliseconds)
        val folders = FileBackupFolders(own, DeviceSettingStore(support.data.database.await(), support.clock), Dispatchers.IO, calls)
        try {
            withTimeout(20.seconds) {
                disk.mkdirs()
                assertTrue(folders.choose(disk.path))
                asked.isDead = true
                assertEquals(BackupPlace.Gone, folders.place())
                assertFalse(folders.choose(disk.path))
                assertEquals(1, held.get())
                asked.isDead = false
                assertFalse(folders.isOwn())
                val key = File(support.folder, "key").apply { mkdirs() }
                assertTrue(folders.choose(key.path))
                assertEquals(BackupPlace.Chosen(key.path), folders.place())
                holds.countDown()
                delay(300)
                assertEquals(BackupPlace.Chosen(key.path), folders.place())
                assertEquals(emptyList(), disk.list()!!.toList())
            }
        } finally {
            holds.countDown()
            pool.shutdown()
        }
    }

    @Test
    fun aFolderThatTakesNothingChangesNothing() = run { folders ->
        assertFalse(folders.choose(File(support.folder, "nowhere").path))
        val file = File(support.folder, "file").apply { writeText("x") }
        assertFalse(folders.choose(file.path))
        assertEquals(BackupPlace.Own, folders.place())
    }
}
