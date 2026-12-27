package io.github.zimbrel.qorvel.ui.search

import io.github.zimbrel.qorvel.ui.comes
import kotlin.test.assertTrue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import io.github.zimbrel.qorvel.core.db.FoundProgramme
import io.github.zimbrel.qorvel.core.db.FoundProgrammes
import io.github.zimbrel.qorvel.ui.OnMainThread
import io.github.zimbrel.qorvel.ui.SceneLoop
import io.github.zimbrel.qorvel.ui.UiAppTheme
import io.github.zimbrel.qorvel.ui.guide.SampleGuide
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.time.Duration.Companion.hours
import org.junit.Rule
import org.junit.rules.TestRule

/** The search as it is typed: fictive values only. */
@OptIn(ExperimentalComposeUiApi::class)
class SearchScreenTest {
    @get:Rule
    val main: TestRule = OnMainThread()

    private val sample = SampleGuide(channelsInFirstGroup = 400)
    private val asked = CopyOnWriteArrayList<List<String>>()
    private val held = HeldSearch()
    private val source = SearchSource(sample.source(), programmes = { query, _ ->
        asked += query.words
        FoundProgrammes(onAir = listOf(FoundProgramme(listOf(sample.channel(1)), sample.now - 1.hours, sample.now + 1.hours, "Le Journal")), past = emptyList(), coming = emptyList())
    })
    private var isShown by mutableStateOf(true)
    private val loop = SceneLoop()
    private var nanos = 0L
    private val scene by lazy {
        ImageComposeScene(360, 740, density = Density(1f), coroutineContext = loop) { UiAppTheme { if (isShown) SearchScreen(source, held, { _, _ -> }, { _, _, _ -> }) } }
    }

    @AfterTest
    fun stop() = scene.close()

    private fun frames(count: Int) = repeat(count) { Thread.sleep(20); loop.run(); nanos += 16_000_000; scene.render(nanos); loop.run() }

    private fun until(what: String, condition: () -> Boolean) {
        if (!comes({ frames(1) }, condition)) error("never: $what")
    }

    private fun type(text: String) = held.text.setTextAndPlaceCursorAtEnd(text)

    @Test
    fun theGuideIsLookedThroughOnceTheTextRestsAndNotAtEachLetter() {
        frames(20)
        for (typed in listOf("j", "jo", "jou", "jour")) { type(typed); frames(2) }
        until("found") { held.finds != null }
        assertEquals(listOf(listOf("jour")), asked.toList())
        assertEquals(listOf("Le Journal"), held.finds?.programmes?.map { it.programme.title })
    }

    @Test
    fun whatWasFoundIsWhereItWasLeftOnTheWayBack() {
        frames(20)
        type("chaine")
        until("found") { held.finds != null }
        frames(10)
        held.scroll.dispatchRawDelta(300f)
        frames(5)
        val left = held.scroll.firstVisibleItemIndex
        assertTrue(left > 0)
        isShown = false
        frames(5)
        isShown = true
        frames(40)
        assertEquals(left, held.scroll.firstVisibleItemIndex)
    }

    @Test
    fun whatWasFoundStaysUntilTheNextAnswerAndGoesWithTheText() {
        frames(20)
        type("jour")
        until("found") { held.finds != null }
        val before = held.finds
        type("journ")
        frames(3)
        assertEquals(before, held.finds, "nothing blinks between two letters")
        type("")
        until("gone") { held.finds == null }
        assertNull(held.finds)
    }
}
