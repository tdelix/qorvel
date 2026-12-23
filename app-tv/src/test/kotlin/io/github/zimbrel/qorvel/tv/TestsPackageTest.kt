package io.github.zimbrel.qorvel.tv

import io.github.zimbrel.qorvel.tv.ui.text.HardcodedText
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The tools of the trial period live in one package, so that it can be removed whole: nothing else may lean on its files. */
class TestsPackageTest {

    private val main = File(HardcodedText.SOURCE_DIR, "main/kotlin/io/github/zimbrel/qorvel/tv")

    private val tools = listOf("RemoteFile", "ChannelsFile", "CrashFile", "NotImportedDialog")

    private fun sources() = main.walkTopDown().filter { it.isFile && it.extension == "kt" }.toList()

    private fun File.isInTests() = relativeTo(main).path.startsWith("tests/")

    @Test
    fun theFilesAndTheirDialogAreDeclaredInThePackage() {
        val declared = tools.associateWith { tool ->
            sources().filter { Regex("""(class|interface|fun)\s+(\w+\.)?$tool\b""").containsMatchIn(it.readText()) }.map { it.relativeTo(main).path.substringBefore('/') }
        }
        assertTrue(sources().any { it.isInTests() })
        assertEquals(tools.associateWith { listOf("tests") }, declared)
    }

    @Test
    fun nothingOutsideThePackageImportsThem() {
        val importing = sources().filterNot { it.isInTests() }.filter { source ->
            source.readLines().any { line -> line.startsWith("import ") && tools.any { line.substringBefore(" as ").endsWith(".$it") } }
        }
        assertEquals(emptyList<String>(), importing.map { it.relativeTo(main).path })
    }

    @Test
    fun theSourcesOfTheMainSetAreRead() {
        assertTrue(sources().any { it.name == "SettingsScreen.kt" })
    }
}
