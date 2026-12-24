package io.github.zimbrel.qorvel.tv.tests

import io.github.zimbrel.qorvel.tv.crash.CrashReports
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class CrashFileTest {

    @get:Rule
    val folder = TemporaryFolder()

    private val kept get() = CrashReports(File(folder.root, "private"))

    private val shared get() = File(folder.root, "shared").apply { mkdirs() }

    @Test
    fun withoutAnyCrashNothingIsWritten() {
        assertEquals(CrashExport.None, CrashFile("app.example", { shared }, kept).export())
        assertEquals(emptyList<String>(), shared.list()?.toList())
    }

    @Test
    fun theReportsKeptAreCopiedToTheirFileAlone() {
        kept.keep("old", 1)
        kept.keep("new", 2)

        assertEquals(CrashExport.Done, CrashFile("app.example", { shared }, kept).export())

        assertEquals("new\n----\nold", File(shared, CrashFile.NAME).readText())
        assertEquals(listOf(CrashFile.NAME), shared.list()?.toList())
    }

    @Test
    fun withoutASharedStorageItFailsAndAFormerFileStaysWhole() {
        kept.keep("report", 1)
        File(shared, CrashFile.NAME).writeText("former")

        assertEquals(CrashExport.Failed, CrashFile("app.example", { null }, kept).export())

        assertEquals("former", File(shared, CrashFile.NAME).readText())
    }

    @Test
    fun itsPlaceIsThatAComputerShows() {
        assertEquals("Android/data/app.example/files/qorvel-crash.txt", CrashFile("app.example", { null }, kept).shownPath)
    }
}
