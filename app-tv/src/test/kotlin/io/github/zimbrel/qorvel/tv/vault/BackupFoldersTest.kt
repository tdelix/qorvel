package io.github.zimbrel.qorvel.tv.vault

import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import io.github.zimbrel.qorvel.core.backup.FolderCalls
import io.github.zimbrel.qorvel.core.db.DeviceSettingStore
import io.github.zimbrel.qorvel.core.db.DriverFactory
import io.github.zimbrel.qorvel.core.db.createDatabase
import java.io.File
import java.io.IOException
import kotlin.time.Clock
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.io.Buffer
import kotlinx.io.readString
import kotlinx.io.writeString
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The folder of the backups: that of the app, or one that another app shows. */
@RunWith(RobolectricTestRunner::class)
class BackupFoldersTest {
    @get:Rule
    val directory = TemporaryFolder()

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val driver = DriverFactory(context).createDriver()
    private val settings = DeviceSettingStore(createDatabase(driver), Clock.System)
    private val scope = TestScope()
    private val folders = BackupFolders(context, settings, StandardTestDispatcher(scope.testScheduler), FolderCalls(StandardTestDispatcher(scope.testScheduler)))
    private lateinit var documents: FakeDocuments
    private lateinit var root: File
    private val folder by lazy { DocumentBackupFolder(context.contentResolver, FakeDocuments.tree()) }

    @Before
    fun install() {
        root = directory.newFolder("chosen")
        documents = FakeDocuments.install(context, root)
    }

    @After
    fun close() = driver.close()

    private fun write(name: String, content: String) = folder.write(name, Buffer().apply { writeString(content) })

    private fun read(name: String) = folder.read(name).use { it.readString() }

    private fun names() = root.list()!!.sorted()

    private val permissions get() = context.contentResolver.persistedUriPermissions.map { it.uri }

    @Test
    fun aFileTakesThePlaceOfAnother() {
        write("a.new", "former")
        folder.rename("a.new", "a.qorvel")
        write("a.new", "latter")
        folder.rename("a.new", "a.qorvel")
        assertEquals("latter", read("a.qorvel"))
        assertEquals(listOf("a.qorvel"), names())
        write("a.qorvel", "again")
        assertEquals("again", read("a.qorvel"))
        assertEquals(setOf("a.qorvel"), folder.files().keys)
        folder.delete("a.qorvel")
        assertEquals(emptyList<String>(), names())
    }

    /** At each point where the device may go off, one whole file has that name. */
    @Test
    fun oneWholeFileIsAlwaysThere() {
        for (renames in 0..1) {
            write("a.qorvel", "former")
            write("a.new", "latter")
            documents.renamesLeft = renames
            assertThrows(IOException::class.java) { folder.rename("a.new", "a.qorvel") }
            documents.renamesLeft = Int.MAX_VALUE
            assertEquals("former", read("a.qorvel"))
            assertTrue("a.qorvel" in folder.files())
            assertFalse("a.qorvel.old" in folder.files())
            folder.rename("a.new", "a.qorvel")
            assertEquals("latter", read("a.qorvel"))
            assertEquals(listOf("a.qorvel"), names())
        }
    }

    @Test
    fun whatTheOtherAppRefusesIsAnIOException() {
        write("a.qorvel", "content")
        for (what in listOf("list", "create", "rename", "delete", "open")) {
            documents.refused += what
            assertThrows(what, IOException::class.java) {
                folder.files()
                folder.read("a.qorvel").close()
                write("b.new", "content")
                folder.rename("b.new", "b.qorvel")
                folder.delete("b.qorvel")
            }
            documents.refused.clear()
        }
        documents.addsAnExtension = true
        assertThrows(IOException::class.java) { write("c.new", "content") }
        assertFalse(names().any { it.startsWith("c") })
        assertThrows(IOException::class.java) { folder.read("gone.qorvel") }
    }

    @Test
    fun theFolderOfTheAppIsTheOneUnlessAnotherIsChosen() = scope.runTest {
        assertEquals(BackupPlace.Own, folders.place())
        folders.current()!!.write("own.qorvel", Buffer())
        assertTrue(File(context.getExternalFilesDir("backups"), "own.qorvel").exists())

        assertTrue(folders.choose(FakeDocuments.tree()))
        assertEquals(BackupPlace.Chosen("chosen"), folders.place())
        assertEquals("nothing of the trial is left", emptyList<String>(), names())
        assertEquals(listOf(FakeDocuments.tree()), permissions)
        folders.current()!!.write("mine.qorvel", Buffer())
        assertEquals(listOf("mine.qorvel"), names())

        folders.useOwn()
        assertEquals(BackupPlace.Own, folders.place())
        assertEquals(emptyList<Uri>(), permissions)
    }

    @Test
    fun aFolderThatDoesNotDoWhatABackupNeedsIsNotTaken() = scope.runTest {
        assertTrue(folders.choose(FakeDocuments.tree()))
        val other = FakeDocuments.install(context, directory.newFolder("other"), OTHER)
        for (what in listOf("list", "create", "rename", "delete", "open")) {
            other.refused += what
            assertFalse(what, folders.choose(FakeDocuments.tree(OTHER)))
            other.refused.clear()
            assertEquals(BackupPlace.Chosen("chosen"), folders.place())
            assertEquals(listOf(FakeDocuments.tree()), permissions)
        }
        // The one of now, chosen again as it refuses for a while, stays.
        documents.refused += "create"
        assertFalse(folders.choose(FakeDocuments.tree()))
        assertEquals(listOf(FakeDocuments.tree()), permissions)
        assertTrue(folders.choose(FakeDocuments.tree(OTHER)))
        assertEquals(listOf(FakeDocuments.tree(OTHER)), permissions)
    }

    /** What the picker gave is gone for good once it is taken and given back: a key that is unlocked since could not be taken any more. */
    @Test
    fun aFolderIsTriedBeforeAnythingIsTakenOfIt() = scope.runTest {
        val taken = mutableSetOf<Uri>()
        documents.onAsked = { taken += permissions }
        documents.refused += "create"
        assertFalse(folders.choose(FakeDocuments.tree()))
        assertEquals(emptySet<Uri>(), taken)
        documents.refused.clear()
        assertTrue(folders.choose(FakeDocuments.tree()))
        assertEquals("not even as it takes everything", emptySet<Uri>(), taken)
        assertEquals(listOf(FakeDocuments.tree()), permissions)
    }

    /** Whatever else is written down does not count. */
    @Test
    fun whatIsKeptStartsAgainInAnotherFolder() = scope.runTest {
        val places = mutableListOf<BackupPlace>()
        backgroundScope.launch {
            folders.forEach {
                places += folders.place()
                awaitCancellation()
            }
        }
        testScheduler.runCurrent()
        settings.put("automatic_backup", "fictive")
        testScheduler.runCurrent()
        folders.choose(FakeDocuments.tree())
        testScheduler.runCurrent()
        folders.useOwn()
        testScheduler.runCurrent()
        assertEquals(listOf(BackupPlace.Own, BackupPlace.Chosen("chosen"), BackupPlace.Own), places)
    }

    @Test
    fun aFolderThatIsGoneIsTold() = scope.runTest {
        assertTrue(folders.choose(FakeDocuments.tree()))
        root.deleteRecursively()
        assertEquals(BackupPlace.Gone, folders.place())
    }

    /** One that takes everything: it is unplugged the day after, all the same. */
    @Test
    fun aFolderThatIsReadFromTakesNoBackupUntilItIsKept() = scope.runTest {
        write("a.qorvel", "content")
        val read = ReadFolder(context, folders, StandardTestDispatcher(testScheduler))
        assertEquals(BackupPlace.Own, read.place())
        assertEquals(null, read.toKeep())
        read.choose(FakeDocuments.tree())
        assertEquals("the backups stay where they go", BackupPlace.Own, folders.place())
        assertEquals("nothing is kept of it", emptyList<Uri>(), permissions)
        assertEquals(BackupPlace.Chosen("chosen"), read.place())
        assertEquals(setOf("a.qorvel"), read.current()!!.files().keys)
        assertEquals("chosen", read.toKeep())

        assertTrue(read.keep())
        assertEquals(BackupPlace.Chosen("chosen"), folders.place())
        assertEquals(listOf(FakeDocuments.tree()), permissions)
        assertEquals("they go there already", null, read.toKeep())

        read.useOwn()
        assertEquals(BackupPlace.Own, read.place())
        assertTrue(read.current()!!.files().isEmpty())
        assertEquals("the backups stay where they go", BackupPlace.Chosen("chosen"), folders.place())
        assertEquals(null, read.toKeep())
    }

    @Test
    fun aKeyThatIsLockedIsReadFromAndIsNotKept() = scope.runTest {
        write("a.qorvel", "content")
        documents.refused += listOf("create", "rename", "delete")
        val read = ReadFolder(context, folders, StandardTestDispatcher(testScheduler))
        read.choose(FakeDocuments.tree())
        assertEquals(BackupPlace.Chosen("chosen"), read.place())
        assertEquals(setOf("a.qorvel"), read.current()!!.files().keys)
        assertEquals("chosen", read.toKeep())
        assertFalse(read.keep())
        assertEquals(BackupPlace.Own, folders.place())
        assertEquals(emptyList<Uri>(), permissions)
        assertEquals("it can be asked again", "chosen", read.toKeep())
    }

    @Test
    fun aFolderThatWasReadFromAndIsGoneIsNotAskedFor() = scope.runTest {
        val read = ReadFolder(context, folders, StandardTestDispatcher(testScheduler))
        read.choose(FakeDocuments.tree())
        root.deleteRecursively()
        assertEquals(BackupPlace.Gone, read.place())
        assertEquals(null, read.toKeep())
    }

    private companion object {
        const val OTHER = "io.github.zimbrel.fictive.other"
    }
}
