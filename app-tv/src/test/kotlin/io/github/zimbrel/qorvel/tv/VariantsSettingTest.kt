package io.github.zimbrel.qorvel.tv

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import io.github.zimbrel.qorvel.tv.sources.SourceTestApp.Companion.TIMEOUT_MS
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Whether the profile in use shows the qualities of a channel as one line, over the whole app. Fictive values only. */
@OptIn(ExperimentalTestApi::class)
class VariantsSettingTest : ProfilesAppTest() {

    private fun toEntry() {
        openSettings("Liste et guide")
        press(Remote.RIGHT)
        repeat(12) { if (compose.onAllNodes(isFocused() and hasText(ENTRY)).fetchSemanticsNodes().isEmpty()) press(Remote.DOWN) }
        awaitFocus(ENTRY)
    }

    private fun awaitValue(value: String) =
        compose.waitUntil(TIMEOUT_MS) { compose.onAllNodes(isFocused() and hasText(ENTRY) and hasText(value)).fetchSemanticsNodes().isNotEmpty() }

    @Test
    fun theQualitiesAreOneLineUntilTheProfileSaysOtherwise() {
        graph = app.start()
        showPortal()
        toEntry()
        awaitValue("Activé")
        compose.onNode(hasText("Une seule ligne par chaîne, qui lit la meilleure qualité (4K, HD, SD).")).assertExists()

        press(Remote.OK)
        awaitValue("Désactivé")
        assertFalse(runBlocking { graph.groupsVariants() })

        press(Remote.OK)
        awaitValue("Activé")
        assertTrue(runBlocking { graph.groupsVariants() })
    }

    private companion object {
        const val ENTRY = "Regrouper les qualités"
    }
}
