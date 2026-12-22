package io.github.zimbrel.qorvel.tv.vault

import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import io.github.zimbrel.qorvel.core.db.DeviceSettingStore
import io.github.zimbrel.qorvel.core.db.QorvelDatabase
import java.io.File
import java.io.IOException
import kotlin.time.Clock
import kotlinx.coroutines.flow.first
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
    private val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).also { QorvelDatabase.Schema.create(it) }
    private val settings = DeviceSettingStore(QorvelDatabase(driver), Clock.System)
    private val scope = TestScope()
    private val folders = BackupFolders(context, settings, StandardTestDispatcher(scope.testScheduler))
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
        assertEquals("${FakeDocuments.tree()}", folders.changes.first())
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

    @Test
    fun aFolderThatIsGoneIsTold() = scope.runTest {
        assertTrue(folders.choose(FakeDocuments.tree()))
        root.deleteRecursively()
        assertEquals(BackupPlace.Gone, folders.place())
    }

    private companion object {
        const val OTHER = "io.github.zimbrel.fictive.other"
    }
}
