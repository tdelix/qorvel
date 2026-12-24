package io.github.zimbrel.qorvel.tv

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import io.github.zimbrel.qorvel.tv.crash.CrashReports
import io.github.zimbrel.qorvel.tv.sources.SourceTestApp.Companion.TIMEOUT_MS
import io.github.zimbrel.qorvel.tv.tests.CrashFile
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.robolectric.RuntimeEnvironment

/** The crash reports copied to a file of the folder of the app, by hand, over the whole app. */
@OptIn(ExperimentalTestApi::class)
class CrashExportSettingsTest : ProfilesAppTest() {

    private val file by lazy { File(RuntimeEnvironment.getApplication().getExternalFilesDir(null), CrashFile.NAME) }

    private fun toEntry() {
        openSettings("Tests")
        press(Remote.RIGHT)
        repeat(12) { if (compose.onAllNodes(isFocused() and hasText(ENTRY)).fetchSemanticsNodes().isEmpty()) press(Remote.DOWN) }
        awaitFocus(ENTRY)
    }

    private fun awaitSaid(text: String) = compose.waitUntil(TIMEOUT_MS) { compose.onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().isNotEmpty() }

    @Test
    fun withoutACrashTheEntryTellsThereIsNothingAndWritesNothing() {
        graph = app.start()
        showPortal()
        file.delete()
        toEntry()

        press(Remote.OK)

        awaitSaid("Aucun plantage n’a été enregistré.")
        assertFalse(file.exists())
    }

    @Test
    fun theReportsKeptAreWrittenWhereTheEntrySaysAndNothingIsSent() {
        graph = app.start()
        showPortal()
        file.delete()
        CrashReports.of(RuntimeEnvironment.getApplication()).keep("crash report of a test", 1)
        toEntry()
        awaitSaid(graph.testTools.crashFilePath)

        press(Remote.OK)

        awaitSaid("Les rapports sont dans ${graph.testTools.crashFilePath}.")
        assertEquals("crash report of a test", file.readText())
        assertEquals(emptyList<String>(), app.routes().filter { "crash" in it })
    }

    private companion object {
        const val ENTRY = "Exporter les rapports de plantage"
    }
}
