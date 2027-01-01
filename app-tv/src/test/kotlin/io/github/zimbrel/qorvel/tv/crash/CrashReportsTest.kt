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
        // Each ends the app, which is then begun again.
        (1L..5L).forEach { CrashReports(folder, maxReports = 3).keep("report $it", it) }
        val reports = CrashReports(folder, maxReports = 3)

        assertEquals(listOf("report 5", "report 4", "report 3"), reports.files().map { it.readText() })
        assertEquals("report 5\n----\nreport 4\n----\nreport 3", reports.all())
    }

    @Test
    fun theFirstOfALaunchStaysWhateverFollowsIt() {
        CrashReports(folder, maxReports = 3).keep("before", 1)
        val reports = CrashReports(folder, maxReports = 3)
        (2L..7L).forEach { reports.keep("report $it", it) }

        assertEquals(listOf("report 7", "report 6", "report 2"), reports.files().map { it.readText() })
    }

    @Test
    fun twoOfTheSameInstantAreBothKept() {
        val reports = CrashReports(folder)
        repeat(2) { reports.keep("report $it", 1) }

        assertEquals(listOf("report 1", "report 0"), reports.files().map { it.readText() })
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
