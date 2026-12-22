package io.github.zimbrel.qorvel.tv

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import io.github.zimbrel.qorvel.tv.sources.SourceTestApp.Companion.TIMEOUT_MS
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Whether the lists of the profile in use show the names without their country prefix nor their quality marks, and those delivered all in
 * capitals as one writes them, over the whole app; they do by default. The other languages have the same texts ([io.github.zimbrel.qorvel.tv.ui.text.ResourcesParityTest]). Fictive values only.
 */
@OptIn(ExperimentalTestApi::class)
class ShownNamesSettingTest : ProfilesAppTest() {

    private fun toEntry() {
        openSettings("Guide et liste")
        press(Remote.RIGHT)
        repeat(14) { if (compose.onAllNodes(isFocused() and hasText(ENTRY)).fetchSemanticsNodes().isEmpty()) press(Remote.DOWN) }
        awaitFocus(ENTRY)
    }

    private fun awaitValue(value: String) =
        compose.waitUntil(TIMEOUT_MS) { compose.onAllNodes(isFocused() and hasText(ENTRY) and hasText(value)).fetchSemanticsNodes().isNotEmpty() }

    private fun toTheList() = run { back(); awaitFocus("Guide et liste"); back() }

    private fun awaitInList(name: String) = compose.waitUntil(TIMEOUT_MS) { compose.onAllNodes(hasText(name)).fetchSemanticsNodes().isNotEmpty() }

    @Test
    fun theNamesAreShownSimplifiedUntilTheProfileSaysOtherwise() {
        graph = app.start()
        showPortal(DELIVERED, "|FR| Hepta", first = SHOWN)
        toEntry()
        awaitValue("Activé")
        compose.onNode(hasText("Sans pays ni qualité, ni majuscules partout (sigles gardés).")).assertExists()

        press(Remote.OK)
        awaitValue("Désactivé")
        assertFalse(runBlocking { graph.simplifiesNames() })
        toTheList()
        awaitInList(DELIVERED)

        toEntry()
        press(Remote.OK)
        awaitValue("Activé")
        assertTrue(runBlocking { graph.simplifiesNames() })
        toTheList()
        awaitInList(SHOWN)
    }

    private companion object {
        const val ENTRY = "Noms de chaînes simplifiés"
        const val DELIVERED = "|FR| HEXAVO SPORT 2 FHD"
        const val SHOWN = "Hexavo Sport 2"
    }
}
