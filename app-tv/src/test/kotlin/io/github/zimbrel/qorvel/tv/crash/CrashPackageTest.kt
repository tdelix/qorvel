package io.github.zimbrel.qorvel.tv.crash

import io.github.zimbrel.qorvel.tv.ui.text.HardcodedText
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** A crash report is written on the device and read by hand: nothing it is made of or written by may reach the network. */
class CrashPackageTest {

    private val main = File(HardcodedText.SOURCE_DIR, "main/kotlin/io/github/zimbrel/qorvel")

    private val sources = listOf(
        File(main, "tv/crash"),
        File(main, "tv/tests/CrashFile.kt"),
        File("../core/src/jvmAndAndroidMain/kotlin/io/github/zimbrel/qorvel/core/log"),
    ).flatMap { it.walkTopDown().filter { file -> file.isFile && file.extension == "kt" }.toList() }

    private val network = listOf("java.net", "javax.net", "okhttp3", "okio", "android.net", "androidx.work", "io.ktor", "io.github.zimbrel.qorvel.core.net", "android.app.job")

    @Test
    fun noFileOfTheReportImportsAnythingThatSendsOrSchedules() {
        val importing = sources.filter { source ->
            source.readLines().any { line -> line.startsWith("import ") && network.any { line.removePrefix("import ").startsWith("$it.") } }
        }
        assertEquals(emptyList<String>(), importing.map { it.name })
    }

    @Test
    fun theFilesOfTheReportAreRead() {
        assertTrue(sources.map { it.name }.containsAll(listOf("CrashHandler.kt", "CrashReports.kt", "CrashFile.kt", "CrashReport.kt")))
    }
}
