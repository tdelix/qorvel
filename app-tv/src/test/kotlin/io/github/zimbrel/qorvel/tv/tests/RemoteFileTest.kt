package io.github.zimbrel.qorvel.tv.tests

import io.github.zimbrel.qorvel.core.remote.Gesture
import io.github.zimbrel.qorvel.core.remote.KeyBinding
import io.github.zimbrel.qorvel.core.remote.KeyPress
import io.github.zimbrel.qorvel.core.remote.MappingFileError
import io.github.zimbrel.qorvel.core.remote.RemoteAction
import io.github.zimbrel.qorvel.core.remote.RemoteContext
import io.github.zimbrel.qorvel.core.remote.RemoteMapping
import java.io.File
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class RemoteFileTest {

    @get:Rule
    val folder = TemporaryFolder()

    private val file get() = File(folder.root, RemoteFile.NAME)

    private val remote = RemoteFile("app.example") { folder.root }

    private val mapping = RemoteMapping(
        mapOf(KeyBinding(RemoteContext.LIVE, 183, Gesture.LONG) to RemoteAction.LAST_CHANNEL),
        mapOf(KeyPress(999, Gesture.DOUBLE) to RemoteAction.GUIDE),
    )

    private fun RemoteFileRead.tables() = (this as RemoteFileRead.Found).mapping.let { it.overrides to it.global }

    @Test
    fun whatIsWrittenIsReadAgainAndAloneInTheFolder() {
        assertEquals(RemoteFileRead.Missing, remote.read())
        remote.write(RemoteMapping())
        remote.write(mapping)
        assertEquals(mapping.overrides to mapping.global, remote.read().tables())
        assertEquals(listOf(RemoteFile.NAME), folder.root.list()?.toList())
    }

    @Test
    fun withoutASharedStorageNothingIsThereAndNothingIsWritten() {
        val nowhere = RemoteFile("app.example") { null }
        assertEquals(RemoteFileRead.Missing, nowhere.read())
        assertThrows(IOException::class.java) { nowhere.write(mapping) }
    }

    @Test
    fun anotherFileUnderItsNameIsRefused() {
        file.writeText("""{"format":2}""")
        assertEquals(RemoteFileRead.Refused(MappingFileError.UnsupportedFormat(2)), remote.read())
        file.writeText("not a mapping")
        assertTrue((remote.read() as RemoteFileRead.Refused).error is MappingFileError.Malformed)
        file.writeText(" ".repeat(1_100_000))
        assertEquals(RemoteFileRead.Refused(null), remote.read())
        file.delete()
        file.mkdir()
        assertEquals(RemoteFileRead.Refused(null), remote.read())
    }

    @Test
    fun itsPlaceIsThatAComputerShows() {
        assertEquals("Android/data/app.example/files/qorvel-remote.json", remote.shownPath)
    }
}
