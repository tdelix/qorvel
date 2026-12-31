package io.github.zimbrel.qorvel.tv.crash

import java.io.File
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class CrashReportsTest {

    @get:Rule
    val temporary = TemporaryFolder()

    private val folder get() = File(temporary.root, "crash")

    @Test
    fun noReportIsKeptBeforeTheFirstCrash() {
        assertNull(CrashReports(folder).all())
        assertEquals(emptyList<File>(), CrashReports(folder).files())
    }

    @Test
    fun onlyTheNewestReportsAreKeptNewestFirst() {
        val reports = CrashReports(folder, maxReports = 3)
        (1L..5L).forEach { reports.keep("report $it", it) }

        assertEquals(listOf("report 5", "report 4", "report 3"), reports.files().map { it.readText() })
        assertEquals("report 5\n----\nreport 4\n----\nreport 3", reports.all())
    }

    @Test
    fun aReportIsCutToTheLimitAndLeavesNoPartialFile() {
        val reports = CrashReports(folder, maxChars = 100)
        reports.keep("x".repeat(5_000), 1)

        assertEquals(100, reports.files().single().readText().length)
        assertEquals(1, folder.list()?.size)
    }

    @Test
    fun aFolderThatCannotBeMadeFailsWithAnIoErrorAndNothingElse() {
        val file = temporary.newFile("not-a-folder")
        assertThrows(IOException::class.java) { CrashReports(File(file, "crash")).keep("a", 1) }
    }

    @Test
    fun theReportsKeepTheDefaultBounds() {
        assertTrue(CrashReports.MAX_REPORTS in 1..10)
        assertTrue(CrashReports.MAX_CHARS >= io.github.zimbrel.qorvel.core.log.CrashReport.MAX_CHARS)
    }
}
