package io.github.zimbrel.qorvel.ui.search

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import io.github.zimbrel.qorvel.core.db.FoundProgrammes
import io.github.zimbrel.qorvel.ui.OnMainThread
import io.github.zimbrel.qorvel.ui.SceneLoop
import io.github.zimbrel.qorvel.ui.UiAppTheme
import io.github.zimbrel.qorvel.ui.comes
import io.github.zimbrel.qorvel.ui.guide.SampleGuide
import io.github.zimbrel.qorvel.ui.keys.KeyAim
import io.github.zimbrel.qorvel.ui.keys.LocalKeyAim
import io.github.zimbrel.qorvel.ui.keys.arrows
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.rules.TestRule

/** The last searches by the keyboard of a computer, the text being where it opens. Fictive values only. */
@OptIn(ExperimentalComposeUiApi::class, InternalComposeUiApi::class)
class RecentKeysTest {
    @get:Rule
    val main: TestRule = OnMainThread()

    private val searches = SampleSearches("rugby", "météo", "cuisine")
    private val held = HeldSearch()
    private val aim = KeyAim()
    private val loop = SceneLoop()
    private var nanos = 0L
    private val scene by lazy {
        val source = SearchSource(SampleGuide().source(), programmes = { _, _ -> FoundProgrammes.NONE }, history = searches.history)
        ImageComposeScene(1280, 800, density = Density(1f), coroutineContext = loop) {
            UiAppTheme {
                CompositionLocalProvider(LocalKeyAim provides aim) {
                    SearchScreen(source, held, { _, _ -> }, { _, _, _ -> }, Modifier.fillMaxSize().arrows(LocalFocusManager.current))
                }
            }
        }
    }

    @AfterTest
    fun stop() = scene.close()

    private fun frames(count: Int) = repeat(count) { Thread.sleep(10); loop.run(); nanos += 16_000_000; scene.render(nanos).close(); loop.run() }

    private fun press(key: Key) = press(listOf(key))

    private fun press(keys: List<Key>) = keys.forEach {
        scene.sendKeyEvent(KeyEvent(it, KeyEventType.KeyDown))
        frames(3)
        scene.sendKeyEvent(KeyEvent(it, KeyEventType.KeyUp))
        frames(5)
    }

    /** What has the focus: a search by its text, the field as "field". */
    private fun focused(): String? = scene.semanticsOwners.flatMap { it.getAllSemanticsNodes(mergingEnabled = true) }.lastOrNull { it.config.getOrNull(SemanticsProperties.Focused) == true }?.let { node ->
        if (SemanticsActions.SetText in node.config) "field" else node.config.getOrNull(SemanticsProperties.Text).orEmpty().joinToString { it.text }
    }

    private fun opened() {
        assertTrue(comes({ frames(1) }) { focused() == "field" && scene.semanticsOwners.flatMap { it.getAllSemanticsNodes(mergingEnabled = true) }.any { node -> node.config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text == "cuisine" } } }, "never there")
    }

    @Test
    fun theArrowsGoFromTheTextToTheSearchesAndEnterRunsOne() {
        opened()
        press(Key.DirectionUp)
        assertEquals("cuisine", focused(), "the one above the text")
        assertTrue(aim.isOn, "what has the focus is shown")
        press(Key.DirectionUp)
        assertEquals("météo", focused())
        press(Key.Enter)
        assertEquals("météo", held.text.text.toString())
        assertEquals(listOf("add météo"), searches.asked.toList())
        assertEquals("field", focused())
    }

    @Test
    fun deleteTakesOutTheOneThatHasTheFocusWhichGoesToItsNeighbour() {
        opened()
        press(listOf(Key.DirectionUp, Key.DirectionUp, Key.Delete))
        assertEquals(listOf("remove météo"), searches.asked.toList())
        assertEquals("cuisine", focused(), "the next one")
        press(Key.Delete)
        assertEquals("rugby", focused(), "without a next one, the one before")
        press(Key.Delete)
        assertEquals("field", focused())
        assertEquals(emptyList(), searches.kept.value)
    }

    @Test
    fun deleteInTheTextTakesNothingOut() {
        opened()
        press(Key.Delete)
        held.text.setTextAndPlaceCursorAtEnd("ru")
        frames(5)
        press(listOf(Key.Delete, Key.Backspace, Key.Backspace))
        assertEquals(emptyList(), searches.asked.toList())
        assertEquals(3, searches.kept.value.size)
    }
}
