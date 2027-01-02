package io.github.zimbrel.qorvel.tv

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import io.github.zimbrel.qorvel.tv.organize.HIDDEN_ITEMS_TAG
import io.github.zimbrel.qorvel.tv.settings.SettingEnd
import io.github.zimbrel.qorvel.tv.sources.SourceTestApp.Companion.TIMEOUT_MS
import io.github.zimbrel.qorvel.tv.ui.theme.ChosenColors
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

/** How many presses the usual tasks of the settings take, from « TV » in the rail: none is to grow longer unseen. */
@OptIn(ExperimentalTestApi::class)
class SettingsPressesTest : ProfilesAppTest() {

    private val taken = mutableMapOf<String, Int>()

    /** [shown] is what the viewer waits for before the last [keys], when it is read in the background. */
    private fun task(name: String, keys: List<Remote>, shown: String? = null, last: List<Remote> = emptyList(), isDone: () -> Boolean) {
        toTheRail()
        press(*keys.toTypedArray())
        shown?.let(::awaitFocus)
        press(*last.toTypedArray())
        compose.waitUntil("$name after ${keys.size + last.size} presses", TIMEOUT_MS) { isDone() }
        taken[name] = keys.size + last.size
    }

    /** Back from [levels] of the settings, the last one closing them on the list they were opened from. */
    private fun toTheList(levels: Int) {
        repeat(levels) { back() }
        fromTheGroupsToAChannel()
        awaitCursor("Delta")
    }

    @Test
    fun theSixUsualTasksTakeFortySixPresses() {
        app.updateApiUrl = app.address("").removeSuffix("/")
        app.answer("/repos/zimbrel/qorvel/releases/latest") { MockResponse(code = 404) }
        graph = app.start()
        showPortal()
        create("Nadia")
        runBlocking {
            assertEquals(SettingEnd.DONE, graph.chooseSubtitles(emptyList()).await())
            graph.guides.await().add(app.address("/guide.xml"))
        }
        val toTheSettings = listOf(Remote.UP, Remote.UP, Remote.OK)
        fun down(times: Int) = List(times) { Remote.DOWN }
        fun up(times: Int) = List(times) { Remote.UP }
        fun has(text: String) = compose.onAllNodes(hasText(text)).fetchSemanticsNodes().isNotEmpty()

        task("subtitles", toTheSettings + Remote.OK + Remote.OK + down(4) + Remote.OK) { graph.profile.value?.subtitleLanguages == listOf("fr") }
        toTheList(levels = 2)
        task("hidden items", toTheSettings + down(1) + Remote.OK + Remote.OK) { compose.onAllNodes(hasTestTag(HIDDEN_ITEMS_TAG)).fetchSemanticsNodes().isNotEmpty() }
        toTheList(levels = 3)
        val colors = graph.colors.value
        task("colour", toTheSettings + down(3) + Remote.OK + Remote.OK + Remote.RIGHT + Remote.OK) { graph.colors.value != colors }
        assertNotEquals(ChosenColors(), graph.colors.value)
        toTheList(levels = 3)
        task("update", toTheSettings + up(1) + Remote.OK + Remote.OK) { has("À jour") }
        toTheList(levels = 2)
        // The remote starts on the other profile.
        task("profile", up(1) + Remote.OK, shown = "Nadia", last = listOf(Remote.OK)) { graph.profile.value?.name == "Nadia" }
        awaitCursor("Delta")
        task("source", toTheSettings + up(2) + Remote.OK + down(1) + Remote.OK, shown = "Portal", last = down(2) + Remote.OK) { compose.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().isNotEmpty() }

        assertEquals(mapOf("subtitles" to 10, "hidden items" to 6, "colour" to 10, "update" to 6, "profile" to 3, "source" to 11), taken)
        assertEquals(46, taken.values.sum())
    }
}
