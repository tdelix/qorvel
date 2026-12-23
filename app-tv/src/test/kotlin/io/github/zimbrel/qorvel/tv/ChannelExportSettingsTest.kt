package io.github.zimbrel.qorvel.tv

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import io.github.zimbrel.qorvel.tv.settings.SettingEnd
import io.github.zimbrel.qorvel.tv.sources.SourceTestApp.Companion.MAC
import io.github.zimbrel.qorvel.tv.sources.SourceTestApp.Companion.TIMEOUT_MS
import io.github.zimbrel.qorvel.tv.tests.ChannelsFile
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.RuntimeEnvironment

/** The channel list written in a file of the folder of the app, over the whole app. Fictive values only. */
@OptIn(ExperimentalTestApi::class)
class ChannelExportSettingsTest : ProfilesAppTest() {

    private val file by lazy { File(RuntimeEnvironment.getApplication().getExternalFilesDir(null), ChannelsFile.NAME) }

    private fun toEntry() {
        openSettings("Tests")
        press(Remote.RIGHT)
        repeat(12) { if (compose.onAllNodes(isFocused() and hasText(ENTRY)).fetchSemanticsNodes().isEmpty()) press(Remote.DOWN) }
        awaitFocus(ENTRY)
    }

    private fun awaitSaid(text: String) = compose.waitUntil(TIMEOUT_MS) { compose.onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().isNotEmpty() }

    @Test
    fun theListIsWrittenThenWhereAndHowManyChannelsAreSaid() {
        graph = app.start()
        showPortal()
        file.delete()
        toEntry()
        awaitSaid(graph.testTools.channelsFilePath)

        press(Remote.OK)
        awaitSaid("La liste est dans ${graph.testTools.channelsFilePath}. Chaînes : 2")

        val lines = file.readLines()
        assertEquals(3, lines.size)
        assertTrue(lines[1].startsWith("Portal,Delta,"))
        assertTrue(lines[2].startsWith("Portal,Epsilon,"))
        val text = file.readText()
        val port = app.address("/").substringAfterLast(':').trimEnd('/')
        listOf(MAC, "portal.php", port, "http", "/play", "/ch/").forEach { assertFalse(it, text.contains(it)) }
    }

    @Test
    fun aChildWritesItWithThePinAlone() {
        graph = app.start()
        showPortal()
        val child = child()
        runBlocking { assertTrue(graph.useProfile(child).await()) }
        awaitCursor("Delta")
        file.delete()
        assertEquals(SettingEnd.LOCKED, runBlocking { graph.testTools.exportChannels(null) {}.await() })
        assertFalse(file.exists())

        toEntry()
        press(Remote.OK)
        awaitPin()
        assertFalse(file.exists())
        pin(CODE)
        awaitSaid("Chaînes : 2")
        assertTrue(file.exists())
    }

    private companion object {
        const val ENTRY = "Exporter la liste des chaînes"
    }
}
